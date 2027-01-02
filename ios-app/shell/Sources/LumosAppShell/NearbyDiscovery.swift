/// Lumos - ios-app/shell / Live discovery for the app: scanner, links, engine and feed, on their queues.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NBY-003, SRS-NBY-005, SRS-NBY-010, SRS-NBY-012, SRS-NBY-013, SRS-NBY-017, SRS-SAF-002
/// ADRs: ADR-002, ADR-013
/// Threading: start, stop, state and hideCard from any thread; the engine runs on the serial link
///            queue and the feed on the store's serial queue (the desk lane in the app, Q2b)
/// Notes: The Swift twin of the Android NearbyDiscovery (NB-1 step 3c), with
/// the owner's ruling (2026-11-28): discovery runs exactly while Visible
/// Nearby's radio runs, so the person looks for and connects to others only
/// while they can be seen themselves and the app is open. Connecting sends
/// the person's HELLO, and a HELLO is what puts a card on someone else's
/// screen.
///
/// Two queues, each owning its own state: the link queue runs the scanner's
/// sightings, the radio and the DiscoveryEngine (with its own "already found"
/// table); the store's queue runs the feed, with its own presence table fed
/// by every peer a link verifies, through NearbyFeedController's hidden and
/// blocked vetoes. The block list is the engine's refusals (SRS-SAF-002): each
/// HELLO's key is checked on the store's queue with a bounded wait, and
/// anything but a clear "not blocked" refuses. A new feed controller is made
/// at every start, so a block placed elsewhere always applies. Stopping
/// forgets every card and closes every link at once. The class is
/// @unchecked Sendable by queue confinement: the shared flags are behind
/// a lock, everything else lives on exactly one of the two queues.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// A discovery radio with a server side and a lifecycle.
public protocol LinkRadio: DiscoveryRadio {
    /// Binds the engine the links report to; called on the link queue.
    func bind(_ engine: DiscoveryEngine)
    /// Opens the server side so peers can connect here; false when the radio cannot.
    func openServer() -> Bool
    /// Closes the server side and every link.
    func close()
}

/// The app's live discovery.
public final class NearbyDiscovery: @unchecked Sendable {

    /// How often links are ticked and the feed is refreshed.
    static let tickMillis = 1_000
    /// How long a HELLO waits for the block-list answer before it is refused.
    static let refusalWaitSeconds = 2

    private let link: LinkRadio
    private let scanner: BleScanning
    private let identity: NearbyIdentity
    private let store: LocalStore
    private let linkQueue: DispatchQueue
    private let storage: DispatchQueue
    private let clock: @Sendable () -> Int64
    private let changed: @Sendable () -> Void
    private let blocked: BlockedPeers
    private var engine: DiscoveryEngine!
    // WP-06 S9b: the Wi-Fi local link's engine and discovery, or nil for Bluetooth alone.
    private var wifiEngine: DiscoveryEngine?
    /// Meet by code over this phone's engines, Bluetooth first (ADR-019); set once, in init.
    public private(set) var meetByCode: MeetByCode?
    private var wifiLinks: LanLinks?
    private var lan: LanDiscovery?
    // S12a: where the Wi-Fi link's counts go (the route book's), behind the lock.
    private var wifiCounts: TransportMetrics?

    /// The Wi-Fi local link's parts (WP-06 S9b, ADR-018): its connections and its service directory.
    public struct WifiSide {
        let links: LanLinks
        let directory: LanDirectory

        /// - Parameters:
        ///   - links: the Wi-Fi link connections, reporting on the link queue
        ///   - directory: Bonjour on a phone
        public init(links: LanLinks, directory: LanDirectory) {
            self.links = links
            self.directory = directory
        }
    }

    // Store-queue state.
    private let feedPresence = PresenceTable()
    private var desk: ConsentDesk?
    private var consentBridge: ConsentBridge?
    private var feed: NearbyFeedController?

    // Shared state, behind the lock.
    private let lock = NSLock()
    private var runningFlag = false
    private var latestState = FeedState.notVisible
    // S8j: the ladder step this session's feed last published, read by the scan cycle.
    private var ladderStepValue = 0
    private var timer: DispatchSourceTimer?
    /// - Parameters:
    ///   - link: the radio (CoreBluetooth on a device)
    ///   - scanner: the advertisement scanner
    ///   - identity: this install's HELLO identity
    ///   - store: the open store (hidden and blocked lists, the metric)
    ///   - linkQueue: the serial queue the radio and engine run on
    ///   - storage: the store's serial queue
    ///   - clock: the millisecond clock
    ///   - changed: called after the feed state changes, on the store's queue
    ///   - wifi: the Wi-Fi local link, or nil for Bluetooth alone. With it, a
    ///     second engine runs over Wi-Fi under the same switch, block list and
    ///     budget; both engines' verified peers go into the one feed table,
    ///     keyed on identity, so someone met over both is one card, and one
    ///     known only over Wi-Fi says "On the same Wi-Fi". A consent item goes
    ///     over whichever local link has the person, Bluetooth first; both are
    ///     the same local session to the route book, which alone decides routes.
    public init(
        link: LinkRadio, scanner: BleScanning, identity: NearbyIdentity, store: LocalStore,
        linkQueue: DispatchQueue, storage: DispatchQueue,
        clock: @escaping @Sendable () -> Int64, changed: @escaping @Sendable () -> Void,
        wifi: WifiSide? = nil
    ) {
        self.link = link
        self.scanner = scanner
        self.identity = identity
        self.store = store
        self.linkQueue = linkQueue
        self.storage = storage
        self.clock = clock
        self.changed = changed
        self.blocked = BlockedPeers(store: store)
        self.engine = DiscoveryEngine(
            radio: link, freshExchange: identity.freshExchange, nonces: Self.nonce,
            handshakeTimeoutMillis: Int64(LumosConstants.helloHandshakeTimeoutSecDefault) * 1000,
            presence: PresenceTable(), refuses: { [unowned self] key in self.refuses(key) },
            freshHandshake: identity.freshHandshake)
        engine.onFound = { [unowned self] peer, now in
            self.storage.async {
                _ = self.feedPresence.record(peer, nowMillis: now, over: .bluetooth)
                self.publish()
            }
        }
        linkQueue.async { self.link.bind(self.engine) }
        guard let wifi else {
            meetByCode = MeetByCode(
                currentEID: { identity.currentEID(nowMillis: $0) }, desks: [engine.rendezvous], linkQueue: linkQueue,
                clock: clock)
            return
        }
        let wifiEngine = DiscoveryEngine(
            radio: wifi.links, freshExchange: identity.freshExchange, nonces: Self.nonce,
            handshakeTimeoutMillis: Int64(LumosConstants.helloHandshakeTimeoutSecDefault) * 1000,
            presence: PresenceTable(), refuses: { [unowned self] key in self.refuses(key) },
            freshHandshake: identity.freshHandshake)
        wifiEngine.onFound = { [unowned self] peer, now in
            self.countedMetrics?.wifiMet()
            self.storage.async {
                _ = self.feedPresence.record(peer, nowMillis: now, over: .wifi)
                self.publish()
            }
        }
        self.wifiEngine = wifiEngine
        self.wifiLinks = wifi.links
        meetByCode = MeetByCode(
            currentEID: { identity.currentEID(nowMillis: $0) }, desks: [engine.rendezvous, wifiEngine.rendezvous],
            linkQueue: linkQueue, clock: clock)
        self.lan = LanDiscovery(
            directory: wifi.directory, server: wifi.links, sightings: { wifiEngine.onSighting($0) }, clock: clock)
        linkQueue.async {
            if let engine = self.wifiEngine { self.wifiLinks?.bind(engine) }
        }
    }

    /// Counts the Wi-Fi link's work into the debug-only transport counts (S12a). Any queue.
    public func countWifi(into metrics: TransportMetrics) {
        lock.lock()
        wifiCounts = metrics
        lock.unlock()
    }

    private var countedMetrics: TransportMetrics? {
        lock.lock()
        defer { lock.unlock() }
        return wifiCounts
    }

    /// True while discovery runs.
    public var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return runningFlag
    }

    /// What the Nearby screen shows now.
    public var state: FeedState {
        lock.lock()
        defer { lock.unlock() }
        return runningFlag ? latestState : .notVisible
    }

    /// Starts looking, connecting and answering. Idempotent.
    public func start() {
        lock.lock()
        if runningFlag {
            lock.unlock()
            return
        }
        runningFlag = true
        latestState = .scanningEmpty
        lock.unlock()
        storage.async {
            self.feedPresence.clear()
            let feed = NearbyFeedController(
                presence: self.feedPresence, hidden: HiddenPeers(store: self.store),
                blocked: self.blocked, ladder: RescanLadder(),
                metric: DiscoverySuccessMetric(store: self.store))
            feed.viewStarted()
            feed.visibilityChanged(visibleNearby: true)
            self.feed = feed
            self.publishLadderStep(0)
            self.publish()
        }
        linkQueue.async {
            // ADR-020: a fresh EID secret for this session, before the first HELLO.
            self.identity.sessionStarted()
            _ = self.link.openServer()
            self.engine.start()
            self.scanner.start(
                onSighting: { sighting in
                    self.linkQueue.async { self.engine.onSighting(sighting) }
                },
                onFailure: { failure in
                    self.storage.async {
                        self.feed?.scanFailed(failure)
                        self.publish()
                    }
                })
            // Without Wi-Fi, or if the network or the person refuses, Bluetooth carries on alone.
            self.wifiEngine?.start()
            self.lan?.start()
        }
        let ticker = DispatchSource.makeTimerSource(queue: linkQueue)
        ticker.schedule(deadline: .now() + .milliseconds(Self.tickMillis), repeating: .milliseconds(Self.tickMillis))
        ticker.setEventHandler {
            let now = self.clock()
            self.engine.tick(nowMillis: now)
            self.lan?.resight()
            self.wifiEngine?.tick(nowMillis: now)
            // Who is on a card now, read here where the engines live: a request
            // from someone still here does not age out.
            let onCards = Set(self.engine.cards.map(\.peerKey) + (self.wifiEngine?.cards.map(\.peerKey) ?? []))
            self.storage.async {
                self.desk?.ageOut(nowMillis: now, onCards: onCards)
                self.publish()
            }
        }
        lock.lock()
        timer = ticker
        lock.unlock()
        ticker.resume()
    }

    /// The rescan ladder's next on-window for the scan cycle (S8j, TRS-ENV-003). Any queue.
    public func ladderOnMillis(_ mode: ScanDutyCycle.Mode) -> Int {
        lock.lock()
        let step = ladderStepValue
        lock.unlock()
        return RescanLadder.onMillis(step: step, baseOnMillis: mode.onMillis)
    }

    /// A finished scan cycle, handed to this session's feed on the store's queue (S8j). Any queue.
    public func ladderCycleCompleted(_ sightings: Int) {
        storage.async {
            guard let feed = self.feed else { return }
            feed.scanCycleCompleted(sightingsInCycle: sightings)
            self.publishLadderStep(feed.ladderStep)
        }
    }

    private func publishLadderStep(_ step: Int) {
        lock.lock()
        ladderStepValue = step
        lock.unlock()
    }

    /// Stops everything at once: scanning, every link, every card. Idempotent.
    public func stop() {
        lock.lock()
        if !runningFlag {
            lock.unlock()
            return
        }
        runningFlag = false
        latestState = .notVisible
        let ticker = timer
        timer = nil
        lock.unlock()
        ticker?.cancel()
        linkQueue.async {
            self.scanner.stop()
            self.engine.stop()
            self.link.close()
            self.lan?.stop()
            self.wifiEngine?.stop()
            self.identity.sessionEnded()
        }
        storage.async {
            try? self.feed?.viewEnded(nowMillis: self.clock())
            self.feed = nil
            self.publishLadderStep(0)
            self.feedPresence.clear()
            // The links go with the radio. Requests live in memory only and go
            // with Visible Nearby itself (ADR-016), not when the app leaves the
            // screen for a moment.
            self.desk?.radioStopped()
            self.changed()
        }
    }

    /// Connects the consent desk to the engine's consent link (ADR-016). Call
    /// on the store's queue; the desk's callbacks run there.
    public func attachConsent(_ consent: ConsentDesk) {
        desk = consent
        let bridge = ConsentBridge(desk: consent, storage: storage, clock: clock)
        consentBridge = bridge
        linkQueue.async {
            self.engine.onConsent = bridge
            self.wifiEngine?.onConsent = bridge
        }
    }

    /// The desk's courier: queues one consent item on a fresh keyed link. A
    /// person who is not on a card now is reported unreachable at once
    /// (SRS-MAT-001). Store queue; the engine runs it on its own.
    public func sendConsent(peerKey: String, messageClass: UInt8, payload: Data) -> Bool {
        sendConsent(peerKey: peerKey, messageClass: messageClass, messageID: Data(count: 16), payload: payload)
    }

    /// As ``sendConsent(peerKey:messageClass:payload:)``, carrying the item's
    /// own 16-byte message id in the sealed header (nearby chat).
    public func sendConsent(peerKey: String, messageClass: UInt8, messageID: Data, payload: Data) -> Bool {
        linkQueue.async {
            // WP-06 S9b: the local link that has them carries it - Bluetooth if
            // it does, else the Wi-Fi link. Both are the same local session to
            // the route book; this only picks the radio, never the route.
            let now = self.clock()
            var carried = self.engine.sendConsent(
                peerKey: peerKey, messageClass: messageClass, messageID: messageID, plaintext: payload,
                nowMillis: now)
            if !carried,
                self.wifiEngine?.sendConsent(
                    peerKey: peerKey, messageClass: messageClass, messageID: messageID, plaintext: payload,
                    nowMillis: now) == true
            {
                carried = true
                self.countedMetrics?.wifiCarried()
            }
            if !carried {
                self.storage.async { self.desk?.unreachable(peerKey: peerKey, messageClass: messageClass) }
            }
        }
        return true
    }

    /// Hops the engine's consent callbacks to the store's queue, where the desk lives.
    private final class ConsentBridge: ConsentListener, @unchecked Sendable {
        private let desk: ConsentDesk
        private let storage: DispatchQueue
        private let clock: @Sendable () -> Int64

        init(desk: ConsentDesk, storage: DispatchQueue, clock: @escaping @Sendable () -> Int64) {
            self.desk = desk
            self.storage = storage
            self.clock = clock
        }

        func delivered(peerKey: String, messageClass: UInt8) {
            storage.async { self.desk.delivered(peerKey: peerKey, messageClass: messageClass) }
        }

        func unreachable(peerKey: String, messageClass: UInt8) {
            storage.async { self.desk.unreachable(peerKey: peerKey, messageClass: messageClass) }
        }

        func received(peer: HelloExchange.Peer, messageClass: UInt8, plaintext: Data) {
            received(peer: peer, messageClass: messageClass, messageID: Data(count: 16), plaintext: plaintext)
        }

        func received(peer: HelloExchange.Peer, messageClass: UInt8, messageID: Data, plaintext: Data) {
            let key = PresenceTable.keyFor(peerId: peer.id)
            let now = clock()
            let identity = peer.fields.ed25519Public
            storage.async {
                self.desk.identified(peerKey: key, ed25519Public: identity)
                self.desk.received(
                    peerKey: key, messageClass: messageClass, messageID: messageID, payload: plaintext,
                    nowMillis: now)
            }
        }
    }

    /// Hides one card, silently (SRS-NBY-012).
    /// - Parameter peerKey: the card's identifier
    public func hideCard(peerKey: String) {
        storage.async { self.hideCardOnStorage(peerKey: peerKey) }
    }

    /// Store queue: hides one card now, so a caller already there sees the
    /// result in the same hop (the Nearby desk, Q2b).
    func hideCardOnStorage(peerKey: String) {
        try? feed?.hideCard(peerKey: peerKey, atUtcMillis: clock())
        publish()
    }

    /// Store queue: recompute and hand the state to the screen.
    private func publish() {
        guard running, let feed else { return }
        // A veto that cannot be read shows nobody rather than someone hidden.
        let next = (try? feed.state(nowMillis: clock())) ?? .scanningEmpty
        lock.lock()
        if runningFlag {
            latestState = next
        }
        lock.unlock()
        // A matched person on a card is reachable: a route swap not yet
        // delivered (CR-005) is offered again.
        if let desk {
            for card in next.cardList { desk.seen(peerKey: card.peerKey) }
            // A matched person whose card left: their link is gone (S8f).
            desk.present(Set(next.cardList.map(\.peerKey)))
        }
        changed()
    }

    /// Link queue: the block list, read where the store lives on every HELLO as
    /// Android does, failing closed. Not memoised: a block placed while visible
    /// must refuse that peer's next HELLO (SRS-SAF-002); the engine's own refusal
    /// memory already bounds repeat waits for a refused peer.
    private func refuses(_ peerKey: String) -> Bool {
        let answer = Answer()
        let done = DispatchSemaphore(value: 0)
        storage.async {
            answer.set((try? self.blocked.isBlocked(peerKey: peerKey)) ?? true)
            done.signal()
        }
        // A store queue that is slow is not a block: refused now, asked again next time.
        if done.wait(timeout: .now() + .seconds(Self.refusalWaitSeconds)) == .timedOut {
            return true
        }
        return answer.value
    }

    private static func nonce() -> Data {
        Data((0..<Hello.nonceLen).map { _ in UInt8.random(in: 0...255) })
    }

    /// One answer handed from the store's queue to the link queue.
    private final class Answer: @unchecked Sendable {
        private let lock = NSLock()
        private var refused = true

        var value: Bool {
            lock.lock()
            defer { lock.unlock() }
            return refused
        }

        func set(_ refused: Bool) {
            lock.lock()
            self.refused = refused
            lock.unlock()
        }
    }
}

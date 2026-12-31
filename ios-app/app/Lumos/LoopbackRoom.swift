/// Lumos - ios-app/app / Staging only: a second person in the room, for the two-person journeys on a simulator.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TST-001, SRS-NBY-001, SRS-NBY-004, SRS-MAT-001, SRS-MAT-002
/// ADRs: ADR-002, ADR-003, ADR-016
/// Threading: Aanya's engine runs on her own serial queue and her desk on
///            another, as the app's own engine and desk do; the app's engine
///            is called on the link queue its radios were made on.
/// Notes: G1 step 3 (docs/plans/g1-two-person-journey.md), the iPhone twin of
/// Android's LoopbackNearby and AanyasDesk. A simulator has no Bluetooth, and
/// a UI test cannot put code into the app, so a Staging build launched with
/// `-lumosLoopbackPeer yes|asks` swaps the three radios for loopback ones
/// with one other person, Aanya, in range. She is built from the shell's
/// production classes: an identity from IdentityKeyGenerator under a software
/// KEK, keyed HELLO v2 through AppBoot.nearbyIdentity, her own
/// DiscoveryEngine, and her own ConsentDesk over a sealed in-memory store.
/// Frames cross in memory both ways, and either phone may dial. Her one
/// scripted choice stands in for her taps: "yes" says yes to a request,
/// "asks" taps Interested on the person once her phone has met them. The App
/// Store build compiles none of this (DEBUG is a Staging-only condition).

#if DEBUG
    import Foundation
    import LumosAppShell
    import LumosProtocol

    /// One other person in range, over loopback radios.
    final class LoopbackRoom: @unchecked Sendable {

        /// What Aanya does, standing in for her taps.
        enum Script: String {
            /// She says yes to a request that reaches her.
            case answersYes = "yes"
            /// She taps Interested on the person once her phone has met them.
            case asksFirst = "asks"
        }

        /// Her phone's transport token, as a scan reports it.
        static let aanyaToken = "aanya"
        private static let meToken = "me"
        private static let launchSwitch = "-lumosLoopbackPeer"
        private static let paceMillis = 1_000  // lumoslint:allow-literal - one sighting and tick a second
        private static let handshakeMillis: Int64 = 10_000  // lumoslint:allow-literal - a test handshake bound
        private static let signalDbm = -50  // lumoslint:allow-literal - a near, strong signal
        private static let keyBytes = 32  // lumoslint:allow-literal - an AES-256 domain key
        /// What her phone shows someone nearby: her first name only.
        private static let preview = Data("lumos-profile/1\nfield\tALIAS\tSTATED\tAanya\n".utf8)

        private let script: Script
        private let theirs = DispatchQueue(label: "lumos.loopback.aanya")
        private let deskQueue = DispatchQueue(label: "lumos.loopback.aanya.desk")
        private let lock = NSLock()

        // Hers, on `theirs`.
        private var engine: DiscoveryEngine?
        private var listener: HerListener?
        private var timer: DispatchSourceTimer?
        private var asked = false
        // Hers, on `deskQueue`.
        private var desk: ConsentDesk?
        private var answered = Set<String>()
        // The app's side and the wiring, under `lock`.
        private var appEngine: DiscoveryEngine?
        private var appQueue: DispatchQueue?
        private var appVisible = false
        private var appSighting: Hop<(BleSighting) -> Void>?
        private var herHandleOf: [String: String] = [:]
        private var appHandleOf: [String: String] = [:]
        private var serial = 0

        /// The room a Staging launch asked for, or nil.
        static func fromLaunchArguments() -> LoopbackRoom? {
            let arguments = CommandLine.arguments
            guard let at = arguments.firstIndex(of: launchSwitch) else { return nil }
            let value = arguments.indices.contains(at + 1) ? arguments[at + 1] : ""
            return LoopbackRoom(script: Script(rawValue: value) ?? .answersYes)
        }

        private init(script: Script) {
            self.script = script
            theirs.async { self.build() }
        }

        /// The app's three radios, all of them this room's.
        var radios: Radios {
            Radios(
                link: { queue, _ in AppLink(room: self, queue: queue) },
                scanner: { queue, _ in AppScanner(room: self, queue: queue) },
                advertiser: { AppAdvertiser(room: self) })
        }

        private static func now() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

        private static func random(_ count: Int) -> Data {
            var generator = SystemRandomNumberGenerator()
            return Data((0..<count).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
        }

        // MARK: - Aanya

        /// Her identity, engine and desk, off the main thread as the app's boot is.
        private func build() {
            let kek = SoftwareKekStore()
            guard let record = try? IdentityKeyGenerator.generate(kek: kek),
                let unlocked = try? ChatIdentity.unlock(record: record, kek: kek)
            else { return }
            let identity = AppBoot.nearbyIdentity(record: record, identity: unlocked)
            let engine = DiscoveryEngine(
                radio: HerRadio(room: self), freshExchange: identity.freshExchange,
                nonces: { Self.random(Hello.nonceLen) }, handshakeTimeoutMillis: Self.handshakeMillis,
                freshHandshake: identity.freshHandshake)
            deskQueue.sync {
                guard let database = try? Sqlite3Database(path: ":memory:"),
                    let store = try? LocalStore.open(
                        database: database, databaseDomainKey: Self.random(Self.keyBytes),
                        capacity: Plenty(), now: { Self.now() })
                else { return }
                let ledger = InterestLedger(
                    store: store, budget: PersistedBudget(store: store),
                    ownPeerID: Hello.peerId(record.ed25519Public))
                desk = ConsentDesk(
                    ledger: ledger, ownPreview: { Self.preview },
                    courier: { [weak self] key, messageClass, messageID, payload in
                        self?.herCourier(key, messageClass, messageID, payload) ?? false
                    },
                    changed: { [weak self] in self?.deskChanged() })
            }
            let listener = HerListener(room: self)
            engine.onConsent = listener
            engine.start()
            self.listener = listener
            self.engine = engine
            let timer = DispatchSource.makeTimerSource(queue: theirs)
            timer.schedule(
                deadline: .now() + .milliseconds(Self.paceMillis), repeating: .milliseconds(Self.paceMillis))
            timer.setEventHandler { [weak self] in self?.pace() }
            timer.resume()
            self.timer = timer
        }

        /// Once a second, as the app's own discovery paces itself.
        private func pace() {
            guard let engine else { return }
            let now = Self.now()
            let (visible, sighting) = locked { (appVisible, appSighting) }
            if visible {
                engine.onSighting(
                    BleSighting(linkToken: Self.meToken, serviceData: nil, rssiDbm: Self.signalDbm, atMillis: now))
            }
            engine.tick(nowMillis: now)
            if let sighting {
                let seen = BleSighting(
                    linkToken: Self.aanyaToken, serviceData: nil, rssiDbm: Self.signalDbm, atMillis: now)
                locked { appQueue }?.async { sighting.value(seen) }
            }
            if script == .asksFirst, !asked, let card = engine.cards.first {
                asked = true
                deskQueue.async { self.desk?.interested(peerKey: card.peerKey, nowMillis: Self.now()) }
            }
        }

        /// Her desk changed: with the "yes" script, she says yes to each new request.
        private func deskChanged() {
            guard script == .answersYes, let desk else { return }
            for request in desk.snapshot.incoming where !answered.contains(request.peerKey) {
                answered.insert(request.peerKey)
                deskQueue.async { desk.interested(peerKey: request.peerKey, nowMillis: Self.now()) }
            }
        }

        /// Her desk's courier: her engine's consent link, reached on her queue.
        private func herCourier(_ key: String, _ messageClass: UInt8, _ messageID: Data, _ payload: Data) -> Bool {
            theirs.sync {
                engine?.sendConsent(
                    peerKey: key, messageClass: messageClass, messageID: messageID, plaintext: payload,
                    nowMillis: Self.now()) ?? false
            }
        }

        fileprivate func toDesk(_ work: @escaping @Sendable (ConsentDesk) -> Void) {
            deskQueue.async {
                if let desk = self.desk { work(desk) }
            }
        }

        // MARK: - The wiring between the two phones

        private func locked<T>(_ body: () -> T) -> T {
            lock.lock()
            defer { lock.unlock() }
            return body()
        }

        fileprivate func bind(_ engine: DiscoveryEngine, queue: DispatchQueue) {
            locked {
                appEngine = engine
                appQueue = queue
            }
        }

        fileprivate func setVisible(_ visible: Bool) { locked { appVisible = visible } }

        fileprivate func setScanning(_ sighting: ((BleSighting) -> Void)?) {
            locked { appSighting = sighting.map { Hop(value: $0) } }
        }

        /// Runs on the app's link queue, with the app's engine as it is then.
        private func onApp(_ body: @escaping @Sendable (DiscoveryEngine) -> Void) {
            locked { appQueue }?.async {
                if let app = self.locked({ self.appEngine }) { body(app) }
            }
        }

        /// Runs on her queue, with her engine.
        private func onHer(_ body: @escaping @Sendable (DiscoveryEngine) -> Void) {
            theirs.async {
                if let engine = self.engine { body(engine) }
            }
        }

        /// The app dials her: her engine takes it as a server, the app's as a central.
        fileprivate func appDials(_ handle: String, token: String) {
            guard token == Self.aanyaToken else { return }
            let hers: String = locked {
                serial += 1
                let hers = "loop-s\(serial)"
                herHandleOf[handle] = hers
                appHandleOf[hers] = handle
                return hers
            }
            onHer { $0.onCentralSubscribed(handle: hers, nowMillis: Self.now()) }
            onApp { $0.onLinkReady(handle: handle, nowMillis: Self.now()) }
        }

        /// She dials the app, only while it is visible.
        fileprivate func herDials(_ handle: String, token: String) {
            let ready = locked { appVisible && appEngine != nil }
            guard token == Self.meToken, ready else {
                // A dial that never completes is reported closed, as the adapters do.
                onHer { $0.onLinkClosed(handle: handle) }
                return
            }
            let ours: String = locked {
                serial += 1
                let ours = "loop-c\(serial)"
                appHandleOf[handle] = ours
                herHandleOf[ours] = handle
                return ours
            }
            onApp { $0.onCentralSubscribed(handle: ours, nowMillis: Self.now()) }
            onHer { $0.onLinkReady(handle: handle, nowMillis: Self.now()) }
        }

        fileprivate func fromApp(_ handle: String, frame: Data) {
            guard let hers = locked({ herHandleOf[handle] }) else { return }
            onHer { $0.onFrame(handle: hers, frame: frame, nowMillis: Self.now()) }
        }

        fileprivate func fromHer(_ handle: String, frame: Data) {
            guard let ours = locked({ appHandleOf[handle] }) else { return }
            onApp { $0.onFrame(handle: ours, frame: frame, nowMillis: Self.now()) }
        }

        fileprivate func appCloses(_ handle: String) {
            let hers: String? = locked {
                let hers = herHandleOf.removeValue(forKey: handle)
                if let hers { appHandleOf.removeValue(forKey: hers) }
                return hers
            }
            guard let hers else { return }
            onHer { $0.onLinkClosed(handle: hers) }
        }

        fileprivate func herCloses(_ handle: String) {
            let ours: String? = locked {
                let ours = appHandleOf.removeValue(forKey: handle)
                if let ours { herHandleOf.removeValue(forKey: ours) }
                return ours
            }
            guard let ours else { return }
            onApp { $0.onLinkClosed(handle: ours) }
        }
    }

    /// A value carried across a queue hop that the queues themselves keep safe.
    private struct Hop<T>: @unchecked Sendable {
        let value: T
    }

    /// The sealed store's free-space seam: a simulator has room.
    private struct Plenty: StorageCapacity {
        var usableSpaceBytes: Int64 { .max }
    }

    /// The app's link radio: dials her, and serves her dials.
    private final class AppLink: LinkRadio {
        private let room: LoopbackRoom
        private let queue: DispatchQueue

        init(room: LoopbackRoom, queue: DispatchQueue) {
            self.room = room
            self.queue = queue
        }

        func bind(_ engine: DiscoveryEngine) { room.bind(engine, queue: queue) }
        func openServer() -> Bool { true }
        func close() {}
        func connect(handle: String, linkToken: String) { room.appDials(handle, token: linkToken) }
        func send(handle: String, frame: Data) { room.fromApp(handle, frame: frame) }
        func disconnect(handle: String) { room.appCloses(handle) }
    }

    /// The app's scanner: sights her once a second while it scans.
    private final class AppScanner: BleScanning {
        private let room: LoopbackRoom

        init(room: LoopbackRoom, queue: DispatchQueue) { self.room = room }

        func start(onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void) {
            room.setScanning(onSighting)
        }

        func stop() { room.setScanning(nil) }
    }

    /// The app's advertiser: always on air, so she can sight and dial the app.
    private final class AppAdvertiser: BleAdvertising {
        private let room: LoopbackRoom

        init(room: LoopbackRoom) { self.room = room }

        func start(onFailure: @escaping (BleAdvertiseFailure) -> Void) { room.setVisible(true) }
        func stop() { room.setVisible(false) }
    }

    /// Her phone's radio: answers the app's links and dials the app.
    private final class HerRadio: DiscoveryRadio {
        private unowned let room: LoopbackRoom

        init(room: LoopbackRoom) { self.room = room }

        func connect(handle: String, linkToken: String) { room.herDials(handle, token: linkToken) }
        func send(handle: String, frame: Data) { room.fromHer(handle, frame: frame) }
        func disconnect(handle: String) { room.herCloses(handle) }
    }

    /// Her consent listener: what her engine hears goes to her desk.
    private final class HerListener: ConsentListener {
        private static let noID = 16  // lumoslint:allow-literal - a consent message id's length
        private unowned let room: LoopbackRoom

        init(room: LoopbackRoom) { self.room = room }

        func delivered(peerKey: String, messageClass: UInt8) {
            room.toDesk { $0.delivered(peerKey: peerKey, messageClass: messageClass) }
        }

        func unreachable(peerKey: String, messageClass: UInt8) {
            room.toDesk { $0.unreachable(peerKey: peerKey, messageClass: messageClass) }
        }

        func received(peer: HelloExchange.Peer, messageClass: UInt8, plaintext: Data) {
            // No id of its own: sixteen zero bytes, as the app's discovery passes.
            received(peer: peer, messageClass: messageClass, messageID: Data(count: Self.noID), plaintext: plaintext)
        }

        func received(peer: HelloExchange.Peer, messageClass: UInt8, messageID: Data, plaintext: Data) {
            let key = PresenceTable.keyFor(peerId: peer.id)
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            room.toDesk {
                $0.received(
                    peerKey: key, messageClass: messageClass, messageID: messageID, payload: plaintext, nowMillis: now)
            }
        }
    }
#endif

/// Lumos - ios-app/shell / Live discovery end to end on iOS: two phones, real queues, real stores.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NBY-003, SRS-NBY-005, SRS-NBY-013, SRS-NBY-017, SRS-SAF-002, TRS-PROTO-017
/// ADRs: ADR-002, ADR-013
/// Threading: test-only
/// Notes: The Android NearbyDiscoveryTest, assertion for assertion:
/// NearbyDiscovery with only the radio and scanner replaced by an in-memory
/// air. Each phone has its own link queue, its own store and its own store
/// queue, and a NearbyIdentity over a real identity record; frames hop
/// between phones' queues as the radio would. The owner's rule is checked
/// both ways: a phone that is not visible is neither found nor finding.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated
import Network
import XCTest
@testable import LumosAppShell

/// The radio and the scanner of every phone in one room.
private final class Room: @unchecked Sendable {
    private let lock = NSLock()
    private var phones: [String: Phone] = [:]
    /// False: the phones are out of Bluetooth range of each other (scan rounds report nobody).
    var bluetoothInRange = true
    /// The Wi-Fi network the phones may share (WP-06 S9b).
    let wifi = WifiRoom()

    func add(_ phone: Phone) {
        lock.lock()
        phones[phone.token] = phone
        lock.unlock()
    }

    func phone(_ token: String) -> Phone? {
        lock.lock()
        defer { lock.unlock() }
        return phones[token]
    }

    var all: [Phone] {
        lock.lock()
        defer { lock.unlock() }
        return Array(phones.values)
    }

    /// Every scanning phone sees every serving phone; the Wi-Fi network reports its adverts.
    func scanRound() {
        wifi.announce()
        guard bluetoothInRange else {
            Thread.sleep(forTimeInterval: 0.1)
            return
        }
        for scanner in all {
            guard let listener = scanner.scanningListener else { continue }
            for advertiser in all where advertiser !== scanner && advertiser.isServing {
                listener(
                    BleSighting(
                        linkToken: advertiser.token, serviceData: nil, rssiDbm: -50,
                        atMillis: Int64(Date().timeIntervalSince1970 * 1000)))
            }
        }
        Thread.sleep(forTimeInterval: 0.1)
    }
}

private struct Roomy: StorageCapacity {
    var usableSpaceBytes: Int64 { Int64.max }
}

private func nowMillis() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

/// One phone: radio, scanner, queues, store and discovery.
private final class Phone: LinkRadio, BleScanning, @unchecked Sendable {
    let token: String
    let linkQueue: DispatchQueue
    let storage: DispatchQueue
    let store: LocalStore
    let edPublic: Data
    unowned let room: Room
    var discovery: NearbyDiscovery!

    private let lock = NSLock()
    private var serving = false
    private var listener: ((BleSighting) -> Void)?
    private var routes: [String: (String, String)] = [:]
    private var serverHandles = 0
    private(set) var connects = 0
    private var engine: DiscoveryEngine?

    private(set) var lanLinks: LanLinks?

    /// - Parameter keyed: whether links are keyed (HELLO v2), as the app's are; consent needs it
    init(_ token: String, room: Room, onWifi: Bool = false, keyed: Bool = false) throws {
        self.token = token
        self.room = room
        linkQueue = DispatchQueue(label: "link-\(token)")
        storage = DispatchQueue(label: "store-\(token)")
        let database = try Sqlite3Database(path: ":memory:")
        let key = try DataKeyHierarchy.create(kek: SoftwareKekStore()).deriveKey(for: .database)
        store = try LocalStore.open(database: database, databaseDomainKey: key, capacity: Roomy(), now: { 0 })
        let signing = Curve25519.Signing.PrivateKey()
        let agreement = Curve25519.KeyAgreement.PrivateKey()
        let xPublic = agreement.publicKey.rawRepresentation
        let binding = try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic)
        edPublic = signing.publicKey.rawRepresentation
        let record = IdentityKeyRecord(
            ed25519Public: edPublic, x25519Public: xPublic, bindingSignature: binding,
            wrappedPrivateKeys: Data(), protection: .softwareFallback)
        let identityDH: LinkKeys.Agreement? =
            keyed
            ? { peer in
                try agreement.sharedSecretFromKeyAgreement(
                    with: try Curve25519.KeyAgreement.PublicKey(rawRepresentation: peer)
                ).withUnsafeBytes { Data($0) }
            } : nil
        let identity = NearbyIdentity(
            record: record, signer: { try signing.signature(for: $0) }, identityDH: identityDH)
        var wifi: NearbyDiscovery.WifiSide?
        if onWifi {
            let loopback = NWParameters.tcp
            loopback.requiredInterfaceType = .loopback
            let links = LanLinks(parameters: loopback, queue: linkQueue, clock: nowMillis)
            lanLinks = links
            wifi = NearbyDiscovery.WifiSide(links: links, directory: room.wifi.member(queue: linkQueue, links: links))
        }
        discovery = NearbyDiscovery(
            link: self, scanner: self, identity: identity, store: store,
            linkQueue: linkQueue, storage: storage, clock: nowMillis, changed: {}, wifi: wifi)
        room.add(self)
    }

    var key: String { PresenceTable.keyFor(peerId: Hello.peerId(edPublic)) }

    var isServing: Bool {
        lock.lock()
        defer { lock.unlock() }
        return serving
    }

    var scanningListener: ((BleSighting) -> Void)? {
        lock.lock()
        defer { lock.unlock() }
        return listener
    }

    var routeCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return routes.count
    }

    func block(_ peerKey: String) throws {
        try storage.sync { try BlockedPeers(store: store).block(peerKey: peerKey, atUtcMillis: nowMillis()) }
    }

    // LinkRadio, on this phone's link queue.

    func bind(_ engine: DiscoveryEngine) {
        lock.lock()
        self.engine = engine
        lock.unlock()
    }

    func openServer() -> Bool {
        lock.lock()
        serving = true
        lock.unlock()
        return true
    }

    func close() {
        lock.lock()
        serving = false
        let handles = Array(routes.keys)
        lock.unlock()
        handles.forEach(disconnect)
    }

    func connect(handle: String, linkToken: String) {
        lock.lock()
        connects += 1
        lock.unlock()
        guard let target = room.phone(linkToken), target.isServing, target.boundEngine != nil else {
            linkQueue.async { self.boundEngine?.onLinkClosed(handle: handle) }
            return
        }
        lock.lock()
        serverHandles += 1
        let server = "s\(token)\(serverHandles)"
        routes[handle] = (linkToken, server)
        lock.unlock()
        target.addRoute(server, to: (token, handle))
        target.linkQueue.async { target.boundEngine?.onCentralSubscribed(handle: server, nowMillis: nowMillis()) }
        linkQueue.async { self.boundEngine?.onLinkReady(handle: handle, nowMillis: nowMillis()) }
    }

    func send(handle: String, frame: Data) {
        lock.lock()
        let route = routes[handle]
        lock.unlock()
        guard let route, let other = room.phone(route.0) else { return }
        let theirHandle = route.1
        other.linkQueue.async { other.boundEngine?.onFrame(handle: theirHandle, frame: frame, nowMillis: nowMillis()) }
    }

    func disconnect(handle: String) {
        lock.lock()
        let route = routes.removeValue(forKey: handle)
        lock.unlock()
        guard let route, let other = room.phone(route.0), other.removeRoute(route.1) else { return }
        let theirHandle = route.1
        other.linkQueue.async { other.boundEngine?.onLinkClosed(handle: theirHandle) }
    }

    var boundEngine: DiscoveryEngine? {
        lock.lock()
        defer { lock.unlock() }
        return engine
    }

    func addRoute(_ handle: String, to route: (String, String)) {
        lock.lock()
        routes[handle] = route
        lock.unlock()
    }

    func removeRoute(_ handle: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return routes.removeValue(forKey: handle) != nil
    }

    // BleScanning.

    func start(onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void) {
        lock.lock()
        listener = onSighting
        lock.unlock()
    }

    func stop() {
        lock.lock()
        listener = nil
        lock.unlock()
    }
}

final class NearbyDiscoveryTests: XCTestCase {

    private let room = Room()

    override func tearDown() {
        room.all.forEach { $0.discovery.stop() }
        MainThreadWatch.onMain = nil
        super.tearDown()
    }

    /// Counts main-thread store operations, from any thread (Q2b).
    private final class Counter: @unchecked Sendable {
        private let lock = NSLock()
        private var n = 0
        func bump() {
            lock.lock()
            n += 1
            lock.unlock()
        }
        var value: Int {
            lock.lock()
            defer { lock.unlock() }
            return n
        }
    }

    private func until(_ what: String, _ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(20)
        while !done() {
            XCTAssertLessThan(Date(), deadline, "timed out waiting: \(what)")
            if Date() >= deadline { return }
            room.scanRound()
        }
    }

    private func showsOne(_ phone: Phone) -> Bool {
        phone.discovery.state.cardList.count == 1
    }

    private func isNotVisible(_ phone: Phone) -> Bool {
        if case .notVisible = phone.discovery.state { return true }
        return false
    }

    func testTwoVisiblePhonesSeeEachOtherAndStopForgetsAtOnce() throws {
        let a = try Phone("a", room: room)
        let b = try Phone("b", room: room)
        XCTAssertTrue(isNotVisible(a), "not started: not visible")
        let watched = Counter()
        MainThreadWatch.onMain = { watched.bump() }
        a.discovery.start()
        b.discovery.start()
        until("both phones show one card") { showsOne(a) && showsOne(b) }
        XCTAssertEqual(watched.value, 0, "the feed, the vetoes and the metric ran on the store queues (Q2b)")
        XCTAssertEqual(a.discovery.state.cardList.first?.peerKey, b.key, "a sees b's real identity")
        XCTAssertEqual(b.discovery.state.cardList.first?.peerKey, a.key, "b sees a's")

        a.discovery.stop()
        XCTAssertTrue(isNotVisible(a), "stop empties the screen at once")
        a.linkQueue.sync {}
        XCTAssertEqual(a.routeCount, 0, "and every link is closed")
        XCTAssertFalse(a.isServing, "and nothing serves")
        XCTAssertNil(a.scanningListener, "or scans")
    }

    func testAPhoneThatIsNotVisibleIsNeitherFoundNorFinding() throws {
        let a = try Phone("a", room: room)
        let hidden = try Phone("h", room: room)
        a.discovery.start()
        for _ in 0..<30 { room.scanRound() }
        XCTAssertTrue(a.discovery.state.cardList.isEmpty, "a hidden phone is not found")
        XCTAssertEqual(hidden.connects, 0, "and it looks for no one")
        XCTAssertTrue(isNotVisible(hidden))
    }

    func testABlockedPersonIsNotShownAndGetsNoCardBack() throws {
        let a = try Phone("a", room: room)
        let b = try Phone("b", room: room)
        try a.block(b.key)
        a.discovery.start()
        b.discovery.start()
        for _ in 0..<40 { room.scanRound() }
        XCTAssertTrue(a.discovery.state.cardList.isEmpty, "a never shows the person they blocked")
        XCTAssertTrue(
            b.discovery.state.cardList.isEmpty,
            "and the blocked person never gets a card of a (SRS-SAF-002)")
    }

    /// A block placed while both phones are visible refuses that person's very
    /// next HELLO: the block list is read on every HELLO, never memoised for the
    /// session (SRS-SAF-002; Android reads it the same way).
    func testABlockPlacedMidSessionRefusesTheNextHello() throws {
        let a = try Phone("a", room: room)
        let b = try Phone("b", room: room)
        a.discovery.start()
        b.discovery.start()
        until("both phones show one card") { showsOne(a) && showsOne(b) }
        try a.block(b.key)
        b.discovery.stop()
        b.discovery.start()
        for _ in 0..<40 { room.scanRound() }
        XCTAssertTrue(
            b.discovery.state.cardList.isEmpty,
            "the next HELLO is refused: the person a blocked gets no card of a (SRS-SAF-002)")
    }

    /// Q2b: a HELLO's block-list check waits on the store queue for a bounded
    /// while. When that queue is parked longer than the wait, the HELLO is
    /// refused rather than the link queue hanging; the engine keeps that
    /// refusal for the presence age-out, the discovery keeps no memo (a slow
    /// queue is not a block), so after a restart with a free queue the phones
    /// see each other.
    func testAParkedStoreQueueRefusesForAWhileAndThenThePhonesStillMeet() throws {
        let a = try Phone("a", room: room)
        let b = try Phone("b", room: room)
        a.discovery.start()
        b.discovery.start()
        let parked = TimeInterval(NearbyDiscovery.refusalWaitSeconds) + 1
        a.storage.async { Thread.sleep(forTimeInterval: parked) }
        let started = Date()
        until("b shows a while a's store queue is parked") { showsOne(b) }
        let aFree = expectation(description: "a's link queue is free")
        a.linkQueue.async { aFree.fulfill() }
        wait(for: [aFree], timeout: parked + 5)
        XCTAssertLessThan(
            Date().timeIntervalSince(started), parked + 5, "a bounded wait, not a hang on the parked queue")
        a.storage.sync {}
        // Both phones start over, as a person leaving and re-entering the room
        // does. stop() forgets every card (SRS-NBY-017), so each side dials the
        // other on its next tick; DiscoveryEngineTests pins that per engine.
        for phone in [a, b] { phone.discovery.stop() }
        for phone in [a, b] { phone.discovery.start() }
        until("both phones show one card once a's store queue is free again") { showsOne(a) && showsOne(b) }
        XCTAssertEqual(a.discovery.state.cardList.first?.peerKey, b.key)
    }

    // MARK: - WP-06 S9b: the Wi-Fi local link (twins of Android's)

    func testTwoPhonesOnlyOnTheSameWifiShowOneCardEachSayingSo() throws {
        let a = try Phone("a", room: room, onWifi: true)
        let b = try Phone("b", room: room, onWifi: true)
        room.bluetoothInRange = false
        a.discovery.start()
        b.discovery.start()
        until("both phones show one card over Wi-Fi") { showsOne(a) && showsOne(b) }
        XCTAssertEqual(a.discovery.state.cardList.first?.peerKey, b.key, "a sees b's real identity")
        XCTAssertEqual(a.discovery.state.cardList.first?.onlyOnWifi, true, "a's card for b says 'On the same Wi-Fi'")
        XCTAssertEqual(b.discovery.state.cardList.first?.onlyOnWifi, true, "and b's for a")

        a.discovery.stop()
        a.linkQueue.sync {}
        XCTAssertTrue(isNotVisible(a), "stop empties the screen at once")
        XCTAssertNil(a.linkQueue.sync { a.lanLinks?.port }, "and the Wi-Fi listener is closed")
    }

    func testAPersonMetOverBluetoothAndWifiIsOneCardThatSaysHereRightNow() throws {
        let a = try Phone("a", room: room, onWifi: true)
        let b = try Phone("b", room: room, onWifi: true)
        a.discovery.start()
        b.discovery.start()
        until("both phones show one card, vouched for by Bluetooth") {
            showsOne(a) && showsOne(b) && a.discovery.state.cardList.first?.onlyOnWifi == false
                && b.discovery.state.cardList.first?.onlyOnWifi == false
        }
        for _ in 0..<10 { room.scanRound() }
        XCTAssertEqual(a.discovery.state.cardList.count, 1, "one person, one card, whatever the path")
        XCTAssertEqual(b.discovery.state.cardList.count, 1)
    }

    func testAnInterestedTapReachesSomeoneKnownOnlyOverWifi() throws {
        let a = try Phone("a", room: room, onWifi: true, keyed: true)
        let b = try Phone("b", room: room, onWifi: true, keyed: true)
        let aDesk = desk(for: a)
        let bDesk = desk(for: b)
        let counts = TransportMetrics()
        a.discovery.countWifi(into: counts)
        room.bluetoothInRange = false
        a.discovery.start()
        b.discovery.start()
        until("both phones show one card over Wi-Fi") { showsOne(a) && showsOne(b) }
        let bKey = b.key
        a.storage.sync { aDesk.interested(peerKey: bKey, nowMillis: nowMillis()) }
        until("a's request is delivered over Wi-Fi, not reported unreachable") {
            a.storage.sync { aDesk.snapshot.sent[bKey] } == .delivered
        }
        let status = a.storage.sync { aDesk.snapshot.sent[bKey] }
        XCTAssertEqual(
            status, .delivered,
            "a's request status; Wi-Fi met \(counts.snapshot.wifiMet), carried \(counts.snapshot.wifiCarried)")
        until("b sees a's request") { b.storage.sync { bDesk.snapshot.incoming.count } == 1 }
        XCTAssertGreaterThanOrEqual(counts.snapshot.wifiMet, 1, "meeting b over Wi-Fi is counted")
        XCTAssertEqual(counts.snapshot.wifiCarried, 1, "the one request the Wi-Fi link carried is counted once")
    }

    /// A real consent desk over this phone's store and discovery, as the app builds it.
    private func desk(for phone: Phone) -> ConsentDesk {
        let preview = PreviewBlob.encode(
            LocalProfile.empty.with(.alias, .stated("P\(phone.token)")),
            policy: ProfileFieldPolicy.privateByDefault.with(.alias, .requester)
        ).blob
        let ledger = InterestLedger(
            store: phone.store, budget: PersistedBudget(store: phone.store), ownPeerID: Hello.peerId(phone.edPublic))
        let discovery = phone.discovery!
        let desk = ConsentDesk(
            ledger: ledger, ownPreview: { preview },
            courier: { key, messageClass, messageID, payload in
                discovery.sendConsent(peerKey: key, messageClass: messageClass, messageID: messageID, payload: payload)
            },
            changed: {})
        phone.storage.sync { discovery.attachConsent(desk) }
        return desk
    }

    func testABlockedPersonIsNotShownOverWifiEither() throws {
        let a = try Phone("a", room: room, onWifi: true)
        let b = try Phone("b", room: room, onWifi: true)
        try a.block(b.key)
        room.bluetoothInRange = false
        a.discovery.start()
        b.discovery.start()
        for _ in 0..<40 { room.scanRound() }
        XCTAssertTrue(a.discovery.state.cardList.isEmpty, "a never shows the person they blocked")
        XCTAssertTrue(
            b.discovery.state.cardList.isEmpty, "and the blocked person gets no card of a (SRS-SAF-002)")
    }
}

/// One in-memory Wi-Fi network: adverts are reported to every browser, on its queue, once the listener has a port.
private final class WifiRoom: @unchecked Sendable {
    fileprivate let lock = NSLock()
    fileprivate var adverts: [String: (DispatchQueue, LanLinks)] = [:]
    fileprivate var browsers: [(DispatchQueue, (String, String) -> Void)] = []

    func member(queue: DispatchQueue, links: LanLinks) -> LanDirectory {
        WifiRoomMember(network: self, queue: queue, links: links)
    }

    func announce() {
        lock.lock()
        let ads = adverts
        let all = browsers
        lock.unlock()
        for (queue, found) in all {
            for (name, (owner, links)) in ads {
                guard let port = owner.sync(execute: { links.port }) else { continue }
                queue.sync { found(name, "127.0.0.1:\(port)") }
            }
        }
    }
}

private final class WifiRoomMember: LanDirectory {
    let network: WifiRoom
    let queue: DispatchQueue
    let links: LanLinks
    var mine: String?
    var browsing = false

    init(network: WifiRoom, queue: DispatchQueue, links: LanLinks) {
        self.network = network
        self.queue = queue
        self.links = links
    }

    func advertise(instanceName: String, port: UInt16?) {
        mine = instanceName
        network.lock.lock()
        network.adverts[instanceName] = (queue, links)
        network.lock.unlock()
    }

    func stopAdvertising() {
        guard let mine else { return }
        network.lock.lock()
        network.adverts[mine] = nil
        network.lock.unlock()
    }

    func browse(found: @escaping (String, String) -> Void, lost: @escaping (String) -> Void) {
        network.lock.lock()
        network.browsers.append((queue, found))
        network.lock.unlock()
    }

    func stopBrowsing() {}
}

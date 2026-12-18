/// Lumos - ios-app/shell / Wi-Fi discovery: advert, browse, resight, stop, and two phones meeting.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, SRS-TRN-003, TRS-TST-001
/// ADRs: ADR-018
/// Threading: test-only
/// Notes: WP-06 S9b, the twin of Android's LanDiscoveryTest, holding the same
/// rules: a fresh, well-formed instance name on each start and no TXT record;
/// advertising and browsing stop when Visible Nearby turns off; our own
/// advert and names not shaped like ours are ignored; a found phone becomes a
/// hintless sighting, repeated on each tick until lost. The last test runs
/// two real engines over loopback TCP, finding each other only through a
/// shared in-memory directory, and each shows one card.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated
import Network
import XCTest

@testable import LumosAppShell

final class LanDiscoveryTests: XCTestCase {

    private static let other = "0123456789abcdef0123456789abcdef"

    private final class FakeDirectory: LanDirectory {
        var calls: [String] = []
        var advertised: String?
        var advertisedPort: UInt16?
        var found: ((String, String) -> Void)?
        var lost: ((String) -> Void)?

        func advertise(instanceName: String, port: UInt16?) {
            calls.append("advertise")
            advertised = instanceName
            advertisedPort = port
        }

        func stopAdvertising() {
            calls.append("stopAdvertising")
            advertised = nil
        }

        func browse(found: @escaping (String, String) -> Void, lost: @escaping (String) -> Void) {
            calls.append("browse")
            self.found = found
            self.lost = lost
        }

        func stopBrowsing() {
            calls.append("stopBrowsing")
        }
    }

    private final class FakeServer: LanServer {
        var canListen = true
        var open = false
        var port: UInt16? { open ? 40_123 : nil }

        func openServer() -> Bool {
            open = canListen
            return canListen
        }

        func close() { open = false }
    }

    private var directory = FakeDirectory()
    private var server = FakeServer()
    private var seen: [BleSighting] = []
    private var discovery: LanDiscovery!

    override func setUp() {
        super.setUp()
        directory = FakeDirectory()
        server = FakeServer()
        seen = []
        discovery = LanDiscovery(
            directory: directory, server: server, sightings: { [unowned self] in seen.append($0) },
            clock: { 1_000 })
    }

    func testStartAdvertisesAFreshWellFormedNameOnTheServersPortAndBrowses() {
        XCTAssertTrue(discovery.start())
        XCTAssertTrue(server.open)
        XCTAssertTrue(LanInstanceName.isWellFormed(directory.advertised))
        XCTAssertEqual(discovery.instanceName, directory.advertised)
        XCTAssertEqual(directory.advertisedPort, 40_123)
        XCTAssertEqual(directory.calls, ["advertise", "browse"])
        XCTAssertTrue(discovery.start(), "a second start is harmless")
        XCTAssertEqual(directory.calls, ["advertise", "browse"])
    }

    func testEveryTurnOnGetsANewName() {
        discovery.start()
        let first = discovery.instanceName
        discovery.stop()
        discovery.start()
        XCTAssertNotEqual(first, discovery.instanceName)
    }

    func testTurningOffWithdrawsTheAdvertStopsBrowsingAndClosesTheServer() {
        discovery.start()
        let found = directory.found
        discovery.stop()
        XCTAssertNil(discovery.instanceName)
        XCTAssertNil(directory.advertised)
        XCTAssertFalse(server.open)
        XCTAssertEqual(directory.calls, ["advertise", "browse", "stopBrowsing", "stopAdvertising"])
        found?(Self.other, "192.0.2.7:5000")
        discovery.resight()
        XCTAssertTrue(seen.isEmpty, "nothing is sighted while off")
    }

    func testWhenTheServerCannotListenNothingIsAdvertised() {
        server.canListen = false
        XCTAssertFalse(discovery.start())
        XCTAssertTrue(directory.calls.isEmpty)
        XCTAssertNil(discovery.instanceName)
    }

    func testOurOwnAdvertAndNamesNotShapedLikeOursAreIgnored() throws {
        discovery.start()
        let found = try XCTUnwrap(directory.found)
        found(try XCTUnwrap(discovery.instanceName), "192.0.2.7:5000")
        found("Abhi's iPhone", "192.0.2.7:5000")
        found(Self.other.uppercased(), "192.0.2.7:5000")
        found(Self.other, "")
        XCTAssertTrue(seen.isEmpty)
    }

    func testAFoundPhoneIsAHintlessSightingRepeatedUntilLost() throws {
        discovery.start()
        try XCTUnwrap(directory.found)(Self.other, "192.0.2.7:5000")
        XCTAssertEqual(seen.count, 1)
        XCTAssertEqual(seen.first?.linkToken, "192.0.2.7:5000")
        XCTAssertNil(seen.first?.serviceData, "no hint over Wi-Fi")
        XCTAssertEqual(seen.first?.rssiDbm, LanDiscovery.noSignalDbm)
        discovery.resight()
        discovery.resight()
        XCTAssertEqual(seen.count, 3, "each tick repeats a listed phone, as a Bluetooth scan does")
        try XCTUnwrap(directory.lost)(Self.other)
        discovery.resight()
        XCTAssertEqual(seen.count, 3, "a lost phone is no longer repeated")
    }

    // MARK: - Two real phones that find each other only through the directory

    private final class Phone: @unchecked Sendable {
        let queue: DispatchQueue
        let radio: LanLinks
        var engine: DiscoveryEngine!
        var lan: LanDiscovery!

        init(index: Int, network: SharedNetwork) throws {
            queue = DispatchQueue(label: "lan-discovery-\(index)")
            let loopback = NWParameters.tcp
            loopback.requiredInterfaceType = .loopback
            radio = LanLinks(parameters: loopback, queue: queue, clock: Phone.now)
            let signing = Curve25519.Signing.PrivateKey()
            let xPublic = Curve25519.KeyAgreement.PrivateKey().publicKey.rawRepresentation
            let binding = try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic)
            var eid = Data(count: Hello.eidLen)
            eid[0] = UInt8(index & 0xFF)
            let fields = Hello.Fields(
                protocolVersion: LumosConstants.protocolVersionEncoded, capabilityBits: 1,
                venueHint: 0, eid: eid, ed25519Public: signing.publicKey.rawRepresentation,
                x25519Public: xPublic, bindingSignature: binding, nonce: Data(count: Hello.nonceLen))
            let directory = network.directory(queue: queue, links: radio)
            queue.sync {
                let engine = DiscoveryEngine(
                    radio: radio,
                    freshExchange: { HelloExchange(signer: { try signing.signature(for: $0) }, own: fields) },
                    nonces: { Data((0..<Hello.nonceLen).map { _ in UInt8.random(in: 0...255) }) },
                    handshakeTimeoutMillis: 10_000)
                radio.bind(engine)
                engine.start()
                self.engine = engine
                self.lan = LanDiscovery(
                    directory: directory, server: radio, sightings: { engine.onSighting($0) }, clock: Phone.now)
            }
        }

        static func now() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

        var cards: Int { queue.sync { engine.cards.count } }

        func start() -> Bool { queue.sync { lan.start() } }

        /// What the app's timer does on each tick: repeat Wi-Fi sightings, then tick the engine.
        func tick() {
            queue.sync {
                lan.resight()
                engine.tick(nowMillis: Phone.now())
            }
        }

        func stop() { queue.sync { lan.stop() } }
    }

    func testTwoPhonesFindEachOtherThroughTheDirectoryAndEachShowsOneCard() throws {
        let network = SharedNetwork()
        let a = try Phone(index: 4, network: network)
        let b = try Phone(index: 5, network: network)
        defer {
            a.stop()
            b.stop()
        }
        XCTAssertTrue(a.start())
        XCTAssertTrue(b.start())
        let until = Date().addingTimeInterval(10)
        while !(a.cards == 1 && b.cards == 1) {
            XCTAssertLessThan(Date(), until, "the two phones did not meet over Wi-Fi")
            if Date() >= until { return }
            network.announce()
            a.tick()
            b.tick()
            Thread.sleep(forTimeInterval: 0.1)
        }
        for _ in 0..<5 {
            a.tick()
            b.tick()
        }
        XCTAssertEqual(a.cards, 1, "A shows B once, however often B is re-sighted")
        XCTAssertEqual(b.cards, 1, "B shows A once")
    }
}

/// One in-memory network. Adverts are announced to every browser, on that browser's queue.
private final class SharedNetwork: @unchecked Sendable {
    fileprivate let lock = NSLock()
    fileprivate var adverts: [String: (DispatchQueue, LanLinks)] = [:]
    fileprivate var browsers: [(DispatchQueue, (String, String) -> Void)] = []

    func directory(queue: DispatchQueue, links: LanLinks) -> LanDirectory {
        SharedNetworkMember(network: self, queue: queue, links: links)
    }

    /// Reports every advert whose listener is ready to every browser.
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

private final class SharedNetworkMember: LanDirectory {
    let network: SharedNetwork
    let queue: DispatchQueue
    let links: LanLinks
    var mine: String?

    init(network: SharedNetwork, queue: DispatchQueue, links: LanLinks) {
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

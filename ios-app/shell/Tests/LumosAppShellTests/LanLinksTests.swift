/// Lumos - ios-app/shell / Two real discovery engines meeting over Wi-Fi-style TCP on loopback.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, TRS-IOS-004, SRS-TRN-003, TRS-PROTO-017, TRS-TST-001
/// ADRs: ADR-018
/// Threading: test-only (each engine on its own serial queue, which is also its radio's)
/// Notes: WP-06 S9b, the twin of Android's LanLinksTest. Two DiscoveryEngines,
/// each driving a LanLinks over loopback Network-framework connections, run
/// both HELLOs and each shows exactly one card, for the other. A connection
/// that sends a header that does not parse is closed with nothing granted.
/// Runs on the macOS CI job (the Network framework is Apple-only).

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated
import Network
import XCTest

@testable import LumosAppShell

final class LanLinksTests: XCTestCase {

    private struct ListenerNotReady: Error {}

    /// One phone: an engine on its own queue, over its own LanLinks.
    private final class Phone: @unchecked Sendable {
        let queue: DispatchQueue
        let radio: LanLinks
        var engine: DiscoveryEngine!

        init(index: Int) throws {
            queue = DispatchQueue(label: "lan-test-\(index)")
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
            queue.sync {
                let engine = DiscoveryEngine(
                    radio: radio,
                    freshExchange: { HelloExchange(signer: { try signing.signature(for: $0) }, own: fields) },
                    nonces: { Data((0..<Hello.nonceLen).map { _ in UInt8.random(in: 0...255) }) },
                    handshakeTimeoutMillis: 10_000)
                radio.bind(engine)
                engine.start()
                self.engine = engine
                XCTAssertTrue(radio.openServer(), "the loopback listener opens")
            }
        }

        static func now() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

        var cards: Int { queue.sync { engine.cards.count } }
        var port: UInt16? { queue.sync { radio.port } }

        func sees(_ other: Phone, port: UInt16) {
            queue.sync {
                engine.onSighting(
                    BleSighting(linkToken: "127.0.0.1:\(port)", serviceData: nil, rssiDbm: -50, atMillis: Phone.now()))
            }
        }

        func tick() { queue.sync { engine.tick(nowMillis: Phone.now()) } }

        func stop() { queue.sync { radio.close() } }
    }

    private func waitForPort(_ phone: Phone) throws -> UInt16 {
        let until = Date().addingTimeInterval(10)
        while Date() < until {
            if let port = phone.port { return port }
            Thread.sleep(forTimeInterval: 0.02)
        }
        XCTFail("the loopback listener did not become ready")
        throw ListenerNotReady()
    }

    /// WP-06 S10 (owner ruling 2026-12-29 point 2): the phone's parameters reach
    /// iPhones over Apple's peer-to-peer Wi-Fi as well as a shared network, and
    /// never over cellular.
    func testThePhonesParametersIncludePeerToPeerWiFiAndNeverCellular() {
        let parameters = LanLinks.wifiOnly()
        XCTAssertTrue(parameters.includePeerToPeer, "iPhone to iPhone directly, without a shared network")
        XCTAssertTrue(parameters.prohibitedInterfaceTypes?.contains(.cellular) ?? false, "never over mobile data")
    }

    func testTwoEnginesMeetOverTcpAndEachShowsOneCard() throws {
        let a = try Phone(index: 1)
        let b = try Phone(index: 2)
        defer {
            a.stop()
            b.stop()
        }
        a.sees(b, port: try waitForPort(b))
        // The app ticks the engine on a timer; so does the test, until both show a card.
        let until = Date().addingTimeInterval(10)
        while !(a.cards == 1 && b.cards == 1) {
            XCTAssertLessThan(Date(), until, "the two phones did not meet")
            if Date() >= until { return }
            a.tick()
            b.tick()
            Thread.sleep(forTimeInterval: 0.1)
        }
        XCTAssertEqual(a.cards, 1, "A shows B once")
        XCTAssertEqual(b.cards, 1, "B shows A once")
    }

    func testAConnectionThatSendsNoFrameHeaderIsClosedWithNothingGranted() throws {
        let b = try Phone(index: 3)
        defer { b.stop() }
        let port = try waitForPort(b)
        let stranger = NWConnection(
            host: "127.0.0.1", port: NWEndpoint.Port(rawValue: port)!, using: .tcp)
        let closed = expectation(description: "the phone closes the connection")
        let strangerQueue = DispatchQueue(label: "stranger")
        stranger.stateUpdateHandler = { state in
            if case .ready = state {
                stranger.send(content: Data([0x00, 0x00, 0x01, 0x02, 0x03, 0x04]), completion: .idempotent)
                func drain() {
                    stranger.receive(minimumIncompleteLength: 1, maximumLength: 1024) { _, _, isComplete, error in
                        if isComplete || error != nil {
                            closed.fulfill()
                        } else {
                            drain()
                        }
                    }
                }
                drain()
            }
        }
        stranger.start(queue: strangerQueue)
        wait(for: [closed], timeout: 10)
        stranger.cancel()
        XCTAssertEqual(b.cards, 0, "nothing is granted to a connection that never said HELLO")
    }

    func testHangingUpRightAfterASendStillDeliversEveryQueuedByte() throws {
        // The engine hangs up straight after its last HELLO frame; that frame
        // must still arrive, or the other phone never shows a card.
        let frame = Data((0..<(4 * 1024 * 1024)).map { UInt8(truncatingIfNeeded: $0 &* 31) })
        let peerQueue = DispatchQueue(label: "peer")
        let peer = try NWListener(using: .tcp, on: .any)
        let ready = expectation(description: "the peer listens")
        let received = expectation(description: "the peer reads to the end")
        let box = ReceivedBytes()
        peer.stateUpdateHandler = { state in
            if case .ready = state { ready.fulfill() }
        }
        peer.newConnectionHandler = { connection in
            connection.start(queue: peerQueue)
            box.drain(connection) { received.fulfill() }
        }
        peer.start(queue: peerQueue)
        wait(for: [ready], timeout: 10)
        let port = try XCTUnwrap(peer.port?.rawValue)
        let queue = DispatchQueue(label: "hang-up")
        let loopback = NWParameters.tcp
        loopback.requiredInterfaceType = .loopback
        let radio = LanLinks(parameters: loopback, queue: queue, clock: Phone.now)
        queue.sync { radio.connect(handle: "c1", linkToken: "127.0.0.1:\(port)") }
        Thread.sleep(forTimeInterval: 0.5)  // the connection becomes ready
        queue.sync {
            radio.send(handle: "c1", frame: frame)
            radio.disconnect(handle: "c1")
        }
        wait(for: [received], timeout: 20)
        XCTAssertEqual(box.count, frame.count, "every queued byte arrives before the close")
        XCTAssertEqual(box.bytes, frame)
        peer.cancel()
    }
}

/// Bytes a test peer reads until the other side closes.
private final class ReceivedBytes: @unchecked Sendable {
    private let lock = NSLock()
    private var data = Data()

    var count: Int { lock.withLock { data.count } }
    var bytes: Data { lock.withLock { data } }

    func drain(_ connection: NWConnection, done: @escaping @Sendable () -> Void) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [self] chunk, _, isComplete, error in
            if let chunk { lock.withLock { data.append(chunk) } }
            if isComplete || error != nil {
                done()
            } else {
                drain(connection, done: done)
            }
        }
    }
}

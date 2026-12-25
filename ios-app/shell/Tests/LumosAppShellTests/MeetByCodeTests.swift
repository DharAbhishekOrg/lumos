/// Lumos - ios-app/shell / One code, one outcome, over the Bluetooth and Wi-Fi desks.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-020
/// Threading: test (one serial queue stands in for the link queue and the main queue)
/// Notes: WP-06 S11c2, the twin of Android's MeetByCodeTest. Scripted desks
/// stand in for the engines' Rendezvous (ConsentLinkTests covers the radio).

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

final class MeetByCodeTests: XCTestCase {

    private let t0: Int64 = 1_766_000_000_000
    private let queue = DispatchQueue(label: "meet-by-code-tests")

    /// A desk that records what it was asked and lets the test report outcomes.
    private final class Desk: MeetDesk {
        var calls: [String] = []
        var listener: RendezvousListener?
        var takesScans = true
        var token = Data()

        func show(_ shownToken: Data, nowMillis: Int64) -> UInt64 {
            token = shownToken
            calls.append("show")
            return UInt64(nowMillis / 1000 + 180)
        }
        func clearShown() { calls.append("clearShown") }
        func scan(_ meet: QrBootstrap.Meet, nowMillis: Int64) -> Bool {
            calls.append("scan")
            return takesScans
        }
        func cancelScan() { calls.append("cancelScan") }
    }

    /// Records the outcomes.
    private final class Heard: MeetByCodeListener {
        var lines: [String] = []
        func met(peerKey: String) { lines.append("met \(peerKey)") }
        func notConfirmed() { lines.append("not confirmed") }
        func shownTo(peerKey: String) { lines.append("shown to \(peerKey)") }
    }

    /// Settable inputs the closures read (only ever on the test queue).
    private final class Inputs: @unchecked Sendable {
        var now: Int64
        var eid = Data(repeating: 0x5A, count: Hello.eidLen)
        init(now: Int64) { self.now = now }
    }

    private let bluetooth = Desk()
    private let wifi = Desk()
    private let heard = Heard()
    private lazy var inputs = Inputs(now: t0)

    private func meet() -> MeetByCode {
        let inputs = self.inputs
        let code = MeetByCode(
            currentEID: { _ in inputs.eid }, desks: [bluetooth, wifi], linkQueue: queue, clock: { inputs.now })
        code.setListener(heard, on: queue)
        return code
    }

    /// Lets every queued step run.
    private func settle() {
        queue.sync {}
        queue.sync {}
    }

    /// Runs on the link queue, as a desk's outcome would.
    private func onLink(_ work: () -> Void) {
        queue.sync { work() }
        settle()
    }

    private func show(_ code: MeetByCode) -> MeetByCode.Shown? {
        let box = Box<MeetByCode.Shown?>(nil)
        code.show(on: queue) { box.value = $0 }
        settle()
        return box.value
    }

    private final class Box<T>: @unchecked Sendable {
        var value: T
        init(_ value: T) { self.value = value }
    }

    private var peers: [Int: HelloExchange.Peer] = [:]

    /// A verified peer, from a real HELLO exchange (cached per index).
    private func peer(_ index: Int) throws -> HelloExchange.Peer {
        if let known = peers[index] { return known }
        func exchange() throws -> HelloExchange {
            let signing = Curve25519.Signing.PrivateKey()
            let xPublic = Curve25519.KeyAgreement.PrivateKey().publicKey.rawRepresentation
            let binding = try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic)
            let record = IdentityKeyRecord(
                ed25519Public: signing.publicKey.rawRepresentation, x25519Public: xPublic, bindingSignature: binding,
                wrappedPrivateKeys: Data(), protection: .softwareFallback)
            return NearbyIdentity(record: record, signer: { try signing.signature(for: $0) }).freshExchange()
        }
        let central = try exchange()
        let peripheral = try exchange()
        let found = try central.onAck(try peripheral.onHello(central.start(nonce: Data(count: Hello.nonceLen))))
        peers[index] = found
        return found
    }

    private func code(expiresAt: UInt64) -> QrBootstrap.Meet {
        QrBootstrap.Meet(
            eid: Data(repeating: 1, count: Hello.eidLen), token: Data(count: QrBootstrap.tokenLen),
            expiresAt: expiresAt)
    }

    func testACodeCarriesTheCurrentEIDAndOneFreshTokenGivenToEveryDesk() throws {
        let shown = try XCTUnwrap(show(meet()))
        let (result, read) = QrBootstrap.decode(shown.payload)
        XCTAssertEqual(result, .ok)
        XCTAssertEqual(read?.eid, inputs.eid, "the EID this phone's HELLO carries now")
        XCTAssertEqual(read?.token, bluetooth.token)
        XCTAssertEqual(wifi.token, bluetooth.token, "one token on both engines")
        XCTAssertEqual(read?.expiresAt, UInt64(t0 / 1000 + 180))
        XCTAssertEqual(shown.replaceAtMillis, min((t0 / 1000 + 180) * 1000, NearbyEid.epochEndsAt(nowMillis: t0)))
        let again = try XCTUnwrap(show(meet()))
        XCTAssertNotEqual(again.payload, shown.payload, "fresh each time")
    }

    func testTheCodeIsReplacedAtTheEpochEndWhenThatComesFirst() throws {
        inputs.now = NearbyEid.epochEndsAt(nowMillis: t0) - 30_000
        XCTAssertEqual(try XCTUnwrap(show(meet())).replaceAtMillis, NearbyEid.epochEndsAt(nowMillis: t0))
    }

    func testNoCodeWhileVisibleNearbyIsOff() {
        inputs.eid = Data(count: Hello.eidLen)
        XCTAssertNil(show(meet()))
        XCTAssertTrue(bluetooth.calls.isEmpty, "no token was handed to any engine")
    }

    func testTheFirstEngineToAcceptTakesTheCodeOffTheOther() throws {
        let code = meet()
        _ = show(code)
        let scanner = try peer(3)
        onLink { wifi.listener?.shownTo(peer: scanner) }
        XCTAssertEqual(heard.lines, ["shown to \(PresenceTable.keyFor(peerId: scanner.id))"])
        XCTAssertEqual(bluetooth.calls, ["show", "clearShown"], "it works exactly once")
        XCTAssertEqual(wifi.calls, ["show"])
    }

    func testTheFirstMetWinsAndTheOtherEngineForgetsTheScanSilently() throws {
        let code = meet()
        let taken = Box<Bool?>(nil)
        code.scan(self.code(expiresAt: UInt64(t0 / 1000 + 60)), on: queue) { taken.value = $0 }
        settle()
        XCTAssertEqual(taken.value, true)
        let shown = try peer(5)
        onLink {
            bluetooth.listener?.met(peer: shown)
            wifi.listener?.notConfirmed()
        }
        XCTAssertEqual(heard.lines, ["met \(PresenceTable.keyFor(peerId: shown.id))"], "one outcome, the met")
        XCTAssertEqual(wifi.calls, ["cancelScan", "scan", "cancelScan"])
    }

    func testNotConfirmedOnlyWhenEveryEngineThatTookTheScanGaveUp() {
        let code = meet()
        code.scan(self.code(expiresAt: UInt64(t0 / 1000 + 60)), on: queue) { _ in }
        settle()
        onLink { bluetooth.listener?.notConfirmed() }
        XCTAssertTrue(heard.lines.isEmpty, "Wi-Fi may still reach them")
        onLink { wifi.listener?.notConfirmed() }
        XCTAssertEqual(heard.lines, ["not confirmed"])
    }

    func testAScanNoEngineTakesIsRefusedAtOnceAndAnEngineThatDidNotTakeItIsIgnored() {
        let code = meet()
        bluetooth.takesScans = false
        wifi.takesScans = false
        let taken = Box<Bool?>(nil)
        code.scan(self.code(expiresAt: UInt64(t0 / 1000 - 600)), on: queue) { taken.value = $0 }
        settle()
        XCTAssertEqual(taken.value, false)
        onLink { bluetooth.listener?.notConfirmed() }
        XCTAssertTrue(heard.lines.isEmpty, "a desk that never took the scan reports nothing")
    }
}

/// Lumos - ios-app/shell / The session EID, and the HELLO carrying it: zeros outside a session, never linkable.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-004, TRS-PROTO-017, SRS-NFR-PRI-002
/// ADRs: ADR-020
/// Threading: test
/// Notes: WP-06 S11c2, the twin of Android's NearbyEidTest and the EID case
/// of NearbyIdentityTest. The derivation is the Adv code the conformance suite
/// pins against adv/ble_advertisement.json; these pin what ADR-020 adds, and
/// that the HELLO bytes on the wire (v1 and keyed v2) carry the current EID.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

final class NearbyEidTests: XCTestCase {

    /// An epoch boundary, milliseconds.
    private let boundary: Int64 = 2_943_333 * Int64(LumosConstants.eidRotationSecDefault) * 1000

    /// Hands out 0x01-filled, then 0x02-filled, ... secrets, so each session's secret is known.
    private final class Counting: @unchecked Sendable {
        var next: UInt8 = 1
        func fill(_ bytes: inout Data) {
            bytes = Data(repeating: next, count: bytes.count)
            next += 1
        }
    }

    private func expected(_ fill: UInt8, _ nowMillis: Int64) -> Data {
        let epoch = Adv.epoch(unixSeconds: nowMillis / 1000, rotationSec: LumosConstants.eidRotationSecDefault)
        return Adv.deriveEid(kAdv: Adv.deriveKAdv(advSecret: Data(repeating: fill, count: 32)), epoch: epoch)
    }

    func testOutsideASessionTheEIDIsZeros() {
        let eid = NearbyEid(fill: Counting().fill)
        XCTAssertFalse(eid.running)
        XCTAssertEqual(eid.current(nowMillis: boundary), Data(count: Hello.eidLen))
    }

    func testASessionsEIDIsTheSharedDerivationOfItsSecretForNowsEpoch() {
        let eid = NearbyEid(fill: Counting().fill)
        eid.start()
        XCTAssertTrue(eid.running)
        XCTAssertEqual(eid.current(nowMillis: boundary + 5_000), expected(1, boundary + 5_000))
        XCTAssertEqual(eid.current(nowMillis: boundary).count, Hello.eidLen)
    }

    func testTheEIDHoldsForItsEpochAndChangesAtTheBoundary() {
        let eid = NearbyEid(fill: Counting().fill)
        eid.start()
        let period = Int64(LumosConstants.eidRotationSecDefault) * 1000
        XCTAssertEqual(eid.current(nowMillis: boundary), eid.current(nowMillis: boundary + period - 1), "one EID all epoch")
        XCTAssertNotEqual(eid.current(nowMillis: boundary - 1), eid.current(nowMillis: boundary), "new at the boundary")
        XCTAssertEqual(NearbyEid.epochEndsAt(nowMillis: boundary), boundary + period)
        XCTAssertEqual(NearbyEid.epochEndsAt(nowMillis: boundary - 1), boundary)
    }

    func testANewSessionSharesNothingWithTheLastAndStoppingWipesTheKey() {
        let eid = NearbyEid(fill: Counting().fill)
        eid.start()
        let first = eid.current(nowMillis: boundary)
        eid.stop()
        XCTAssertFalse(eid.running)
        XCTAssertEqual(eid.current(nowMillis: boundary), Data(count: Hello.eidLen), "zeros once stopped")
        eid.start()
        XCTAssertNotEqual(eid.current(nowMillis: boundary), first, "same moment, new session, unrelated EID")
        XCTAssertEqual(eid.current(nowMillis: boundary), expected(2, boundary))
    }

    /// The EID inside the HELLO this identity would send now, v1 and keyed v2.
    private func sent(_ identity: NearbyIdentity) throws -> (v1: Data, v2: Data) {
        let nonce = Data(count: Hello.nonceLen)
        let v1 = try Hello.parseHello(identity.freshExchange().start(nonce: nonce)).eid
        let v2 = try Hello.parseHello(identity.freshHandshake().exchange.start(nonce: nonce)).eid
        return (v1, v2)
    }

    func testTheHelloOnTheWireCarriesThisSessionsCurrentEIDAndItRotates() throws {
        let signing = Curve25519.Signing.PrivateKey()
        let agreement = Curve25519.KeyAgreement.PrivateKey()
        let xPublic = agreement.publicKey.rawRepresentation
        let binding = try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic)
        let record = IdentityKeyRecord(
            ed25519Public: signing.publicKey.rawRepresentation, x25519Public: xPublic, bindingSignature: binding,
            wrappedPrivateKeys: Data(), protection: .softwareFallback)
        let clock = Clock(boundary + 1_000)
        let me = NearbyIdentity(
            record: record, signer: { try signing.signature(for: $0) },
            identityDH: { peer in
                try agreement.sharedSecretFromKeyAgreement(
                    with: try Curve25519.KeyAgreement.PublicKey(rawRepresentation: peer)
                ).withUnsafeBytes { Data($0) }
            },
            eid: NearbyEid(), clock: { clock.now })

        XCTAssertEqual(try sent(me).v1, Data(count: Hello.eidLen), "before the session: zeros")
        me.sessionStarted()
        let now = try sent(me)
        XCTAssertEqual(now.v1, me.currentEID(nowMillis: clock.now), "the HELLO carries the EID the QR would show")
        XCTAssertEqual(now.v2, now.v1, "the keyed handshake carries the same EID")
        XCTAssertNotEqual(now.v1, Data(count: Hello.eidLen), "a real EID, not zeros")

        clock.now = NearbyEid.epochEndsAt(nowMillis: clock.now)
        let next = try sent(me)
        XCTAssertNotEqual(next.v1, now.v1, "the next epoch's HELLO carries the next EID")
        XCTAssertEqual(next.v1, me.currentEID(nowMillis: clock.now))

        me.sessionEnded()
        XCTAssertEqual(me.currentEID(nowMillis: clock.now), Data(count: Hello.eidLen), "after the session: zeros")
    }

    /// A settable millisecond clock.
    private final class Clock: @unchecked Sendable {
        var now: Int64
        init(_ now: Int64) { self.now = now }
    }
}

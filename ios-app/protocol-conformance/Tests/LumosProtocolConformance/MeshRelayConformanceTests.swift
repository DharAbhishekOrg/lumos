/// Lumos - LumosProtocolConformance / The mesh relay family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
/// ADRs: ADR-017, ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: the tag and ack derivations (both
/// sides of each pair reach one secret), the first envelope, and every relay
/// verdict from the committed transport/mesh_relay.json.

import CryptoKit
import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class MeshRelayConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/mesh_relay.json"

    private func publicKey(_ raw: Data) throws -> Data {
        try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: raw).publicKey.rawRepresentation
    }

    func testCommittedDerivationsMatch() throws {
        let file = try Vectors.load(path, root: root)
        let derivations = try Vectors.array(file, "derivations")
        XCTAssertFalse(derivations.isEmpty, "an empty section proves nothing")
        for d in derivations {
            let name = try Vectors.string(d, "name")
            let a = try Vectors.hex(d, "testonly_private_a_hex")
            let b = try Vectors.hex(d, "testonly_private_b_hex")
            let ab = try LumosCrypto.x25519(privateKeyRaw: a, publicKeyRaw: try publicKey(b))
            let ba = try LumosCrypto.x25519(privateKeyRaw: b, publicKeyRaw: try publicKey(a))
            XCTAssertEqual(ab, try Vectors.hex(d, "pair_secret_hex"), "\(name): pair secret")
            XCTAssertEqual(ab, ba, "\(name): both sides")
            let window = UInt64(try Vectors.int(d, "window"))
            XCTAssertEqual(MeshRelay.window(Int64(try Vectors.int(d, "unix_sec"))), window, "\(name): window")
            XCTAssertEqual(try MeshRelay.tag(pairSecret: ab, window: window), try Vectors.hex(d, "tag_hex"), name)
            XCTAssertEqual(
                try MeshRelay.tag(pairSecret: ab, window: window - 1), try Vectors.hex(d, "previous_tag_hex"), name)
            let ack = try MeshRelay.ackSecret(pairSecret: ab, messageID: try Vectors.hex(d, "message_id_hex"))
            XCTAssertEqual(ack, try Vectors.hex(d, "ack_secret_hex"), "\(name): ack secret")
            XCTAssertEqual(MeshRelay.commitment(ack), try Vectors.hex(d, "commitment_hex"), "\(name): commitment")
        }
        XCTAssertTrue(Vectors.bool(try Vectors.object(file, "zero_secret"), "refused"))
        XCTAssertThrowsError(try MeshRelay.tag(pairSecret: Data(count: 32), window: 1))
        XCTAssertThrowsError(try MeshRelay.ackSecret(pairSecret: Data(count: 32), messageID: Data(count: 16)))
    }

    private func envelope(_ e: [String: Any]) throws -> FrameHeader {
        FrameHeader(
            type: UInt8(try Vectors.int(e, "type")), flags: UInt16(try Vectors.int(e, "flags")),
            sessionID: Data(count: 16), messageID: try Vectors.hex(e, "message_id_hex"),
            expirySeconds: UInt32(try Vectors.int(e, "expiry_seconds")), hopLimit: UInt8(try Vectors.int(e, "hop_limit")))
    }

    func testCommittedFirstEnvelopeAndRelayVerdictsMatch() throws {
        let file = try Vectors.load(path, root: root)
        let first = try Vectors.object(file, "first_envelope")
        let original = try FrameCodec.decode(try Vectors.hex(first, "original_hex"))
        XCTAssertEqual(MeshRelay.wrap(original.header), try envelope(try Vectors.object(first, "envelope")))
        XCTAssertEqual(
            Int(MeshRelay.expiry(nowSec: Int64(try Vectors.int(first, "expiry_for_now_sec")))),
            try Vectors.int(first, "expect_expiry"))

        let cases = try Vectors.array(file, "relay")
        XCTAssertFalse(cases.isEmpty, "an empty section proves nothing")
        for c in cases {
            let name = try Vectors.string(c, "name")
            let payload =
                c["payload_zeros"] != nil
                ? Data(count: try Vectors.int(c, "payload_zeros")) : try Vectors.hex(c, "payload_hex")
            let mine = (mine: Vectors.bool(c, "mine"), blocked: Vectors.bool(c, "mine_blocked"))
            let seen = Vectors.bool(c, "seen")
            let view = MeshRelay.View(
                neighbourBlocked: Vectors.bool(c, "neighbour_blocked"), mine: { _ in mine }, seen: { _ in seen })
            let d = MeshRelay.check(
                envelope: try envelope(try Vectors.object(c, "envelope")), payload: payload,
                nowSec: Int64(try Vectors.int(c, "now_sec")), view: view)
            XCTAssertEqual(d.verdict.rawValue, try Vectors.string(c, "expect_verdict"), name)
            XCTAssertEqual(d.forwardHops, try Vectors.int(c, "expect_forward_hops"), "\(name): hops")
        }
    }
}

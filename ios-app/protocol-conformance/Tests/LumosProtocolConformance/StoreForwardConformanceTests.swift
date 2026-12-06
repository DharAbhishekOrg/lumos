/// Lumos - LumosProtocolConformance / The store-and-forward family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, TRS-TST-001
/// ADRs: ADR-017, ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: the register values against this
/// build's constants, the class-49 codec and its malformed shapes, the hold
/// window, every holder timeline step for step (outcome and counts after each
/// step), and the recipient's receipt from the committed
/// transport/store_forward.json.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class StoreForwardConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/store_forward.json"
    private let constrainedPct = 50
    private let table = 8

    private func neighbour(_ index: Int) -> Data {
        var identity = Data(count: MeshLimiter.neighbourBytes)
        identity[0] = UInt8(index)
        return MeshLimiter.neighbour(identity)!
    }

    private func load(_ o: [String: Any]) throws -> MeshLimiter.Load {
        try XCTUnwrap(MeshLimiter.Load(rawValue: try Vectors.string(o, "load")), "a known load name")
    }

    private func envelope(_ e: [String: Any]) throws -> FrameHeader {
        FrameHeader(
            type: UInt8(try Vectors.int(e, "type")), flags: UInt16(try Vectors.int(e, "flags")),
            sessionID: Data(count: 16), messageID: try Vectors.hex(e, "message_id_hex"),
            expirySeconds: UInt32(try Vectors.int(e, "expiry_seconds")), hopLimit: UInt8(try Vectors.int(e, "hop_limit")))
    }

    private func view(_ o: [String: Any], mine: Bool) -> MeshRelay.View {
        let blocked = Vectors.bool(o, "mine_blocked")
        let seen = Vectors.bool(o, "seen")
        return MeshRelay.View(
            neighbourBlocked: Vectors.bool(o, "neighbour_blocked"), mine: { _ in (mine: mine, blocked: blocked) },
            seen: { _ in seen })
    }

    private func assertSameHeader(_ want: FrameHeader, _ got: FrameHeader, _ at: String) {
        XCTAssertEqual(got.type, want.type, "\(at): type")
        XCTAssertEqual(got.flags, want.flags, "\(at): flags")
        XCTAssertEqual(got.messageID, want.messageID, "\(at): message id")
        XCTAssertEqual(got.sessionID, Data(count: 16), "\(at): no session id of its own")
        XCTAssertEqual(got.sequence, 0, "\(at): no sequence of its own")
        XCTAssertEqual(got.expirySeconds, want.expirySeconds, "\(at): expiry")
        XCTAssertEqual(got.hopLimit, want.hopLimit, "\(at): hop byte")
    }

    func testRegisterValuesAndCodecMatch() throws {
        let file = try Vectors.load(path, root: root)
        let register = try Vectors.object(file, "register")
        XCTAssertEqual(try Vectors.int(register, "ttl_sec"), LumosConstants.storeForwardTTLSecDefault)
        XCTAssertEqual(try Vectors.int(register, "quota_envelopes"), LumosConstants.storeForwardQuotaEnvelopes)
        XCTAssertEqual(try Vectors.int(register, "quota_bytes"), LumosConstants.storeForwardQuotaBytes)
        XCTAssertEqual(try Vectors.int(register, "tags_max"), LumosConstants.storeForwardTagsMaxDefault)
        XCTAssertEqual(try Vectors.int(register, "kind_hold"), LumosConstants.storeForwardLayoutKindHold)
        XCTAssertEqual(try Vectors.int(register, "kind_ack"), LumosConstants.storeForwardLayoutKindAck)
        XCTAssertEqual(try Vectors.int(register, "ack_total_len"), StoreForward.ackLen)
        XCTAssertEqual(try Vectors.int(register, "hold_hop_fresh"), Int(StoreForward.holdHopFresh))
        XCTAssertEqual(try Vectors.int(register, "hold_hop_released"), Int(StoreForward.holdHopReleased))
        XCTAssertNotNil(HeldStore(), "the register is inside its own bounds")

        let c = try Vectors.object(file, "codec")
        let encoded = try Vectors.hex(c, "original_hex")
        let original = try FrameCodec.decode(encoded).header
        let id = try Vectors.hex(c, "message_id_hex")
        let secret = try MeshRelay.ackSecret(pairSecret: try Vectors.hex(c, "pair_secret_hex"), messageID: id)
        XCTAssertEqual(secret, try Vectors.hex(c, "ack_secret_hex"), "ack secret")
        let commitment = MeshRelay.commitment(secret)
        XCTAssertEqual(commitment, try Vectors.hex(c, "commitment_hex"), "commitment")
        let hold = try StoreForward.holdPayload(commitment: commitment, original: encoded)
        XCTAssertEqual(hold, try Vectors.hex(c, "hold_payload_hex"), "hold payload")
        assertSameHeader(try envelope(try Vectors.object(c, "hold_envelope")), StoreForward.holdWrap(original), "hold envelope")
        let decodedHold = try XCTUnwrap(StoreForward.decodeHold(hold))
        XCTAssertEqual(decodedHold.commitment, commitment)
        XCTAssertEqual(decodedHold.original, encoded)
        let ack = try StoreForward.ackPayload(messageID: id, ackSecret: secret)
        XCTAssertThrowsError(try StoreForward.ackPayload(messageID: id.prefix(15), ackSecret: secret))
        XCTAssertEqual(ack, try Vectors.hex(c, "ack_payload_hex"), "ack payload")
        assertSameHeader(try envelope(try Vectors.object(c, "ack_envelope")), StoreForward.ackWrap(messageID: id), "ack envelope")
        let decodedAck = try XCTUnwrap(StoreForward.decodeAck(ack))
        XCTAssertEqual(decodedAck.messageID, id)
        XCTAssertEqual(decodedAck.ackSecret, secret)
        let allowed = Data(count: try Vectors.int(c, "hold_allowed_for_original_len"))
        XCTAssertNoThrow(try StoreForward.holdPayload(commitment: commitment, original: allowed))
        let refused = Data(count: try Vectors.int(c, "hold_refused_for_original_len"))
        XCTAssertThrowsError(try StoreForward.holdPayload(commitment: commitment, original: refused))
        let malformed = try Vectors.array(c, "malformed")
        XCTAssertFalse(malformed.isEmpty, "an empty section proves nothing")
        for m in malformed {
            let name = try Vectors.string(m, "name")
            let payload = try Vectors.hex(m, "payload_hex")
            XCTAssertEqual(StoreForward.kind(payload), try Vectors.int(m, "expect_kind"), "\(name): kind")
            XCTAssertEqual(StoreForward.decodeHold(payload) != nil, Vectors.bool(m, "expect_hold_decodes"), "\(name): hold")
            XCTAssertEqual(StoreForward.decodeAck(payload) != nil, Vectors.bool(m, "expect_ack_decodes"), "\(name): ack")
        }
        let windows = try Vectors.array(file, "window")
        XCTAssertFalse(windows.isEmpty, "an empty section proves nothing")
        for w in windows {
            let got = StoreForward.holdDeadline(
                expiry: UInt32(try Vectors.int(w, "expiry_seconds")), ttlSec: Int64(try Vectors.int(w, "ttl_sec")))
            XCTAssertEqual(got, Int64(try Vectors.int(w, "expect_deadline")))
        }
    }

    private struct StepResult {
        var got: String?
        var swept = 0
        var offered: [HeldStore.HeldEnvelope] = []
    }

    private func runStep(_ s: [String: Any], store: inout HeldStore, limiter: inout MeshLimiter) throws -> StepResult {
        var r = StepResult()
        let now = Int64(try Vectors.int(s, "now_sec"))
        switch try Vectors.string(s, "op") {
        case "hold":
            let d = store.hold(
                envelope: try envelope(try Vectors.object(s, "envelope")), payload: try Vectors.hex(s, "payload_hex"),
                nowSec: now, view: view(s, mine: Vectors.bool(s, "mine")),
                from: MeshLimiter.Arrival(neighbour: neighbour(try Vectors.int(s, "neighbour")), load: try load(s)))
            r.got = d.verdict.rawValue
        case "ack":
            let id = try Vectors.hex(s, "message_id_hex")
            let outcome = store.ack(messageID: id, ackSecret: try Vectors.hex(s, "ack_secret_hex"), nowSec: now)
            r.got = outcome.rawValue
        case "sweep":
            r.swept = store.sweep(nowSec: now)
        case "offer":
            r.offered = store.offer(nowSec: now, limiter: &limiter, load: try load(s))
        default:
            XCTFail("unknown op")
        }
        return r
    }

    func testCommittedHolderTimelinesMatch() throws {
        let timelines = try Vectors.array(try Vectors.load(path, root: root), "holder_timelines")
        XCTAssertFalse(timelines.isEmpty, "an empty section proves nothing")
        for tl in timelines {
            let name = try Vectors.string(tl, "name")
            var store = HeldStore(
                envelopes: try Vectors.int(tl, "envelopes"), bytes: try Vectors.int(tl, "bytes"),
                ttlSec: Int64(try Vectors.int(tl, "ttl_sec")), tags: try Vectors.int(tl, "tags"))
            var limiter = MeshLimiter(
                perNeighbour: try Vectors.int(tl, "limiter_per_neighbour"), total: try Vectors.int(tl, "limiter_total"),
                constrainedPct: constrainedPct, table: table)
            for (i, s) in try Vectors.array(tl, "steps").enumerated() {
                let at = "\(name), step \(i + 1)"
                let r = try runStep(s, store: &store, limiter: &limiter)
                XCTAssertEqual(r.got, s["expect"] as? String, at)
                XCTAssertEqual(r.swept, try Vectors.int(s, "expect_swept"), "\(at): swept")
                let ids = try Vectors.stringArray(s, "expect_offered_message_ids_hex")
                XCTAssertEqual(r.offered.count, ids.count, "\(at): offered")
                for (j, offer) in r.offered.enumerated() where j < ids.count {
                    XCTAssertEqual(offer.header.hopLimit, StoreForward.holdHopReleased, "\(at): released")
                    let hex = offer.header.messageID.map { String(format: "%02x", $0) }.joined()
                    XCTAssertEqual(hex, ids[j], "\(at): offer \(j)")
                }
                XCTAssertEqual(store.heldEnvelopes, try Vectors.int(s, "expect_envelopes"), "\(at): envelopes")
                XCTAssertEqual(store.heldBytes, try Vectors.int(s, "expect_bytes"), "\(at): bytes")
                XCTAssertEqual(store.heldTags, try Vectors.int(s, "expect_tags"), "\(at): tags")
                XCTAssertEqual(limiter.totalForwarded, try Vectors.int(s, "expect_limiter_total"), "\(at): limiter total")
            }
        }
    }

    func testCommittedRecipientReceiptsMatch() throws {
        let cases = try Vectors.array(try Vectors.load(path, root: root), "recipient")
        XCTAssertFalse(cases.isEmpty, "an empty section proves nothing")
        for c in cases {
            let name = try Vectors.string(c, "name")
            let secretHex = c["pair_secret_hex"] as? String
            let secret = try secretHex.map { try Vectors.hex(["s": $0], "s") }
            let zeros = c["payload_zeros"] as? Int
            let payload = try zeros.map { Data(count: $0) } ?? Vectors.hex(c, "payload_hex")
            let r = StoreForward.receive(
                envelope: try envelope(try Vectors.object(c, "envelope")), payload: payload,
                nowSec: Int64(try Vectors.int(c, "now_sec")), view: view(c, mine: secret != nil), pairSecretFor: { _ in secret })
            XCTAssertEqual(r.decision.verdict.rawValue, try Vectors.string(c, "expect_verdict"), name)
            guard r.decision.verdict == .deliver else {
                XCTAssertNil(r.ack, "\(name): only a delivery acks")
                continue
            }
            let ack = try XCTUnwrap(r.ack, "\(name): the ack")
            XCTAssertEqual(r.decision.encoded, try Vectors.hex(c, "expect_original_hex"), "\(name): original")
            XCTAssertEqual(ack.payload, try Vectors.hex(c, "expect_ack_hex"), "\(name): ack")
            assertSameHeader(try envelope(try Vectors.object(c, "expect_ack_envelope")), ack.header, "\(name): ack envelope")
        }
    }
}

/// Lumos - LumosProtocol / Store-and-forward: the class-49 hold and ack codec, the hold window and the hold checks, mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002
/// ADRs: ADR-017, ADR-015
/// Threading: any (static and pure; the caller owns the dedup window and the store)
/// Notes: The Go reference (protocol/transport/storeforward.go) rule for rule,
/// held to it by the committed transport/store_forward.json. A hold is kind
/// 1, the SHA-256 commitment of the ack secret only the pair can derive, then
/// the original frame untouched; its header repeats the original's message id
/// and expiry, carries no session id and a hop byte that is 1 when the sender
/// hands it out and 0 when a holder releases it (CR-015 reading 2): a receiver
/// that is not the recipient drops a 0 as drop_spent, so a held copy never
/// becomes a second hold. The hold window is (expiry - MESH_FRAME_TTL_SEC) +
/// STORE_FORWARD_TTL_SEC, judged with MESH_CLOCK_SKEW_SEC (reading 1). The
/// recipient derives the ack from its own pair secret and never trusts the
/// carried commitment. Dedup gates only the delivery: a holder that relayed
/// the text live still holds it. The checks run in the reference's fixed
/// order; a holder decodes the original's header and never reads its content.

import Foundation
import LumosProtocolGenerated

/// The class-49 codec, the hold window and the hold checks.
public enum StoreForward {

    /// The hop byte of a hold the sender hands out: the receiver may keep it.
    public static let holdHopFresh: UInt8 = 1
    /// The hop byte of a held copy a holder releases: for its recipient only.
    public static let holdHopReleased: UInt8 = 0
    /// An ack payload's length in bytes.
    public static let ackLen = LumosConstants.storeForwardLayoutAckTotalLen

    private static let kindLen = LumosConstants.storeForwardLayoutKindLen
    private static let commitmentLen = LumosConstants.storeForwardLayoutCommitmentLen
    private static let idLen = LumosConstants.storeForwardLayoutAckMessageIDLen
    private static let secretLen = LumosConstants.storeForwardLayoutAckSecretLen
    private static let holdPrefixLen = kindLen + commitmentLen
    private static let kindHold = UInt8(LumosConstants.storeForwardLayoutKindHold)
    private static let kindAck = UInt8(LumosConstants.storeForwardLayoutKindAck)
    private static let classCode = MessageClass.storeForward.rawValue
    private static let classLimit = MessageClassLimits.maxPayloadBytes[.storeForward] ?? 0
    /// The register's hold TTL, the default for the checks and the deadline.
    public static let defaultTTL = Int64(LumosConstants.storeForwardTTLSecDefault)

    /// A hold payload would exceed the class-49 limit, or an input has the wrong length.
    public struct Malformed: Error, Equatable {}

    /// What a phone does with a hold it received, or what its store did with one it may keep.
    public enum Verdict: String, Sendable, CaseIterable {
        /// Not for this phone and fresh: the store may keep it.
        case hold
        /// It is for this phone: open it, ack it, keep nothing.
        case deliver
        /// Not a STORE_FORWARD, not a hold of the right shape, or the original does not decode.
        case dropMalformed = "drop_malformed"
        /// The payload is over its class limit.
        case dropTooLarge = "drop_too_large"
        /// The original's class may not ride the mesh.
        case dropNotMesh = "drop_not_mesh"
        /// The original's flags disagree with its class.
        case dropFlags = "drop_flags"
        /// Envelope and original differ in message id or expiry.
        case dropMismatch = "drop_mismatch"
        /// The hop byte above one, or the budget above the ceiling.
        case dropHop = "drop_hop"
        /// Past the hold deadline, beyond the skew.
        case dropExpired = "drop_expired"
        /// Expiry later than now + TTL + skew.
        case dropExpiryFar = "drop_expiry_far"
        /// From or for a blocked person.
        case dropBlocked = "drop_blocked"
        /// Already delivered to this phone.
        case dropSeen = "drop_seen"
        /// A released copy that is not for this phone.
        case dropSpent = "drop_spent"
        /// The store kept it.
        case held
        /// The store already holds this (tag, message id).
        case duplicate
        /// This phone holds nothing new while paused.
        case refusedPaused = "refused_paused"
        /// The tag holds its envelope quota.
        case refusedQuotaEnvelopes = "refused_quota_envelopes"
        /// The tag's bytes plus this payload exceed its quota.
        case refusedQuotaBytes = "refused_quota_bytes"
    }

    /// The verdict with what the checks learned on the way.
    public struct Decision: Sendable {
        /// What to do.
        public var verdict: Verdict
        /// The decoded original's header, when it decoded.
        public let original: FrameHeader?
        /// The carried commitment, when the payload had a hold's shape.
        public let commitment: Data?
        /// The original frame's bytes, when the payload had a hold's shape.
        public let encoded: Data?

        init(verdict: Verdict, original: FrameHeader? = nil, commitment: Data? = nil, encoded: Data? = nil) {
            self.verdict = verdict
            self.original = original
            self.commitment = commitment
            self.encoded = encoded
        }
    }

    /// An ack ready to send: its header and payload.
    public struct AckFrame: Sendable, Equatable {
        /// The STORE_FORWARD header naming the message id.
        public let header: FrameHeader
        /// kind_ack || message id || ack secret.
        public let payload: Data
    }

    /// A hold's decision and, for a delivery, the ack to send back.
    public struct Receipt: Sendable {
        /// The decision.
        public let decision: Decision
        /// The ack, or nil when the pair secret is not known or nothing is delivered.
        public let ack: AckFrame?
    }

    /// The kind byte of a class-49 payload, or -1 for an empty payload.
    public static func kind(_ payload: Data) -> Int {
        payload.first.map { Int($0) } ?? -1
    }

    /// The STORE_FORWARD header a sender puts on a hold: the class's routing
    /// flags, the original's message id and expiry, no session id or sequence
    /// of its own, hop byte 1.
    public static func holdWrap(_ original: FrameHeader) -> FrameHeader {
        FrameHeader(
            version: original.version, type: classCode, flags: RoutePolicy.requiredFlags(classCode) ?? 0,
            sessionID: Data(count: MeshRelay.tagBytes), messageID: original.messageID,
            expirySeconds: original.expirySeconds, hopLimit: holdHopFresh)
    }

    /// kind_hold || commitment || original.
    /// - Throws: ``Malformed`` when the hold would exceed the class-49 limit or the commitment is not 32 bytes
    public static func holdPayload(commitment: Data, original: Data) throws -> Data {
        guard commitment.count == commitmentLen else { throw Malformed() }
        var out = Data([kindHold])
        out.append(commitment)
        out.append(original)
        guard out.count <= classLimit else { throw Malformed() }
        return out
    }

    /// The hold's commitment and encoded original, or nil when the payload is not a hold.
    public static func decodeHold(_ payload: Data) -> (commitment: Data, original: Data)? {
        guard payload.count > holdPrefixLen, payload.first == kindHold else { return nil }
        let body = payload.dropFirst(kindLen)
        return (Data(body.prefix(commitmentLen)), Data(body.dropFirst(commitmentLen)))
    }

    /// The STORE_FORWARD header of an ack: the message id it names, no expiry and no hops.
    public static func ackWrap(messageID: Data) -> FrameHeader {
        FrameHeader(
            type: classCode, flags: RoutePolicy.requiredFlags(classCode) ?? 0,
            sessionID: Data(count: MeshRelay.tagBytes), messageID: messageID, hopLimit: holdHopReleased)
    }

    /// kind_ack || message id || ack secret.
    /// - Throws: ``Malformed`` unless the id is 16 bytes and the secret 32
    public static func ackPayload(messageID: Data, ackSecret: Data) throws -> Data {
        guard messageID.count == idLen, ackSecret.count == secretLen else { throw Malformed() }
        var out = Data([kindAck])
        out.append(messageID)
        out.append(ackSecret)
        return out
    }

    /// The ack's message id and secret, or nil unless it is exactly ack_total_len bytes of kind_ack.
    public static func decodeAck(_ payload: Data) -> (messageID: Data, ackSecret: Data)? {
        guard payload.count == ackLen, payload.first == kindAck else { return nil }
        let body = payload.dropFirst(kindLen)
        return (Data(body.prefix(idLen)), Data(body.dropFirst(idLen)))
    }

    /// (expiry - MESH_FRAME_TTL_SEC) + ttl: the send time plus the hold TTL.
    public static func holdDeadline(expiry: UInt32, ttlSec: Int64 = defaultTTL) -> Int64 {
        Int64(expiry) - Int64(LumosConstants.meshFrameTTLSecDefault) + ttlSec
    }

    /// Runs the hold rules in the reference's order, at the given hold TTL.
    /// - Parameters:
    ///   - envelope: the hold header the link opened
    ///   - payload: its payload
    ///   - nowSec: this phone's clock, seconds since 1970
    ///   - view: what this phone knows
    ///   - ttlSec: the hold TTL (the register's by default)
    /// - Returns: the decision
    public static func check(
        envelope: FrameHeader, payload: Data, nowSec: Int64, view: MeshRelay.View, ttlSec: Int64 = defaultTTL
    ) -> Decision {
        guard envelope.type == classCode else { return Decision(verdict: .dropMalformed) }
        if payload.count > classLimit { return Decision(verdict: .dropTooLarge) }
        guard let hold = decodeHold(payload) else { return Decision(verdict: .dropMalformed) }
        guard let original = try? FrameCodec.decode(hold.original).header else {
            return Decision(verdict: .dropMalformed, commitment: hold.commitment, encoded: hold.original)
        }
        var d = Decision(verdict: .hold, original: original, commitment: hold.commitment, encoded: hold.original)
        if let v = shape(original) ?? bounds(envelope, original, nowSec, ttlSec) {
            d.verdict = v
            return d
        }
        d.verdict = route(envelope, original, view)
        return d
    }

    private static func shape(_ original: FrameHeader) -> Verdict? {
        guard let mc = MessageClass(rawValue: original.type), MessageClassRoutes.rules[mc]?.mesh == true else {
            return .dropNotMesh
        }
        return RoutePolicy.flagsAgree(original.type, original.flags) ? nil : .dropFlags
    }

    private static func bounds(
        _ envelope: FrameHeader, _ original: FrameHeader, _ nowSec: Int64, _ ttlSec: Int64
    ) -> Verdict? {
        if envelope.messageID != original.messageID || envelope.expirySeconds != original.expirySeconds {
            return .dropMismatch
        }
        if Int(original.hopLimit) > LumosConstants.meshHopAbsoluteCeilingDefault || envelope.hopLimit > holdHopFresh {
            return .dropHop
        }
        let skew = Int64(LumosConstants.meshClockSkewSecDefault)
        if nowSec > holdDeadline(expiry: original.expirySeconds, ttlSec: ttlSec) + skew { return .dropExpired }
        if Int64(original.expirySeconds) > nowSec + Int64(LumosConstants.meshFrameTTLSecDefault) + skew {
            return .dropExpiryFar
        }
        return nil
    }

    private static func route(_ envelope: FrameHeader, _ original: FrameHeader, _ view: MeshRelay.View) -> Verdict {
        if view.neighbourBlocked { return .dropBlocked }
        let mine = view.mine(original.sessionID)
        if mine.blocked { return .dropBlocked }
        if mine.mine {
            let key = FrameDedup.key(conversation: original.sessionID, messageID: original.messageID)
            return key.map(view.seen) == true ? .dropSeen : .deliver
        }
        return envelope.hopLimit == holdHopReleased ? .dropSpent : .hold
    }

    /// The ack a recipient answers a delivered hold with, derived from the pair secret.
    /// - Throws: ``MeshRelay/ZeroSecret`` for an all-zero secret: nothing is derived
    public static func ackFor(messageID: Data, pairSecret: Data) throws -> AckFrame {
        let secret = try MeshRelay.ackSecret(pairSecret: pairSecret, messageID: messageID)
        let payload = try ackPayload(messageID: messageID, ackSecret: secret)
        return AckFrame(header: ackWrap(messageID: messageID), payload: payload)
    }

    /// Runs ``check(envelope:payload:nowSec:view:ttlSec:)`` and, for a delivery,
    /// derives the ack from the recipient's own pair secret for the original's tag.
    /// - Parameters:
    ///   - envelope: the hold header the link opened
    ///   - payload: its payload
    ///   - nowSec: this phone's clock, seconds since 1970
    ///   - view: what this phone knows
    ///   - pairSecretFor: the recipient's pair secret behind a tag, or nil when not known
    /// - Returns: the receipt; its ack is nil unless a delivery's pair secret is known
    public static func receive(
        envelope: FrameHeader, payload: Data, nowSec: Int64, view: MeshRelay.View, pairSecretFor: (Data) -> Data?
    ) -> Receipt {
        let d = check(envelope: envelope, payload: payload, nowSec: nowSec, view: view)
        guard d.verdict == .deliver, let original = d.original, let secret = pairSecretFor(original.sessionID) else {
            return Receipt(decision: d, ack: nil)
        }
        return Receipt(decision: d, ack: try? ackFor(messageID: original.messageID, pairSecret: secret))
    }
}

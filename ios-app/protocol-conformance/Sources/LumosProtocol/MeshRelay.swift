/// Lumos - LumosProtocol / The mesh relay rules: rotating tags, the per-hop envelope and the drop checks, mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-001, SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, SRS-MSH-010, TRS-TRN-013,
///             TRS-PROTO-012, SRS-SAF-002
/// ADRs: ADR-017, ADR-008, ADR-015
/// Threading: any (static and pure; the caller owns the dedup window)
/// Notes: The Go reference (protocol/transport/mesh.go) rule for rule, held to
/// it by the committed transport/mesh_relay.json, and the Java MeshRelay's
/// twin. The original frame travels untouched inside a MESH_RELAY envelope
/// whose header - sealed hop by hop by the link layer - carries the hops
/// still left. The mesh tag (HKDF over the pair's static X25519 secret and the
/// hour window) addresses a frame without telling a relay who talks to whom;
/// the ack secret opens a SHA-256 commitment only the recipient can make.
/// HKDF's empty salt is passed as 32 zero bytes, which RFC 5869 defines as the
/// same thing. The checks run in the reference's fixed order; a relay decodes
/// the original's header and never reads its content.

import Foundation
import LumosProtocolGenerated

/// ADR-017 option A: what a phone does with a mesh envelope.
public enum MeshRelay {

    /// The tag's length in bytes: a frame session id.
    public static let tagBytes = 16
    private static let secretBytes = 32
    private static let emptySalt = Data(count: secretBytes)
    private static let maxU32 = Int64(UInt32.max)

    /// An all-zero or malformed pair secret: nothing is derived.
    public struct ZeroSecret: Error, Equatable {}

    /// What a phone does with a received envelope, in the order the checks run.
    public enum Verdict: String, Sendable, CaseIterable {
        /// Pass it on with one hop fewer.
        case forward
        /// It is for this phone: open it, do not forward.
        case deliver
        /// Not a MESH_RELAY, or the original does not decode.
        case dropMalformed = "drop_malformed"
        /// The envelope payload is over its class limit.
        case dropTooLarge = "drop_too_large"
        /// The original's class may not ride the mesh.
        case dropNotMesh = "drop_not_mesh"
        /// The original's flags disagree with its class.
        case dropFlags = "drop_flags"
        /// Envelope and original differ in message id or expiry.
        case dropMismatch = "drop_mismatch"
        /// Hops left above the budget, or the budget above the ceiling.
        case dropHop = "drop_hop"
        /// Hops left is zero.
        case dropNoHops = "drop_no_hops"
        /// Past its expiry, beyond the skew.
        case dropExpired = "drop_expired"
        /// Expiry later than now + TTL + skew.
        case dropExpiryFar = "drop_expiry_far"
        /// From or for a blocked person.
        case dropBlocked = "drop_blocked"
        /// Already relayed or delivered.
        case dropSeen = "drop_seen"
        /// Valid, not ours, and no hop left to pass it on.
        case dropSpent = "drop_spent"
        /// A forward this phone's relay limits refuse now (S5b, MeshLimiter).
        case dropLimited = "drop_limited"
    }

    /// What the receiving phone knows, supplied by its caller.
    public struct View {
        /// The person on the link it arrived over is blocked.
        public var neighbourBlocked: Bool
        /// Whether a tag is one of this phone's conversations, and that person blocked.
        public var mine: (Data) -> (mine: Bool, blocked: Bool)
        /// Whether this (tag, message id) dedup key was already relayed or delivered.
        public var seen: (Data) -> Bool

        /// Creates a view.
        public init(
            neighbourBlocked: Bool, mine: @escaping (Data) -> (mine: Bool, blocked: Bool),
            seen: @escaping (Data) -> Bool
        ) {
            self.neighbourBlocked = neighbourBlocked
            self.mine = mine
            self.seen = seen
        }
    }

    /// The verdict and the next envelope's hops left (set only for forward).
    public struct Decision: Sendable, Equatable {
        /// What to do.
        public let verdict: Verdict
        /// Hops left to forward with.
        public let forwardHops: Int
    }

    /// floor(unix seconds / MESH_TAG_EPOCH_SEC); 0 before 1970.
    public static func window(_ unixSec: Int64) -> UInt64 {
        unixSec < 0 ? 0 : UInt64(unixSec) / UInt64(LumosConstants.meshTagEpochSecDefault)
    }

    private static func refuseZero(_ pairSecret: Data) throws {
        if pairSecret.count != secretBytes || pairSecret.allSatisfy({ $0 == 0 }) {
            throw ZeroSecret()
        }
    }

    /// The 16-byte mesh tag of one pair in one window.
    public static func tag(pairSecret: Data, window: UInt64) throws -> Data {
        try refuseZero(pairSecret)
        let info = Data(LumosConstants.meshTagKdfInfoValue.utf8) + LumosCrypto.be64(window)
        return LumosCrypto.hkdf(ikm: pairSecret, salt: emptySalt, info: info, length: tagBytes)
    }

    /// The 32-byte store-and-forward ack secret for one message.
    public static func ackSecret(pairSecret: Data, messageID: Data) throws -> Data {
        try refuseZero(pairSecret)
        let info = Data(LumosConstants.meshAckKdfInfoValue.utf8) + messageID
        return LumosCrypto.hkdf(
            ikm: pairSecret, salt: emptySalt, info: info, length: LumosConstants.storeForwardLayoutAckSecretLen)
    }

    /// SHA-256 of an ack secret: what a relay holds beside the envelope.
    public static func commitment(_ ackSecret: Data) -> Data {
        LumosCrypto.sha256(ackSecret)
    }

    /// The latest expiry a sender may give a mesh frame now, clamped to u32.
    public static func expiry(nowSec: Int64) -> UInt32 {
        UInt32(max(0, min(maxU32, nowSec + Int64(LumosConstants.meshFrameTTLSecDefault))))
    }

    /// The first envelope header for an original: hops left equal to its
    /// budget, its message id and expiry, MESH_RELAY's routing flags, and no
    /// session or sequence of its own (the link layer seals and numbers it).
    public static func wrap(_ original: FrameHeader) -> FrameHeader {
        let relay = MessageClass.meshRelay.rawValue
        return FrameHeader(
            version: original.version, type: relay, flags: RoutePolicy.requiredFlags(relay) ?? 0,
            sessionID: Data(count: tagBytes), messageID: original.messageID,
            expirySeconds: original.expirySeconds, hopLimit: original.hopLimit)
    }

    /// Runs the ADR-017 relay rules on a received envelope, in the reference's order.
    public static func check(envelope: FrameHeader, payload: Data, nowSec: Int64, view: View) -> Decision {
        let relay = MessageClass.meshRelay
        guard envelope.type == relay.rawValue else { return Decision(verdict: .dropMalformed, forwardHops: 0) }
        if payload.count > MessageClassLimits.maxPayloadBytes[relay] ?? 0 {
            return Decision(verdict: .dropTooLarge, forwardHops: 0)
        }
        guard let original = try? FrameCodec.decode(payload).header else {
            return Decision(verdict: .dropMalformed, forwardHops: 0)
        }
        if let v = shape(original) ?? bounds(envelope, original, nowSec) {
            return Decision(verdict: v, forwardHops: 0)
        }
        return route(envelope, original, view)
    }

    private static func shape(_ original: FrameHeader) -> Verdict? {
        guard let mc = MessageClass(rawValue: original.type), MessageClassRoutes.rules[mc]?.mesh == true else {
            return .dropNotMesh
        }
        return RoutePolicy.flagsAgree(original.type, original.flags) ? nil : .dropFlags
    }

    private static func bounds(_ envelope: FrameHeader, _ original: FrameHeader, _ nowSec: Int64) -> Verdict? {
        if envelope.messageID != original.messageID || envelope.expirySeconds != original.expirySeconds {
            return .dropMismatch
        }
        if Int(original.hopLimit) > LumosConstants.meshHopAbsoluteCeilingDefault
            || envelope.hopLimit > original.hopLimit
        {
            return .dropHop
        }
        if envelope.hopLimit == 0 { return .dropNoHops }
        let skew = Int64(LumosConstants.meshClockSkewSecDefault)
        let expiry = Int64(original.expirySeconds)
        if nowSec > expiry + skew { return .dropExpired }
        if expiry > nowSec + Int64(LumosConstants.meshFrameTTLSecDefault) + skew { return .dropExpiryFar }
        return nil
    }

    private static func route(_ envelope: FrameHeader, _ original: FrameHeader, _ view: View) -> Decision {
        if view.neighbourBlocked { return Decision(verdict: .dropBlocked, forwardHops: 0) }
        if let key = FrameDedup.key(conversation: original.sessionID, messageID: original.messageID), view.seen(key) {
            return Decision(verdict: .dropSeen, forwardHops: 0)
        }
        let mine = view.mine(original.sessionID)
        if mine.blocked { return Decision(verdict: .dropBlocked, forwardHops: 0) }
        if mine.mine { return Decision(verdict: .deliver, forwardHops: 0) }
        if envelope.hopLimit <= 1 { return Decision(verdict: .dropSpent, forwardHops: 0) }
        return Decision(verdict: .forward, forwardHops: Int(envelope.hopLimit) - 1)
    }
}

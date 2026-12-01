/// Lumos - LumosProtocol / The per-class send policy: routing flags, the send plan and the relay guard (CR-013), mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005
/// ADRs: ADR-004, ADR-017
/// Threading: any
/// Notes: The Go reference (protocol/transport/policy.go) rule for rule,
/// held to it by the committed transport/route_policy.json. Every decision
/// reads the generated MessageClassRoutes table; nothing here lists classes
/// by hand. Senders never choose routing flags: requiredFlags computes them.
/// The relay guard refuses, never downgrades: a non-relay class or a
/// LOCAL_ONLY frame offered to the internet relay is
/// ERR_TRANSPORT_LOCAL_ONLY_VIOLATION (SRS-TRN-009). Classes are wire codes,
/// so an undefined code is handled here rather than by every caller.

import Foundation
import LumosProtocolGenerated

/// The CR-013 send policy for one message class code.
public enum RoutePolicy {

    /// What to do with a frame now.
    public enum Action: String, Sendable, CaseIterable {
        /// Send it over the current path.
        case send
        /// Keep it, persisted, for any eligible path later.
        case queueOutbox = "queue_outbox"
        /// Keep it, persisted, for a nearby path later.
        case queueLocalOutbox = "queue_local_outbox"
        /// Discard it: it has no value later.
        case drop
        /// Reject a frame of a class this version does not define.
        case refuse
    }

    /// A send plan for one frame.
    public struct Decision: Sendable, Equatable {
        /// What to do.
        public let action: Action
        /// The register error code when action is refuse, otherwise empty.
        public let code: String
    }

    private static let localOnly = UInt16(LumosConstants.frameFlagLocalOnlyDefault)
    private static let meshEligible = UInt16(LumosConstants.frameFlagRelayEligibleDefault)

    private static func rule(_ classCode: UInt8) -> MessageClassRoutes.Rule? {
        MessageClass(rawValue: classCode).flatMap { MessageClassRoutes.rules[$0] }
    }

    /// - Parameter classCode: a message class wire code
    /// - Returns: the routing flags its frames carry, or nil for an undefined code
    public static func requiredFlags(_ classCode: UInt8) -> UInt16? {
        guard let r = rule(classCode) else { return nil }
        var flags: UInt16 = 0
        if r.route != .relay { flags |= localOnly }
        if r.mesh { flags |= meshEligible }
        return flags
    }

    /// - Parameters:
    ///   - classCode: a message class wire code
    ///   - flags: a frame's header flags
    /// - Returns: whether its routing bits are the ones the class requires; never for an undefined code
    public static func flagsAgree(_ classCode: UInt8, _ flags: UInt16) -> Bool {
        guard let want = requiredFlags(classCode) else { return false }
        return flags & (localOnly | meshEligible) == want
    }

    /// - Parameters:
    ///   - classCode: a message class wire code
    ///   - path: the route's current path
    /// - Returns: what happens to the frame now; never a path its class forbids
    public static func plan(_ classCode: UInt8, _ path: PeerRoute.Path) -> Decision {
        guard let r = rule(classCode) else {
            return Decision(action: .refuse, code: LumosErrors.errFrameUnknownType)
        }
        if path == .ble || path == .fastLocal || (path == .relay && r.route == .relay) {
            return Decision(action: .send, code: "")
        }
        switch r.queue {
        case .outbox: return Decision(action: .queueOutbox, code: "")
        case .localOutbox: return Decision(action: .queueLocalOutbox, code: "")
        case .dropped: return Decision(action: .drop, code: "")
        }
    }

    /// The guard before anything reaches the internet relay.
    /// - Parameters:
    ///   - classCode: a message class wire code
    ///   - flags: the frame's header flags (0 when only the class is known)
    /// - Returns: empty when it may go, otherwise the register error code;
    ///   the send is refused, never downgraded
    public static func relayAllowed(_ classCode: UInt8, _ flags: UInt16) -> String {
        guard let r = rule(classCode) else { return LumosErrors.errFrameUnknownType }
        if r.route != .relay || flags & localOnly != 0 {
            return LumosErrors.errTransportLocalOnlyViolation
        }
        return ""
    }
}

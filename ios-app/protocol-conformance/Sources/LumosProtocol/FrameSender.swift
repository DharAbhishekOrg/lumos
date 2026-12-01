/// Lumos - LumosProtocol / One outgoing frame across path changes: identity kept, retries bounded per path, mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-005, SRS-TRN-007, SRS-TRN-008, SRS-NFR-REL-008, TRS-TRN-011
/// ADRs: ADR-004
/// Threading: any
/// Notes: The Go reference (protocol/transport/sender.go) step for step, held
/// to it by the committed transport/dedup_migration.json. The frame's
/// identity (conversation, message id, sequence, class) is fixed and the same
/// on every path, so receivers see one message however many paths carried
/// it. Path health belongs to the route toward the peer and is shared by
/// every frame, so it is passed in and handed back. The retry budget restarts
/// on a new path; a path whose budget this frame spent is not tried again
/// until it has proven healthy. Failures never loop: they consume budget or
/// wait on the breaker's clock. No route means queued, never an error.

import Foundation
import LumosProtocolGenerated

/// One outgoing frame's state.
public struct FrameSender: Sendable, Equatable {

    /// What stays the same on every path.
    public struct Identity: Sendable, Equatable {
        /// The transport-independent conversation id.
        public let conversation: Data
        /// The message id.
        public let messageID: Data
        /// The sequence number.
        public let seq: UInt32
        /// The message class wire code.
        public let classCode: UInt8

        /// - Parameters:
        ///   - conversation: the conversation id
        ///   - messageID: the message id
        ///   - seq: the sequence number
        ///   - classCode: the message class wire code
        public init(conversation: Data, messageID: Data, seq: UInt32, classCode: UInt8) {
            self.conversation = conversation
            self.messageID = messageID
            self.seq = seq
            self.classCode = classCode
        }
    }

    /// What the caller does next with the frame.
    public enum MoveKind: String, Sendable, CaseIterable {
        case sendNow = "send_now"
        case waitForPath = "wait_for_path"
        case toOutbox = "to_outbox"
        case toLocalOutbox = "to_local_outbox"
        case discard
        case rejected
        case delivered
    }

    /// The decision for one offer.
    public struct Move: Sendable, Equatable {
        /// What to do.
        public let kind: MoveKind
        /// The path it concerns.
        public let path: PeerRoute.Path
        /// How long to wait first (0 for none or unknown).
        public let waitMS: Int64
    }

    /// An offer's result.
    public struct Offered: Sendable, Equatable {
        /// The frame's new state.
        public let sender: FrameSender
        /// What to do.
        public let move: Move
        /// The offered path's new shared health.
        public let health: RouteHealth
    }

    private static let halfOpenAfterMS = Int64(LumosConstants.circuitBreakerHalfOpenAfterSec) * 1000

    /// What stays the same on every path.
    public let identity: Identity
    /// The path it is on.
    public private(set) var path: PeerRoute.Path = .noPath
    /// Sends on that path so far.
    public private(set) var attemptsOnPath = 0
    /// Paths whose budget this frame spent.
    public private(set) var exhausted: Set<PeerRoute.Path> = []
    /// A path accepted it.
    public private(set) var done = false

    /// - Parameter identity: the frame's identity; it starts with no path
    public init(identity: Identity) {
        self.identity = identity
    }

    /// - Parameter classCode: a message class wire code
    /// - Returns: whether its frames may be in flight on two paths at once: relay classes only
    public static func dualSendAllowed(_ classCode: UInt8) -> Bool {
        MessageClass(rawValue: classCode).flatMap { MessageClassRoutes.rules[$0] }?.route == .relay
    }

    private static func provenHealthy(_ h: RouteHealth) -> Bool {
        h.circuit == .closed && h.consecutiveFailures == 0 && !h.osDown
    }

    private func leaving(_ d: RoutePolicy.Decision) -> (FrameSender, Move) {
        var next = self
        next.path = .noPath
        next.attemptsOnPath = 0
        let kind: MoveKind
        switch d.action {
        case .queueOutbox: kind = .toOutbox
        case .queueLocalOutbox: kind = .toLocalOutbox
        case .refuse: kind = .rejected
        case .send, .drop: kind = .discard
        }
        return (next, Move(kind: kind, path: .noPath, waitMS: 0))
    }

    /// Asks what to do now that the route's path is `p`, whose shared health is `h`.
    /// - Returns: the new frame state, the move and the path's new health
    public func offer(_ p: PeerRoute.Path, health h: RouteHealth, nowMS: Int64, draw: UInt16) -> Offered {
        if done { return Offered(sender: self, move: Move(kind: .delivered, path: path, waitMS: 0), health: h) }
        let d = RoutePolicy.plan(identity.classCode, p)
        if d.action != .send {
            let (s, m) = leaving(d)
            return Offered(sender: s, move: m, health: h)
        }
        var next = self
        if next.exhausted.contains(p) {
            guard Self.provenHealthy(h) else {
                let (s, m) = leaving(RoutePolicy.plan(identity.classCode, .noPath))
                return Offered(sender: s, move: m, health: h)
            }
            next.exhausted.remove(p)
        }
        if p != path {
            next.path = p
            next.attemptsOnPath = 0
        }
        guard h.usable(nowMS) else {
            let wait = !h.osDown && h.effective(nowMS) == .open ? h.openedAtMS + Self.halfOpenAfterMS - nowMS : 0
            return Offered(sender: next, move: Move(kind: .waitForPath, path: p, waitMS: wait), health: h)
        }
        guard let delay = RouteHealth.nextAttemptDelayMS(next.attemptsOnPath, draw: draw) else {
            next.exhausted.insert(p)
            let (s, m) = next.leaving(RoutePolicy.plan(identity.classCode, .noPath))
            return Offered(sender: s, move: m, health: h)
        }
        next.attemptsOnPath += 1
        let probed = h.effective(nowMS) == .halfOpen ? h.step(.probeStarted, nowMS) : h
        return Offered(sender: next, move: Move(kind: .sendNow, path: p, waitMS: delay), health: probed)
    }

    /// Records the outcome of the last sendNow on the frame's current path.
    /// - Returns: the new frame state and the path's new health
    public func report(accepted: Bool, health h: RouteHealth, nowMS: Int64) -> (FrameSender, RouteHealth) {
        guard !done, path != .noPath else { return (self, h) }
        guard accepted else { return (self, h.step(.attemptFailed, nowMS)) }
        var next = self
        next.done = true
        return (next, h.step(.attemptSucceeded, nowMS))
    }
}

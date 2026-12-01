/// Lumos - LumosProtocol / The route state machine toward one peer (TRS 11, Figure 5), mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-PAT-002
/// ADRs: ADR-004, ADR-017
/// Threading: any
/// Notes: The Go reference (protocol/transport/orchestrator.go) rule for
/// rule, held to it by the committed transport/orchestrator_timelines.json.
/// A value type; the random draw arrives with the event. The orchestrator is
/// the only writer of route state: adapters report events and never promote
/// themselves, and no state is entered without the event that proves it. A
/// spent retry budget stops automatic retries until the user turns Visible
/// Nearby on again.

import Foundation
import LumosProtocolGenerated

/// The whole route state toward one peer. The default value is idle,
/// invisible, unmatched, relay unreachable.
public struct PeerRoute: Sendable, Equatable {

    /// Where the route toward one peer stands, in ladder order.
    public enum State: String, Sendable, CaseIterable {
        case idle
        case bleDiscover = "ble_discover"
        case secureSession = "secure_session"
        case localActive = "local_active"
        case fastLocal = "fast_local"
        case remoteRelay = "remote_relay"
        case queued
        case qrHandoff = "qr_handoff"
    }

    /// The transport a state really sends over.
    public enum Path: String, Sendable, CaseIterable {
        case noPath = "none"
        case ble
        case fastLocal = "fast_local"
        case relay
    }

    /// One typed report from an adapter or the user.
    public enum Event: String, Sendable, CaseIterable {
        case visibleOn = "visible_on"
        case visibleOff = "visible_off"
        case peerDiscovered = "peer_discovered"
        case sessionEstablished = "session_established"
        case sessionFailed = "session_failed"
        case fastProbeSucceeded = "fast_probe_succeeded"
        case fastProbeFailed = "fast_probe_failed"
        case fastPathLost = "fast_path_lost"
        case localLinkLost = "local_link_lost"
        case relayUp = "relay_up"
        case relayDown = "relay_down"
        case matched
        case qrRequested = "qr_requested"
        case qrCompleted = "qr_completed"
        case qrCancelled = "qr_cancelled"
    }

    /// The retry-wait marker for a spent budget.
    public static let noRetry: Int64 = -1

    /// Where the route stands.
    public private(set) var state: State = .idle
    /// Visible Nearby is on.
    public private(set) var visible = false
    /// The two people matched.
    public private(set) var isMatched = false
    /// The internet relay reported itself reachable.
    public private(set) var relayReachable = false
    /// The HELLO offered a fast local path on both sides.
    public private(set) var fastCapable = false
    /// Consecutive healthy fast-path probes.
    public private(set) var fastProbeStreak = 0
    /// Failed HELLO attempts since the last success or user action.
    public private(set) var sessionFailures = 0
    /// The wait before discovery may report the peer again; -1 once the
    /// budget is spent; 0 when nothing is pending.
    public private(set) var retryAfterMS: Int64 = 0

    /// The zero route.
    public init() {}

    /// - Parameter state: a state
    /// - Returns: what it really sends over; trying and waiting states have no path
    public static func path(of state: State) -> Path {
        switch state {
        case .localActive: return .ble
        case .fastLocal: return .fastLocal
        case .remoteRelay: return .relay
        default: return .noPath
        }
    }

    /// - Parameter path: a path
    /// - Returns: one send attempt's budget on it (PATH_ATTEMPT_TIMEOUT_MS, CR-013); 0 for none
    public static func attemptTimeoutMS(_ path: Path) -> Int64 {
        switch path {
        case .ble: return Int64(LumosConstants.pathAttemptTimeoutMSBLE)
        case .fastLocal: return Int64(LumosConstants.pathAttemptTimeoutMSFastLocal)
        case .relay: return Int64(LumosConstants.pathAttemptTimeoutMSRelay)
        case .noPath: return 0
        }
    }

    private static func inSession(_ s: State) -> Bool {
        s == .secureSession || s == .localActive || s == .fastLocal
    }

    private static func onLocalLink(_ s: State) -> Bool {
        s == .bleDiscover || inSession(s)
    }

    private func fallback() -> State {
        if isMatched && relayReachable { return .remoteRelay }
        if isMatched { return .queued }
        return visible ? .bleDiscover : .idle
    }

    private func droppingLocal() -> PeerRoute {
        var next = self
        next.fastCapable = false
        next.fastProbeStreak = 0
        next.state = next.fallback()
        return next
    }

    private func sessionFailing(draw: UInt16) -> PeerRoute {
        var next = self
        next.sessionFailures += 1
        next = next.droppingLocal()
        next.retryAfterMS = RouteHealth.nextAttemptDelayMS(next.sessionFailures, draw: draw) ?? Self.noRetry
        return next
    }

    /// Applies one event. An event that proves nothing in the current state
    /// leaves the state where it is.
    /// - Parameters:
    ///   - event: the event
    ///   - fastCapable: read only by sessionEstablished
    ///   - draw: a uniform 16-bit random number, read only by a failing handshake
    /// - Returns: the new route; this value is unchanged
    public func step(_ event: Event, fastCapable offered: Bool = false, draw: UInt16 = 0) -> PeerRoute {
        switch event {
        case .visibleOn: return visibleOn()
        case .visibleOff: return visibleOff()
        case .peerDiscovered: return peerDiscovered()
        case .sessionEstablished: return sessionEstablished(offered)
        case .sessionFailed: return state == .secureSession ? sessionFailing(draw: draw) : self
        case .fastProbeSucceeded: return probeSucceeded()
        case .fastProbeFailed, .fastPathLost: return fastPathDown()
        case .localLinkLost: return localLinkLost(draw: draw)
        case .relayUp: return relay(up: true)
        case .relayDown: return relay(up: false)
        case .matched: return matchedNow()
        case .qrRequested: return Self.onLocalLink(state) ? self : with(.qrHandoff)
        case .qrCompleted, .qrCancelled: return state == .qrHandoff ? with(fallback()) : self
        }
    }

    private func with(_ s: State) -> PeerRoute {
        var next = self
        next.state = s
        return next
    }

    /// A user action: it also restarts a spent retry budget.
    private func visibleOn() -> PeerRoute {
        var next = self
        next.visible = true
        next.sessionFailures = 0
        next.retryAfterMS = 0
        if state == .idle { next.state = .bleDiscover }
        return next
    }

    private func visibleOff() -> PeerRoute {
        var next = self
        next.visible = false
        return Self.onLocalLink(state) ? next.droppingLocal() : next
    }

    private func peerDiscovered() -> PeerRoute {
        let discovering = state == .bleDiscover || state == .remoteRelay || state == .queued
        return visible && discovering && retryAfterMS != Self.noRetry ? with(.secureSession) : self
    }

    private func sessionEstablished(_ offered: Bool) -> PeerRoute {
        guard state == .secureSession else { return self }
        var next = with(.localActive)
        next.fastCapable = offered
        next.fastProbeStreak = 0
        next.sessionFailures = 0
        next.retryAfterMS = 0
        return next
    }

    private func probeSucceeded() -> PeerRoute {
        guard state == .localActive && fastCapable else { return self }
        var next = self
        next.fastProbeStreak += 1
        if next.fastProbeStreak >= LumosConstants.fastPathHealthTestRequiredSuccesses {
            next.state = .fastLocal
        }
        return next
    }

    /// Falls back to BLE, never to nothing (SRS-NFR-REL-012).
    private func fastPathDown() -> PeerRoute {
        guard state == .localActive || state == .fastLocal else { return self }
        var next = with(.localActive)
        next.fastProbeStreak = 0
        return next
    }

    private func localLinkLost(draw: UInt16) -> PeerRoute {
        switch state {
        case .secureSession: return sessionFailing(draw: draw)
        case .localActive, .fastLocal: return droppingLocal()
        default: return self
        }
    }

    /// Records the relay's reachability; moves the route only out of the
    /// state that was waiting on it.
    private func relay(up: Bool) -> PeerRoute {
        var next = self
        next.relayReachable = up
        if state == (up ? .queued : .remoteRelay) { next.state = next.fallback() }
        return next
    }

    private func matchedNow() -> PeerRoute {
        var next = self
        next.isMatched = true
        if !Self.inSession(state) && state != .qrHandoff { next.state = next.fallback() }
        return next
    }
}

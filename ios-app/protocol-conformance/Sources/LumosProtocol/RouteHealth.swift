/// Lumos - LumosProtocol / One route's health: retry budget, jittered backoff and circuit breaker, mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002
/// ADRs: ADR-004
/// Threading: any
/// Notes: The Go reference (protocol/transport/health.go) line for line,
/// held to it by the committed transport/route_health.json vectors. A value
/// type: time and the random draw are inputs, so the iOS orchestrator waits
/// the same milliseconds and opens, probes and closes on the same step as
/// Android and the reference. Equal jitter in integer arithmetic; no floats.

import Foundation
import LumosProtocolGenerated

/// One route's breaker state. The default value is a healthy, closed,
/// available route.
public struct RouteHealth: Sendable, Equatable {

    /// A route's breaker state.
    public enum Circuit: String, Sendable, CaseIterable {
        /// Used normally.
        case closed
        /// Refused until the half-open window has passed.
        case open
        /// The window has passed; exactly one probe may run.
        case halfOpen = "half_open"
    }

    /// One typed input.
    public enum Event: String, Sendable, CaseIterable {
        /// A send over this route was accepted by the route.
        case attemptSucceeded = "attempt_succeeded"
        /// A send over this route failed.
        case attemptFailed = "attempt_failed"
        /// The orchestrator sent the one half-open probe.
        case probeStarted = "probe_started"
        /// The platform reports the path cannot be used now.
        case osUnavailable = "os_unavailable"
        /// The platform reports the path usable again.
        case osAvailable = "os_available"
    }

    /// RETRY_BUDGET_PER_PATH: attempts one frame gets on one route, the
    /// first send included.
    public static let retryBudget = LumosConstants.retryBudgetPerPathDefault

    private static let halfOpenAfterMS = Int64(LumosConstants.circuitBreakerHalfOpenAfterSec) * 1000

    /// The breaker state as last stepped.
    public private(set) var circuit: Circuit = .closed
    /// Failures since the last success.
    public private(set) var consecutiveFailures = 0
    /// When the breaker last opened, in milliseconds.
    public private(set) var openedAtMS: Int64 = 0
    /// True while the one half-open probe runs.
    public private(set) var probeInFlight = false
    /// True while the platform reports the path unavailable.
    public private(set) var osDown = false

    /// A healthy, closed, available route.
    public init() {}

    /// - Parameter nowMS: the clock
    /// - Returns: the breaker state at nowMS: open past its window is half-open
    public func effective(_ nowMS: Int64) -> Circuit {
        if circuit == .open && nowMS - openedAtMS >= Self.halfOpenAfterMS {
            return .halfOpen
        }
        return circuit
    }

    /// - Parameter nowMS: the clock
    /// - Returns: whether the orchestrator may send over the route now
    public func usable(_ nowMS: Int64) -> Bool {
        if osDown {
            return false
        }
        switch effective(nowMS) {
        case .closed: return true
        case .halfOpen: return !probeInFlight
        case .open: return false
        }
    }

    /// - Parameters:
    ///   - event: the input
    ///   - nowMS: the clock
    /// - Returns: the new health; this value is unchanged
    public func step(_ event: Event, _ nowMS: Int64) -> RouteHealth {
        var next = self
        switch event {
        case .attemptSucceeded:
            next.consecutiveFailures = 0
            next.circuit = .closed
            next.probeInFlight = false
        case .attemptFailed:
            next.consecutiveFailures += 1
            if effective(nowMS) == .halfOpen
                || next.consecutiveFailures >= LumosConstants.circuitBreakerOpenAfterFails
            {
                next.circuit = .open
                next.openedAtMS = nowMS
            }
            next.probeInFlight = false
        case .probeStarted:
            if effective(nowMS) == .halfOpen {
                next.circuit = .halfOpen
                next.probeInFlight = true
            }
        case .osUnavailable:
            next.osDown = true
        case .osAvailable:
            next.osDown = false
        }
        return next
    }

    /// - Parameter attempt: the retry number, 0 for the first retry
    /// - Returns: base_ms * factor^attempt, capped at cap_ms
    public static func backoffMS(_ attempt: Int) -> Int64 {
        let cap = Int64(LumosConstants.retryBackoffCapMS)
        var delay = Int64(LumosConstants.retryBackoffBaseMS)
        var i = 0
        while i < attempt && delay < cap {
            delay *= Int64(LumosConstants.retryBackoffFactor)
            i += 1
        }
        return min(delay, cap)
    }

    /// - Parameters:
    ///   - attempt: the retry number, 0 for the first retry
    ///   - draw: a uniform 16-bit random number
    /// - Returns: half the delay plus that half times draw/65536 (equal jitter)
    public static func jitteredBackoffMS(_ attempt: Int, draw: UInt16) -> Int64 {
        let half = backoffMS(attempt) / 2
        return half + (half * Int64(draw)) >> 16
    }

    /// The wait before a frame's next attempt on a route, or nil when the
    /// budget is spent and the frame must leave the route (it never loops).
    /// - Parameters:
    ///   - attemptsUsed: attempts already made, the first send included
    ///   - draw: a uniform 16-bit random number
    /// - Returns: the delay in milliseconds, or nil past the budget
    public static func nextAttemptDelayMS(_ attemptsUsed: Int, draw: UInt16) -> Int64? {
        if attemptsUsed >= retryBudget {
            return nil
        }
        if attemptsUsed == 0 {
            return 0
        }
        return jitteredBackoffMS(attemptsUsed - 1, draw: draw)
    }
}

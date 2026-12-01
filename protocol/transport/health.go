// Lumos - protocol/transport / One route's health: retry budget, jittered backoff and circuit breaker.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002
// ADRs: ADR-004
// Threading: any
// Notes: The policy objects TRS §11.2 step 5 names, from the frozen TRS §23.4
// values and nothing else: RETRY_BUDGET_PER_PATH, RETRY_BACKOFF and
// CIRCUIT_BREAKER. Pure values and functions: time and randomness are
// inputs, so the Go reference, Java and Swift agree to the millisecond and
// the vectors pin it. Jitter is "equal jitter" in integer arithmetic: half
// the computed delay, plus that half scaled by a 16-bit random draw, so
// two phones that failed together do not retry together (SRS-NFR-REL-008)
// and no float rounding can differ between languages. The circuit is
// CLOSED, OPEN or HALF_OPEN. OPEN refuses until half_open_after_sec has
// passed, then lets one probe through; the probe's outcome closes or
// re-opens it. An OS report that a path is unavailable makes the route
// unusable regardless of the circuit until the OS reports it back, which
// is how an optional fast path switches itself off (SRS-NFR-BAT-006).

package transport

import "github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"

// Circuit is a route's breaker state.
type Circuit int

// Circuit states.
const (
	// Closed: the route is used normally.
	Closed Circuit = iota
	// Open: too many consecutive failures; the route is refused until the
	// half-open window has passed.
	Open
	// HalfOpen: the window has passed; exactly one probe may run.
	HalfOpen
)

// HealthEvent is one typed input to a route's health.
type HealthEvent int

// Health events.
const (
	// AttemptSucceeded: a send over this route was accepted by the route.
	AttemptSucceeded HealthEvent = iota
	// AttemptFailed: a send over this route failed.
	AttemptFailed
	// ProbeStarted: the orchestrator sent the one half-open probe.
	ProbeStarted
	// OSUnavailable: the platform reports the path cannot be used now.
	OSUnavailable
	// OSAvailable: the platform reports the path usable again.
	OSAvailable
)

// Health is one route's state. The zero value is a healthy, closed,
// available route.
type Health struct {
	// Circuit is the breaker state as last stepped; Usable and Effective
	// derive HALF_OPEN from OPEN and the clock.
	Circuit Circuit
	// ConsecutiveFailures counts failures since the last success.
	ConsecutiveFailures int
	// OpenedAtMS is when the breaker last opened, in milliseconds.
	OpenedAtMS int64
	// ProbeInFlight is true while the one half-open probe runs.
	ProbeInFlight bool
	// OSDown is true while the platform reports the path unavailable.
	OSDown bool
}

// halfOpenAfterMS is CIRCUIT_BREAKER.half_open_after_sec in milliseconds.
const halfOpenAfterMS = int64(lumosconstants.CircuitBreakerHalfOpenAfterSec) * 1000

// Effective is the breaker state at nowMS: an OPEN breaker whose window has
// passed is HALF_OPEN.
func (h Health) Effective(nowMS int64) Circuit {
	if h.Circuit == Open && nowMS-h.OpenedAtMS >= halfOpenAfterMS {
		return HalfOpen
	}
	return h.Circuit
}

// Usable reports whether the orchestrator may send over the route at nowMS:
// the OS says it is available and the breaker is closed, or half-open with
// no probe already running.
func (h Health) Usable(nowMS int64) bool {
	if h.OSDown {
		return false
	}
	switch h.Effective(nowMS) {
	case Closed:
		return true
	case HalfOpen:
		return !h.ProbeInFlight
	default:
		return false
	}
}

// Step applies one event at nowMS and returns the new health. It never
// mutates its receiver.
func (h Health) Step(e HealthEvent, nowMS int64) Health {
	switch e {
	case AttemptSucceeded:
		h.ConsecutiveFailures = 0
		h.Circuit = Closed
		h.ProbeInFlight = false
	case AttemptFailed:
		h = h.failed(nowMS)
	case ProbeStarted:
		if h.Effective(nowMS) == HalfOpen {
			h.Circuit = HalfOpen
			h.ProbeInFlight = true
		}
	case OSUnavailable:
		h.OSDown = true
	case OSAvailable:
		h.OSDown = false
	}
	return h
}

func (h Health) failed(nowMS int64) Health {
	h.ConsecutiveFailures++
	if h.Effective(nowMS) == HalfOpen || h.ConsecutiveFailures >= lumosconstants.CircuitBreakerOpenAfterFails {
		h.Circuit = Open
		h.OpenedAtMS = nowMS
	}
	h.ProbeInFlight = false
	return h
}

// BackoffMS is the un-jittered delay before retry number attempt (0 for the
// first retry): base_ms * factor^attempt, capped at cap_ms.
func BackoffMS(attempt int) int64 {
	delay := int64(lumosconstants.RetryBackoffBaseMS)
	for i := 0; i < attempt && delay < lumosconstants.RetryBackoffCapMS; i++ {
		delay *= lumosconstants.RetryBackoffFactor
	}
	if delay > lumosconstants.RetryBackoffCapMS {
		delay = lumosconstants.RetryBackoffCapMS
	}
	return delay
}

// JitteredBackoffMS applies the register's jitter to BackoffMS(attempt)
// with a 16-bit random draw: half the delay, plus that half times
// draw/65536. The register fixes jitter on (RETRY_BACKOFF.jitter, not
// overridable); a test pins that, so this function never needs a branch.
func JitteredBackoffMS(attempt int, draw uint16) int64 {
	delay := BackoffMS(attempt)
	half := delay / 2
	return half + (half*int64(draw))>>16
}

// RetryBudget is the number of attempts one frame gets on one route
// (RETRY_BUDGET_PER_PATH), the first send included.
const RetryBudget = lumosconstants.RetryBudgetPerPathDefault

// NextAttempt reports whether a frame that has used attemptsUsed attempts
// on a route may try again, and if so after how long. Past the budget the
// orchestrator moves the frame to the next eligible route or the queue; it
// never loops (SRS-NFR-REL-008).
func NextAttempt(attemptsUsed int, draw uint16) (delayMS int64, ok bool) {
	if attemptsUsed >= RetryBudget {
		return 0, false
	}
	if attemptsUsed == 0 {
		return 0, true
	}
	return JitteredBackoffMS(attemptsUsed-1, draw), true
}

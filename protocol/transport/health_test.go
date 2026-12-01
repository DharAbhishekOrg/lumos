// Lumos - protocol/transport / Route health: every rule of the retry, backoff and breaker policy.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: Unit tests over the pure reference. The vector replay
// (health_vectors_test.go) pins the same behaviour as data for Java and Swift.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

func TestTheRegisterFixesJitterOn(t *testing.T) {
	if !lumosconstants.RetryBackoffJitter || lumosconstants.RetryBackoffOverridable {
		t.Fatal("RETRY_BACKOFF.jitter must be true and not overridable; JitteredBackoffMS assumes it")
	}
}

func TestBackoffDoublesFromTheBaseAndStopsAtTheCap(t *testing.T) {
	want := []int64{1000, 2000, 4000, 8000, 16000, 32000, 60000, 60000, 60000}
	for attempt, w := range want {
		if got := BackoffMS(attempt); got != w {
			t.Errorf("BackoffMS(%d) = %d, want %d", attempt, got, w)
		}
	}
	if got := BackoffMS(1000); got != lumosconstants.RetryBackoffCapMS {
		t.Errorf("a huge attempt number must stay at the cap without overflowing, got %d", got)
	}
}

func TestJitterStaysBetweenHalfAndTheWholeDelay(t *testing.T) {
	for attempt := 0; attempt < 10; attempt++ {
		delay := BackoffMS(attempt)
		for _, draw := range []uint16{0, 1, 32768, 65535} {
			got := JitteredBackoffMS(attempt, draw)
			if got < delay/2 || got >= delay {
				t.Errorf("attempt %d draw %d: %d is outside [%d, %d)", attempt, draw, got, delay/2, delay)
			}
		}
		if JitteredBackoffMS(attempt, 0) != delay/2 {
			t.Errorf("attempt %d: draw 0 must give exactly half", attempt)
		}
	}
}

func TestTheRetryBudgetEndsTheLoop(t *testing.T) {
	for used := 0; used < RetryBudget; used++ {
		delay, ok := NextAttempt(used, 65535)
		if !ok {
			t.Fatalf("attempt %d of %d refused", used+1, RetryBudget)
		}
		if used == 0 && delay != 0 {
			t.Errorf("the first send must not wait, got %d ms", delay)
		}
	}
	if _, ok := NextAttempt(RetryBudget, 0); ok {
		t.Error("an attempt past RETRY_BUDGET_PER_PATH was allowed: retries must be bounded")
	}
}

func TestTheBreakerOpensAfterTheRegisterCountAndProbesOnce(t *testing.T) {
	var h Health
	now := int64(1_000_000)
	for i := 1; i < lumosconstants.CircuitBreakerOpenAfterFails; i++ {
		h = h.Step(AttemptFailed, now)
		if h.Circuit != Closed || !h.Usable(now) {
			t.Fatalf("failure %d opened the breaker early", i)
		}
	}
	h = h.Step(AttemptFailed, now)
	if h.Circuit != Open || h.Usable(now) {
		t.Fatal("the breaker did not open on the register's failure count")
	}
	almost := now + halfOpenAfterMS - 1
	if h.Usable(almost) {
		t.Fatal("an open breaker let a send through before half_open_after_sec")
	}
	later := now + halfOpenAfterMS
	if h.Effective(later) != HalfOpen || !h.Usable(later) {
		t.Fatal("the breaker did not go half-open after the window")
	}
	h = h.Step(ProbeStarted, later)
	if h.Usable(later) {
		t.Fatal("a second probe was allowed while the first runs")
	}
	failedProbe := h.Step(AttemptFailed, later+5)
	if failedProbe.Circuit != Open || failedProbe.OpenedAtMS != later+5 || failedProbe.Usable(later+5) {
		t.Fatal("a failed probe must re-open the breaker from that moment")
	}
	goodProbe := h.Step(AttemptSucceeded, later+5)
	if goodProbe.Circuit != Closed || goodProbe.ConsecutiveFailures != 0 || !goodProbe.Usable(later+5) {
		t.Fatal("a successful probe must close the breaker and clear the count")
	}
}

func TestASuccessClearsTheFailureCount(t *testing.T) {
	var h Health
	h = h.Step(AttemptFailed, 0).Step(AttemptFailed, 0).Step(AttemptSucceeded, 0)
	h = h.Step(AttemptFailed, 0).Step(AttemptFailed, 0)
	if h.Circuit != Closed {
		t.Fatal("failures before a success must not count toward opening")
	}
}

func TestTheOSSwitchesAPathOffWhateverTheBreakerSays(t *testing.T) {
	var h Health
	h = h.Step(OSUnavailable, 0)
	if h.Usable(0) {
		t.Fatal("a path the OS reports unavailable was usable")
	}
	h = h.Step(AttemptSucceeded, 0)
	if h.Usable(0) {
		t.Fatal("a success must not override the OS: only OSAvailable brings it back")
	}
	if !h.Step(OSAvailable, 0).Usable(0) {
		t.Fatal("OSAvailable did not bring a closed path back")
	}
}

func TestAProbeIsIgnoredUnlessTheBreakerIsHalfOpen(t *testing.T) {
	var h Health
	if got := h.Step(ProbeStarted, 0); got != h {
		t.Fatal("a probe on a closed breaker changed its state")
	}
}

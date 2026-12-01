// Lumos - protocol/transport / The committed route-health vectors, replayed.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: Reads the COMMITTED file, so a hand-edited vector, a stale
// constants_hash or a policy drift fails here. The family-level checks
// re-assert the two safety properties over the vectors as data: every
// jittered delay sits in [half, whole) and no step past the budget is
// allowed.

package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/schema"
)

type routeHealthVectorFile struct {
	ConstantsHash string `json:"constants_hash"`
	RetryBudget   int    `json:"retry_budget"`
	Backoff       []struct {
		Attempt    int    `json:"attempt"`
		Draw       uint16 `json:"draw"`
		BackoffMS  int64  `json:"backoff_ms"`
		JitteredMS int64  `json:"jittered_ms"`
	} `json:"backoff"`
	NextAttempt []struct {
		AttemptsUsed int    `json:"attempts_used"`
		Draw         uint16 `json:"draw"`
		OK           bool   `json:"ok"`
		DelayMS      int64  `json:"delay_ms"`
	} `json:"next_attempt"`
	Timelines []struct {
		Name  string `json:"name"`
		Steps []struct {
			Event          string `json:"event"`
			NowMS          int64  `json:"now_ms"`
			ExpectCircuit  string `json:"expect_circuit"`
			ExpectFailures int    `json:"expect_failures"`
			ExpectUsable   bool   `json:"expect_usable"`
		} `json:"steps"`
	} `json:"timelines"`
}

var vectorCircuits = map[Circuit]string{Closed: "closed", Open: "open", HalfOpen: "half_open"}

var vectorHealthEvents = map[string]HealthEvent{
	"attempt_succeeded": AttemptSucceeded, "attempt_failed": AttemptFailed,
	"probe_started": ProbeStarted, "os_unavailable": OSUnavailable, "os_available": OSAvailable,
}

func loadRouteHealthVectors(t *testing.T) routeHealthVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "route_health.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var file routeHealthVectorFile
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatalf("unparseable vector file: %v", err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	declared, err := reg.String("constants_hash")
	if err != nil {
		t.Fatal(err)
	}
	if file.ConstantsHash != declared {
		t.Fatal("vector constants_hash does not match the register - stale vectors (TRS-CONST-005)")
	}
	if len(file.Backoff) == 0 || len(file.NextAttempt) == 0 || len(file.Timelines) == 0 {
		t.Fatal("an empty section proves nothing")
	}
	return file
}

func TestCommittedBackoffTableMatchesTheReference(t *testing.T) {
	file := loadRouteHealthVectors(t)
	for _, c := range file.Backoff {
		if got := BackoffMS(c.Attempt); got != c.BackoffMS {
			t.Errorf("attempt %d: backoff %d, vector %d", c.Attempt, got, c.BackoffMS)
		}
		if got := JitteredBackoffMS(c.Attempt, c.Draw); got != c.JitteredMS {
			t.Errorf("attempt %d draw %d: jittered %d, vector %d", c.Attempt, c.Draw, got, c.JitteredMS)
		}
		if c.JitteredMS < c.BackoffMS/2 || c.JitteredMS >= c.BackoffMS {
			t.Errorf("attempt %d draw %d: vector delay %d outside [half, whole)", c.Attempt, c.Draw, c.JitteredMS)
		}
	}
}

func TestCommittedRetryBudgetMatchesTheReference(t *testing.T) {
	file := loadRouteHealthVectors(t)
	if file.RetryBudget != RetryBudget {
		t.Fatalf("retry_budget %d, reference %d", file.RetryBudget, RetryBudget)
	}
	for _, c := range file.NextAttempt {
		delay, ok := NextAttempt(c.AttemptsUsed, c.Draw)
		if ok != c.OK || delay != c.DelayMS {
			t.Errorf("used %d draw %d: reference %d/%v, vector %d/%v", c.AttemptsUsed, c.Draw, delay, ok, c.DelayMS, c.OK)
		}
		if c.OK && c.AttemptsUsed >= file.RetryBudget {
			t.Errorf("vector allows attempt %d past the budget", c.AttemptsUsed+1)
		}
	}
}

func TestCommittedHealthTimelinesReplay(t *testing.T) {
	file := loadRouteHealthVectors(t)
	for _, tl := range file.Timelines {
		var h Health
		for i, s := range tl.Steps {
			event, ok := vectorHealthEvents[s.Event]
			if !ok {
				t.Fatalf("%s step %d: unknown event %q", tl.Name, i, s.Event)
			}
			h = h.Step(event, s.NowMS)
			if got := vectorCircuits[h.Effective(s.NowMS)]; got != s.ExpectCircuit {
				t.Errorf("%s step %d: circuit %s, vector %s", tl.Name, i, got, s.ExpectCircuit)
			}
			if h.ConsecutiveFailures != s.ExpectFailures {
				t.Errorf("%s step %d: failures %d, vector %d", tl.Name, i, h.ConsecutiveFailures, s.ExpectFailures)
			}
			if h.Usable(s.NowMS) != s.ExpectUsable {
				t.Errorf("%s step %d: usable %v, vector %v", tl.Name, i, h.Usable(s.NowMS), s.ExpectUsable)
			}
		}
	}
}

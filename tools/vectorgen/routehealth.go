// Lumos - tools/vectorgen / The route-health vector family.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002, TRS-TST-001
// ADRs: ADR-004
// Threading: build-time
// Notes: Three sections. backoff pins the delay table - un-jittered and
// jittered for draws at both ends and the middle - so every platform waits
// the same milliseconds. next_attempt pins the retry budget. timelines are
// event scripts from a fresh route with the clock as an input; after every
// step consumers compare the effective breaker state, the failure count and
// whether the orchestrator may send. Every expectation runs against the
// reference before emission.

package main

import (
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/transport"
)

type backoffCase struct {
	Attempt    int    `json:"attempt"`
	Draw       uint16 `json:"draw"`
	BackoffMS  int64  `json:"backoff_ms"`
	JitteredMS int64  `json:"jittered_ms"`
}

type nextAttemptCase struct {
	AttemptsUsed int    `json:"attempts_used"`
	Draw         uint16 `json:"draw"`
	OK           bool   `json:"ok"`
	DelayMS      int64  `json:"delay_ms"`
}

type healthStep struct {
	Event          string `json:"event"`
	NowMS          int64  `json:"now_ms"`
	ExpectCircuit  string `json:"expect_circuit"`
	ExpectFailures int    `json:"expect_failures"`
	ExpectUsable   bool   `json:"expect_usable"`
}

type healthTimeline struct {
	Name        string       `json:"name"`
	Description string       `json:"description"`
	Steps       []healthStep `json:"steps"`
}

// routeHealthVectorsFile is the emitted transport/route_health.json.
type routeHealthVectorsFile struct {
	fileMeta
	RetryBudget int               `json:"retry_budget"`
	Backoff     []backoffCase     `json:"backoff"`
	NextAttempt []nextAttemptCase `json:"next_attempt"`
	Timelines   []healthTimeline  `json:"timelines"`
}

func (f *routeHealthVectorsFile) implementsIDs() []string { return f.Implements }

var circuitNames = map[transport.Circuit]string{
	transport.Closed: "closed", transport.Open: "open", transport.HalfOpen: "half_open",
}

var healthEventNames = map[string]transport.HealthEvent{
	"attempt_succeeded": transport.AttemptSucceeded, "attempt_failed": transport.AttemptFailed,
	"probe_started": transport.ProbeStarted, "os_unavailable": transport.OSUnavailable,
	"os_available": transport.OSAvailable,
}

func runHealthTimeline(tl healthTimeline) error {
	var h transport.Health
	for i, s := range tl.Steps {
		event, ok := healthEventNames[s.Event]
		if !ok {
			return fmt.Errorf("route health %s step %d: unknown event %q", tl.Name, i, s.Event)
		}
		h = h.Step(event, s.NowMS)
		circuit := circuitNames[h.Effective(s.NowMS)]
		if circuit != s.ExpectCircuit || h.ConsecutiveFailures != s.ExpectFailures || h.Usable(s.NowMS) != s.ExpectUsable {
			return fmt.Errorf("route health %s step %d: reference %s/%d/%v, vector %s/%d/%v", tl.Name, i,
				circuit, h.ConsecutiveFailures, h.Usable(s.NowMS), s.ExpectCircuit, s.ExpectFailures, s.ExpectUsable)
		}
	}
	return nil
}

// hs builds a step: event, clock, expected circuit, failures, usable.
func hs(event string, nowMS int64, circuit string, failures int, usable bool) healthStep {
	return healthStep{Event: event, NowMS: nowMS, ExpectCircuit: circuit, ExpectFailures: failures, ExpectUsable: usable}
}

func healthTimelines() []healthTimeline {
	// Clock offsets are in seconds (sec) or relative to the register's
	// half-open window, so a register change moves the timelines with it.
	const t0, sec = int64(1_000_000), int64(1000)
	window := int64(lumosconstants.CircuitBreakerHalfOpenAfterSec) * sec
	reprobe := t0 + window + sec // when the failed probe of half_open_probe_fails lands
	late := t0 + 10*sec          // when the in-flight send of the late-failure scene fails
	return []healthTimeline{
		{Name: "opens_after_three_failures",
			Description: "Two failures leave the route closed and usable; the third opens the breaker and refuses sends.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0+sec, "closed", 2, true),
				hs("attempt_failed", t0+3*sec, "open", 3, false)}},
		{Name: "a_success_resets_the_count",
			Description: "Failures before a success do not count toward opening.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true),
				hs("attempt_succeeded", t0, "closed", 0, true),
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true)}},
		{Name: "half_open_probe_succeeds",
			Description: "An open breaker refuses until the window has passed, a probe takes the one slot, and its success closes the route.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true),
				hs("attempt_failed", t0, "open", 3, false),
				hs("probe_started", t0+window-1, "open", 3, false),
				hs("probe_started", t0+window, "half_open", 3, false),
				hs("attempt_succeeded", t0+window+sec, "closed", 0, true)}},
		{Name: "half_open_probe_fails",
			Description: "A failed probe re-opens the breaker from that moment, so the next probe waits a full window again.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true),
				hs("attempt_failed", t0, "open", 3, false),
				hs("probe_started", t0+window, "half_open", 3, false),
				hs("attempt_failed", reprobe, "open", 4, false),
				hs("probe_started", reprobe+window-1, "open", 4, false),
				hs("probe_started", reprobe+window, "half_open", 4, false)}},
		{Name: "late_failure_while_open_extends_the_window",
			Description: "A send that was already in flight fails after the breaker opened; the window restarts from that failure.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true),
				hs("attempt_failed", t0, "open", 3, false),
				hs("attempt_failed", late, "open", 4, false),
				hs("probe_started", t0+window, "open", 4, false),
				hs("probe_started", late+window, "half_open", 4, false)}},
		{Name: "os_switches_the_path_off",
			Description: "The platform reporting the path unavailable makes it unusable whatever the breaker says, until the platform reports it back.",
			Steps: []healthStep{
				hs("os_unavailable", t0, "closed", 0, false),
				hs("attempt_succeeded", t0, "closed", 0, false),
				hs("os_available", t0, "closed", 0, true)}},
		{Name: "os_off_hides_a_half_open_route",
			Description: "A half-open route is not probed while the OS reports it unavailable; once back it may be probed.",
			Steps: []healthStep{
				hs("attempt_failed", t0, "closed", 1, true),
				hs("attempt_failed", t0, "closed", 2, true),
				hs("attempt_failed", t0, "open", 3, false),
				hs("os_unavailable", t0+window, "half_open", 3, false),
				hs("os_available", t0+window+sec, "half_open", 3, true)}},
	}
}

// buildRouteHealthVectors emits transport/route_health.json.
func buildRouteHealthVectors(constantsHash string) (*routeHealthVectorsFile, error) {
	file := &routeHealthVectorsFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"TRS-TRN-009", "SRS-NFR-REL-008", "SRS-NFR-BAT-006", "TRS-PAT-002"},
			KeyProvenance: KeyProvenance,
			Notes: "One route's health (TRS 11.2 step 5) from TRS 23.4 values only. backoff: " +
				"backoff_ms = min(RETRY_BACKOFF.base_ms * factor^attempt, cap_ms), attempt 0 being the " +
				"first retry; jittered_ms = half + (half * draw) >> 16 with half = backoff_ms / 2 in " +
				"integer arithmetic and draw a uniform 16-bit random number (equal jitter). " +
				"next_attempt: attempts_used counts the first send; at retry_budget the frame leaves " +
				"the route (ok false); the first send waits 0; otherwise the jittered delay of " +
				"attempt attempts_used - 1. timelines: event scripts from a fresh closed route; after " +
				"each step at now_ms consumers compare the effective circuit (open becomes half_open " +
				"once CIRCUIT_BREAKER.half_open_after_sec has passed since it opened), the consecutive " +
				"failure count and whether a send may go now. probe_started takes the single half-open " +
				"slot and is ignored unless the circuit is half_open; a failure while half_open, or " +
				"reaching open_after_consecutive_failures, opens the breaker from that moment; a success " +
				"closes it and clears the count; os_unavailable makes the route unusable until " +
				"os_available, whatever the circuit says.",
		},
		RetryBudget: transport.RetryBudget,
	}
	for attempt := 0; attempt <= 8; attempt++ {
		for _, draw := range []uint16{0, 32768, 65535} {
			file.Backoff = append(file.Backoff, backoffCase{Attempt: attempt, Draw: draw,
				BackoffMS: transport.BackoffMS(attempt), JitteredMS: transport.JitteredBackoffMS(attempt, draw)})
		}
	}
	for used := 0; used <= transport.RetryBudget; used++ {
		for _, draw := range []uint16{0, 40000} {
			delay, ok := transport.NextAttempt(used, draw)
			file.NextAttempt = append(file.NextAttempt, nextAttemptCase{AttemptsUsed: used, Draw: draw, OK: ok, DelayMS: delay})
		}
	}
	file.Timelines = healthTimelines()
	for _, tl := range file.Timelines {
		if err := runHealthTimeline(tl); err != nil {
			return nil, err
		}
	}
	return file, nil
}

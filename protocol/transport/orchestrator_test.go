// Lumos - protocol/transport / The route state machine: every reachable transition, its invariants, and the requirement scenes.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-TRN-009, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: Model-based: a breadth-first walk from the zero route applies every
// event (with both FastCapable values and edge draws) to every reachable
// route and checks the invariants after each step, so no transition in the
// table goes unchecked. The scene tests then pin the behaviour each
// requirement asks for in words.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

var allEvents = []Event{
	VisibleOn, VisibleOff, PeerDiscovered, SessionEstablished, SessionFailed,
	FastProbeSucceeded, FastProbeFailed, FastPathLost, LocalLinkLost, RelayUp,
	RelayDown, Matched, QRRequested, QRCompleted, QRCancelled,
}

// allInputs is every event with every value its data can take that matters.
func allInputs() []Input {
	var out []Input
	for _, e := range allEvents {
		switch e {
		case SessionEstablished:
			out = append(out, Input{Event: e, FastCapable: true}, Input{Event: e})
		case SessionFailed, LocalLinkLost:
			out = append(out, Input{Event: e, Draw: 0}, Input{Event: e, Draw: 65535})
		default:
			out = append(out, Input{Event: e})
		}
	}
	return out
}

// checkInvariants returns the first broken invariant of a route, or "".
func checkInvariants(r Route) string {
	switch {
	case (r.State == RemoteRelay || r.State == Queued) && !r.IsMatched:
		return "an unmatched peer is on the relay or in the queue"
	case r.State == RemoteRelay && !r.RelayReachable:
		return "REMOTE_RELAY without a reachable relay"
	case r.State == Queued && r.RelayReachable:
		return "QUEUED although the relay is reachable"
	case r.IsMatched && (r.State == Idle || r.State == BLEDiscover):
		return "a matched peer is idle or only discovering, with no queue"
	case r.State == FastLocal && (!r.FastCapable || r.FastProbeStreak < lumosconstants.FastPathHealthTestRequiredSuccesses):
		return "FAST_LOCAL without a passed health test"
	case onLocalLink(r.State) && !r.Visible:
		return "using the radio while not visible"
	case r.SessionFailures > RetryBudget:
		return "session retries past the budget"
	case r.RetryAfterMS < noRetry:
		return "a negative retry wait other than the budget marker"
	}
	return ""
}

// promotionProved checks that an upward move was earned by its event.
func promotionProved(from, to Route, in Input) string {
	if to.State == from.State {
		return ""
	}
	switch to.State {
	case LocalActive:
		handshake := from.State == SecureSession && in.Event == SessionEstablished
		if !handshake && from.State != FastLocal {
			return "LOCAL_ACTIVE entered without a completed HELLO"
		}
	case FastLocal:
		if from.State != LocalActive || in.Event != FastProbeSucceeded {
			return "FAST_LOCAL entered without a health probe"
		}
	case SecureSession:
		if in.Event != PeerDiscovered {
			return "SECURE_SESSION entered without discovering the peer"
		}
	}
	return ""
}

func TestEveryReachableTransitionKeepsTheInvariants(t *testing.T) {
	seen := map[Route]bool{{}: true}
	queue := []Route{{}}
	transitions := 0
	for len(queue) > 0 {
		from := queue[0]
		queue = queue[1:]
		for _, in := range allInputs() {
			to := from.Step(in)
			transitions++
			if msg := checkInvariants(to); msg != "" {
				t.Fatalf("%+v --%+v--> %+v: %s", from, in, to, msg)
			}
			if msg := promotionProved(from, to, in); msg != "" {
				t.Fatalf("%+v --%+v--> %+v: %s", from, in, to, msg)
			}
			if again := from.Step(in); again != to {
				t.Fatalf("Step is not deterministic for %+v %+v", from, in)
			}
			if !seen[to] {
				seen[to] = true
				queue = append(queue, to)
			}
		}
	}
	states := map[State]bool{}
	for r := range seen {
		states[r.State] = true
	}
	if len(states) != int(QRHandoff)+1 {
		t.Fatalf("only %d of %d states are reachable", len(states), int(QRHandoff)+1)
	}
	t.Logf("%d reachable routes, %d transitions checked", len(seen), transitions)
}

func walk(t *testing.T, start Route, inputs ...Input) Route {
	t.Helper()
	r := start
	for _, in := range inputs {
		r = r.Step(in)
	}
	return r
}

func ev(e Event) Input { return Input{Event: e} }

// nearbySession is a visible route with a completed HELLO.
func nearbySession(t *testing.T, fast bool) Route {
	t.Helper()
	r := walk(t, Route{}, ev(VisibleOn), ev(PeerDiscovered), Input{Event: SessionEstablished, FastCapable: fast})
	if r.State != LocalActive || PathOf(r.State) != BLEPath {
		t.Fatalf("a completed HELLO did not give a BLE session: %+v", r)
	}
	return r
}

func TestTheFastPathNeedsTheWholeHealthTest(t *testing.T) {
	r := nearbySession(t, true)
	for i := 1; i < lumosconstants.FastPathHealthTestRequiredSuccesses; i++ {
		if r = r.Step(ev(FastProbeSucceeded)); r.State != LocalActive {
			t.Fatalf("promoted after %d of %d probes", i, lumosconstants.FastPathHealthTestRequiredSuccesses)
		}
	}
	if r = r.Step(ev(FastProbeFailed)); r.FastProbeStreak != 0 {
		t.Fatal("a failed probe must restart the streak: the successes must be consecutive")
	}
	for i := 0; i < lumosconstants.FastPathHealthTestRequiredSuccesses; i++ {
		r = r.Step(ev(FastProbeSucceeded))
	}
	if r.State != FastLocal || PathOf(r.State) != FastLocalPath {
		t.Fatalf("not promoted after the health test: %+v", r)
	}
	if walk(t, nearbySession(t, false), ev(FastProbeSucceeded), ev(FastProbeSucceeded), ev(FastProbeSucceeded)).State != LocalActive {
		t.Fatal("a peer without a fast path was promoted")
	}
}

func TestLosingTheFastPathKeepsBLE(t *testing.T) { // SRS-NFR-REL-012, SRS-TRN-003
	r := walk(t, nearbySession(t, true), ev(FastProbeSucceeded), ev(FastProbeSucceeded))
	r = r.Step(ev(FastPathLost))
	if r.State != LocalActive || PathOf(r.State) != BLEPath {
		t.Fatalf("losing the fast path lost the BLE baseline: %+v", r)
	}
}

func TestRemoteTextDoesNotNeedBluetoothRange(t *testing.T) { // SRS-TRN-010
	r := walk(t, nearbySession(t, false), ev(Matched), ev(RelayUp), ev(LocalLinkLost))
	if r.State != RemoteRelay || PathOf(r.State) != RelayPath {
		t.Fatalf("a matched peer leaving range did not move to the relay: %+v", r)
	}
	if r = r.Step(ev(PeerDiscovered)); r.State != SecureSession {
		t.Fatal("the peer coming back must be tried locally again")
	}
}

func TestNoRouteMeansQueuedNotFailed(t *testing.T) { // SRS-TRN-008
	r := walk(t, nearbySession(t, false), ev(Matched), ev(LocalLinkLost))
	if r.State != Queued || PathOf(r.State) != NoPath {
		t.Fatalf("a matched peer with no path is not queued: %+v", r)
	}
	if r = r.Step(ev(RelayUp)); r.State != RemoteRelay {
		t.Fatal("the queue did not drain to the relay when it came back")
	}
	if r = r.Step(ev(RelayDown)); r.State != Queued {
		t.Fatal("losing the relay must queue, not fail")
	}
}

func TestAnUnmatchedPeerNeverUsesTheRelay(t *testing.T) {
	r := walk(t, nearbySession(t, false), ev(RelayUp), ev(LocalLinkLost))
	if r.State != BLEDiscover {
		t.Fatalf("an unmatched peer leaving range should be looked for again, got %+v", r)
	}
	if r = r.Step(ev(VisibleOff)); r.State != Idle {
		t.Fatal("turning Visible off must stop looking")
	}
}

func TestSessionRetriesAreBoundedAndJittered(t *testing.T) { // SRS-TRN-007, SRS-NFR-REL-008
	r := walk(t, Route{}, ev(VisibleOn))
	for i := 1; i < RetryBudget; i++ {
		r = r.Step(ev(PeerDiscovered)).Step(Input{Event: SessionFailed, Draw: 0})
		if want := JitteredBackoffMS(i-1, 0); r.RetryAfterMS != want || r.State != BLEDiscover {
			t.Fatalf("failure %d: retry %d, want %d (%+v)", i, r.RetryAfterMS, want, r)
		}
	}
	r = r.Step(ev(PeerDiscovered)).Step(Input{Event: SessionFailed, Draw: 0})
	if r.RetryAfterMS != noRetry {
		t.Fatalf("the budget is spent; no automatic retry may be scheduled: %+v", r)
	}
	if r.Step(ev(PeerDiscovered)).State != BLEDiscover {
		t.Fatal("discovery retried a peer past the budget")
	}
	if r = r.Step(ev(VisibleOn)).Step(ev(PeerDiscovered)); r.State != SecureSession {
		t.Fatal("turning Visible on again must allow a fresh try")
	}
}

func TestEveryPathHasItsRegisterTimeout(t *testing.T) { // SRS-TRN-007
	want := map[Path]int64{
		BLEPath:       lumosconstants.PathAttemptTimeoutMSBLE,
		FastLocalPath: lumosconstants.PathAttemptTimeoutMSFastLocal,
		RelayPath:     lumosconstants.PathAttemptTimeoutMSRelay,
	}
	for p, ms := range want {
		if AttemptTimeoutMS(p) != ms || ms <= 0 {
			t.Errorf("path %d: timeout %d, register %d", p, AttemptTimeoutMS(p), ms)
		}
	}
	if AttemptTimeoutMS(NoPath) != 0 {
		t.Error("no path has no attempt to time")
	}
}

func TestQRIsAManualFallbackOnly(t *testing.T) {
	if r := nearbySession(t, false).Step(ev(QRRequested)); r.State != LocalActive {
		t.Fatal("a live local session must not be replaced by QR")
	}
	r := walk(t, nearbySession(t, false), ev(Matched), ev(LocalLinkLost), ev(QRRequested))
	if r.State != QRHandoff {
		t.Fatalf("QR not offered from the queue: %+v", r)
	}
	if r = r.Step(ev(QRCancelled)); r.State != Queued {
		t.Fatal("cancelling QR must return to the queue")
	}
}

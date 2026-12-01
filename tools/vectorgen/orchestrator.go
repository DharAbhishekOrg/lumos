// Lumos - tools/vectorgen / The route state machine vector family.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-TRN-009, TRS-PAT-002, TRS-TST-001
// ADRs: ADR-004
// Threading: build-time
// Notes: paths pins what each state really sends over; attempt_timeouts
// pins each path's register budget; timelines are the requirement scenes;
// walks are seeded pseudo-random event sequences (splitmix64, so the file
// is byte-identical on every run) that together visit every state. After
// every step consumers compare state, path and retry wait. Every
// expectation runs against the reference before emission.

package main

import (
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/transport"
)

type orchestratorStep struct {
	Event              string `json:"event"`
	FastCapable        bool   `json:"fast_capable"`
	Draw               uint16 `json:"draw"`
	ExpectState        string `json:"expect_state"`
	ExpectPath         string `json:"expect_path"`
	ExpectRetryAfterMS int64  `json:"expect_retry_after_ms"`
}

type orchestratorTimeline struct {
	Name        string             `json:"name"`
	Description string             `json:"description"`
	Steps       []orchestratorStep `json:"steps"`
}

type orchestratorPath struct {
	State string `json:"state"`
	Path  string `json:"path"`
}

type orchestratorTimeout struct {
	Path      string `json:"path"`
	TimeoutMS int64  `json:"timeout_ms"`
}

// orchestratorVectorsFile is the emitted transport/orchestrator_timelines.json.
type orchestratorVectorsFile struct {
	fileMeta
	Events          []string               `json:"events"`
	Paths           []orchestratorPath     `json:"paths"`
	AttemptTimeouts []orchestratorTimeout  `json:"attempt_timeouts"`
	Timelines       []orchestratorTimeline `json:"timelines"`
	Walks           []orchestratorTimeline `json:"walks"`
}

func (f *orchestratorVectorsFile) implementsIDs() []string { return f.Implements }

var orchestratorStates = []struct {
	s    transport.State
	name string
}{
	{transport.Idle, "idle"}, {transport.BLEDiscover, "ble_discover"},
	{transport.SecureSession, "secure_session"}, {transport.LocalActive, "local_active"},
	{transport.FastLocal, "fast_local"}, {transport.RemoteRelay, "remote_relay"},
	{transport.Queued, "queued"}, {transport.QRHandoff, "qr_handoff"},
}

var orchestratorPaths = map[transport.Path]string{
	transport.NoPath: "none", transport.BLEPath: "ble",
	transport.FastLocalPath: "fast_local", transport.RelayPath: "relay",
}

var orchestratorEvents = []struct {
	e    transport.Event
	name string
}{
	{transport.VisibleOn, "visible_on"}, {transport.VisibleOff, "visible_off"},
	{transport.PeerDiscovered, "peer_discovered"}, {transport.SessionEstablished, "session_established"},
	{transport.SessionFailed, "session_failed"}, {transport.FastProbeSucceeded, "fast_probe_succeeded"},
	{transport.FastProbeFailed, "fast_probe_failed"}, {transport.FastPathLost, "fast_path_lost"},
	{transport.LocalLinkLost, "local_link_lost"}, {transport.RelayUp, "relay_up"},
	{transport.RelayDown, "relay_down"}, {transport.Matched, "matched"},
	{transport.QRRequested, "qr_requested"}, {transport.QRCompleted, "qr_completed"},
	{transport.QRCancelled, "qr_cancelled"},
}

func stateName(s transport.State) string {
	for _, st := range orchestratorStates {
		if st.s == s {
			return st.name
		}
	}
	return "unknown"
}

func eventNamed(name string) (transport.Event, bool) {
	for _, e := range orchestratorEvents {
		if e.name == name {
			return e.e, true
		}
	}
	return 0, false
}

// fill computes a step's expectations from the reference.
func fill(r transport.Route, step orchestratorStep) (transport.Route, orchestratorStep, error) {
	e, ok := eventNamed(step.Event)
	if !ok {
		return r, step, fmt.Errorf("unknown event %q", step.Event)
	}
	r = r.Step(transport.Input{Event: e, FastCapable: step.FastCapable, Draw: step.Draw})
	step.ExpectState = stateName(r.State)
	step.ExpectPath = orchestratorPaths[transport.PathOf(r.State)]
	step.ExpectRetryAfterMS = r.RetryAfterMS
	return r, step, nil
}

// scene is a scene step with its expected state written by hand; the
// generator checks the hand-written state against the reference.
func scene(event, expectState string) orchestratorStep {
	return orchestratorStep{Event: event, ExpectState: expectState}
}

func orchestratorScenes() []orchestratorTimeline {
	fastHello := orchestratorStep{Event: "session_established", FastCapable: true, ExpectState: "local_active"}
	return []orchestratorTimeline{
		{Name: "nearby_then_fast_path", Description: "Discovery, a completed HELLO on BLE, then the fast path only after two consecutive healthy probes; a failed probe restarts the count.",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session"), fastHello,
				scene("fast_probe_succeeded", "local_active"), scene("fast_probe_failed", "local_active"),
				scene("fast_probe_succeeded", "local_active"), scene("fast_probe_succeeded", "fast_local")}},
		{Name: "fast_path_loss_keeps_ble", Description: "Losing the optional fast path falls back to BLE, never to nothing (SRS-NFR-REL-012).",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session"), fastHello,
				scene("fast_probe_succeeded", "local_active"), scene("fast_probe_succeeded", "fast_local"), scene("fast_path_lost", "local_active")}},
		{Name: "departure_moves_matched_text_to_relay", Description: "A matched peer leaving range continues over the relay; coming back is tried locally again (SRS-TRN-010).",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session"), scene("session_established", "local_active"),
				scene("matched", "local_active"), scene("relay_up", "local_active"), scene("local_link_lost", "remote_relay"),
				scene("peer_discovered", "secure_session"), scene("session_established", "local_active")}},
		{Name: "no_path_queues", Description: "With no local link and no relay a matched peer is queued, not failed; the relay drains the queue (SRS-TRN-008).",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session"), scene("session_established", "local_active"),
				scene("matched", "local_active"), scene("local_link_lost", "queued"), scene("relay_up", "remote_relay"), scene("relay_down", "queued")}},
		{Name: "unmatched_never_relays", Description: "An unmatched peer leaving range is looked for again, never relayed; turning Visible off stops looking.",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("relay_up", "ble_discover"), scene("peer_discovered", "secure_session"),
				scene("session_established", "local_active"), scene("local_link_lost", "ble_discover"), scene("visible_off", "idle")}},
		{Name: "session_retries_are_bounded", Description: "Each failed HELLO falls back with a jittered wait; after the budget no automatic retry happens until Visible is turned on again.",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"),
				scene("peer_discovered", "secure_session"), scene("session_failed", "ble_discover"),
				scene("peer_discovered", "secure_session"), scene("session_failed", "ble_discover"),
				scene("peer_discovered", "secure_session"), scene("session_failed", "ble_discover"),
				scene("peer_discovered", "secure_session"), scene("session_failed", "ble_discover"),
				scene("peer_discovered", "secure_session"), scene("session_failed", "ble_discover"),
				scene("peer_discovered", "ble_discover"), scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session")}},
		{Name: "qr_is_manual_and_final", Description: "QR is refused while a local session works, offered from the queue, and cancelling returns to the queue.",
			Steps: []orchestratorStep{scene("visible_on", "ble_discover"), scene("peer_discovered", "secure_session"), scene("session_established", "local_active"),
				scene("qr_requested", "local_active"), scene("matched", "local_active"), scene("local_link_lost", "queued"),
				scene("qr_requested", "qr_handoff"), scene("qr_cancelled", "queued")}},
		{Name: "unproven_events_change_nothing", Description: "Events that prove nothing in the current state are ignored: no state fabricates success.",
			Steps: []orchestratorStep{scene("session_established", "idle"), scene("fast_probe_succeeded", "idle"), scene("peer_discovered", "idle"),
				scene("visible_on", "ble_discover"), scene("session_established", "ble_discover"), scene("fast_probe_succeeded", "ble_discover")}},
	}
}

// splitmix64 is a tiny deterministic generator, so the walks are the same
// bytes on every run and in every language that cares to regenerate them.
type splitmix64 uint64

func (s *splitmix64) next() uint64 {
	*s += 0x9e3779b97f4a7c15
	z := uint64(*s)
	z = (z ^ (z >> 30)) * 0xbf58476d1ce4e5b9
	z = (z ^ (z >> 27)) * 0x94d049bb133111eb
	return z ^ (z >> 31)
}

const (
	walkCount = 3
	walkSteps = 125
)

// orchestratorWalks generates the walks. Three steps in four pick among the
// events that move the state (so the walks climb the whole ladder instead
// of idling in a sink), the rest pick uniformly. Consumers do not
// regenerate walks; they replay the recorded events. Walk 1 never matches,
// so it spends its steps on the local ladder rather than the relay and
// queue a matched peer settles into.
func orchestratorWalks() []orchestratorTimeline {
	var out []orchestratorTimeline
	for w := 1; w <= walkCount; w++ {
		rng := splitmix64(w)
		tl := orchestratorTimeline{Name: fmt.Sprintf("walk_%d", w), Description: fmt.Sprintf("splitmix64 seed %d, %d steps", w, walkSteps)}
		events := orchestratorEvents
		if w == 1 {
			tl.Description += ", never matched"
			events = nil
			for _, e := range orchestratorEvents {
				if e.e != transport.Matched {
					events = append(events, e)
				}
			}
		}
		var r transport.Route
		for i := 0; i < walkSteps; i++ {
			v := rng.next()
			fast, draw := v>>8&1 == 1, uint16(v>>16)
			pool := events
			if v>>32%4 != 0 {
				var moving []struct {
					e    transport.Event
					name string
				}
				for _, e := range events {
					if r.Step(transport.Input{Event: e.e, FastCapable: fast, Draw: draw}).State != r.State {
						moving = append(moving, e)
					}
				}
				if len(moving) > 0 {
					pool = moving
				}
			}
			e := pool[v%uint64(len(pool))]
			r = r.Step(transport.Input{Event: e.e, FastCapable: fast, Draw: draw})
			tl.Steps = append(tl.Steps, orchestratorStep{Event: e.name, FastCapable: fast, Draw: draw})
		}
		out = append(out, tl)
	}
	return out
}

// buildOrchestratorVectors emits transport/orchestrator_timelines.json.
func buildOrchestratorVectors(constantsHash string) (*orchestratorVectorsFile, error) {
	file := &orchestratorVectorsFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"SRS-TRN-003", "SRS-TRN-007", "SRS-TRN-008", "SRS-TRN-010", "SRS-NFR-REL-012", "TRS-TRN-009", "TRS-PAT-002"},
			KeyProvenance: KeyProvenance,
			Notes: "The TRS 11 route state machine toward one peer. Every timeline and walk starts from " +
				"the zero route (idle, not visible, unmatched, relay unreachable). Each step is an event " +
				"with fast_capable (read only by session_established) and draw (read only by " +
				"session_failed and local_link_lost during a handshake); after it consumers compare the " +
				"state, the path that state really sends over, and retry_after_ms: the jittered wait the " +
				"discovery adapter observes after a failed HELLO, -1 once RETRY_BUDGET_PER_PATH is spent " +
				"(peer_discovered is then ignored until visible_on), 0 when nothing is pending. " +
				"fast_local needs FAST_PATH_HEALTH_TEST.required_successes consecutive healthy probes; " +
				"remote_relay and queued are for matched peers only. attempt_timeouts: " +
				"PATH_ATTEMPT_TIMEOUT_MS per path (CR-013). walks: seeded pseudo-random sequences " +
				"(splitmix64 seeds 1..3, three steps in four biased to state-changing events) recorded " +
				"in full; consumers replay the recorded events, they do not regenerate them.",
		},
	}
	for _, e := range orchestratorEvents {
		file.Events = append(file.Events, e.name)
	}
	for _, st := range orchestratorStates {
		file.Paths = append(file.Paths, orchestratorPath{State: st.name, Path: orchestratorPaths[transport.PathOf(st.s)]})
	}
	for _, p := range []transport.Path{transport.BLEPath, transport.FastLocalPath, transport.RelayPath} {
		file.AttemptTimeouts = append(file.AttemptTimeouts, orchestratorTimeout{Path: orchestratorPaths[p], TimeoutMS: transport.AttemptTimeoutMS(p)})
	}
	for _, tl := range orchestratorScenes() {
		var r transport.Route
		for i, want := range tl.Steps {
			var got orchestratorStep
			var err error
			if r, got, err = fill(r, want); err != nil {
				return nil, fmt.Errorf("scene %s step %d: %w", tl.Name, i, err)
			}
			if got.ExpectState != want.ExpectState {
				return nil, fmt.Errorf("scene %s step %d: reference %s, scene says %s", tl.Name, i, got.ExpectState, want.ExpectState)
			}
			tl.Steps[i] = got
		}
		file.Timelines = append(file.Timelines, tl)
	}
	visited := map[string]bool{}
	for _, tl := range orchestratorWalks() {
		var r transport.Route
		for i := range tl.Steps {
			var err error
			if r, tl.Steps[i], err = fill(r, tl.Steps[i]); err != nil {
				return nil, fmt.Errorf("walk %s step %d: %w", tl.Name, i, err)
			}
			visited[tl.Steps[i].ExpectState] = true
		}
		file.Walks = append(file.Walks, tl)
	}
	for _, tl := range file.Timelines {
		for _, s := range tl.Steps {
			visited[s.ExpectState] = true
		}
	}
	if len(visited) != len(orchestratorStates) {
		return nil, fmt.Errorf("the orchestrator vectors visit %d of %d states", len(visited), len(orchestratorStates))
	}
	return file, nil
}

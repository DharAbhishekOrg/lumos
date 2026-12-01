// Lumos - protocol/transport / The committed route state machine vectors, replayed.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-TRN-009, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: Reads the COMMITTED file, so a hand-edited vector, a stale
// constants_hash or a machine drift fails here; Java and Swift replay the
// same file.

package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/schema"
)

type orchestratorVectorStep struct {
	Event              string `json:"event"`
	FastCapable        bool   `json:"fast_capable"`
	Draw               uint16 `json:"draw"`
	ExpectState        string `json:"expect_state"`
	ExpectPath         string `json:"expect_path"`
	ExpectRetryAfterMS int64  `json:"expect_retry_after_ms"`
}

type orchestratorVectorTimeline struct {
	Name  string                   `json:"name"`
	Steps []orchestratorVectorStep `json:"steps"`
}

type orchestratorVectorFile struct {
	ConstantsHash string   `json:"constants_hash"`
	Events        []string `json:"events"`
	Paths         []struct {
		State string `json:"state"`
		Path  string `json:"path"`
	} `json:"paths"`
	AttemptTimeouts []struct {
		Path      string `json:"path"`
		TimeoutMS int64  `json:"timeout_ms"`
	} `json:"attempt_timeouts"`
	Timelines []orchestratorVectorTimeline `json:"timelines"`
	Walks     []orchestratorVectorTimeline `json:"walks"`
}

var vectorStates = map[string]State{
	"idle": Idle, "ble_discover": BLEDiscover, "secure_session": SecureSession,
	"local_active": LocalActive, "fast_local": FastLocal, "remote_relay": RemoteRelay,
	"queued": Queued, "qr_handoff": QRHandoff,
}

var vectorPaths = map[string]Path{"none": NoPath, "ble": BLEPath, "fast_local": FastLocalPath, "relay": RelayPath}

var vectorEvents = map[string]Event{
	"visible_on": VisibleOn, "visible_off": VisibleOff, "peer_discovered": PeerDiscovered,
	"session_established": SessionEstablished, "session_failed": SessionFailed,
	"fast_probe_succeeded": FastProbeSucceeded, "fast_probe_failed": FastProbeFailed,
	"fast_path_lost": FastPathLost, "local_link_lost": LocalLinkLost, "relay_up": RelayUp,
	"relay_down": RelayDown, "matched": Matched, "qr_requested": QRRequested,
	"qr_completed": QRCompleted, "qr_cancelled": QRCancelled,
}

func loadOrchestratorVectors(t *testing.T) orchestratorVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "orchestrator_timelines.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var file orchestratorVectorFile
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
	if len(file.Timelines) == 0 || len(file.Walks) == 0 || len(file.Paths) != len(vectorStates) {
		t.Fatal("an empty or partial section proves nothing")
	}
	if len(file.Events) != len(vectorEvents) {
		t.Fatalf("the file lists %d events, the reference has %d", len(file.Events), len(vectorEvents))
	}
	return file
}

func TestCommittedPathsAndTimeoutsMatchTheReference(t *testing.T) {
	file := loadOrchestratorVectors(t)
	for _, p := range file.Paths {
		if got := PathOf(vectorStates[p.State]); got != vectorPaths[p.Path] {
			t.Errorf("%s: path %d, vector %s", p.State, got, p.Path)
		}
	}
	for _, c := range file.AttemptTimeouts {
		if got := AttemptTimeoutMS(vectorPaths[c.Path]); got != c.TimeoutMS {
			t.Errorf("%s: timeout %d, vector %d", c.Path, got, c.TimeoutMS)
		}
	}
}

func TestCommittedTimelinesAndWalksReplay(t *testing.T) {
	file := loadOrchestratorVectors(t)
	for _, tl := range append(file.Timelines, file.Walks...) {
		var r Route
		for i, s := range tl.Steps {
			event, ok := vectorEvents[s.Event]
			if !ok {
				t.Fatalf("%s step %d: unknown event %q", tl.Name, i, s.Event)
			}
			r = r.Step(Input{Event: event, FastCapable: s.FastCapable, Draw: s.Draw})
			if r.State != vectorStates[s.ExpectState] || PathOf(r.State) != vectorPaths[s.ExpectPath] || r.RetryAfterMS != s.ExpectRetryAfterMS {
				t.Fatalf("%s step %d (%s): got %d/%d/%d, vector %s/%s/%d", tl.Name, i, s.Event,
					r.State, PathOf(r.State), r.RetryAfterMS, s.ExpectState, s.ExpectPath, s.ExpectRetryAfterMS)
			}
			if msg := checkInvariants(r); msg != "" {
				t.Fatalf("%s step %d: %s", tl.Name, i, msg)
			}
		}
	}
}

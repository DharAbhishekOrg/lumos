// Lumos - tools/vectorgen / The dedup and migration vector family.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-005, SRS-TRN-006, TRS-TRN-010, SRS-TRN-008, SRS-NFR-REL-008, TRS-TST-001
// ADRs: ADR-004
// Threading: build-time
// Notes: dedup timelines admit keys (conversation byte, message byte, each
// the first byte of an otherwise zero 16-byte id) under small explicit
// bounds and under the register's. sender scenes are the fault-injection
// suite plus seeded walks: offers, reports and OS switches against one
// frame with the route's per-path health held beside it; after every step
// consumers compare the move, the attempts on the current path and the
// touched path's health. Every expectation comes from the reference.

package main

import (
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/transport"
)

type dedupStep struct {
	Conversation int   `json:"conversation"`
	Message      int   `json:"message"`
	NowMS        int64 `json:"now_ms"`
	ExpectAdmit  bool  `json:"expect_admit"`
	ExpectLen    int   `json:"expect_len"`
}

type dedupTimeline struct {
	Name     string      `json:"name"`
	Limit    int         `json:"limit"`
	WindowMS int64       `json:"window_ms"`
	Steps    []dedupStep `json:"steps"`
}

type senderStep struct {
	Op               string `json:"op"`
	Path             string `json:"path"`
	NowMS            int64  `json:"now_ms"`
	Draw             uint16 `json:"draw"`
	Accepted         bool   `json:"accepted"`
	Available        bool   `json:"available"`
	ExpectMove       string `json:"expect_move"`
	ExpectMovePath   string `json:"expect_move_path"`
	ExpectWaitMS     int64  `json:"expect_wait_ms"`
	ExpectSenderPath string `json:"expect_sender_path"`
	ExpectAttempts   int    `json:"expect_attempts"`
	ExpectCircuit    string `json:"expect_circuit"`
	ExpectFailures   int    `json:"expect_failures"`
	ExpectDone       bool   `json:"expect_done"`
}

type senderScene struct {
	Name        string       `json:"name"`
	Description string       `json:"description"`
	Class       int          `json:"class"`
	Steps       []senderStep `json:"steps"`
}

// migrationVectorsFile is the emitted transport/dedup_migration.json.
type migrationVectorsFile struct {
	fileMeta
	DualSendClasses []int           `json:"dual_send_classes"`
	Dedup           []dedupTimeline `json:"dedup"`
	Senders         []senderScene   `json:"senders"`
}

func (f *migrationVectorsFile) implementsIDs() []string { return f.Implements }

var moveNames = map[transport.MoveKind]string{
	transport.SendNow: "send_now", transport.WaitForPath: "wait_for_path", transport.ToOutbox: "to_outbox",
	transport.ToLocalOutbox: "to_local_outbox", transport.Discard: "discard", transport.Rejected: "rejected",
	transport.Delivered: "delivered",
}

var pathNamed = map[string]transport.Path{
	"none": transport.NoPath, "ble": transport.BLEPath, "fast_local": transport.FastLocalPath, "relay": transport.RelayPath,
}

func dedupTimelines() []dedupTimeline {
	const sec = int64(1000)
	ds := func(c, m int, now int64) dedupStep { return dedupStep{Conversation: c, Message: m, NowMS: now} }
	window := int64(lumosconstants.DedupCacheDays) * 24 * 60 * 60 * 1000
	return []dedupTimeline{
		{Name: "duplicates_over_four_paths", Limit: lumosconstants.DedupCacheIDS, WindowMS: window,
			Steps: []dedupStep{ds(1, 1, 0), ds(1, 1, 5), ds(1, 1, sec-1), ds(1, 1, 45*sec), ds(2, 1, 45*sec+1), ds(1, 2, 45*sec+2)}},
		{Name: "forgotten_after_the_window", Limit: lumosconstants.DedupCacheIDS, WindowMS: window,
			Steps: []dedupStep{ds(1, 1, 0), ds(1, 1, window-1), ds(1, 1, window), ds(1, 1, window+1)}},
		{Name: "oldest_evicted_at_the_bound", Limit: 3, WindowMS: 1000,
			Steps: []dedupStep{ds(1, 1, 0), ds(1, 2, 0), ds(1, 3, 0), ds(1, 4, 0), ds(1, 1, 0), ds(1, 4, 0), ds(1, 3, 1)}},
		{Name: "readmitted_key_survives_its_old_entry", Limit: 3, WindowMS: 1000,
			Steps: []dedupStep{ds(1, 1, 0), ds(1, 2, 500), ds(1, 1, 1000), ds(1, 3, 1200), ds(1, 1, 1300), ds(1, 2, 1600)}},
	}
}

func fillDedup(tl dedupTimeline) dedupTimeline {
	d := transport.NewDedupWith(tl.Limit, tl.WindowMS)
	for i, s := range tl.Steps {
		k := transport.KeyOf([16]byte{byte(s.Conversation)}, [16]byte{byte(s.Message)})
		tl.Steps[i].ExpectAdmit = d.Admit(k, s.NowMS)
		tl.Steps[i].ExpectLen = d.Len()
	}
	return tl
}

// runSender fills a scene's expectations from the reference.
func runSender(sc senderScene) (senderScene, error) {
	s := transport.NewSender(transport.Identity{MessageID: [16]byte{9}, Seq: 1, Class: lumosconstants.MessageClass(sc.Class)})
	var health [4]transport.Health
	for i, st := range sc.Steps {
		p, ok := pathNamed[st.Path]
		if !ok {
			return sc, fmt.Errorf("sender %s step %d: unknown path %q", sc.Name, i, st.Path)
		}
		touched := p
		switch st.Op {
		case "offer":
			var m transport.Move
			s, m, health[p] = s.Offer(p, health[p], st.NowMS, st.Draw)
			st.ExpectMove, st.ExpectMovePath, st.ExpectWaitMS = moveNames[m.Kind], orchestratorPaths[m.Path], m.WaitMS
		case "report":
			touched = s.Path
			s, health[s.Path] = s.Report(st.Accepted, health[s.Path], st.NowMS)
		case "os":
			event := transport.OSUnavailable
			if st.Available {
				event = transport.OSAvailable
			}
			health[p] = health[p].Step(event, st.NowMS)
		default:
			return sc, fmt.Errorf("sender %s step %d: unknown op %q", sc.Name, i, st.Op)
		}
		st.ExpectSenderPath, st.ExpectAttempts, st.ExpectDone = orchestratorPaths[s.Path], s.AttemptsOnPath, s.Done
		st.ExpectCircuit = circuitNames[health[touched].Effective(st.NowMS)]
		st.ExpectFailures = health[touched].ConsecutiveFailures
		sc.Steps[i] = st
	}
	return sc, nil
}

func senderOffer(path string, now int64) senderStep {
	return senderStep{Op: "offer", Path: path, NowMS: now}
}
func senderFail(now int64) senderStep { return senderStep{Op: "report", Path: "none", NowMS: now} }
func senderOK(now int64) senderStep {
	return senderStep{Op: "report", Path: "none", NowMS: now, Accepted: true}
}

func senderScenes() []senderScene {
	const sec = int64(1000)
	window := int64(lumosconstants.CircuitBreakerHalfOpenAfterSec) * sec
	textClass := int(lumosconstants.MessageClassTextMessage)
	chunkClass := int(lumosconstants.MessageClassObjectChunk)
	flap := []senderStep{}
	now := int64(0)
	for i := 0; i < lumosconstants.CircuitBreakerOpenAfterFails; i++ {
		flap = append(flap, senderOffer("fast_local", now), senderFail(now+sec))
		now += 10 * sec
	}
	flap = append(flap, senderOffer("fast_local", now))
	for i := 0; i < 2; i++ {
		now += window + sec
		flap = append(flap, senderOffer("fast_local", now), senderFail(now+sec))
	}
	now += window + 2*sec
	flap = append(flap, senderOffer("fast_local", now), senderOffer("fast_local", now+sec))
	return []senderScene{
		{Name: "path_dies_mid_frame", Description: "BLE fails mid-frame; the same message goes at once on the relay with a fresh budget, and is not sent again once delivered.",
			Class: textClass, Steps: []senderStep{senderOffer("ble", 0), senderFail(10), senderOffer("relay", 20), senderOK(30), senderOffer("ble", 40)}},
		{Name: "retry_waits_then_succeeds", Description: "A failed send is retried on the same path after the jittered backoff.",
			Class: textClass, Steps: []senderStep{senderOffer("ble", 0), senderFail(10), {Op: "offer", Path: "ble", NowMS: 20, Draw: 65535}, senderOK(2 * sec)}},
		{Name: "no_route_queues", Description: "With no path text waits in the outbox; it is sent when a path returns.",
			Class: textClass, Steps: []senderStep{senderOffer("none", 0), senderOffer("ble", 5*sec), senderOK(5*sec + sec/10)}},
		{Name: "media_never_takes_the_relay", Description: "A media chunk offered only the relay waits in the local outbox, then goes over BLE.",
			Class: chunkClass, Steps: []senderStep{senderOffer("relay", 0), senderOffer("none", 10), senderOffer("ble", 20), senderOK(30)}},
		{Name: "os_switches_the_path_off", Description: "An OS-down path waits with no clock; once back, the frame is sent.",
			Class: textClass, Steps: []senderStep{{Op: "os", Path: "fast_local", NowMS: 0}, senderOffer("fast_local", 1), {Op: "os", Path: "fast_local", NowMS: 2, Available: true}, senderOffer("fast_local", 3), senderOK(4)}},
		{Name: "flapping_path_spends_its_budget", Description: "Three failures open the breaker; offers wait on its clock; two failed probes spend the budget of 5; the frame leaves for the outbox and stays out.",
			Class: textClass, Steps: flap},
	}
}

// Sender walks: seeds walkSeedBase+1.., and clock steps below maxStepMS.
const (
	walkSeedBase = 7 * 13
	maxStepMS    = int64(17 * 1000)
)

func senderWalks() []senderScene {
	classes := []int{int(lumosconstants.MessageClassTextMessage), int(lumosconstants.MessageClassObjectChunk),
		int(lumosconstants.MessageClassProfileFull), int(lumosconstants.MessageClassReadReceipt)}
	paths := []string{"none", "ble", "fast_local", "relay"}
	var out []senderScene
	for w := 1; w <= 4; w++ {
		rng := splitmix64(walkSeedBase + w)
		sc := senderScene{Name: fmt.Sprintf("walk_%d", w), Description: fmt.Sprintf("splitmix64 seed %d", walkSeedBase+w), Class: classes[w-1]}
		now := int64(0)
		for i := 0; i < 80; i++ {
			v := rng.next()
			p := paths[v%4]
			switch v >> 8 % 5 {
			case 0, 1:
				sc.Steps = append(sc.Steps, senderStep{Op: "offer", Path: p, NowMS: now, Draw: uint16(v >> 16)})
			case 2:
				sc.Steps = append(sc.Steps, senderStep{Op: "report", Path: "none", NowMS: now, Accepted: v>>40%16 == 0})
			case 3:
				sc.Steps = append(sc.Steps, senderStep{Op: "offer", Path: p, NowMS: now, Draw: uint16(v >> 24)})
			default:
				sc.Steps = append(sc.Steps, senderStep{Op: "os", Path: p, NowMS: now, Available: v>>48&1 == 1})
			}
			now += int64(v>>32) % maxStepMS
		}
		out = append(out, sc)
	}
	return out
}

// buildMigrationVectors emits transport/dedup_migration.json.
func buildMigrationVectors(constantsHash string) (*migrationVectorsFile, error) {
	file := &migrationVectorsFile{fileMeta: fileMeta{
		SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
		Implements:    []string{"SRS-TRN-005", "SRS-TRN-006", "TRS-TRN-010", "SRS-TRN-008", "SRS-NFR-REL-008"},
		KeyProvenance: KeyProvenance,
		Notes: "dual_send_classes: the class codes whose frames may be in flight on two paths at once " +
			"(route relay). dedup: a window with the given limit and window_ms; each step admits the key " +
			"conversation id || message id, each id 16 bytes with the given value in byte 0 and zeros " +
			"elsewhere; expect_admit is whether the frame is new, expect_len how many keys are remembered. " +
			"Expired keys are dropped oldest-first before each admit; past the limit the oldest is evicted; " +
			"a key re-admitted after expiry keeps its new entry when its old one is evicted. senders: one " +
			"frame of the given class; op offer asks for a move on path with draw; op report gives the outcome " +
			"of the last send on the frame's current path; op os switches path off (available false) or on. " +
			"The route's per-path health starts closed and is kept beside the frame. After each step " +
			"consumers compare the move (offer only), the frame's current path, its attempts on that path, " +
			"whether it is done, and the effective circuit and failure count of the path the step touched " +
			"(the offered or switched path, or the frame's current path for report).",
	}}
	for c := 0; c < 256; c++ {
		if transport.DualSendAllowed(lumosconstants.MessageClass(c)) {
			file.DualSendClasses = append(file.DualSendClasses, c)
		}
	}
	for _, tl := range dedupTimelines() {
		file.Dedup = append(file.Dedup, fillDedup(tl))
	}
	for _, sc := range append(senderScenes(), senderWalks()...) {
		filled, err := runSender(sc)
		if err != nil {
			return nil, err
		}
		file.Senders = append(file.Senders, filled)
	}
	return file, nil
}

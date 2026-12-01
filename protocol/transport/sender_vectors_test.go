// Lumos - protocol/transport / The committed dedup and migration vectors, replayed.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-005, SRS-TRN-006, TRS-TRN-010, SRS-TRN-008, SRS-NFR-REL-008, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: Reads the COMMITTED file, so a hand-edited step, a stale
// constants_hash or drift fails here; Java and Swift replay the same file.

package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/schema"
)

type migrationVectorFile struct {
	ConstantsHash   string `json:"constants_hash"`
	DualSendClasses []int  `json:"dual_send_classes"`
	Dedup           []struct {
		Name     string `json:"name"`
		Limit    int    `json:"limit"`
		WindowMS int64  `json:"window_ms"`
		Steps    []struct {
			Conversation int   `json:"conversation"`
			Message      int   `json:"message"`
			NowMS        int64 `json:"now_ms"`
			ExpectAdmit  bool  `json:"expect_admit"`
			ExpectLen    int   `json:"expect_len"`
		} `json:"steps"`
	} `json:"dedup"`
	Senders []struct {
		Name  string `json:"name"`
		Class int    `json:"class"`
		Steps []struct {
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
		} `json:"steps"`
	} `json:"senders"`
}

var vectorMoves = map[string]MoveKind{
	"send_now": SendNow, "wait_for_path": WaitForPath, "to_outbox": ToOutbox, "to_local_outbox": ToLocalOutbox,
	"discard": Discard, "rejected": Rejected, "delivered": Delivered,
}

func loadMigrationVectors(t *testing.T) migrationVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "dedup_migration.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var file migrationVectorFile
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatalf("unparseable vector file: %v", err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	if declared, err := reg.String("constants_hash"); err != nil || file.ConstantsHash != declared {
		t.Fatal("vector constants_hash does not match the register - stale vectors (TRS-CONST-005)")
	}
	if len(file.Dedup) == 0 || len(file.Senders) == 0 || len(file.DualSendClasses) == 0 {
		t.Fatal("an empty section proves nothing")
	}
	return file
}

func TestCommittedDedupTimelinesReplay(t *testing.T) {
	file := loadMigrationVectors(t)
	for c := 0; c < 256; c++ {
		listed := false
		for _, d := range file.DualSendClasses {
			listed = listed || d == c
		}
		if DualSendAllowed(lumosconstants.MessageClass(c)) != listed {
			t.Errorf("class %d: dual send disagrees with the vectors", c)
		}
	}
	for _, tl := range file.Dedup {
		d := NewDedupWith(tl.Limit, tl.WindowMS)
		for i, s := range tl.Steps {
			admit := d.Admit(KeyOf([16]byte{byte(s.Conversation)}, [16]byte{byte(s.Message)}), s.NowMS)
			if admit != s.ExpectAdmit || d.Len() != s.ExpectLen {
				t.Errorf("%s step %d: admit %v len %d, vector %v %d", tl.Name, i, admit, d.Len(), s.ExpectAdmit, s.ExpectLen)
			}
		}
	}
}

func TestCommittedSenderScenesReplay(t *testing.T) {
	file := loadMigrationVectors(t)
	for _, sc := range file.Senders {
		id := Identity{MessageID: [16]byte{9}, Seq: 1, Class: lumosconstants.MessageClass(sc.Class)}
		s := NewSender(id)
		var health [4]Health
		for i, st := range sc.Steps {
			p := vectorPaths[st.Path]
			touched := p
			switch st.Op {
			case "offer":
				var m Move
				s, m, health[p] = s.Offer(p, health[p], st.NowMS, st.Draw)
				if m.Kind != vectorMoves[st.ExpectMove] || m.Path != vectorPaths[st.ExpectMovePath] || m.WaitMS != st.ExpectWaitMS {
					t.Fatalf("%s step %d: move %+v, vector %s %s %d", sc.Name, i, m, st.ExpectMove, st.ExpectMovePath, st.ExpectWaitMS)
				}
			case "report":
				touched = s.Path
				s, health[s.Path] = s.Report(st.Accepted, health[s.Path], st.NowMS)
			case "os":
				event := OSUnavailable
				if st.Available {
					event = OSAvailable
				}
				health[p] = health[p].Step(event, st.NowMS)
			default:
				t.Fatalf("%s step %d: unknown op %q", sc.Name, i, st.Op)
			}
			h := health[touched]
			if s.Path != vectorPaths[st.ExpectSenderPath] || s.AttemptsOnPath != st.ExpectAttempts || s.Done != st.ExpectDone ||
				vectorCircuits[h.Effective(st.NowMS)] != st.ExpectCircuit || h.ConsecutiveFailures != st.ExpectFailures {
				t.Fatalf("%s step %d: sender %+v health %+v, vector %+v", sc.Name, i, s, h, st)
			}
			if s.ID != id {
				t.Fatalf("%s step %d: identity changed", sc.Name, i)
			}
		}
	}
}

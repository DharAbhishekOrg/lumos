// Lumos - protocol/transport / Replays transport/mesh_limits.json: the limiter timelines and the composed relay step.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-010, SRS-MSH-004, TRS-TST-001, TRS-CONST-005
// ADRs: ADR-017, ADR-004
// Threading: test-only
// Notes: The Go reference wrote the file; this proves the committed copy is
// what the reference still does. A stale constants_hash or any drift fails
// here; Java and Swift replay the same file step for step.

package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/schema"
)

type meshLimitsVectorFile struct {
	ConstantsHash string `json:"constants_hash"`
	Register      struct {
		WindowSec      int `json:"window_sec"`
		PerNeighbour   int `json:"per_neighbour"`
		Total          int `json:"total"`
		ConstrainedPct int `json:"constrained_pct"`
		Table          int `json:"table"`
	} `json:"register"`
	Timelines []struct {
		Name           string `json:"name"`
		PerNeighbour   int    `json:"per_neighbour"`
		Total          int    `json:"total"`
		ConstrainedPct int    `json:"constrained_pct"`
		Table          int    `json:"table"`
		Steps          []struct {
			NowSec               int64  `json:"now_sec"`
			Neighbour            int    `json:"neighbour"`
			Load                 string `json:"load"`
			Expect               string `json:"expect"`
			ExpectTotal          int    `json:"expect_total"`
			ExpectNeighbourCount int    `json:"expect_neighbour_count"`
			ExpectNeighbours     int    `json:"expect_neighbours"`
			ExpectCountOfOne     int    `json:"expect_count_of_neighbour_1"`
		} `json:"steps"`
	} `json:"timelines"`
	Composed []struct {
		Name          string             `json:"name"`
		Envelope      meshVectorEnvelope `json:"envelope"`
		PayloadHex    string             `json:"payload_hex"`
		NowSec        int64              `json:"now_sec"`
		Mine          bool               `json:"mine"`
		Seen          bool               `json:"seen"`
		Neighbour     int                `json:"neighbour"`
		Load          string             `json:"load"`
		ExpectVerdict string             `json:"expect_verdict"`
		ExpectHops    int                `json:"expect_forward_hops"`
		ExpectTotal   int                `json:"expect_total"`
	} `json:"composed"`
}

func loadMeshLimitVectors(t *testing.T) *meshLimitsVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "mesh_limits.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f meshLimitsVectorFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	if declared, err := reg.String("constants_hash"); err != nil || f.ConstantsHash != declared {
		t.Fatal("vector constants_hash does not match the register - stale vectors (TRS-CONST-005)")
	}
	return &f
}

func loadOf(t *testing.T, name string) MeshLoad {
	t.Helper()
	load, ok := MeshLoadOf(name)
	if !ok {
		t.Fatalf("unknown load %q", name)
	}
	return load
}

func TestTheMeshLimitTimelinesMatchTheCommittedVectors(t *testing.T) {
	f := loadMeshLimitVectors(t)
	if f.Register.WindowSec != lumosconstants.MeshRelayWindowSecDefault ||
		f.Register.PerNeighbour != lumosconstants.MeshRelayPerNeighbourPerWindowDefault ||
		f.Register.Total != lumosconstants.MeshRelayTotalPerWindowDefault ||
		f.Register.ConstrainedPct != lumosconstants.MeshRelayConstrainedPCTDefault ||
		f.Register.Table != lumosconstants.MeshRelayNeighbourTableDefault {
		t.Fatal("the file's register values are not this build's")
	}
	if len(f.Timelines) == 0 {
		t.Fatal("no timelines: an empty family proves nothing")
	}
	for _, tl := range f.Timelines {
		l := NewMeshLimiterWith(tl.PerNeighbour, tl.Total, tl.ConstrainedPct, tl.Table)
		for i, s := range tl.Steps {
			n := neighbour(byte(s.Neighbour))
			got := l.Step(n, s.NowSec, loadOf(t, s.Load))
			if string(got) != s.Expect || l.Total() != s.ExpectTotal || l.CountOf(n) != s.ExpectNeighbourCount ||
				l.Neighbours() != s.ExpectNeighbours || l.CountOf(neighbour(1)) != s.ExpectCountOfOne {
				t.Fatalf("%s, step %d: got %s total %d count %d neighbours %d one %d; want %s %d %d %d %d",
					tl.Name, i+1, got, l.Total(), l.CountOf(n), l.Neighbours(), l.CountOf(neighbour(1)),
					s.Expect, s.ExpectTotal, s.ExpectNeighbourCount, s.ExpectNeighbours, s.ExpectCountOfOne)
			}
		}
	}
}

func TestTheComposedMeshStepsMatchTheCommittedVectors(t *testing.T) {
	f := loadMeshLimitVectors(t)
	if len(f.Composed) == 0 {
		t.Fatal("no composed cases")
	}
	l := NewMeshLimiterWith(1, 10, 50, 8)
	for _, c := range f.Composed {
		env := envelopeOf(t, c.Envelope)
		view := MeshView{
			Mine: func([16]byte) (bool, bool) { return c.Mine, false },
			Seen: func(DedupKey) bool { return c.Seen },
		}
		d := MeshRelayStep(&env, unhex(t, c.PayloadHex), c.NowSec, view, l, neighbour(byte(c.Neighbour)), loadOf(t, c.Load))
		if string(d.Verdict) != c.ExpectVerdict || int(d.ForwardHops) != c.ExpectHops || l.Total() != c.ExpectTotal {
			t.Fatalf("%s: got %s/%d total %d, want %s/%d total %d", c.Name, d.Verdict, d.ForwardHops, l.Total(),
				c.ExpectVerdict, c.ExpectHops, c.ExpectTotal)
		}
	}
}

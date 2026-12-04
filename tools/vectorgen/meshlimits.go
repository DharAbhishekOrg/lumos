// Lumos - tools/vectorgen / The mesh relay-limit vector family: limiter timelines and the composed relay step.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-010, SRS-MSH-004, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, TRS-TST-001
// ADRs: ADR-017, ADR-004
// Threading: build-time
// Notes: WP-06 S5b (CR-014). register repeats the limiter's register values
// so a consumer that reads the wrong symbol fails at once. timelines step a
// limiter built with small explicit limits through admits and refusals;
// every step records the outcome and the counts after it, so Java and Swift
// replay the same window resets, the same eviction and the same refusal
// reason. composed runs the relay step on a valid TEXT_MESSAGE original:
// only a forward is ever limited. Every expectation comes from the Go
// reference.

package main

import (
	"encoding/hex"
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/transport"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

type meshLimitStep struct {
	NowSec               int64  `json:"now_sec"`
	Neighbour            int    `json:"neighbour"`
	Load                 string `json:"load"`
	Expect               string `json:"expect"`
	ExpectTotal          int    `json:"expect_total"`
	ExpectNeighbourCount int    `json:"expect_neighbour_count"`
	ExpectNeighbours     int    `json:"expect_neighbours"`
	ExpectEvictedCountOf int    `json:"expect_count_of_neighbour_1"`
}

type meshLimitTimeline struct {
	Name           string          `json:"name"`
	PerNeighbour   int             `json:"per_neighbour"`
	Total          int             `json:"total"`
	ConstrainedPct int             `json:"constrained_pct"`
	Table          int             `json:"table"`
	Steps          []meshLimitStep `json:"steps"`
}

type meshComposedCase struct {
	Name          string       `json:"name"`
	Envelope      meshEnvelope `json:"envelope"`
	PayloadHex    string       `json:"payload_hex"`
	NowSec        int64        `json:"now_sec"`
	Mine          bool         `json:"mine"`
	Seen          bool         `json:"seen"`
	Neighbour     int          `json:"neighbour"`
	Load          string       `json:"load"`
	ExpectVerdict string       `json:"expect_verdict"`
	ExpectHops    int          `json:"expect_forward_hops"`
	ExpectTotal   int          `json:"expect_total"`
}

// meshLimitsFile is the emitted transport/mesh_limits.json.
type meshLimitsFile struct {
	fileMeta
	Register struct {
		WindowSec      int `json:"window_sec"`
		PerNeighbour   int `json:"per_neighbour"`
		Total          int `json:"total"`
		ConstrainedPct int `json:"constrained_pct"`
		Table          int `json:"table"`
	} `json:"register"`
	Timelines []meshLimitTimeline `json:"timelines"`
	// Composed shares one limiter (per neighbour 1, total 10) across its cases, in order.
	Composed []meshComposedCase `json:"composed"`
}

func (f *meshLimitsFile) implementsIDs() []string { return f.Implements }

// a step the generator will run; the expectations are filled from the reference.
type limitStepSpec struct {
	now       int64
	neighbour int
	load      transport.MeshLoad
}

type limitTimelineSpec struct {
	name                   string
	per, total, pct, table int
	steps                  []limitStepSpec
}

func meshLimitNeighbour(i int) transport.MeshNeighbour {
	var n transport.MeshNeighbour
	n[0] = byte(i)
	return n
}

func buildMeshLimitVectors(constantsHash string) (*meshLimitsFile, error) {
	file := &meshLimitsFile{fileMeta: fileMeta{
		SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
		Implements:    []string{"SRS-MSH-010", "SRS-MSH-004", "SRS-NFR-ENV-007", "TRS-ENV-006", "TRS-TRN-013"},
		KeyProvenance: KeyProvenance,
		Notes: "WP-06 S5b, the CR-014 relay limits. register: the limiter's register values; a consumer " +
			"asserts them against its generated constants. timelines: a limiter built with the given limits " +
			"is stepped in order; each step gives the receiver's clock (now_sec), the neighbour the envelope " +
			"came from (an integer in byte 0 of an otherwise zero 32-byte identity), the phone's load (normal, " +
			"constrained, paused) and expects the outcome (admitted, refused_paused, refused_neighbour, " +
			"refused_total) and, after the step, the phone's total this window, that neighbour's count, how " +
			"many neighbours are remembered, and neighbour 1's count (0 once evicted). Rules, in order: window " +
			"= floor(now_sec / MESH_RELAY_WINDOW_SEC), 0 for negative time; a higher window resets every count, " +
			"a lower one changes nothing; paused refuses and touches nothing; under constrained both limits are " +
			"floor(limit * MESH_RELAY_CONSTRAINED_PCT / 100), never below 1; a neighbour at its share is " +
			"refused_neighbour before the total is looked at; the total at its limit is refused_total; an " +
			"admit counts for the neighbour and the phone, and a new neighbour entering a full table evicts " +
			"the one admitted least recently (ties by admission order). composed: one limiter (per neighbour 1, " +
			"total 10) shared across the cases in order; the relay step runs the mesh_relay checks and then, " +
			"only for a forward, the limiter: a refused forward is drop_limited with no hops; deliveries and " +
			"every other verdict are never limited and never counted.",
	}}
	file.Register.WindowSec = lumosconstants.MeshRelayWindowSecDefault
	file.Register.PerNeighbour = lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	file.Register.Total = lumosconstants.MeshRelayTotalPerWindowDefault
	file.Register.ConstrainedPct = lumosconstants.MeshRelayConstrainedPCTDefault
	file.Register.Table = lumosconstants.MeshRelayNeighbourTableDefault
	for _, spec := range meshLimitTimelines() {
		file.Timelines = append(file.Timelines, runLimitTimeline(spec))
	}
	composed, err := meshComposedCases()
	if err != nil {
		return nil, err
	}
	file.Composed = composed
	return file, nil
}

func runLimitTimeline(spec limitTimelineSpec) meshLimitTimeline {
	l := transport.NewMeshLimiterWith(spec.per, spec.total, spec.pct, spec.table)
	out := meshLimitTimeline{Name: spec.name, PerNeighbour: spec.per, Total: spec.total, ConstrainedPct: spec.pct, Table: spec.table}
	for _, s := range spec.steps {
		got := l.Step(meshLimitNeighbour(s.neighbour), s.now, s.load)
		out.Steps = append(out.Steps, meshLimitStep{
			NowSec: s.now, Neighbour: s.neighbour, Load: s.load.String(), Expect: string(got),
			ExpectTotal: l.Total(), ExpectNeighbourCount: l.CountOf(meshLimitNeighbour(s.neighbour)),
			ExpectNeighbours: l.Neighbours(), ExpectEvictedCountOf: l.CountOf(meshLimitNeighbour(1)),
		})
	}
	return out
}

func repeatSteps(n int, now int64, neighbour int, load transport.MeshLoad) []limitStepSpec {
	steps := make([]limitStepSpec, n)
	for i := range steps {
		steps[i] = limitStepSpec{now: now, neighbour: neighbour, load: load}
	}
	return steps
}

func meshLimitTimelines() []limitTimelineSpec {
	const T = meshVectorNow // divisible by MESH_RELAY_WINDOW_SEC
	window := int64(lumosconstants.MeshRelayWindowSecDefault)
	normal, constrained, paused := transport.MeshLoadNormal, transport.MeshLoadConstrained, transport.MeshLoadPaused
	registerPer := lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	return []limitTimelineSpec{
		{name: "the per-neighbour share at the register's values, then another neighbour",
			per: registerPer, total: lumosconstants.MeshRelayTotalPerWindowDefault,
			pct: lumosconstants.MeshRelayConstrainedPCTDefault, table: lumosconstants.MeshRelayNeighbourTableDefault,
			steps: append(repeatSteps(registerPer+1, T, 1, normal), limitStepSpec{now: T, neighbour: 2, load: normal})},
		{name: "the window resets every count; the last second of a window does not", per: 2, total: 10, pct: 50, table: 8,
			steps: []limitStepSpec{{T, 1, normal}, {T + 10, 1, normal}, {T + window - 1, 1, normal}, {T + window, 1, normal}, {T + window, 1, normal}}},
		{name: "the total is shared and the specific reason wins", per: 3, total: 5, pct: 50, table: 8,
			steps: []limitStepSpec{{T, 1, normal}, {T, 1, normal}, {T, 1, normal}, {T, 2, normal}, {T, 2, normal}, {T, 2, normal}, {T, 3, normal}, {T, 1, normal}}},
		{name: "constrained halves both limits; counts persist when the load lifts", per: 4, total: 6, pct: 50, table: 8,
			steps: []limitStepSpec{{T, 1, constrained}, {T, 1, constrained}, {T, 1, constrained}, {T, 2, constrained}, {T, 2, constrained}, {T, 2, normal}}},
		{name: "the constrained share never falls below one", per: 5, total: 5, pct: 10, table: 8,
			steps: []limitStepSpec{{T, 1, constrained}, {T, 1, constrained}}},
		{name: "paused refuses everything and counts nothing", per: 5, total: 5, pct: 50, table: 8,
			steps: []limitStepSpec{{T, 1, normal}, {T, 1, paused}, {T, 2, paused}, {T, 2, normal}}},
		{name: "a full table evicts the neighbour admitted least recently", per: 5, total: 50, pct: 50, table: 2,
			steps: []limitStepSpec{{T, 1, normal}, {T, 2, normal}, {T, 1, normal}, {T, 3, normal}, {T, 2, normal}}},
		{name: "eviction ties break by admission order", per: 5, total: 50, pct: 50, table: 3,
			steps: []limitStepSpec{{T, 1, normal}, {T, 2, normal}, {T, 3, normal}, {T, 4, normal}, {T, 5, normal}}},
		{name: "a clock going backwards refunds nothing", per: 1, total: 10, pct: 50, table: 8,
			steps: []limitStepSpec{{T + 30, 1, normal}, {T, 1, normal}, {T - window, 1, normal}, {T + window, 1, normal}}},
		{name: "negative time is window zero", per: 1, total: 10, pct: 50, table: 8,
			steps: []limitStepSpec{{-5, 1, normal}, {0, 1, normal}, {window - 1, 1, normal}, {window, 1, normal}}},
	}
}

func meshComposedCases() ([]meshComposedCase, error) {
	original, encoded, err := meshVectorOriginal(nil)
	if err != nil {
		return nil, err
	}
	env := transport.MeshWrap(&original)
	bad := env
	bad.Type = lumosconstants.MessageClassStoreForward
	l := transport.NewMeshLimiterWith(1, 10, 50, 8)
	specs := []struct {
		name      string
		env       wire.Header
		mine      bool
		seen      bool
		neighbour int
		load      transport.MeshLoad
	}{
		{"a forward within the share goes on with one hop fewer", env, false, false, 1, transport.MeshLoadNormal},
		{"the same neighbour's next forward is drop_limited", env, false, false, 1, transport.MeshLoadNormal},
		{"a forward while paused is drop_limited", env, false, false, 2, transport.MeshLoadPaused},
		{"a delivery while paused is delivered", env, true, false, 2, transport.MeshLoadPaused},
		{"a delivery past the share is delivered", env, true, false, 1, transport.MeshLoadNormal},
		{"an envelope seen before keeps its own reason", env, false, true, 2, transport.MeshLoadNormal},
		{"a malformed envelope while paused keeps its own reason", bad, false, false, 2, transport.MeshLoadPaused},
		{"another neighbour's first forward goes on", env, false, false, 2, transport.MeshLoadNormal},
	}
	var out []meshComposedCase
	for _, s := range specs {
		view := transport.MeshView{
			Mine: func([16]byte) (bool, bool) { return s.mine, false },
			Seen: func(transport.DedupKey) bool { return s.seen },
		}
		d := transport.MeshRelayStep(&s.env, encoded, meshVectorNow, view, l, meshLimitNeighbour(s.neighbour), s.load)
		out = append(out, meshComposedCase{
			Name: s.name, Envelope: meshEnvelopeOf(&s.env), PayloadHex: hex.EncodeToString(encoded), NowSec: meshVectorNow,
			Mine: s.mine, Seen: s.seen, Neighbour: s.neighbour, Load: s.load.String(),
			ExpectVerdict: string(d.Verdict), ExpectHops: int(d.ForwardHops), ExpectTotal: l.Total(),
		})
	}
	if l.Total() != 2 {
		return nil, fmt.Errorf("mesh limits: the composed cases should count exactly two forwards, counted %d", l.Total())
	}
	return out, nil
}

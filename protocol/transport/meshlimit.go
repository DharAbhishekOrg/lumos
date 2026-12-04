// Lumos - protocol/transport / The relay limits: how much a phone forwards for each neighbour and in all, per window (SRS-MSH-010, CR-014).
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-010, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, SRS-SAF-002
// ADRs: ADR-017
// Threading: confined (one owner; not safe for concurrent use)
// Notes: WP-06 S5b. MeshCheck says whether an envelope may be forwarded;
// the limiter says whether this phone will spend its radio on it now. Counts
// are kept per fixed window (floor of unix seconds / MESH_RELAY_WINDOW_SEC),
// per neighbour (the keyed link the envelope arrived over) and in all; a
// higher window resets every count, a clock that goes backwards refunds
// nothing. Under load the limits shrink to MESH_RELAY_CONSTRAINED_PCT of
// themselves (never below one), and a paused phone forwards nothing: the
// staged degradation of SRS-NFR-ENV-007, taken as an input here and wired
// to the OS in S7/S8. The neighbour table is bounded by
// MESH_RELAY_NEIGHBOUR_TABLE; the least recently admitted neighbour goes
// first, ties by admission order, so Java and Swift evict the same one. A
// refusal changes nothing, so a refusal reason and every count replay
// identically on three platforms (the mesh_limits vector family).
// Deliveries to this phone are never limited: MeshRelayStep consults the
// limiter only for a forward. A limited forward is not admitted to dedup -
// the limit is on this phone's radio this window, not on the message - and
// bounds what a dishonest neighbour can make an honest phone do (threat
// model RR-8, ADR-017 ruling 2 of 2026-12-02).

package transport

import (
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// MeshLoad is the phone's state, as the platform reports it (S7/S8 wiring).
type MeshLoad uint8

// The loads, in order of how little the phone will do for others.
const (
	// MeshLoadNormal: the register's limits apply.
	MeshLoadNormal MeshLoad = iota
	// MeshLoadConstrained: low battery or heat; MESH_RELAY_CONSTRAINED_PCT of the limits apply.
	MeshLoadConstrained
	// MeshLoadPaused: mesh is paused (the person's switch, or the second stage of degradation); nothing is forwarded.
	MeshLoadPaused
)

// MeshLoadOf parses a load's wire name, as the vectors spell it.
func MeshLoadOf(name string) (MeshLoad, bool) {
	switch name {
	case "normal":
		return MeshLoadNormal, true
	case "constrained":
		return MeshLoadConstrained, true
	case "paused":
		return MeshLoadPaused, true
	}
	return MeshLoadNormal, false
}

// String is the load's wire name.
func (l MeshLoad) String() string {
	switch l {
	case MeshLoadConstrained:
		return "constrained"
	case MeshLoadPaused:
		return "paused"
	default:
		return "normal"
	}
}

// MeshNeighbour identifies the keyed link an envelope arrived over: the
// neighbour's authenticated identity key.
type MeshNeighbour [32]byte

// MeshLimitOutcome is the limiter's answer to one forward.
type MeshLimitOutcome string

// Outcomes, in the order the checks run.
const (
	MeshLimitAdmitted         MeshLimitOutcome = "admitted"          // counted; forward it
	MeshLimitRefusedPaused    MeshLimitOutcome = "refused_paused"    // mesh is paused on this phone
	MeshLimitRefusedNeighbour MeshLimitOutcome = "refused_neighbour" // this neighbour had its share this window
	MeshLimitRefusedTotal     MeshLimitOutcome = "refused_total"     // this phone forwarded its total this window
)

type meshSeen struct {
	count int
	tick  uint64
}

// MeshLimiter is one phone's forwarding budget, per neighbour and in all.
type MeshLimiter struct {
	perNeighbour int
	total        int
	pct          int
	table        int
	window       int64
	tick         uint64
	totalCount   int
	seen         map[MeshNeighbour]*meshSeen
}

// NewMeshLimiter uses the register's values, refusing a register outside its own bounds.
func NewMeshLimiter() (*MeshLimiter, error) {
	per := lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	if per < lumosconstants.MeshRelayPerNeighbourPerWindowMin || per > lumosconstants.MeshRelayPerNeighbourPerWindowMax {
		return nil, fmt.Errorf("mesh: per-neighbour limit outside register bounds")
	}
	total := lumosconstants.MeshRelayTotalPerWindowDefault
	if total < lumosconstants.MeshRelayTotalPerWindowMin || total > lumosconstants.MeshRelayTotalPerWindowMax {
		return nil, fmt.Errorf("mesh: total limit outside register bounds")
	}
	pct := lumosconstants.MeshRelayConstrainedPCTDefault
	if pct < lumosconstants.MeshRelayConstrainedPCTMin || pct > lumosconstants.MeshRelayConstrainedPCTMax {
		return nil, fmt.Errorf("mesh: constrained share outside register bounds")
	}
	table := lumosconstants.MeshRelayNeighbourTableDefault
	if table < lumosconstants.MeshRelayNeighbourTableMin || table > lumosconstants.MeshRelayNeighbourTableMax {
		return nil, fmt.Errorf("mesh: neighbour table outside register bounds")
	}
	return NewMeshLimiterWith(per, total, pct, table), nil
}

// NewMeshLimiterWith is NewMeshLimiter with explicit limits, for tests and vectors.
func NewMeshLimiterWith(perNeighbour, total, constrainedPct, table int) *MeshLimiter {
	return &MeshLimiter{
		perNeighbour: perNeighbour, total: total, pct: constrainedPct, table: table,
		seen: map[MeshNeighbour]*meshSeen{},
	}
}

// MeshLimitWindow is the relay-limit window a time falls in: floor(unix seconds / MESH_RELAY_WINDOW_SEC).
func MeshLimitWindow(nowSec int64) int64 {
	if nowSec < 0 {
		return 0
	}
	return nowSec / lumosconstants.MeshRelayWindowSecDefault
}

// Total is how many forwards this window has counted.
func (l *MeshLimiter) Total() int { return l.totalCount }

// Neighbours is how many neighbours are remembered.
func (l *MeshLimiter) Neighbours() int { return len(l.seen) }

// CountOf is one neighbour's forwards this window; 0 when not remembered.
func (l *MeshLimiter) CountOf(n MeshNeighbour) int {
	if s, ok := l.seen[n]; ok {
		return s.count
	}
	return 0
}

// Step asks whether one forward for a neighbour may go now, and counts it
// when it may. The checks run in a fixed order: the window, paused, the
// neighbour's share, the phone's total. A refusal changes nothing.
func (l *MeshLimiter) Step(n MeshNeighbour, nowSec int64, load MeshLoad) MeshLimitOutcome {
	if w := MeshLimitWindow(nowSec); w > l.window {
		l.window = w
		l.totalCount = 0
		l.seen = map[MeshNeighbour]*meshSeen{}
	}
	if load == MeshLoadPaused {
		return MeshLimitRefusedPaused
	}
	per, total := l.limits(load)
	if s, ok := l.seen[n]; ok && s.count >= per {
		return MeshLimitRefusedNeighbour
	}
	if l.totalCount >= total {
		return MeshLimitRefusedTotal
	}
	l.admit(n)
	return MeshLimitAdmitted
}

// limits are the per-neighbour and total limits under a load.
func (l *MeshLimiter) limits(load MeshLoad) (per, total int) {
	if load != MeshLoadConstrained {
		return l.perNeighbour, l.total
	}
	return constrained(l.perNeighbour, l.pct), constrained(l.total, l.pct)
}

// constrained is floor(limit * pct / 100), never below one.
func constrained(limit, pct int) int {
	scaled := limit * pct / 100 // lumoslint:allow-literal - the percentage denominator, not a register value
	if scaled < 1 {
		return 1
	}
	return scaled
}

// admit counts one forward for a neighbour, making room in the table first.
func (l *MeshLimiter) admit(n MeshNeighbour) {
	l.tick++
	l.totalCount++
	if s, ok := l.seen[n]; ok {
		s.count++
		s.tick = l.tick
		return
	}
	if len(l.seen) >= l.table {
		l.evictOldest()
	}
	l.seen[n] = &meshSeen{count: 1, tick: l.tick}
}

// evictOldest forgets the neighbour admitted least recently (the smallest
// tick; ticks are unique, so the choice is deterministic).
func (l *MeshLimiter) evictOldest() {
	var oldest MeshNeighbour
	var oldestTick uint64
	first := true
	for n, s := range l.seen {
		if first || s.tick < oldestTick {
			oldest, oldestTick, first = n, s.tick, false
		}
	}
	delete(l.seen, oldest)
}

// MeshRelayStep runs the ADR-017 relay rules and then, for a forward only,
// this phone's relay limits: a forward the limiter refuses becomes
// MeshDropLimited with no hops to pass on. Deliveries and every other
// verdict are returned as MeshCheck gave them, and the limiter is not asked.
func MeshRelayStep(
	envelope *wire.Header, payload []byte, nowSec int64, view MeshView,
	limiter *MeshLimiter, neighbour MeshNeighbour, load MeshLoad,
) MeshDecision {
	d := MeshCheck(envelope, payload, nowSec, view)
	if d.Verdict != MeshForward {
		return d
	}
	if limiter.Step(neighbour, nowSec, load) != MeshLimitAdmitted {
		return MeshDecision{Verdict: MeshDropLimited, Original: d.Original}
	}
	return d
}

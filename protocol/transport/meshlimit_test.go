// Lumos - protocol/transport / Tests: the relay limits count, refuse and reset exactly as CR-014 says.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-010, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, SRS-SAF-002
// ADRs: ADR-017
// Threading: test-only
// Notes: Every rule of MeshLimiter.Step in its fixed order - the window,
// paused, the neighbour's share, the phone's total - plus eviction at the
// table cap, the constrained share and its floor, time going backwards, the
// register bounds check, and the composed step: a forward past the limit is
// drop_limited, a delivery never is, and an earlier drop keeps its reason.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

func neighbour(i byte) MeshNeighbour {
	var n MeshNeighbour
	n[0] = i
	return n
}

func TestTheRegisterLimiterIsInsideItsBoundsAndCountsOnlyAdmits(t *testing.T) {
	l, err := NewMeshLimiter()
	if err != nil {
		t.Fatal(err)
	}
	per := lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	for i := 0; i < per; i++ {
		if got := l.Step(neighbour(1), meshNow, MeshLoadNormal); got != MeshLimitAdmitted {
			t.Fatalf("forward %d: %s", i+1, got)
		}
	}
	if got := l.Step(neighbour(1), meshNow, MeshLoadNormal); got != MeshLimitRefusedNeighbour {
		t.Fatalf("one over the per-neighbour limit: %s", got)
	}
	if l.CountOf(neighbour(1)) != per || l.Total() != per || l.Neighbours() != 1 {
		t.Fatalf("a refusal counts nothing: count %d total %d neighbours %d", l.CountOf(neighbour(1)), l.Total(), l.Neighbours())
	}
	if got := l.Step(neighbour(2), meshNow, MeshLoadNormal); got != MeshLimitAdmitted {
		t.Fatalf("another neighbour has its own share: %s", got)
	}
}

func TestTheWindowResetsEveryCountAndNeverRefunds(t *testing.T) {
	l := NewMeshLimiterWith(2, 10, 50, 8)
	l.Step(neighbour(1), meshNow, MeshLoadNormal)
	l.Step(neighbour(1), meshNow+10, MeshLoadNormal)
	if got := l.Step(neighbour(1), meshNow+lumosconstants.MeshRelayWindowSecDefault-1, MeshLoadNormal); got != MeshLimitRefusedNeighbour {
		t.Fatalf("still the same window: %s", got)
	}
	if got := l.Step(neighbour(1), meshNow-lumosconstants.MeshRelayWindowSecDefault, MeshLoadNormal); got != MeshLimitRefusedNeighbour {
		t.Fatalf("a clock going backwards refunds nothing: %s", got)
	}
	if got := l.Step(neighbour(1), meshNow+lumosconstants.MeshRelayWindowSecDefault, MeshLoadNormal); got != MeshLimitAdmitted {
		t.Fatalf("the next window starts fresh: %s", got)
	}
	if l.CountOf(neighbour(1)) != 1 || l.Total() != 1 {
		t.Fatalf("after the reset: count %d total %d", l.CountOf(neighbour(1)), l.Total())
	}
	if MeshLimitWindow(-5) != 0 || MeshLimitWindow(0) != 0 || MeshLimitWindow(119) != 1 {
		t.Fatal("negative time is window zero; windows are floor(seconds / 60)")
	}
}

func TestTheTotalIsSharedAndTheSpecificReasonWins(t *testing.T) {
	l := NewMeshLimiterWith(3, 5, 50, 8)
	for i := 0; i < 3; i++ {
		l.Step(neighbour(1), meshNow, MeshLoadNormal)
	}
	l.Step(neighbour(2), meshNow, MeshLoadNormal)
	l.Step(neighbour(2), meshNow, MeshLoadNormal)
	if got := l.Step(neighbour(2), meshNow, MeshLoadNormal); got != MeshLimitRefusedTotal {
		t.Fatalf("the phone's total is spent: %s", got)
	}
	if got := l.Step(neighbour(3), meshNow, MeshLoadNormal); got != MeshLimitRefusedTotal {
		t.Fatalf("a new neighbour cannot get past the total: %s", got)
	}
	if got := l.Step(neighbour(1), meshNow, MeshLoadNormal); got != MeshLimitRefusedNeighbour {
		t.Fatalf("a neighbour at its own share is refused for that reason first: %s", got)
	}
	if l.Total() != 5 || l.Neighbours() != 2 {
		t.Fatalf("total %d neighbours %d", l.Total(), l.Neighbours())
	}
}

func TestConstrainedHalvesBothLimitsAndPausedForwardsNothing(t *testing.T) {
	l := NewMeshLimiterWith(4, 6, 50, 8)
	l.Step(neighbour(1), meshNow, MeshLoadConstrained)
	l.Step(neighbour(1), meshNow, MeshLoadConstrained)
	if got := l.Step(neighbour(1), meshNow, MeshLoadConstrained); got != MeshLimitRefusedNeighbour {
		t.Fatalf("half of 4 is 2: %s", got)
	}
	l.Step(neighbour(2), meshNow, MeshLoadConstrained)
	if got := l.Step(neighbour(2), meshNow, MeshLoadConstrained); got != MeshLimitRefusedTotal {
		t.Fatalf("half of 6 is 3: %s", got)
	}
	if got := l.Step(neighbour(2), meshNow, MeshLoadNormal); got != MeshLimitAdmitted {
		t.Fatalf("the limits are judged per step; counts persist: %s", got)
	}
	if got := l.Step(neighbour(3), meshNow, MeshLoadPaused); got != MeshLimitRefusedPaused {
		t.Fatalf("paused: %s", got)
	}
	if l.Neighbours() != 2 || l.Total() != 4 {
		t.Fatalf("paused counts nothing: neighbours %d total %d", l.Neighbours(), l.Total())
	}
	tiny := NewMeshLimiterWith(5, 5, 10, 8)
	if got := tiny.Step(neighbour(1), meshNow, MeshLoadConstrained); got != MeshLimitAdmitted {
		t.Fatalf("the constrained share never falls below one: %s", got)
	}
	if got := tiny.Step(neighbour(1), meshNow, MeshLoadConstrained); got != MeshLimitRefusedNeighbour {
		t.Fatalf("floor of 5 * 10 / 100 is 0, raised to 1: %s", got)
	}
}

func TestTheTableEvictsTheLeastRecentlyAdmittedNeighbour(t *testing.T) {
	l := NewMeshLimiterWith(5, 50, 50, 2)
	l.Step(neighbour(1), meshNow, MeshLoadNormal)
	l.Step(neighbour(2), meshNow, MeshLoadNormal)
	l.Step(neighbour(1), meshNow, MeshLoadNormal) // 1 is now the more recent
	l.Step(neighbour(3), meshNow, MeshLoadNormal) // evicts 2
	if l.Neighbours() != 2 || l.CountOf(neighbour(2)) != 0 || l.CountOf(neighbour(1)) != 2 {
		t.Fatalf("neighbours %d, 2 has %d, 1 has %d", l.Neighbours(), l.CountOf(neighbour(2)), l.CountOf(neighbour(1)))
	}
	l.Step(neighbour(2), meshNow, MeshLoadNormal) // 2 returns fresh, evicting 1 (admitted before 3)
	if l.CountOf(neighbour(2)) != 1 || l.CountOf(neighbour(1)) != 0 || l.CountOf(neighbour(3)) != 1 {
		t.Fatalf("2 has %d, 1 has %d, 3 has %d", l.CountOf(neighbour(2)), l.CountOf(neighbour(1)), l.CountOf(neighbour(3)))
	}
	if l.Total() != 5 {
		t.Fatalf("eviction forgets a neighbour, never the phone's total: %d", l.Total())
	}
}

func TestOnlyAForwardIsLimitedAndAnEarlierDropKeepsItsReason(t *testing.T) {
	never := func(DedupKey) bool { return false }
	notMine := func([16]byte) (bool, bool) { return false, false }
	isMine := func([16]byte) (bool, bool) { return true, false }
	original, payload := meshOriginal(t, nil)
	env := MeshWrap(&original)
	l := NewMeshLimiterWith(1, 10, 50, 8)
	view := MeshView{Mine: notMine, Seen: never}
	if d := MeshRelayStep(&env, payload, meshNow, view, l, neighbour(1), MeshLoadNormal); d.Verdict != MeshForward || d.ForwardHops != 2 {
		t.Fatalf("first forward: %s/%d", d.Verdict, d.ForwardHops)
	}
	if d := MeshRelayStep(&env, payload, meshNow, view, l, neighbour(1), MeshLoadNormal); d.Verdict != MeshDropLimited || d.ForwardHops != 0 || d.Original == nil {
		t.Fatalf("second forward: %s/%d", d.Verdict, d.ForwardHops)
	}
	if d := MeshRelayStep(&env, payload, meshNow, MeshView{Mine: isMine, Seen: never}, l, neighbour(1), MeshLoadPaused); d.Verdict != MeshDeliver {
		t.Fatalf("a delivery is never limited, paused or not: %s", d.Verdict)
	}
	if d := MeshRelayStep(&env, payload, meshNow, MeshView{Mine: notMine, Seen: func(DedupKey) bool { return true }}, l, neighbour(2), MeshLoadNormal); d.Verdict != MeshDropSeen {
		t.Fatalf("an earlier drop keeps its reason: %s", d.Verdict)
	}
	bad := wire.Header{Type: lumosconstants.MessageClassStoreForward}
	if d := MeshRelayStep(&bad, payload, meshNow, view, l, neighbour(2), MeshLoadPaused); d.Verdict != MeshDropMalformed {
		t.Fatalf("malformed while paused is still malformed: %s", d.Verdict)
	}
	if l.Total() != 1 || l.Neighbours() != 1 {
		t.Fatalf("only the admitted forward was counted: total %d neighbours %d", l.Total(), l.Neighbours())
	}
	if got, ok := MeshLoadOf("constrained"); !ok || got != MeshLoadConstrained || got.String() != "constrained" {
		t.Fatal("load names round-trip")
	}
	if _, ok := MeshLoadOf("sleepy"); ok {
		t.Fatal("an unknown load name is refused")
	}
}

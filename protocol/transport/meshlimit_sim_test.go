// Lumos - protocol/transport / Simulation: the relay limits bound what a flooding neighbour can make an honest phone do.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-010, SRS-SAF-002, SRS-NFR-ENV-007, TRS-ENV-006
// ADRs: ADR-017
// Threading: test-only
// Notes: The RR-8 amplifier, measured over the same sealed loopback links as
// mesh_sim_test.go: a neighbour that invents fifty distinct messages in one
// window gets exactly the register's per-neighbour share forwarded by an
// honest phone and nothing more; two neighbours together never exceed the
// phone's total; a constrained phone forwards half; a paused phone still
// receives its own messages and forwards none; and the next window restores
// the budget. Message ids differ per body, so dedup never hides the limit.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

// flood sends n distinct texts from one phone toward a match nobody near can reach.
func flood(t *testing.T, air *simAir, from *simPhone, to string, n int, first byte) {
	t.Helper()
	for i := 0; i < n; i++ {
		air.send(t, from, to, []byte{first + byte(i)}, 3)
	}
	air.run(t)
}

func TestAFloodingNeighbourIsForwardedAtMostThePerNeighbourCapPerWindow(t *testing.T) {
	// a - b - c, a matched to z, who is nowhere near: every text is a forward for b and c.
	air, p := line(t, 3)
	z := air.phone(t, "z", 9)
	air.match(t, p[0], z)
	flood(t, air, p[0], "z", 50, 0)
	per := lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	if p[1].relayed != per || p[1].limited != 50-per {
		t.Fatalf("b relayed %d and limited %d: the per-neighbour share is %d", p[1].relayed, p[1].limited, per)
	}
	if p[2].relayed != per || p[2].limited != 0 || len(p[2].delivered) != 0 {
		t.Fatalf("c saw only what b forwarded: relayed %d limited %d delivered %d", p[2].relayed, p[2].limited, len(p[2].delivered))
	}
}

func TestTwoNeighboursShareOnePhonesTotalCap(t *testing.T) {
	// a1 - b - c and a2 - b: b forwards for two neighbours against one total.
	air, p := line(t, 3)
	a2 := air.phone(t, "d", 4)
	air.connect(a2, p[1], 40)
	z := air.phone(t, "z", 9)
	air.match(t, p[0], z)
	air.match(t, a2, z)
	p[1].limiter = NewMeshLimiterWith(20, 30, 50, lumosconstants.MeshRelayNeighbourTableDefault)
	flood(t, air, p[0], "z", 25, 0)
	flood(t, air, a2, "z", 25, 100)
	if p[1].relayed != 30 || p[1].limited != 20 {
		t.Fatalf("b relayed %d and limited %d: 20 for the first neighbour, then 10 more before the total of 30", p[1].relayed, p[1].limited)
	}
}

func TestAConstrainedPhoneForwardsHalf(t *testing.T) {
	air, p := line(t, 3)
	z := air.phone(t, "z", 9)
	air.match(t, p[0], z)
	p[1].load = MeshLoadConstrained
	flood(t, air, p[0], "z", 50, 0)
	half := lumosconstants.MeshRelayPerNeighbourPerWindowDefault * lumosconstants.MeshRelayConstrainedPCTDefault / 100
	if p[1].relayed != half || p[1].limited != 50-half {
		t.Fatalf("constrained b relayed %d and limited %d: the share is %d", p[1].relayed, p[1].limited, half)
	}
}

func TestAPausedPhoneDeliversButNeverForwards(t *testing.T) {
	// a - b - c, a matched to c: c receives even while paused; a paused b forwards nothing.
	air, p := line(t, 3)
	p[2].load = MeshLoadPaused
	air.send(t, p[0], "c", []byte("x"), 3)
	air.run(t)
	if len(p[2].delivered) != 1 || p[1].relayed != 1 {
		t.Fatalf("paused c delivered %d (b relayed %d): a delivery is never limited", len(p[2].delivered), p[1].relayed)
	}
	air, p = line(t, 3)
	p[1].load = MeshLoadPaused
	air.send(t, p[0], "c", []byte("y"), 3)
	air.run(t)
	if p[1].relayed != 0 || p[1].limited != 1 || len(p[2].delivered) != 0 {
		t.Fatalf("paused b relayed %d limited %d, c delivered %d", p[1].relayed, p[1].limited, len(p[2].delivered))
	}
}

func TestTheNextWindowRestoresTheBudget(t *testing.T) {
	air, p := line(t, 3)
	z := air.phone(t, "z", 9)
	air.match(t, p[0], z)
	per := lumosconstants.MeshRelayPerNeighbourPerWindowDefault
	flood(t, air, p[0], "z", per+1, 0)
	if p[1].relayed != per || p[1].limited != 1 {
		t.Fatalf("this window: relayed %d limited %d", p[1].relayed, p[1].limited)
	}
	air.nowSec += lumosconstants.MeshRelayWindowSecDefault
	flood(t, air, p[0], "z", 1, 200)
	if p[1].relayed != per+1 || p[1].limited != 1 {
		t.Fatalf("next window: relayed %d limited %d", p[1].relayed, p[1].limited)
	}
}

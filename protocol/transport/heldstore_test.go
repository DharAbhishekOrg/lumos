// Lumos - protocol/transport / Tests: the held store keeps, refuses, acks, sweeps and offers exactly as CR-015 says.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, SRS-NFR-ENV-007, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017
// Threading: test-only
// Notes: Every rule of HeldStore.Hold in its fixed order - delivery and
// drops untouched, paused, duplicate, the tag's envelope quota, the tag's
// byte quota, the tag cap evicting the least recently touched tag - then the
// ack (deleted, no match, unknown), the sweep at the deadline plus the skew,
// offers gated by the relay limits and empty while paused, and the register
// bounds check.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

var holdNobody = MeshView{Mine: func([16]byte) (bool, bool) { return false, false }, Seen: func(DedupKey) bool { return false }}

// heldHold is a fresh hold for tag byte t and message byte m, committed to secret.
func heldHold(t *testing.T, tag, id byte, secret [32]byte) (wire.Header, []byte, wire.Header) {
	t.Helper()
	return holdOf(t, func(h *wire.Header) {
		h.SessionID[0] = tag
		h.MessageID[0] = id
	}, MeshCommitment(secret))
}

func keep(t *testing.T, s *HeldStore, tag, id byte, from byte, want HoldVerdict) {
	t.Helper()
	env, payload, _ := heldHold(t, tag, id, [32]byte{tag, id})
	if got := s.Hold(&env, payload, meshNow, holdNobody, neighbour(from), MeshLoadNormal); got.Verdict != want {
		t.Fatalf("hold tag %d id %d: got %s, want %s", tag, id, got.Verdict, want)
	}
}

func TestTheRegisterStoreIsInsideItsBoundsAndKeepsAFreshHold(t *testing.T) {
	s, err := NewHeldStore()
	if err != nil {
		t.Fatal(err)
	}
	env, payload, original := heldHold(t, 1, 1, [32]byte{1})
	d := s.Hold(&env, payload, meshNow, holdNobody, neighbour(1), MeshLoadNormal)
	if d.Verdict != HoldHeld || s.Envelopes() != 1 || s.Bytes() != len(payload) || s.Tags() != 1 ||
		s.CountOf(original.SessionID) != 1 || s.BytesOf(original.SessionID) != len(payload) {
		t.Fatalf("held: %s envelopes %d bytes %d tags %d", d.Verdict, s.Envelopes(), s.Bytes(), s.Tags())
	}
	if got := s.Hold(&env, payload, meshNow, holdNobody, neighbour(1), MeshLoadNormal); got.Verdict != HoldDuplicate || s.Envelopes() != 1 {
		t.Fatalf("the same hold again: %s", got.Verdict)
	}
	mine := MeshView{Mine: func([16]byte) (bool, bool) { return true, false }}
	if got := s.Hold(&env, payload, meshNow, mine, neighbour(1), MeshLoadNormal); got.Verdict != HoldDeliver || s.Envelopes() != 1 {
		t.Fatal("a delivery is returned as the checks gave it and nothing is stored")
	}
	released := env
	released.HopLimit = HoldHopReleased
	if got := s.Hold(&released, payload, meshNow, holdNobody, neighbour(1), MeshLoadNormal); got.Verdict != HoldDropSpent {
		t.Fatal("a released copy is never a second hold")
	}
}

func TestQuotasAreCountedPerTagAndARefusalChangesNothing(t *testing.T) {
	s := NewHeldStoreWith(2, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 8)
	keep(t, s, 1, 1, 1, HoldHeld)
	keep(t, s, 1, 2, 1, HoldHeld)
	keep(t, s, 1, 3, 1, HoldRefusedQuotaEnvelopes)
	keep(t, s, 2, 1, 1, HoldHeld)
	if s.Envelopes() != 3 || s.Tags() != 2 {
		t.Fatalf("envelopes %d tags %d: another tag has its own quota", s.Envelopes(), s.Tags())
	}
	_, payload, _ := heldHold(t, 1, 1, [32]byte{})
	tight := NewHeldStoreWith(50, len(payload)*2+1, lumosconstants.StoreForwardTTLSecDefault, 8)
	keep(t, tight, 1, 1, 1, HoldHeld)
	keep(t, tight, 1, 2, 1, HoldHeld)
	keep(t, tight, 1, 3, 1, HoldRefusedQuotaBytes)
	keep(t, tight, 2, 1, 1, HoldHeld)
	if tight.Bytes() != 3*len(payload) {
		t.Fatalf("bytes %d", tight.Bytes())
	}
	paused := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 8)
	env, p, _ := heldHold(t, 1, 1, [32]byte{})
	if got := paused.Hold(&env, p, meshNow, holdNobody, neighbour(1), MeshLoadPaused); got.Verdict != HoldRefusedPaused || paused.Envelopes() != 0 {
		t.Fatal("paused holds nothing new")
	}
	if got := paused.Hold(&env, p, meshNow, holdNobody, neighbour(1), MeshLoadConstrained); got.Verdict != HoldHeld {
		t.Fatal("constrained still holds")
	}
}

func TestTheTagCapEvictsTheTagLeastRecentlyTouched(t *testing.T) {
	s := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 2)
	keep(t, s, 1, 1, 1, HoldHeld)
	keep(t, s, 1, 2, 1, HoldHeld)
	keep(t, s, 2, 1, 1, HoldHeld)
	keep(t, s, 1, 3, 1, HoldHeld) // tag 1 touched again: tag 2 is now the oldest
	keep(t, s, 3, 1, 1, HoldHeld) // a third tag: tag 2 goes
	tag := func(b byte) [16]byte { var x [16]byte; x[0] = b; return x }
	if s.Tags() != 2 || s.CountOf(tag(2)) != 0 || s.CountOf(tag(1)) != 3 || s.CountOf(tag(3)) != 1 || s.Envelopes() != 4 {
		t.Fatalf("tags %d, tag1 %d tag2 %d tag3 %d, envelopes %d", s.Tags(), s.CountOf(tag(1)), s.CountOf(tag(2)), s.CountOf(tag(3)), s.Envelopes())
	}
	// An accepted ack touches its tag: tag 3 becomes the oldest and goes next.
	secret := [32]byte{1, 1}
	_, _, original := heldHold(t, 1, 1, secret)
	if got := s.Ack(original.MessageID, secret, meshNow); got != AckDeleted {
		t.Fatalf("ack: %s", got)
	}
	keep(t, s, 4, 1, 1, HoldHeld)
	if s.CountOf(tag(3)) != 0 || s.CountOf(tag(1)) != 2 || s.CountOf(tag(4)) != 1 {
		t.Fatalf("tag1 %d tag3 %d tag4 %d", s.CountOf(tag(1)), s.CountOf(tag(3)), s.CountOf(tag(4)))
	}
}

func TestAnAckOpensOnlyItsOwnCommitment(t *testing.T) {
	s := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 8)
	keep(t, s, 1, 1, 1, HoldHeld)
	keep(t, s, 2, 1, 1, HoldHeld) // the same message id under another tag, another commitment
	_, _, original := heldHold(t, 1, 1, [32]byte{1, 1})
	if got := s.Ack(original.MessageID, [32]byte{9}, meshNow); got != AckNoMatch || s.Envelopes() != 2 {
		t.Fatalf("a wrong secret: %s, %d held", got, s.Envelopes())
	}
	if got := s.Ack(original.MessageID, [32]byte{1, 1}, meshNow); got != AckDeleted || s.Envelopes() != 1 {
		t.Fatalf("the right secret: %s, %d held", got, s.Envelopes())
	}
	if got := s.Ack(original.MessageID, [32]byte{2, 1}, meshNow); got != AckDeleted || s.Envelopes() != 0 || s.Tags() != 0 {
		t.Fatalf("the other hold's secret: %s, %d held, %d tags", got, s.Envelopes(), s.Tags())
	}
	if got := s.Ack(original.MessageID, [32]byte{1, 1}, meshNow); got != AckUnknown {
		t.Fatalf("nothing left with that id: %s", got)
	}
}

func TestTheSweepDeletesAtTheDeadlinePlusTheSkewAndNotBefore(t *testing.T) {
	s := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 8)
	keep(t, s, 1, 1, 1, HoldHeld)
	keep(t, s, 2, 1, 1, HoldHeld)
	deadline := meshNow + lumosconstants.StoreForwardTTLSecDefault
	skew := int64(lumosconstants.MeshClockSkewSecDefault)
	if s.Sweep(deadline+skew) != 0 || s.Envelopes() != 2 {
		t.Fatal("at the deadline plus the skew everything stays")
	}
	if s.Sweep(deadline+skew+1) != 2 || s.Envelopes() != 0 || s.Tags() != 0 || s.Bytes() != 0 {
		t.Fatal("one second later everything goes")
	}
	short := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecMin, 8)
	keep(t, short, 1, 1, 1, HoldHeld)
	env, payload, _ := heldHold(t, 1, 2, [32]byte{})
	late := meshNow + lumosconstants.StoreForwardTTLSecMin + skew + 1
	if got := short.Hold(&env, payload, late, holdNobody, neighbour(1), MeshLoadNormal); got.Verdict != HoldDropExpired || short.Envelopes() != 1 {
		t.Fatal("a late hold is dropped at the store's own TTL, and a drop touches nothing")
	}
	if short.Sweep(late) != 1 || short.Envelopes() != 0 {
		t.Fatal("the sweep at the store's own TTL")
	}
}

func TestOffersAreForwardsUnderTheRelayLimitsAndNoneWhilePaused(t *testing.T) {
	s := NewHeldStoreWith(50, 1<<20, lumosconstants.StoreForwardTTLSecDefault, 8)
	keep(t, s, 1, 1, 1, HoldHeld)
	keep(t, s, 1, 2, 1, HoldHeld)
	keep(t, s, 2, 1, 2, HoldHeld)
	l := NewMeshLimiterWith(1, 10, 50, 8)
	if got := s.Offer(meshNow, l, MeshLoadPaused); len(got) != 0 || l.Total() != 0 {
		t.Fatal("paused offers nothing and spends nothing")
	}
	got := s.Offer(meshNow, l, MeshLoadNormal)
	if len(got) != 2 || l.Total() != 2 || l.CountOf(neighbour(1)) != 1 || l.CountOf(neighbour(2)) != 1 {
		t.Fatalf("offered %d, total %d: one per source neighbour this window", len(got), l.Total())
	}
	for _, h := range got {
		if h.Header.HopLimit != HoldHopReleased || h.Header.Type != lumosconstants.MessageClassStoreForward {
			t.Fatalf("an offer goes out released: %+v", h.Header)
		}
		if kind, _ := StoreForwardKind(h.Payload); kind != lumosconstants.StoreForwardLayoutKindHold {
			t.Fatal("an offer carries the hold payload as received")
		}
	}
	if got[0].Header.MessageID[0] != 1 || got[1].Header.MessageID[0] != 1 || got[1].Payload[holdPrefixLen+8] != 2 {
		t.Fatal("offers come in admission order: tag 1's first hold, then tag 2's")
	}
	if s.Envelopes() != 3 {
		t.Fatal("an offer releases a copy; the hold stays to its deadline or ack")
	}
	later := s.Offer(meshNow+lumosconstants.MeshRelayWindowSecDefault, l, MeshLoadNormal)
	if len(later) != 2 {
		t.Fatalf("the next window offers again: %d", len(later))
	}
}

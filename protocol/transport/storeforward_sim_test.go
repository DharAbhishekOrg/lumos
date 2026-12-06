// Lumos - protocol/transport / Tests: phones holding a message for a recipient who is away, over sealed loopback links.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017, ADR-015
// Threading: test-only
// Notes: The store-and-forward scenes on the mesh simulation of
// mesh_sim_test.go: a message sent while its recipient is away is held by a
// neighbour, survives past the mesh expiry, is delivered exactly once when
// the recipient appears next to that holder, and the holder deletes it on
// the recipient's ack; a hold past its deadline is gone; a holder refuses
// past the tag's quota; a paused holder keeps nothing new and offers nothing;
// a recipient who blocked the sender refuses the hold; of two holders only
// the one near the recipient sees the ack; a released copy never becomes a
// second hold. Holders see opaque bytes and open nothing.

package transport

import (
	"bytes"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

// awayScene is asha next to bilal, matched to chen who is not around.
func awayScene(t *testing.T) (*simAir, *simPhone, *simPhone, *simPhone) {
	t.Helper()
	air := newAir()
	asha, bilal, chen := air.phone(t, "asha", 1), air.phone(t, "bilal", 2), air.phone(t, "chen", 3)
	air.match(t, asha, chen)
	air.connect(asha, bilal, 10)
	return air, asha, bilal, chen
}

func TestAMessageSentWhileItsRecipientIsAwayIsHeldThenDeliveredOnceAndTheHolderDeletesIt(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	air.sendHeld(t, asha, "chen", []byte("running late, order for me"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if bilal.holds != 1 || bilal.held.Envelopes() != 1 || len(bilal.delivered) != 0 || len(chen.delivered) != 0 {
		t.Fatalf("bilal holds %d (%d stored), delivered %d; chen delivered %d", bilal.holds, bilal.held.Envelopes(), len(bilal.delivered), len(chen.delivered))
	}
	// Long past the mesh expiry: a relayed copy would be dropped now, a held one is still good.
	air.nowSec += lumosconstants.MeshFrameTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 1 || !bytes.Equal(chen.delivered[0], []byte("running late, order for me")) {
		t.Fatalf("chen got %q", chen.delivered)
	}
	if bilal.acked != 1 || bilal.held.Envelopes() != 0 {
		t.Fatalf("bilal deletes on the ack: acked %d, %d still held", bilal.acked, bilal.held.Envelopes())
	}
	air.disconnect(bilal, chen)
	air.linkUp(t, bilal, chen, 30)
	air.run(t)
	if len(chen.delivered) != 1 {
		t.Fatal("nothing left to offer: no second copy")
	}
}

func TestAHoldPastItsDeadlineIsGoneBeforeTheRecipientAppears(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	air.sendHeld(t, asha, "chen", []byte("too late"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	air.nowSec += lumosconstants.StoreForwardTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 0 || bilal.held.Envelopes() != 0 || bilal.acked != 0 {
		t.Fatalf("chen delivered %d, bilal holds %d", len(chen.delivered), bilal.held.Envelopes())
	}
}

func TestAHolderRefusesPastTheTagsQuotaAndStillDeliversWhatItKept(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	bilal.held = NewHeldStoreWith(2, lumosconstants.StoreForwardQuotaBytes, lumosconstants.StoreForwardTTLSecDefault, lumosconstants.StoreForwardTagsMaxDefault)
	for _, body := range []string{"one", "two", "three"} {
		air.sendHeld(t, asha, "chen", []byte(body), lumosconstants.MeshHopDefaultDefault)
	}
	air.run(t)
	if bilal.holds != 2 || bilal.held.Envelopes() != 2 {
		t.Fatalf("bilal holds %d: the third hold of one tag is refused", bilal.holds)
	}
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 2 || bilal.acked != 2 || bilal.held.Envelopes() != 0 {
		t.Fatalf("chen got %d, bilal acked %d, still holds %d", len(chen.delivered), bilal.acked, bilal.held.Envelopes())
	}
}

func TestAPausedHolderKeepsNothingNewAndOffersNothingUntilResumed(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	bilal.load = MeshLoadPaused
	air.sendHeld(t, asha, "chen", []byte("while paused"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if bilal.holds != 0 || bilal.held.Envelopes() != 0 {
		t.Fatal("a paused phone holds nothing new")
	}
	bilal.load = MeshLoadNormal
	air.sendHeld(t, asha, "chen", []byte("after resuming"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if bilal.holds != 1 {
		t.Fatal("resumed, it holds again")
	}
	bilal.load = MeshLoadPaused
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 0 || bilal.held.Envelopes() != 1 {
		t.Fatalf("paused again it offers nothing and keeps what it holds: chen %d, held %d", len(chen.delivered), bilal.held.Envelopes())
	}
	bilal.load = MeshLoadNormal
	air.disconnect(bilal, chen)
	air.linkUp(t, bilal, chen, 30)
	air.run(t)
	if len(chen.delivered) != 1 || !bytes.Equal(chen.delivered[0], []byte("after resuming")) || bilal.held.Envelopes() != 0 {
		t.Fatalf("resumed, the hold is delivered and deleted: chen %q, held %d", chen.delivered, bilal.held.Envelopes())
	}
}

func TestARecipientWhoBlockedTheSenderRefusesTheHoldAndTheHolderKeepsItToTheDeadline(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	chen.blocked["asha"] = true
	air.sendHeld(t, asha, "chen", []byte("hello?"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 0 || bilal.acked != 0 || bilal.held.Envelopes() != 1 {
		t.Fatalf("chen %d, bilal acked %d holds %d", len(chen.delivered), bilal.acked, bilal.held.Envelopes())
	}
}

func TestOnlyTheHolderNextToTheRecipientSeesTheAck(t *testing.T) {
	air, asha, bilal, chen := awayScene(t)
	dev := air.phone(t, "dev", 4)
	air.connect(asha, dev, 40)
	air.sendHeld(t, asha, "chen", []byte("two holders"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if bilal.holds != 1 || dev.holds != 1 {
		t.Fatalf("both neighbours hold: bilal %d dev %d", bilal.holds, dev.holds)
	}
	air.linkUp(t, bilal, chen, 20)
	air.run(t)
	if len(chen.delivered) != 1 || bilal.acked != 1 || bilal.held.Envelopes() != 0 || dev.held.Envelopes() != 1 || dev.acked != 0 {
		t.Fatalf("chen %d; bilal acked %d holds %d; dev acked %d holds %d", len(chen.delivered), bilal.acked, bilal.held.Envelopes(), dev.acked, dev.held.Envelopes())
	}
	// dev comes by later: its copy is a duplicate at chen, so no ack; dev keeps it to the deadline.
	air.linkUp(t, dev, chen, 50)
	air.run(t)
	if len(chen.delivered) != 1 || dev.acked != 0 || dev.held.Envelopes() != 1 {
		t.Fatalf("chen %d; dev acked %d holds %d", len(chen.delivered), dev.acked, dev.held.Envelopes())
	}
	air.nowSec += lumosconstants.StoreForwardTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1
	if dev.held.Sweep(air.nowSec) != 1 || dev.held.Envelopes() != 0 {
		t.Fatal("dev's copy goes at the deadline")
	}
}

func TestAReleasedCopyNeverBecomesASecondHold(t *testing.T) {
	air, asha, bilal, _ := awayScene(t)
	eve := air.phone(t, "eve", 5)
	air.sendHeld(t, asha, "chen", []byte("not for eve"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	air.linkUp(t, bilal, eve, 20)
	air.run(t)
	if eve.holds != 0 || eve.held.Envelopes() != 0 || len(eve.delivered) != 0 || bilal.held.Envelopes() != 1 {
		t.Fatalf("eve holds %d delivered %d; bilal holds %d", eve.holds, len(eve.delivered), bilal.held.Envelopes())
	}
}

func TestANeighbourWhoIsTheRecipientDeliversTheTextAndHoldsNothing(t *testing.T) {
	air := newAir()
	asha, chen := air.phone(t, "asha", 1), air.phone(t, "chen", 3)
	air.match(t, asha, chen)
	air.connect(asha, chen, 10)
	air.sendHeld(t, asha, "chen", []byte("right here"), lumosconstants.MeshHopDefaultDefault)
	air.run(t)
	if len(chen.delivered) != 1 || chen.holds != 0 || chen.held.Envelopes() != 0 {
		t.Fatalf("chen delivered %d, holds %d", len(chen.delivered), chen.holds)
	}
}

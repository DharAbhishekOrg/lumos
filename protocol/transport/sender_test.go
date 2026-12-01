// Lumos - protocol/transport / Dedup and migration: bounds, identity across paths, and the fault-injection scenes.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-005, SRS-TRN-006, TRS-TRN-010, SRS-TRN-008, SRS-NFR-REL-008, TRS-TST-001
// ADRs: ADR-004
// Threading: test-only
// Notes: The scenes are the plan's fault-injection suite: a path dying
// mid-frame, no route at all, and a flapping path. A seeded random walk over
// offers, reports and OS switches then checks the sender's invariants after
// every step: identity never changes, nothing is sent on a path its class
// forbids or that is not usable, and no path gets more than the budget.

package transport

import (
	"math/rand"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

func key(conv, msg byte) DedupKey {
	return KeyOf([16]byte{conv}, [16]byte{msg})
}

func TestDedupDeliversOncePerConversationAndMessage(t *testing.T) { // SRS-TRN-006, TRS-TRN-010
	d := NewDedup()
	if !d.Admit(key(1, 1), 0) {
		t.Fatal("a new frame was refused")
	}
	for _, at := range []int64{0, 5, 1000} { // the same frame over other paths
		if d.Admit(key(1, 1), at) {
			t.Fatal("a duplicate reached the domain")
		}
	}
	if !d.Admit(key(2, 1), 0) {
		t.Fatal("another conversation's message with the same id was suppressed")
	}
	window := int64(lumosconstants.DedupCacheDays) * msPerDay
	if !d.Admit(key(1, 1), window) {
		t.Fatal("an id must be forgotten after DEDUP_CACHE.days")
	}
}

func TestContainsLooksWithoutRemembering(t *testing.T) {
	d := NewDedupWith(3, 1000)
	if d.Contains(key(1, 1), 0) || d.Len() != 0 {
		t.Fatal("Contains must not remember")
	}
	d.Admit(key(1, 1), 0)
	if !d.Contains(key(1, 1), 999) || d.Contains(key(1, 1), 1000) {
		t.Fatal("Contains must answer within the window only")
	}
}

func TestDedupStaysWithinItsBound(t *testing.T) { // TRS-LOC-005
	d := NewDedupWith(3, 1000)
	for m := byte(1); m <= 5; m++ {
		d.Admit(key(1, m), 0)
	}
	if d.Len() != 3 {
		t.Fatalf("remembers %d keys, bound 3", d.Len())
	}
	if !d.Admit(key(1, 1), 0) || d.Admit(key(1, 5), 0) {
		t.Fatal("the oldest key must be evicted first, the newest kept")
	}
	big := NewDedup()
	for i := 0; i < lumosconstants.DedupCacheIDS+10; i++ {
		big.Admit(KeyOf([16]byte{}, [16]byte{byte(i), byte(i >> 8), byte(i >> 16)}), 0)
	}
	if big.Len() != lumosconstants.DedupCacheIDS {
		t.Fatalf("the register bound is %d, holds %d", lumosconstants.DedupCacheIDS, big.Len())
	}
}

var text = Identity{Conversation: [16]byte{7}, MessageID: [16]byte{9}, Seq: 42, Class: lumosconstants.MessageClassTextMessage}

func TestAPathDyingMidFrameMovesTheSameMessage(t *testing.T) { // SRS-TRN-005
	var health [4]Health
	s := NewSender(text)
	var m Move
	s, m, health[BLEPath] = s.Offer(BLEPath, health[BLEPath], 0, 0)
	if m.Kind != SendNow || m.Path != BLEPath || m.WaitMS != 0 {
		t.Fatalf("first send: %+v", m)
	}
	s, health[BLEPath] = s.Report(false, health[BLEPath], 10) // the link died mid-frame
	s, m, health[RelayPath] = s.Offer(RelayPath, health[RelayPath], 20, 0)
	if m.Kind != SendNow || m.Path != RelayPath || m.WaitMS != 0 || s.AttemptsOnPath != 1 {
		t.Fatalf("migration must send at once on the new path with a fresh budget: %+v %+v", m, s)
	}
	if s.ID != text {
		t.Fatal("the message's identity changed on a path change")
	}
	s, _ = s.Report(true, health[RelayPath], 30)
	if _, m, _ = s.Offer(BLEPath, health[BLEPath], 40, 0); m.Kind != Delivered {
		t.Fatal("a delivered frame must not be sent again")
	}
}

func TestNoRouteQueuesNeverErrors(t *testing.T) { // SRS-TRN-008, TRS-TRN-011
	cases := map[lumosconstants.MessageClass]MoveKind{
		lumosconstants.MessageClassTextMessage: ToOutbox,
		lumosconstants.MessageClassObjectChunk: ToLocalOutbox,
		lumosconstants.MessageClassHeartbeat:   Discard,
		lumosconstants.MessageClass(99):        Rejected,
	}
	for mc, want := range cases {
		s := NewSender(Identity{Class: mc})
		if _, m, _ := s.Offer(NoPath, Health{}, 0, 0); m.Kind != want {
			t.Errorf("class %d with no route: %+v, want %d", mc, m, want)
		}
	}
	chunk := NewSender(Identity{Class: lumosconstants.MessageClassObjectChunk})
	if _, m, _ := chunk.Offer(RelayPath, Health{}, 0, 0); m.Kind != ToLocalOutbox {
		t.Fatalf("a media chunk with only the relay must wait locally, got %+v", m)
	}
}

func TestAFlappingPathCannotLoop(t *testing.T) { // SRS-NFR-REL-008
	var h Health
	s := NewSender(text)
	now := int64(0)
	sends := 0
	for step := 0; step < 200; step++ {
		var m Move
		s, m, h = s.Offer(FastLocalPath, h, now, 0)
		switch m.Kind {
		case SendNow:
			sends++
			s, h = s.Report(false, h, now+m.WaitMS)
			now += m.WaitMS + 1
		case WaitForPath:
			if m.WaitMS <= 0 {
				t.Fatalf("an open breaker must say how long to wait, got %+v", m)
			}
			now += m.WaitMS
		case ToOutbox:
			if sends != RetryBudget {
				t.Fatalf("left after %d sends, budget %d", sends, RetryBudget)
			}
			if _, again, _ := s.Offer(FastLocalPath, h, now, 0); again.Kind != ToOutbox {
				t.Fatal("a spent path must not be retried until it is proven healthy")
			}
			return
		default:
			t.Fatalf("unexpected move %+v", m)
		}
	}
	t.Fatal("a flapping path kept the frame forever")
}

func TestAPathProvenHealthyAgainIsTriedAgain(t *testing.T) {
	s := NewSender(text)
	s.Exhausted[BLEPath] = true
	if _, m, _ := s.Offer(BLEPath, Health{Circuit: Open, ConsecutiveFailures: 5}, 0, 0); m.Kind != ToOutbox {
		t.Fatal("an unhealthy spent path was retried")
	}
	if _, m, _ := s.Offer(BLEPath, Health{}, 0, 0); m.Kind != SendNow {
		t.Fatal("a path that works again must be usable for a spent frame")
	}
}

func TestOnlyRelayClassFramesMayTravelTwoPathsAtOnce(t *testing.T) {
	for c := 0; c < 256; c++ {
		mc := lumosconstants.MessageClass(c)
		rule, ok := lumosconstants.RouteOf(mc)
		if DualSendAllowed(mc) != (ok && rule.Route == lumosconstants.RouteRelay) {
			t.Errorf("class %d: dual send %v", c, DualSendAllowed(mc))
		}
	}
}

func TestRandomFaultsKeepTheSenderInvariants(t *testing.T) {
	classes := []lumosconstants.MessageClass{
		lumosconstants.MessageClassTextMessage, lumosconstants.MessageClassObjectChunk,
		lumosconstants.MessageClassProfileFull, lumosconstants.MessageClassHeartbeat,
	}
	rng := rand.New(rand.NewSource(1))
	for walk := 0; walk < 400; walk++ {
		id := Identity{MessageID: [16]byte{byte(walk)}, Seq: uint32(walk), Class: classes[walk%len(classes)]}
		s := NewSender(id)
		var health [4]Health
		sendsOn := [4]int{}
		now := int64(0)
		for step := 0; step < 60; step++ {
			p := allPaths[rng.Intn(len(allPaths))]
			switch rng.Intn(4) {
			case 0, 1:
				before := health[p]
				var m Move
				s, m, health[p] = s.Offer(p, health[p], now, uint16(rng.Intn(65536)))
				if m.Kind == SendNow {
					sendsOn[p]++
					if Plan(id.Class, p).Action != Send || !before.Usable(now) {
						t.Fatalf("walk %d: sent on a forbidden or unusable path %d", walk, p)
					}
				}
			case 2:
				s, health[s.Path] = s.Report(rng.Intn(4) == 0, health[s.Path], now)
			default:
				event := OSUnavailable
				if rng.Intn(2) == 0 {
					event = OSAvailable
				}
				health[p] = health[p].Step(event, now)
			}
			if s.ID != id {
				t.Fatalf("walk %d: identity changed", walk)
			}
			if s.AttemptsOnPath > RetryBudget {
				t.Fatalf("walk %d: %d attempts on one path", walk, s.AttemptsOnPath)
			}
			now += int64(rng.Intn(20000))
		}
	}
}

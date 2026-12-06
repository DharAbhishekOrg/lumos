// Lumos - protocol/transport / Tests: the class-49 hold and ack codec, the hold window and every hold verdict.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017
// Threading: test-only
// Notes: Round trips and malformed shapes for both payload kinds; the
// deadline as a pure function of the original's expiry; one table row per
// hold verdict, each built from a valid hold by changing exactly one thing;
// and the recipient's receipt: a delivery answers with the ack derived from
// its own pair secret even when the carried commitment was spoilt.

package transport

import (
	"bytes"
	"errors"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// holdOf is a fresh hold of a valid original: the envelope, the payload and the original's header.
func holdOf(t *testing.T, mutate func(*wire.Header), commitment [32]byte) (wire.Header, []byte, wire.Header) {
	t.Helper()
	original, encoded := meshOriginal(t, mutate)
	payload, err := HoldPayload(commitment, encoded)
	if err != nil {
		t.Fatal(err)
	}
	return HoldWrap(&original), payload, original
}

func TestTheHoldAndAckPayloadsRoundTripAndRefuseEveryOtherShape(t *testing.T) {
	ab, _ := pairSecret(t)
	original, encoded := meshOriginal(t, nil)
	secret, err := MeshAckSecret(ab, original.MessageID)
	if err != nil {
		t.Fatal(err)
	}
	commitment := MeshCommitment(secret)
	hold, err := HoldPayload(commitment, encoded)
	if err != nil {
		t.Fatal(err)
	}
	if kind, ok := StoreForwardKind(hold); !ok || kind != lumosconstants.StoreForwardLayoutKindHold {
		t.Fatalf("hold kind %d %v", kind, ok)
	}
	gotC, gotO, err := DecodeHold(hold)
	if err != nil || gotC != commitment || !bytes.Equal(gotO, encoded) {
		t.Fatal("a hold decodes to its commitment and the untouched original")
	}
	env := HoldWrap(&original)
	want, _ := RequiredFlags(lumosconstants.MessageClassStoreForward)
	if env.Type != lumosconstants.MessageClassStoreForward || env.Flags != want || env.MessageID != original.MessageID ||
		env.ExpirySeconds != original.ExpirySeconds || env.HopLimit != HoldHopFresh || env.SessionID != ([16]byte{}) {
		t.Fatalf("hold envelope %+v", env)
	}
	ack := AckPayload(original.MessageID, secret)
	if len(ack) != lumosconstants.StoreForwardLayoutAckTotalLen {
		t.Fatalf("ack is %d bytes", len(ack))
	}
	if kind, ok := StoreForwardKind(ack); !ok || kind != lumosconstants.StoreForwardLayoutKindAck {
		t.Fatalf("ack kind %d %v", kind, ok)
	}
	gotID, gotS, err := DecodeAck(ack)
	if err != nil || gotID != original.MessageID || gotS != secret {
		t.Fatal("an ack decodes to its message id and secret")
	}
	ackEnv := AckWrap(original.MessageID)
	if ackEnv.Type != lumosconstants.MessageClassStoreForward || ackEnv.Flags != want || ackEnv.MessageID != original.MessageID ||
		ackEnv.ExpirySeconds != 0 || ackEnv.HopLimit != HoldHopReleased {
		t.Fatalf("ack envelope %+v", ackEnv)
	}
	if _, ok := StoreForwardKind(nil); ok {
		t.Fatal("an empty payload has no kind")
	}
	for _, bad := range [][]byte{nil, {lumosconstants.StoreForwardLayoutKindHold}, hold[:holdPrefixLen], ack, append([]byte{3}, hold[1:]...)} {
		if _, _, err := DecodeHold(bad); !errors.Is(err, ErrStoreForwardMalformed) {
			t.Fatalf("DecodeHold(%d bytes) = %v", len(bad), err)
		}
	}
	for _, bad := range [][]byte{nil, ack[:len(ack)-1], append(append([]byte{}, ack...), 0), hold, append([]byte{lumosconstants.StoreForwardLayoutKindHold}, ack[1:]...)} {
		if _, _, err := DecodeAck(bad); !errors.Is(err, ErrStoreForwardMalformed) {
			t.Fatalf("DecodeAck(%d bytes) = %v", len(bad), err)
		}
	}
	limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassStoreForward)
	if _, err := HoldPayload(commitment, make([]byte, int(limit)-holdPrefixLen+1)); !errors.Is(err, ErrHoldTooLarge) {
		t.Fatal("a hold over the class limit is refused at the sender")
	}
	if _, err := HoldPayload(commitment, make([]byte, int(limit)-holdPrefixLen)); err != nil {
		t.Fatal("a hold exactly at the class limit is allowed")
	}
}

func TestTheHoldDeadlineIsTheSendTimePlusTheHoldTTL(t *testing.T) {
	expiry := MeshExpiry(meshNow)
	if HoldDeadline(expiry) != meshNow+lumosconstants.StoreForwardTTLSecDefault {
		t.Fatalf("deadline %d", HoldDeadline(expiry))
	}
	if HoldDeadlineWith(expiry, lumosconstants.StoreForwardTTLSecMin) != meshNow+lumosconstants.StoreForwardTTLSecMin {
		t.Fatal("the minimum TTL is the mesh TTL: the deadline is then the mesh expiry")
	}
	if HoldDeadlineWith(expiry, lumosconstants.StoreForwardTTLSecMax) != meshNow+lumosconstants.StoreForwardTTLSecMax {
		t.Fatal("the maximum TTL")
	}
	if HoldDeadlineWith(0, lumosconstants.StoreForwardTTLSecDefault) != lumosconstants.StoreForwardTTLSecDefault-lumosconstants.MeshFrameTTLSecDefault {
		t.Fatal("expiry zero reads back as a send time before 1970 and still computes")
	}
	short := expiry - 100
	if HoldDeadline(short) != HoldDeadline(expiry)-100 {
		t.Fatal("a sender that set a shorter expiry shortens its hold the same way")
	}
}

func TestEveryHoldVerdictFiresForItsOwnReasonOnly(t *testing.T) {
	never := func(DedupKey) bool { return false }
	notMine := func([16]byte) (bool, bool) { return false, false }
	mine := func([16]byte) (bool, bool) { return true, false }
	deadline := meshNow + lumosconstants.StoreForwardTTLSecDefault
	skew := int64(lumosconstants.MeshClockSkewSecDefault)
	cases := []struct {
		name     string
		original func(*wire.Header)
		envelope func(*wire.Header)
		payload  func([]byte) []byte
		now      int64
		view     MeshView
		want     HoldVerdict
	}{
		{name: "valid, not ours, fresh: the store may keep it", want: HoldKeep},
		{name: "ours: deliver", view: MeshView{Mine: mine}, want: HoldDeliver},
		{name: "not a STORE_FORWARD", envelope: func(h *wire.Header) { h.Type = lumosconstants.MessageClassMeshRelay }, want: HoldDropMalformed},
		{name: "an ack is not a hold", payload: func([]byte) []byte { return AckPayload([16]byte{}, [32]byte{}) }, want: HoldDropMalformed},
		{name: "an unknown kind", payload: func(p []byte) []byte { p[0] = 3; return p }, want: HoldDropMalformed},
		{name: "no original behind the commitment", payload: func(p []byte) []byte { return p[:holdPrefixLen] }, want: HoldDropMalformed},
		{name: "garbage inside", payload: func(p []byte) []byte { return append(p[:holdPrefixLen], 1, 2, 3) }, want: HoldDropMalformed},
		{name: "over the size limit", payload: func([]byte) []byte { return make([]byte, 32769) }, want: HoldDropTooLarge},
		{name: "a profile is never held", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassProfileFull
			h.Flags, _ = RequiredFlags(h.Type)
		}, want: HoldDropNotMeshClass},
		{name: "flags disagree", original: func(h *wire.Header) { h.Flags = lumosconstants.FrameFlagLocalOnlyDefault }, want: HoldDropFlags},
		{name: "message id differs", envelope: func(h *wire.Header) { h.MessageID[1] = 9 }, want: HoldDropMismatch},
		{name: "expiry differs", envelope: func(h *wire.Header) { h.ExpirySeconds++ }, want: HoldDropMismatch},
		{name: "hop byte above one", envelope: func(h *wire.Header) { h.HopLimit = 2 }, want: HoldDropHopViolation},
		{name: "budget above the ceiling", original: func(h *wire.Header) { h.HopLimit = 6 }, want: HoldDropHopViolation},
		{name: "past the hold deadline beyond the skew", now: deadline + skew + 1, want: HoldDropExpired},
		{name: "at the hold deadline plus the skew, long past the mesh expiry", now: deadline + skew, want: HoldKeep},
		{name: "expiry too far ahead", now: meshNow - skew - 1, want: HoldDropTooFar},
		{name: "from a blocked neighbour", view: MeshView{NeighbourBlocked: true}, want: HoldDropBlocked},
		{name: "for a blocked person", view: MeshView{Mine: func([16]byte) (bool, bool) { return true, true }}, want: HoldDropBlocked},
		{name: "seen before, ours: delivered once", view: MeshView{Mine: mine, Seen: func(DedupKey) bool { return true }}, want: HoldDropSeen},
		{name: "seen before, not ours: relaying it live is no reason not to hold it", view: MeshView{Seen: func(DedupKey) bool { return true }}, want: HoldKeep},
		{name: "a released copy, not ours", envelope: func(h *wire.Header) { h.HopLimit = HoldHopReleased }, want: HoldDropSpent},
		{name: "a released copy, ours", envelope: func(h *wire.Header) { h.HopLimit = HoldHopReleased }, view: MeshView{Mine: mine}, want: HoldDeliver},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			env, payload, _ := holdOf(t, c.original, [32]byte{7})
			if c.envelope != nil {
				c.envelope(&env)
			}
			if c.payload != nil {
				payload = c.payload(payload)
			}
			now := c.now
			if now == 0 {
				now = meshNow
			}
			view := c.view
			if view.Seen == nil {
				view.Seen = never
			}
			if view.Mine == nil {
				view.Mine = notMine
			}
			got := HoldCheck(&env, payload, now, view)
			if got.Verdict != c.want {
				t.Fatalf("got %s, want %s", got.Verdict, c.want)
			}
			if (got.Verdict == HoldKeep || got.Verdict == HoldDeliver) && (got.Original == nil || got.Commitment != [32]byte{7} || len(got.Encoded) == 0) {
				t.Fatal("a kept or delivered hold reports its original, commitment and encoded bytes")
			}
		})
	}
}

func TestARecipientAnswersWithItsOwnAckWhateverTheCarriedCommitmentSays(t *testing.T) {
	ab, ba := pairSecret(t)
	original, _ := meshOriginal(t, nil)
	secret, err := MeshAckSecret(ab, original.MessageID)
	if err != nil {
		t.Fatal(err)
	}
	env, payload, _ := holdOf(t, nil, MeshCommitment(secret))
	view := MeshView{Mine: func([16]byte) (bool, bool) { return true, false }}
	lookup := func(tag [16]byte) ([32]byte, bool) { return ba, tag == original.SessionID }
	r := HoldReceive(&env, payload, meshNow, view, lookup)
	if r.Decision.Verdict != HoldDeliver || !bytes.Equal(r.Ack, AckPayload(original.MessageID, secret)) || r.AckHeader != AckWrap(original.MessageID) {
		t.Fatalf("receipt %+v", r)
	}
	spoilt := append([]byte{}, payload...)
	spoilt[1] ^= 0xFF
	r2 := HoldReceive(&env, spoilt, meshNow, view, lookup)
	if r2.Decision.Verdict != HoldDeliver || !bytes.Equal(r2.Ack, r.Ack) {
		t.Fatal("a hop that spoils the commitment cannot stop delivery or change the ack")
	}
	unknown := func([16]byte) ([32]byte, bool) { return [32]byte{}, false }
	r3 := HoldReceive(&env, payload, meshNow, view, unknown)
	if r3.Decision.Verdict != HoldDeliver || r3.Ack != nil {
		t.Fatal("without the pair secret the message is still delivered and no ack is sent")
	}
	notMine := MeshView{Mine: func([16]byte) (bool, bool) { return false, false }}
	r4 := HoldReceive(&env, payload, meshNow, notMine, lookup)
	if r4.Decision.Verdict != HoldKeep || r4.Ack != nil {
		t.Fatal("a holder never acks")
	}
	if _, _, err := HoldAckFor(original.MessageID, [32]byte{}); !errors.Is(err, ErrZeroPairSecret) {
		t.Fatal("an all-zero pair secret derives no ack")
	}
}

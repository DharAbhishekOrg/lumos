// Lumos - protocol/transport / Tests: the mesh tag and ack derivations and every relay drop rule.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017
// Threading: test-only
// Notes: One table row per drop reason, each built from a valid envelope by
// changing exactly one thing, so a row passes only for the reason it names.

package transport

import (
	"crypto/ecdh"
	"crypto/sha256"
	"errors"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

const meshNow = int64(1_800_000_000)

func pairSecret(t *testing.T) (ab, ba [32]byte) {
	t.Helper()
	curve := ecdh.X25519()
	a, err := curve.NewPrivateKey(bytesOf(0x11, 32))
	if err != nil {
		t.Fatal(err)
	}
	b, err := curve.NewPrivateKey(bytesOf(0x22, 32))
	if err != nil {
		t.Fatal(err)
	}
	x, err := a.ECDH(b.PublicKey())
	if err != nil {
		t.Fatal(err)
	}
	y, err := b.ECDH(a.PublicKey())
	if err != nil {
		t.Fatal(err)
	}
	copy(ab[:], x)
	copy(ba[:], y)
	return ab, ba
}

func bytesOf(v byte, n int) []byte {
	out := make([]byte, n)
	for i := range out {
		out[i] = v
	}
	return out
}

func TestBothPeopleDeriveTheSameTagAndItChangesEveryWindow(t *testing.T) {
	ab, ba := pairSecret(t)
	w := MeshWindow(meshNow)
	t1, err := MeshTag(ab, w)
	if err != nil {
		t.Fatal(err)
	}
	t2, _ := MeshTag(ba, w)
	if t1 != t2 {
		t.Fatal("the two sides must derive the same tag")
	}
	next, _ := MeshTag(ab, w+1)
	if next == t1 {
		t.Fatal("a new window must give a new, unlinkable tag")
	}
	if MeshWindow(meshNow) != uint64(meshNow)/uint64(lumosconstants.MeshTagEpochSecDefault) || MeshWindow(-1) != 0 {
		t.Fatal("window arithmetic")
	}
	var other [32]byte
	other[0] = 1
	if o, _ := MeshTag(other, w); o == t1 {
		t.Fatal("another pair must not share the tag")
	}
}

func TestTheAckOpensOnlyItsOwnCommitmentAndAZeroSecretDerivesNothing(t *testing.T) {
	ab, ba := pairSecret(t)
	var id [16]byte
	id[0] = 7
	s1, _ := MeshAckSecret(ab, id)
	s2, _ := MeshAckSecret(ba, id)
	if s1 != s2 {
		t.Fatal("sender and recipient derive one ack secret")
	}
	if MeshCommitment(s1) != sha256.Sum256(s1[:]) {
		t.Fatal("the commitment is SHA-256 of the secret")
	}
	id[0] = 8
	if s3, _ := MeshAckSecret(ab, id); s3 == s1 {
		t.Fatal("each message has its own ack")
	}
	var zero [32]byte
	if _, err := MeshTag(zero, 1); !errors.Is(err, ErrZeroPairSecret) {
		t.Fatal("all-zero pair secret must fail closed")
	}
	if _, err := MeshAckSecret(zero, id); !errors.Is(err, ErrZeroPairSecret) {
		t.Fatal("all-zero pair secret must fail closed")
	}
}

// meshOriginal is a valid TEXT_MESSAGE original for the mesh.
func meshOriginal(t *testing.T, mutate func(*wire.Header)) (wire.Header, []byte) {
	t.Helper()
	flags, _ := RequiredFlags(lumosconstants.MessageClassTextMessage)
	h := wire.Header{
		Version: lumosconstants.ProtocolVersionEncoded, Type: lumosconstants.MessageClassTextMessage, Flags: flags,
		ExpirySeconds: MeshExpiry(meshNow), HopLimit: lumosconstants.MeshHopDefaultDefault,
	}
	h.SessionID[0] = 0xA1
	h.MessageID[0] = 0x42
	if mutate != nil {
		mutate(&h)
	}
	encoded, err := wire.Encode(&wire.Frame{Header: h, Payload: []byte("sealed end to end")})
	if err != nil {
		t.Fatal(err)
	}
	return h, encoded
}

func TestEveryDropRuleFiresForItsOwnReasonOnly(t *testing.T) {
	never := func(DedupKey) bool { return false }
	notMine := func([16]byte) (bool, bool) { return false, false }
	cases := []struct {
		name     string
		original func(*wire.Header)
		envelope func(*wire.Header)
		payload  func([]byte) []byte
		now      int64
		view     MeshView
		want     MeshVerdict
		hops     uint8
	}{
		{name: "valid, not ours: pass on with one hop fewer", want: MeshForward, hops: 2},
		{name: "ours", view: MeshView{Mine: func([16]byte) (bool, bool) { return true, false }}, want: MeshDeliver},
		{name: "not a MESH_RELAY", envelope: func(h *wire.Header) { h.Type = lumosconstants.MessageClassStoreForward }, want: MeshDropMalformed},
		{name: "garbage inside", payload: func([]byte) []byte { return []byte{1, 2, 3} }, want: MeshDropMalformed},
		{name: "over the size limit", payload: func([]byte) []byte { return make([]byte, 32769) }, want: MeshDropTooLarge},
		{name: "a profile is never meshed", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassProfileFull
			h.Flags, _ = RequiredFlags(h.Type)
		}, want: MeshDropNotMeshClass},
		{name: "flags disagree", original: func(h *wire.Header) { h.Flags = lumosconstants.FrameFlagLocalOnlyDefault }, want: MeshDropFlags},
		{name: "message id differs", envelope: func(h *wire.Header) { h.MessageID[1] = 9 }, want: MeshDropMismatch},
		{name: "expiry differs", envelope: func(h *wire.Header) { h.ExpirySeconds++ }, want: MeshDropMismatch},
		{name: "hops left above the budget", envelope: func(h *wire.Header) { h.HopLimit = 4 }, want: MeshDropHopViolation},
		{name: "budget above the ceiling", original: func(h *wire.Header) { h.HopLimit = 6 }, envelope: func(h *wire.Header) { h.HopLimit = 6 }, want: MeshDropHopViolation},
		{name: "no hops left", envelope: func(h *wire.Header) { h.HopLimit = 0 }, want: MeshDropNoHops},
		{name: "expired beyond the skew", now: meshNow + lumosconstants.MeshFrameTTLSecDefault + lumosconstants.MeshClockSkewSecDefault + 1, want: MeshDropExpired},
		{name: "expired within the skew still goes", now: meshNow + lumosconstants.MeshFrameTTLSecDefault + lumosconstants.MeshClockSkewSecDefault, want: MeshForward, hops: 2},
		{name: "expiry too far ahead", now: meshNow - lumosconstants.MeshClockSkewSecDefault - 1, want: MeshDropTooFar},
		{name: "from a blocked neighbour", view: MeshView{NeighbourBlocked: true}, want: MeshDropBlocked},
		{name: "for a blocked person", view: MeshView{Mine: func([16]byte) (bool, bool) { return true, true }}, want: MeshDropBlocked},
		{name: "seen before", view: MeshView{Seen: func(DedupKey) bool { return true }}, want: MeshDropSeen},
		{name: "last hop, not ours", envelope: func(h *wire.Header) { h.HopLimit = 1 }, want: MeshDropSpent},
		{name: "last hop, ours", envelope: func(h *wire.Header) { h.HopLimit = 1 }, view: MeshView{Mine: func([16]byte) (bool, bool) { return true, false }}, want: MeshDeliver},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			original, payload := meshOriginal(t, c.original)
			env := MeshWrap(&original)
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
			got := MeshCheck(&env, payload, now, view)
			if got.Verdict != c.want || got.ForwardHops != c.hops {
				t.Fatalf("got %s/%d, want %s/%d", got.Verdict, got.ForwardHops, c.want, c.hops)
			}
		})
	}
}

func TestTheFirstEnvelopeCarriesTheOriginalsIdentityAndBudget(t *testing.T) {
	original, _ := meshOriginal(t, nil)
	env := MeshWrap(&original)
	want, _ := RequiredFlags(lumosconstants.MessageClassMeshRelay)
	if env.Type != lumosconstants.MessageClassMeshRelay || env.Flags != want || env.MessageID != original.MessageID ||
		env.ExpirySeconds != original.ExpirySeconds || env.HopLimit != original.HopLimit || env.SessionID != ([16]byte{}) {
		t.Fatalf("envelope %+v", env)
	}
	if MeshExpiry(meshNow) != uint32(meshNow+lumosconstants.MeshFrameTTLSecDefault) {
		t.Fatal("expiry is now + MESH_FRAME_TTL_SEC")
	}
}

// Lumos - protocol/transport / Store-and-forward: the class-49 hold and ack payloads, the hold window and the hold checks (ADR-017 A, CR-013, CR-015).
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002
// ADRs: ADR-017, ADR-015
// Threading: any (pure functions; the caller owns the dedup window and the store)
// Notes: WP-06 S6. A sender whose recipient is away hands each keyed
// neighbour a STORE_FORWARD hold: kind 1, the SHA-256 commitment of the ack
// secret only the pair can derive, then the original frame untouched. The
// hold's header repeats the original's message id and expiry, carries no
// session id (a holder never learns the recipient) and a hop byte that is 1
// when the sender hands it out and 0 when a holder releases it to the
// recipient (CR-015 reading 2): a receiver that is not the recipient drops a
// 0 as drop_spent, so a held copy never becomes a second hold and holders
// are the sender's direct neighbours only. The hold window is a pure function
// of the original's authenticated expiry - (expiry - MESH_FRAME_TTL_SEC) +
// STORE_FORWARD_TTL_SEC, judged with MESH_CLOCK_SKEW_SEC (CR-015 reading 1) -
// so no hop can lengthen it. The recipient derives the ack from its own pair
// secret and never trusts the carried commitment (the hold is sealed hop by
// hop, not end to end). The checks run in a fixed order so all three
// platforms drop for the same reason; a holder decodes the original's header
// only and never its content (SRS-MED-017). Dedup gates only the delivery:
// a holder that relayed the text live still holds it (the relay does not
// mean the recipient got it); a second hold of one (tag, message id) is the
// store's duplicate.

package transport

import (
	"errors"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// ErrHoldTooLarge is returned when a hold payload would exceed the class-49 limit.
var ErrHoldTooLarge = errors.New("store-forward: hold payload over the class limit")

// ErrStoreForwardMalformed is returned for a payload that is not a hold or an ack of the right shape.
var ErrStoreForwardMalformed = errors.New("store-forward: malformed payload")

// holdPrefixLen is the kind byte and the commitment that precede the original in a hold.
const holdPrefixLen = lumosconstants.StoreForwardLayoutKindLen + lumosconstants.StoreForwardLayoutCommitmentLen

// HoldHopFresh is the hop byte of a hold the sender hands out: the receiver may keep it.
const HoldHopFresh uint8 = 1

// HoldHopReleased is the hop byte of a held copy a holder releases: for its recipient only.
const HoldHopReleased uint8 = 0

// StoreForwardKind is the first byte of a class-49 payload (kind_hold or kind_ack); ok is false for an empty payload.
func StoreForwardKind(payload []byte) (kind byte, ok bool) {
	if len(payload) < lumosconstants.StoreForwardLayoutKindLen {
		return 0, false
	}
	return payload[0], true
}

// HoldWrap is the STORE_FORWARD header a sender puts on a hold: the class's
// routing flags, the original's message id and expiry, no session id or
// sequence of its own (the link layer seals and numbers it), hop byte 1.
func HoldWrap(original *wire.Header) wire.Header {
	flags, _ := RequiredFlags(lumosconstants.MessageClassStoreForward)
	return wire.Header{
		Version:       original.Version,
		Type:          lumosconstants.MessageClassStoreForward,
		Flags:         flags,
		MessageID:     original.MessageID,
		ExpirySeconds: original.ExpirySeconds,
		HopLimit:      HoldHopFresh,
	}
}

// HoldPayload is kind_hold || commitment || the encoded original.
func HoldPayload(commitment [32]byte, original []byte) ([]byte, error) {
	out := make([]byte, 0, holdPrefixLen+len(original))
	out = append(out, lumosconstants.StoreForwardLayoutKindHold)
	out = append(out, commitment[:]...)
	out = append(out, original...)
	if limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassStoreForward); int64(len(out)) > limit {
		return nil, ErrHoldTooLarge
	}
	return out, nil
}

// DecodeHold splits a hold payload into its commitment and the encoded
// original; the original is returned as bytes, not decoded (that is HoldCheck's
// job, and a holder never opens it).
func DecodeHold(payload []byte) (commitment [32]byte, original []byte, err error) {
	if len(payload) <= holdPrefixLen || payload[0] != lumosconstants.StoreForwardLayoutKindHold {
		return commitment, nil, ErrStoreForwardMalformed
	}
	copy(commitment[:], payload[lumosconstants.StoreForwardLayoutKindLen:holdPrefixLen])
	return commitment, payload[holdPrefixLen:], nil
}

// AckWrap is the STORE_FORWARD header of an ack: the message id it names, no
// expiry and no hops (an ack is for the adjacent holder only).
func AckWrap(messageID [16]byte) wire.Header {
	flags, _ := RequiredFlags(lumosconstants.MessageClassStoreForward)
	return wire.Header{
		Version:   lumosconstants.ProtocolVersionEncoded,
		Type:      lumosconstants.MessageClassStoreForward,
		Flags:     flags,
		MessageID: messageID,
		HopLimit:  HoldHopReleased,
	}
}

// AckPayload is kind_ack || message id || ack secret (STORE_FORWARD_LAYOUT.ack_total_len bytes).
func AckPayload(messageID [16]byte, ackSecret [32]byte) []byte {
	out := make([]byte, 0, lumosconstants.StoreForwardLayoutAckTotalLen)
	out = append(out, lumosconstants.StoreForwardLayoutKindAck)
	out = append(out, messageID[:]...)
	out = append(out, ackSecret[:]...)
	return out
}

// DecodeAck reads an ack payload; anything but exactly ack_total_len bytes of kind_ack is malformed.
func DecodeAck(payload []byte) (messageID [16]byte, ackSecret [32]byte, err error) {
	if len(payload) != lumosconstants.StoreForwardLayoutAckTotalLen || payload[0] != lumosconstants.StoreForwardLayoutKindAck {
		return messageID, ackSecret, ErrStoreForwardMalformed
	}
	idEnd := lumosconstants.StoreForwardLayoutKindLen + lumosconstants.StoreForwardLayoutAckMessageIDLen
	copy(messageID[:], payload[lumosconstants.StoreForwardLayoutKindLen:idEnd])
	copy(ackSecret[:], payload[idEnd:])
	return messageID, ackSecret, nil
}

// HoldDeadline is the last second a hold lives, at the register's TTL (CR-015 reading 1).
func HoldDeadline(originalExpiry uint32) int64 {
	return HoldDeadlineWith(originalExpiry, lumosconstants.StoreForwardTTLSecDefault)
}

// HoldDeadlineWith is (expiry - MESH_FRAME_TTL_SEC) + ttl: the sender's send
// time, read back from the authenticated expiry, plus the hold TTL.
func HoldDeadlineWith(originalExpiry uint32, ttlSec int64) int64 {
	return int64(originalExpiry) - lumosconstants.MeshFrameTTLSecDefault + ttlSec
}

// HoldVerdict is what a phone does with a STORE_FORWARD hold it received, or
// what its store did with one it may keep.
type HoldVerdict string

// Verdicts, in the order the checks run; the drop names are the mesh relay's.
const (
	HoldKeep                  HoldVerdict = "hold"    // not for this phone and fresh: the store may keep it
	HoldDeliver               HoldVerdict = "deliver" // it is for this phone: open it, ack it, keep nothing
	HoldDropMalformed         HoldVerdict = HoldVerdict(MeshDropMalformed)
	HoldDropTooLarge          HoldVerdict = HoldVerdict(MeshDropTooLarge)
	HoldDropNotMeshClass      HoldVerdict = HoldVerdict(MeshDropNotMeshClass)
	HoldDropFlags             HoldVerdict = HoldVerdict(MeshDropFlags)
	HoldDropMismatch          HoldVerdict = HoldVerdict(MeshDropMismatch)
	HoldDropHopViolation      HoldVerdict = HoldVerdict(MeshDropHopViolation)
	HoldDropExpired           HoldVerdict = HoldVerdict(MeshDropExpired)
	HoldDropTooFar            HoldVerdict = HoldVerdict(MeshDropTooFar)
	HoldDropBlocked           HoldVerdict = HoldVerdict(MeshDropBlocked)
	HoldDropSeen              HoldVerdict = HoldVerdict(MeshDropSeen)
	HoldDropSpent             HoldVerdict = HoldVerdict(MeshDropSpent) // a released copy that is not for this phone
	HoldHeld                  HoldVerdict = "held"                     // the store kept it
	HoldDuplicate             HoldVerdict = "duplicate"                // the store already holds this (tag, message id)
	HoldRefusedPaused         HoldVerdict = "refused_paused"           // this phone holds nothing new while paused
	HoldRefusedQuotaEnvelopes HoldVerdict = "refused_quota_envelopes"  // the tag holds its envelope quota
	HoldRefusedQuotaBytes     HoldVerdict = "refused_quota_bytes"      // the tag's bytes plus this payload exceed its quota
)

// holdPass is "no verdict yet": the stage passed and the next one runs.
const holdPass HoldVerdict = ""

// HoldDecision is the verdict with what the checks learned on the way.
type HoldDecision struct {
	Verdict HoldVerdict
	// Original is the decoded original's header, when it decoded.
	Original *wire.Header
	// Commitment is the hold's carried commitment, when the payload had the shape of a hold.
	Commitment [32]byte
	// Encoded is the original frame's bytes, when the payload had the shape of a hold.
	Encoded []byte
}

// HoldCheck runs the hold rules at the register's TTL, in a fixed order.
func HoldCheck(envelope *wire.Header, payload []byte, nowSec int64, view MeshView) HoldDecision {
	return HoldCheckWith(envelope, payload, nowSec, view, lumosconstants.StoreForwardTTLSecDefault)
}

// HoldCheckWith is HoldCheck with an explicit hold TTL, for stores built with
// explicit limits (tests and vectors).
func HoldCheckWith(envelope *wire.Header, payload []byte, nowSec int64, view MeshView, ttlSec int64) HoldDecision {
	d, verdict := holdShape(envelope, payload)
	if verdict != holdPass {
		d.Verdict = verdict
		return d
	}
	if verdict = holdBounds(envelope, d.Original, nowSec, ttlSec); verdict != holdPass {
		d.Verdict = verdict
		return d
	}
	d.Verdict = holdRoute(envelope, d.Original, view)
	return d
}

// holdShape: a STORE_FORWARD hold of the right shape whose original is well formed and mesh-eligible.
func holdShape(envelope *wire.Header, payload []byte) (HoldDecision, HoldVerdict) {
	var d HoldDecision
	if envelope.Type != lumosconstants.MessageClassStoreForward {
		return d, HoldDropMalformed
	}
	if limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassStoreForward); int64(len(payload)) > limit {
		return d, HoldDropTooLarge
	}
	commitment, encoded, err := DecodeHold(payload)
	if err != nil {
		return d, HoldDropMalformed
	}
	d.Commitment, d.Encoded = commitment, encoded
	inner, err := wire.Decode(encoded)
	if err != nil {
		return d, HoldDropMalformed
	}
	d.Original = &inner.Header
	if rule, ok := lumosconstants.RouteOf(d.Original.Type); !ok || !rule.Mesh {
		return d, HoldDropNotMeshClass
	}
	if !FlagsAgree(d.Original.Type, d.Original.Flags) {
		return d, HoldDropFlags
	}
	return d, holdPass
}

// holdBounds: identity, hops and the hold window (TRS-PROTO-012: nothing raised or extended).
func holdBounds(envelope, original *wire.Header, nowSec, ttlSec int64) HoldVerdict {
	if envelope.MessageID != original.MessageID || envelope.ExpirySeconds != original.ExpirySeconds {
		return HoldDropMismatch
	}
	if original.HopLimit > lumosconstants.MeshHopAbsoluteCeilingDefault || envelope.HopLimit > HoldHopFresh {
		return HoldDropHopViolation
	}
	if nowSec > HoldDeadlineWith(original.ExpirySeconds, ttlSec)+lumosconstants.MeshClockSkewSecDefault {
		return HoldDropExpired
	}
	if int64(original.ExpirySeconds) > nowSec+lumosconstants.MeshFrameTTLSecDefault+lumosconstants.MeshClockSkewSecDefault {
		return HoldDropTooFar
	}
	return holdPass
}

// holdRoute: block, then deliver here (once: dedup gates the delivery only - a
// phone that relayed the text live may still hold it, since relaying it does
// not mean the recipient got it), keep a fresh hold, or drop a released copy.
func holdRoute(envelope, original *wire.Header, view MeshView) HoldVerdict {
	if view.NeighbourBlocked {
		return HoldDropBlocked
	}
	if view.Mine != nil {
		mine, blocked := view.Mine(original.SessionID)
		switch {
		case blocked:
			return HoldDropBlocked
		case mine && view.Seen != nil && view.Seen(KeyOf(original.SessionID, original.MessageID)):
			return HoldDropSeen
		case mine:
			return HoldDeliver
		}
	}
	if envelope.HopLimit == HoldHopReleased {
		return HoldDropSpent
	}
	return HoldKeep
}

// HoldAckFor is the ack a recipient answers a delivered hold with: the header
// and payload naming the message id, with the ack secret derived from the
// pair secret - never from the carried commitment.
func HoldAckFor(messageID [16]byte, pairSecret [32]byte) (wire.Header, []byte, error) {
	secret, err := MeshAckSecret(pairSecret, messageID)
	if err != nil {
		return wire.Header{}, nil, err
	}
	return AckWrap(messageID), AckPayload(messageID, secret), nil
}

// HoldReceipt is a hold's decision and, for a delivery, the ack to send back
// over the link it came on. Ack is nil when the pair secret is not known.
type HoldReceipt struct {
	Decision  HoldDecision
	AckHeader wire.Header
	Ack       []byte
}

// HoldReceive runs HoldCheck and, for a delivery, derives the ack from the
// recipient's own pair secret for the original's tag.
func HoldReceive(
	envelope *wire.Header, payload []byte, nowSec int64, view MeshView,
	pairSecretFor func(tag [16]byte) ([32]byte, bool),
) HoldReceipt {
	r := HoldReceipt{Decision: HoldCheck(envelope, payload, nowSec, view)}
	if r.Decision.Verdict != HoldDeliver || pairSecretFor == nil {
		return r
	}
	secret, ok := pairSecretFor(r.Decision.Original.SessionID)
	if !ok {
		return r
	}
	header, ack, err := HoldAckFor(r.Decision.Original.MessageID, secret)
	if err != nil {
		return r
	}
	r.AckHeader, r.Ack = header, ack
	return r
}

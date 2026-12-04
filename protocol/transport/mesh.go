// Lumos - protocol/transport / The mesh relay rules: rotating tags, the per-hop envelope and the drop checks (ADR-017 A).
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-001, SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, SRS-MSH-010, SRS-MSH-011, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, SRS-MED-017
// ADRs: ADR-017, ADR-008, ADR-015
// Threading: any (pure functions; the caller owns the dedup window)
// Notes: ADR-017 option A with the CR-013 values. The original frame travels
// untouched inside a MESH_RELAY envelope whose own header - sealed hop by hop
// by the neighbours' link key, which is the link layer's job, not this
// file's - carries the hops still left. Addressing uses a mesh tag only the
// two matched people can compute (HKDF over their static X25519 secret and
// the hour window), so a relay never learns who talks to whom, and the
// store-and-forward ack is checked against a SHA-256 commitment only the
// recipient can open. Every function is deterministic: time, the dedup view
// and who is blocked are inputs. The relay check runs in a fixed order so all
// three platforms drop for the same reason; a relay never reads the content
// (SRS-MED-017) - it decodes the original's header only. Residual risk, as
// ADR-017 records: a dishonest relay can reset hops left up to the sender's
// own budget, never above it or the ceiling, and dedup stops the copy looping.

package transport

import (
	"crypto/hkdf"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"math"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// ErrZeroPairSecret is returned for an all-zero pair secret: nothing is derived.
var ErrZeroPairSecret = errors.New("mesh: all-zero pair secret")

// MeshWindow is the tag window a time falls in: floor(unix seconds / MESH_TAG_EPOCH_SEC).
func MeshWindow(unixSec int64) uint64 {
	if unixSec < 0 {
		return 0
	}
	return uint64(unixSec) / uint64(lumosconstants.MeshTagEpochSecDefault)
}

func zero32(b [32]byte) bool {
	var acc byte
	for _, x := range b {
		acc |= x
	}
	return acc == 0
}

// MeshTag is the 16-byte session id of a mesh frame between one matched pair
// in one window: HKDF-SHA-256(ikm = pair secret, salt empty,
// info = MESH_TAG_KDF_INFO || window as u64 big-endian).
func MeshTag(pairSecret [32]byte, window uint64) ([16]byte, error) {
	var tag [16]byte
	if zero32(pairSecret) {
		return tag, ErrZeroPairSecret
	}
	info := binary.BigEndian.AppendUint64([]byte(lumosconstants.MeshTagKdfInfoValue), window)
	okm, err := hkdf.Key(sha256.New, pairSecret[:], nil, string(info), len(tag))
	if err != nil {
		return tag, err
	}
	copy(tag[:], okm)
	return tag, nil
}

// MeshAckSecret is the store-and-forward ack secret for one message:
// HKDF-SHA-256(ikm = pair secret, salt empty, info = MESH_ACK_KDF_INFO || message id).
func MeshAckSecret(pairSecret [32]byte, messageID [16]byte) ([32]byte, error) {
	var secret [32]byte
	if zero32(pairSecret) {
		return secret, ErrZeroPairSecret
	}
	info := append([]byte(lumosconstants.MeshAckKdfInfoValue), messageID[:]...)
	okm, err := hkdf.Key(sha256.New, pairSecret[:], nil, string(info), len(secret))
	if err != nil {
		return secret, err
	}
	copy(secret[:], okm)
	return secret, nil
}

// MeshCommitment is SHA-256 of an ack secret: what a relay holds beside the envelope.
func MeshCommitment(ackSecret [32]byte) [32]byte {
	return sha256.Sum256(ackSecret[:])
}

// MeshExpiry is the latest absolute expiry a sender may give a mesh frame now.
// The value is clamped to the header field's range (seconds since 1970, u32).
func MeshExpiry(nowSec int64) uint32 {
	at := nowSec + lumosconstants.MeshFrameTTLSecDefault
	switch {
	case at <= 0:
		return 0
	case at >= math.MaxUint32:
		return math.MaxUint32
	default:
		return uint32(at)
	}
}

// MeshWrap is the first envelope header for an encoded original: hops left
// equal to the original's budget, its message id and expiry, the routing
// flags of the MESH_RELAY class, and no session or sequence of its own (the
// link layer seals and numbers it).
func MeshWrap(original *wire.Header) wire.Header {
	flags, _ := RequiredFlags(lumosconstants.MessageClassMeshRelay)
	return wire.Header{
		Version:       original.Version,
		Type:          lumosconstants.MessageClassMeshRelay,
		Flags:         flags,
		MessageID:     original.MessageID,
		ExpirySeconds: original.ExpirySeconds,
		HopLimit:      original.HopLimit,
	}
}

// MeshVerdict is what a phone does with a MESH_RELAY envelope it received.
type MeshVerdict string

// Verdicts, in the order the checks run.
const (
	MeshForward          MeshVerdict = "forward"         // pass it on with one hop fewer
	MeshDeliver          MeshVerdict = "deliver"         // it is for this phone: open it, do not forward
	MeshDropMalformed    MeshVerdict = "drop_malformed"  // not a MESH_RELAY, or the original does not decode
	MeshDropTooLarge     MeshVerdict = "drop_too_large"  // the envelope payload is over its class limit
	MeshDropNotMeshClass MeshVerdict = "drop_not_mesh"   // the original's class may not ride the mesh
	MeshDropFlags        MeshVerdict = "drop_flags"      // the original's flags disagree with its class
	MeshDropMismatch     MeshVerdict = "drop_mismatch"   // envelope and original differ in message id or expiry
	MeshDropHopViolation MeshVerdict = "drop_hop"        // hops left above the budget, or the budget above the ceiling
	MeshDropNoHops       MeshVerdict = "drop_no_hops"    // hops left is zero
	MeshDropExpired      MeshVerdict = "drop_expired"    // past its expiry, beyond the skew
	MeshDropTooFar       MeshVerdict = "drop_expiry_far" // expiry later than now + TTL + skew
	MeshDropBlocked      MeshVerdict = "drop_blocked"    // from or for a blocked person
	MeshDropSeen         MeshVerdict = "drop_seen"       // already relayed or delivered
	MeshDropSpent        MeshVerdict = "drop_spent"      // valid, not ours, and no hop left to pass it on
	MeshDropLimited      MeshVerdict = "drop_limited"    // a forward this phone's relay limits refuse now (S5b, meshlimit.go)
)

// meshPass is "no verdict yet": the stage passed and the next one runs.
const meshPass MeshVerdict = ""

// MeshView is what the receiving phone knows, supplied by its caller.
type MeshView struct {
	// NeighbourBlocked: the person on the link it arrived over is blocked.
	NeighbourBlocked bool
	// Mine reports whether a tag addresses one of this phone's conversations
	// (current or previous window), and whether that person is blocked.
	Mine func(tag [16]byte) (mine, blocked bool)
	// Seen reports whether this (tag, message id) was already relayed or delivered.
	Seen func(key DedupKey) bool
}

// MeshDecision is the verdict, the hops to forward with, and the original's header.
type MeshDecision struct {
	Verdict MeshVerdict
	// ForwardHops is the next envelope's hops left; set only for MeshForward.
	ForwardHops uint8
	// Original is the decoded original's header, when it decoded.
	Original *wire.Header
}

// MeshCheck runs the ADR-017 relay rules on a received envelope, in a fixed order.
func MeshCheck(envelope *wire.Header, payload []byte, nowSec int64, view MeshView) MeshDecision {
	original, verdict := meshShape(envelope, payload)
	if verdict != meshPass {
		return MeshDecision{Verdict: verdict, Original: original}
	}
	if verdict = meshBounds(envelope, original, nowSec); verdict != meshPass {
		return MeshDecision{Verdict: verdict, Original: original}
	}
	return meshRoute(envelope, original, view)
}

// meshShape: the envelope and the original are well formed and mesh-eligible.
func meshShape(envelope *wire.Header, payload []byte) (*wire.Header, MeshVerdict) {
	if envelope.Type != lumosconstants.MessageClassMeshRelay {
		return nil, MeshDropMalformed
	}
	if limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassMeshRelay); int64(len(payload)) > limit {
		return nil, MeshDropTooLarge
	}
	inner, err := wire.Decode(payload)
	if err != nil {
		return nil, MeshDropMalformed
	}
	original := &inner.Header
	if rule, ok := lumosconstants.RouteOf(original.Type); !ok || !rule.Mesh {
		return original, MeshDropNotMeshClass
	}
	if !FlagsAgree(original.Type, original.Flags) {
		return original, MeshDropFlags
	}
	return original, meshPass
}

// meshBounds: identity, hops and time (TRS-PROTO-012: nothing raised or extended).
func meshBounds(envelope, original *wire.Header, nowSec int64) MeshVerdict {
	if envelope.MessageID != original.MessageID || envelope.ExpirySeconds != original.ExpirySeconds {
		return MeshDropMismatch
	}
	if original.HopLimit > lumosconstants.MeshHopAbsoluteCeilingDefault || envelope.HopLimit > original.HopLimit {
		return MeshDropHopViolation
	}
	if envelope.HopLimit == 0 {
		return MeshDropNoHops
	}
	expiry := int64(original.ExpirySeconds)
	if nowSec > expiry+lumosconstants.MeshClockSkewSecDefault {
		return MeshDropExpired
	}
	if expiry > nowSec+lumosconstants.MeshFrameTTLSecDefault+lumosconstants.MeshClockSkewSecDefault {
		return MeshDropTooFar
	}
	return meshPass
}

// meshRoute: block, dedup, then deliver here or pass on.
func meshRoute(envelope, original *wire.Header, view MeshView) MeshDecision {
	d := MeshDecision{Original: original}
	if view.NeighbourBlocked {
		d.Verdict = MeshDropBlocked
		return d
	}
	if view.Seen != nil && view.Seen(KeyOf(original.SessionID, original.MessageID)) {
		d.Verdict = MeshDropSeen
		return d
	}
	if view.Mine != nil {
		if mine, blocked := view.Mine(original.SessionID); blocked {
			d.Verdict = MeshDropBlocked
			return d
		} else if mine {
			d.Verdict = MeshDeliver
			return d
		}
	}
	if envelope.HopLimit <= 1 {
		d.Verdict = MeshDropSpent
		return d
	}
	d.Verdict = MeshForward
	d.ForwardHops = envelope.HopLimit - 1
	return d
}

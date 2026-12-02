// Lumos - tools/vectorgen / The mesh relay vector family: tag and ack derivations, and every relay verdict.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017, ADR-004
// Threading: build-time
// Notes: derivations come from two TESTONLY X25519 scalars, so consumers also
// check that both sides of a pair reach one secret. relay cases are built
// from one valid TEXT_MESSAGE original by changing exactly one thing; the
// view (who sent it, whether its tag is mine or blocked, whether it was
// seen) is given as booleans about the original's own tag and id. Every
// expectation comes from the Go reference.

package main

import (
	"crypto/ecdh"
	"encoding/hex"
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/transport"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

const meshVectorNow = int64(1_800_000_000)

type meshDerivation struct {
	Name           string `json:"name"`
	PrivateAHex    string `json:"testonly_private_a_hex"`
	PrivateBHex    string `json:"testonly_private_b_hex"`
	PairSecretHex  string `json:"pair_secret_hex"`
	UnixSec        int64  `json:"unix_sec"`
	Window         uint64 `json:"window"`
	TagHex         string `json:"tag_hex"`
	PreviousTagHex string `json:"previous_tag_hex"`
	MessageIDHex   string `json:"message_id_hex"`
	AckSecretHex   string `json:"ack_secret_hex"`
	CommitmentHex  string `json:"commitment_hex"`
}

type meshEnvelope struct {
	Type          int    `json:"type"`
	Flags         int    `json:"flags"`
	MessageIDHex  string `json:"message_id_hex"`
	ExpirySeconds uint32 `json:"expiry_seconds"`
	HopLimit      int    `json:"hop_limit"`
}

type meshCase struct {
	Name             string       `json:"name"`
	Envelope         meshEnvelope `json:"envelope"`
	PayloadHex       string       `json:"payload_hex,omitempty"`
	PayloadZeros     int          `json:"payload_zeros,omitempty"`
	NowSec           int64        `json:"now_sec"`
	NeighbourBlocked bool         `json:"neighbour_blocked"`
	Mine             bool         `json:"mine"`
	MineBlocked      bool         `json:"mine_blocked"`
	Seen             bool         `json:"seen"`
	ExpectVerdict    string       `json:"expect_verdict"`
	ExpectHops       int          `json:"expect_forward_hops"`
}

// meshVectorsFile is the emitted transport/mesh_relay.json.
type meshVectorsFile struct {
	fileMeta
	Derivations []meshDerivation `json:"derivations"`
	ZeroSecret  struct {
		Refused bool `json:"refused"`
	} `json:"zero_secret"`
	FirstEnvelope struct {
		OriginalHex string       `json:"original_hex"`
		Envelope    meshEnvelope `json:"envelope"`
		ExpiryAt    int64        `json:"expiry_for_now_sec"`
		Expiry      uint32       `json:"expect_expiry"`
	} `json:"first_envelope"`
	Relay []meshCase `json:"relay"`
}

func (f *meshVectorsFile) implementsIDs() []string { return f.Implements }

func buildMeshVectors(constantsHash string) (*meshVectorsFile, error) {
	file := &meshVectorsFile{fileMeta: fileMeta{
		SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
		Implements: []string{"SRS-MSH-002", "SRS-MSH-003", "SRS-MSH-004", "SRS-MSH-005", "TRS-TRN-013",
			"TRS-PROTO-012", "SRS-SAF-002"},
		KeyProvenance: KeyProvenance,
		Notes: "ADR-017 option A with the CR-013 values. derivations: pair_secret = X25519(testonly_private_a, " +
			"public(testonly_private_b)) = X25519(testonly_private_b, public(testonly_private_a)); window = floor(unix_sec / " +
			"MESH_TAG_EPOCH_SEC); tag = HKDF-SHA-256(ikm pair_secret, salt empty, info MESH_TAG_KDF_INFO || " +
			"window u64 big-endian, 16 bytes); previous_tag uses window - 1; ack_secret = HKDF-SHA-256(ikm " +
			"pair_secret, salt empty, info MESH_ACK_KDF_INFO || message_id, 32 bytes); commitment = " +
			"SHA-256(ack_secret). zero_secret: an all-zero pair secret derives nothing. first_envelope: the " +
			"MESH_RELAY header a sender wraps an original in (no session id or sequence of its own; the link " +
			"layer seals and numbers it), and the latest expiry a sender may set at a time. relay: the " +
			"envelope header after the link opened it, its payload (payload_hex, or payload_zeros zero " +
			"bytes), the receiver's clock, and its view: the neighbour it came from is blocked; the " +
			"original's tag is one of its conversations (mine) and that person is blocked (mine_blocked); " +
			"the original's (tag, message id) was already relayed or delivered (seen). Checks run in this " +
			"order: envelope class, payload size, the original decodes, its class may ride the mesh, its " +
			"flags agree, message id and expiry match, hops (budget <= MESH_HOP_ABSOLUTE_CEILING and hops " +
			"left <= budget, then hops left > 0), expiry with MESH_CLOCK_SKEW_SEC (not past, not later than " +
			"now + MESH_FRAME_TTL_SEC + skew), neighbour blocked, seen, mine (blocked or deliver), then " +
			"forward with hops left - 1 or drop_spent at the last hop.",
	}}
	derivs, err := meshDerivations()
	if err != nil {
		return nil, err
	}
	file.Derivations = derivs
	var zero [32]byte
	_, zerr := transport.MeshTag(zero, 1)
	file.ZeroSecret.Refused = zerr != nil
	original, encoded, err := meshVectorOriginal(nil)
	if err != nil {
		return nil, err
	}
	env := transport.MeshWrap(&original)
	file.FirstEnvelope.OriginalHex = hex.EncodeToString(encoded)
	file.FirstEnvelope.Envelope = meshEnvelopeOf(&env)
	file.FirstEnvelope.ExpiryAt = meshVectorNow
	file.FirstEnvelope.Expiry = transport.MeshExpiry(meshVectorNow)
	for _, c := range meshCases() {
		filled, err := runMeshCase(c)
		if err != nil {
			return nil, err
		}
		file.Relay = append(file.Relay, filled)
	}
	return file, nil
}

func meshDerivations() ([]meshDerivation, error) {
	var out []meshDerivation
	for i, at := range []int64{meshVectorNow, 1_700_000_123, meshVectorNow + lumosconstants.MeshTagEpochSecDefault - 1} {
		a := testonlyBytes(fmt.Sprintf("mesh pair %d a", i), 32)
		b := testonlyBytes(fmt.Sprintf("mesh pair %d b", i), 32)
		pa, err := ecdh.X25519().NewPrivateKey(a)
		if err != nil {
			return nil, err
		}
		pb, err := ecdh.X25519().NewPrivateKey(b)
		if err != nil {
			return nil, err
		}
		s, err := pa.ECDH(pb.PublicKey())
		if err != nil {
			return nil, err
		}
		var secret [32]byte
		copy(secret[:], s)
		w := transport.MeshWindow(at)
		tag, err := transport.MeshTag(secret, w)
		if err != nil {
			return nil, err
		}
		prev, err := transport.MeshTag(secret, w-1)
		if err != nil {
			return nil, err
		}
		id := testonly16(fmt.Sprintf("mesh message %d", i))
		ack, err := transport.MeshAckSecret(secret, id)
		if err != nil {
			return nil, err
		}
		c := transport.MeshCommitment(ack)
		out = append(out, meshDerivation{
			Name: fmt.Sprintf("pair %d at %d", i, at), PrivateAHex: hex.EncodeToString(a),
			PrivateBHex: hex.EncodeToString(b), PairSecretHex: hex.EncodeToString(secret[:]), UnixSec: at,
			Window: w, TagHex: hex.EncodeToString(tag[:]), PreviousTagHex: hex.EncodeToString(prev[:]),
			MessageIDHex: hex.EncodeToString(id[:]), AckSecretHex: hex.EncodeToString(ack[:]),
			CommitmentHex: hex.EncodeToString(c[:]),
		})
	}
	return out, nil
}

func meshVectorOriginal(mutate func(*wire.Header)) (wire.Header, []byte, error) {
	flags, _ := transport.RequiredFlags(lumosconstants.MessageClassTextMessage)
	h := wire.Header{
		Version: lumosconstants.ProtocolVersionEncoded, Type: lumosconstants.MessageClassTextMessage, Flags: flags,
		SessionID: testonly16("mesh tag"), MessageID: testonly16("mesh relayed message"),
		ExpirySeconds: transport.MeshExpiry(meshVectorNow), HopLimit: lumosconstants.MeshHopDefaultDefault,
	}
	if mutate != nil {
		mutate(&h)
	}
	encoded, err := wire.Encode(&wire.Frame{Header: h, Payload: testonlyBytes("mesh sealed body", 40)})
	return h, encoded, err
}

func meshEnvelopeOf(h *wire.Header) meshEnvelope {
	return meshEnvelope{Type: int(h.Type), Flags: int(h.Flags), MessageIDHex: hex.EncodeToString(h.MessageID[:]),
		ExpirySeconds: h.ExpirySeconds, HopLimit: int(h.HopLimit)}
}

type meshSpec struct {
	name     string
	original func(*wire.Header)
	envelope func(*wire.Header)
	garbage  bool
	zeros    int
	now      int64
	c        meshCase // the view booleans
}

func meshCases() []meshSpec {
	ttl, skew := int64(lumosconstants.MeshFrameTTLSecDefault), int64(lumosconstants.MeshClockSkewSecDefault)
	return []meshSpec{
		{name: "valid and not mine: forward with one hop fewer"},
		{name: "mine: deliver", c: meshCase{Mine: true}},
		{name: "not a MESH_RELAY envelope", envelope: func(h *wire.Header) { h.Type = lumosconstants.MessageClassStoreForward }},
		{name: "the original does not decode", garbage: true},
		{name: "payload over the class limit", zeros: 32769},
		{name: "a profile never rides the mesh", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassProfileFull
			h.Flags, _ = transport.RequiredFlags(h.Type)
		}},
		{name: "a consent request never rides the mesh", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassInterestRequest
			h.Flags, _ = transport.RequiredFlags(h.Type)
		}},
		{name: "media may ride the mesh", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassObjectChunk
			h.Flags, _ = transport.RequiredFlags(h.Type)
		}},
		{name: "flags disagree with the class", original: func(h *wire.Header) { h.Flags = lumosconstants.FrameFlagLocalOnlyDefault }},
		{name: "message id differs", envelope: func(h *wire.Header) { h.MessageID[15] ^= 1 }},
		{name: "expiry differs", envelope: func(h *wire.Header) { h.ExpirySeconds++ }},
		{name: "hops left above the sender's budget", envelope: func(h *wire.Header) { h.HopLimit++ }},
		{name: "budget above the absolute ceiling", original: func(h *wire.Header) { h.HopLimit = 6 },
			envelope: func(h *wire.Header) { h.HopLimit = 6 }},
		{name: "no hops left", envelope: func(h *wire.Header) { h.HopLimit = 0 }},
		{name: "expired beyond the skew", now: meshVectorNow + ttl + skew + 1},
		{name: "expired but within the skew", now: meshVectorNow + ttl + skew},
		{name: "expiry further ahead than TTL plus skew", now: meshVectorNow - skew - 1},
		{name: "expiry exactly TTL plus skew ahead", now: meshVectorNow - skew},
		{name: "from a blocked neighbour", c: meshCase{NeighbourBlocked: true, Mine: true}},
		{name: "for a person this phone blocked", c: meshCase{Mine: true, MineBlocked: true}},
		{name: "seen before", c: meshCase{Seen: true, Mine: true}},
		{name: "last hop and not mine", envelope: func(h *wire.Header) { h.HopLimit = 1 }},
		{name: "last hop and mine", envelope: func(h *wire.Header) { h.HopLimit = 1 }, c: meshCase{Mine: true}},
		{name: "budget at the ceiling", original: func(h *wire.Header) { h.HopLimit = 5 },
			envelope: func(h *wire.Header) { h.HopLimit = 5 }},
	}
}

func runMeshCase(s meshSpec) (meshCase, error) {
	original, encoded, err := meshVectorOriginal(s.original)
	if err != nil {
		return meshCase{}, err
	}
	env := transport.MeshWrap(&original)
	if s.envelope != nil {
		s.envelope(&env)
	}
	c := s.c
	c.Name = s.name
	c.Envelope = meshEnvelopeOf(&env)
	c.NowSec = s.now
	if c.NowSec == 0 {
		c.NowSec = meshVectorNow
	}
	payload := encoded
	switch {
	case s.garbage:
		payload = encoded[:20]
		c.PayloadHex = hex.EncodeToString(payload)
	case s.zeros > 0:
		payload = make([]byte, s.zeros)
		c.PayloadZeros = s.zeros
	default:
		c.PayloadHex = hex.EncodeToString(payload)
	}
	view := transport.MeshView{
		NeighbourBlocked: c.NeighbourBlocked,
		Mine:             func([16]byte) (bool, bool) { return c.Mine, c.MineBlocked },
		Seen:             func(transport.DedupKey) bool { return c.Seen },
	}
	d := transport.MeshCheck(&env, payload, c.NowSec, view)
	c.ExpectVerdict = string(d.Verdict)
	c.ExpectHops = int(d.ForwardHops)
	return c, nil
}

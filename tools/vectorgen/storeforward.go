// Lumos - tools/vectorgen / The store-and-forward vector family: the class-49 codec, the hold window, holder timelines and the recipient's receipt.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017, ADR-004
// Threading: build-time
// Notes: WP-06 S6 (CR-013 layouts, CR-015 values and readings). register
// repeats the store's register values so a consumer that reads the wrong
// symbol fails at once. codec pins both payload layouts and both envelope
// headers on one original, with the malformed shapes. window pins the hold
// deadline. holder_timelines step a store built with small explicit limits
// through holds, acks, sweeps and offers; every step records the outcome and
// the counts after it, so Java and Swift refuse, evict, delete and offer the
// same entries in the same order. recipient runs the receipt on one
// original addressed to the pair of derivation 0 of mesh_relay.json. Every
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

type sfMalformed struct {
	Name         string `json:"name"`
	PayloadHex   string `json:"payload_hex"`
	ExpectKind   int    `json:"expect_kind"`
	ExpectHoldOK bool   `json:"expect_hold_decodes"`
	ExpectAckOK  bool   `json:"expect_ack_decodes"`
}

type sfCodec struct {
	OriginalHex      string        `json:"original_hex"`
	PairSecretHex    string        `json:"pair_secret_hex"`
	MessageIDHex     string        `json:"message_id_hex"`
	AckSecretHex     string        `json:"ack_secret_hex"`
	CommitmentHex    string        `json:"commitment_hex"`
	HoldPayloadHex   string        `json:"hold_payload_hex"`
	HoldEnvelope     meshEnvelope  `json:"hold_envelope"`
	AckPayloadHex    string        `json:"ack_payload_hex"`
	AckEnvelope      meshEnvelope  `json:"ack_envelope"`
	TooLargeOriginal int           `json:"hold_refused_for_original_len"`
	LargestOriginal  int           `json:"hold_allowed_for_original_len"`
	Malformed        []sfMalformed `json:"malformed"`
}

type sfWindow struct {
	TTLSec         int64  `json:"ttl_sec"`
	ExpirySeconds  uint32 `json:"expiry_seconds"`
	ExpectDeadline int64  `json:"expect_deadline"`
}

type sfStep struct {
	Op                 string        `json:"op"`
	NowSec             int64         `json:"now_sec"`
	Neighbour          int           `json:"neighbour,omitempty"`
	Load               string        `json:"load,omitempty"`
	Envelope           *meshEnvelope `json:"envelope,omitempty"`
	PayloadHex         string        `json:"payload_hex,omitempty"`
	Mine               bool          `json:"mine,omitempty"`
	MineBlocked        bool          `json:"mine_blocked,omitempty"`
	NeighbourBlocked   bool          `json:"neighbour_blocked,omitempty"`
	Seen               bool          `json:"seen,omitempty"`
	MessageIDHex       string        `json:"message_id_hex,omitempty"`
	AckSecretHex       string        `json:"ack_secret_hex,omitempty"`
	Expect             string        `json:"expect,omitempty"`
	ExpectSwept        int           `json:"expect_swept"`
	ExpectOfferedIDs   []string      `json:"expect_offered_message_ids_hex"`
	ExpectEnvelopes    int           `json:"expect_envelopes"`
	ExpectBytes        int           `json:"expect_bytes"`
	ExpectTags         int           `json:"expect_tags"`
	ExpectLimiterTotal int           `json:"expect_limiter_total"`
}

type sfTimeline struct {
	Name                string   `json:"name"`
	Envelopes           int      `json:"envelopes"`
	Bytes               int      `json:"bytes"`
	TTLSec              int64    `json:"ttl_sec"`
	Tags                int      `json:"tags"`
	LimiterPerNeighbour int      `json:"limiter_per_neighbour"`
	LimiterTotal        int      `json:"limiter_total"`
	Steps               []sfStep `json:"steps"`
}

type sfRecipient struct {
	Name              string        `json:"name"`
	Envelope          meshEnvelope  `json:"envelope"`
	PayloadHex        string        `json:"payload_hex,omitempty"`
	PayloadZeros      int           `json:"payload_zeros,omitempty"`
	NowSec            int64         `json:"now_sec"`
	PairSecretHex     string        `json:"pair_secret_hex,omitempty"`
	MineBlocked       bool          `json:"mine_blocked"`
	NeighbourBlocked  bool          `json:"neighbour_blocked"`
	Seen              bool          `json:"seen"`
	ExpectVerdict     string        `json:"expect_verdict"`
	ExpectOriginalHex string        `json:"expect_original_hex,omitempty"`
	ExpectAckHex      string        `json:"expect_ack_hex,omitempty"`
	ExpectAckEnvelope *meshEnvelope `json:"expect_ack_envelope,omitempty"`
}

// storeForwardFile is the emitted transport/store_forward.json.
type storeForwardFile struct {
	fileMeta
	Register struct {
		TTLSec          int `json:"ttl_sec"`
		QuotaEnvelopes  int `json:"quota_envelopes"`
		QuotaBytes      int `json:"quota_bytes"`
		TagsMax         int `json:"tags_max"`
		KindHold        int `json:"kind_hold"`
		KindAck         int `json:"kind_ack"`
		AckTotalLen     int `json:"ack_total_len"`
		HoldHopFresh    int `json:"hold_hop_fresh"`
		HoldHopReleased int `json:"hold_hop_released"`
	} `json:"register"`
	Codec     sfCodec       `json:"codec"`
	Window    []sfWindow    `json:"window"`
	Timelines []sfTimeline  `json:"holder_timelines"`
	Recipient []sfRecipient `json:"recipient"`
}

func (f *storeForwardFile) implementsIDs() []string { return f.Implements }

// sfPair is the pair of derivation 0: the recipient's secret, tag and message id.
type sfPair struct {
	secret    [32]byte
	tag       [16]byte
	messageID [16]byte
}

func storeForwardPair() (sfPair, error) {
	var p sfPair
	pa, err := ecdh.X25519().NewPrivateKey(testonlyBytes("mesh pair 0 a", 32))
	if err != nil {
		return p, err
	}
	pb, err := ecdh.X25519().NewPrivateKey(testonlyBytes("mesh pair 0 b", 32))
	if err != nil {
		return p, err
	}
	s, err := pa.ECDH(pb.PublicKey())
	if err != nil {
		return p, err
	}
	copy(p.secret[:], s)
	p.tag, err = transport.MeshTag(p.secret, transport.MeshWindow(meshVectorNow))
	if err != nil {
		return p, err
	}
	p.messageID = testonly16("mesh message 0")
	return p, nil
}

func buildStoreForwardVectors(constantsHash string) (*storeForwardFile, error) {
	file := &storeForwardFile{fileMeta: fileMeta{
		SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
		Implements: []string{"SRS-MSH-006", "SRS-MSH-008", "SRS-MSH-011", "SRS-MED-017", "TRS-TRN-013",
			"TRS-PROTO-012", "SRS-SAF-002"},
		KeyProvenance: KeyProvenance,
		Notes: "WP-06 S6: store-and-forward (ADR-017 A, CR-013 layouts, CR-015 values and readings). register: the " +
			"store's register values and the two hop bytes; a consumer asserts them against its generated " +
			"constants. codec: one original addressed to the pair of mesh_relay.json derivation 0; hold payload " +
			"= kind_hold || SHA-256(ack_secret) || original; the hold envelope repeats the original's message id " +
			"and expiry, has no session id and hop byte 1; ack payload = kind_ack || message id || ack secret " +
			"(ack_total_len bytes); the ack envelope names the message id with expiry 0 and hop byte 0; a hold " +
			"whose original is longer than hold_allowed_for_original_len is refused at the sender; malformed " +
			"gives each shape's kind (-1 for none) and whether it decodes as a hold or an ack. window: deadline " +
			"= (expiry_seconds - MESH_FRAME_TTL_SEC) + ttl_sec. holder_timelines: a store built with the given " +
			"limits and a limiter (per neighbour, total; constrained 50, table 8) are stepped in order. hold: the " +
			"envelope and payload arrive from neighbour (byte 0 of a zero identity) under load with the view " +
			"booleans; the checks run as the recipient section says with the store's ttl_sec in place of the " +
			"register's, then: a delivery or a drop touches nothing; expired holds are swept; paused refuses; " +
			"a (tag, message id) already held is duplicate; a tag at envelopes is refused_quota_envelopes; a " +
			"tag whose bytes plus this payload exceed bytes is refused_quota_bytes; a new tag at the tag cap " +
			"evicts every hold of the tag least recently touched (a hold admitted or an ack accepted); then " +
			"held. ack: sweep, then every hold with that message id whose commitment is SHA-256(ack_secret) " +
			"goes, oldest first (deleted); holds with the id and no match stay (no_match); none with the id is " +
			"unknown. sweep: how many holds past deadline + MESH_CLOCK_SKEW_SEC went. offer: sweep, then nothing " +
			"while paused, else each hold oldest first that the limiter admits under the neighbour it came " +
			"from, released with hop byte 0 (the ids in order); refused holds stay. After every step: the " +
			"store's envelopes, payload bytes, tags and the limiter's total. recipient: HoldReceive on the " +
			"envelope and payload at now_sec; pair_secret_hex present means the original's tag is mine (the " +
			"recipient's secret for the ack), mine_blocked that this phone blocked that person. Checks, in " +
			"order: envelope class 49, payload size, kind_hold with an original behind it, the original " +
			"decodes, its class may ride the mesh, its flags agree, message id and expiry match, hops (budget " +
			"<= MESH_HOP_ABSOLUTE_CEILING, hop byte <= 1), not past deadline + skew, expiry not later than now " +
			"+ MESH_FRAME_TTL_SEC + skew, neighbour blocked, mine (blocked, then seen, then deliver), then hop " +
			"byte 0 is drop_spent and 1 is hold. seen gates the delivery only: a phone that relayed the text " +
			"live still holds it, and a second hold of one (tag, message id) is the store's duplicate. A " +
			"delivery answers with the ack derived from the recipient's own pair secret, whatever the carried " +
			"commitment says.",
	}}
	file.Register.TTLSec = lumosconstants.StoreForwardTTLSecDefault
	file.Register.QuotaEnvelopes = lumosconstants.StoreForwardQuotaEnvelopes
	file.Register.QuotaBytes = lumosconstants.StoreForwardQuotaBytes
	file.Register.TagsMax = lumosconstants.StoreForwardTagsMaxDefault
	file.Register.KindHold = lumosconstants.StoreForwardLayoutKindHold
	file.Register.KindAck = lumosconstants.StoreForwardLayoutKindAck
	file.Register.AckTotalLen = lumosconstants.StoreForwardLayoutAckTotalLen
	file.Register.HoldHopFresh = int(transport.HoldHopFresh)
	file.Register.HoldHopReleased = int(transport.HoldHopReleased)
	pair, err := storeForwardPair()
	if err != nil {
		return nil, err
	}
	if file.Codec, err = storeForwardCodec(pair); err != nil {
		return nil, err
	}
	file.Window = storeForwardWindows()
	timelines, err := storeForwardTimelines()
	if err != nil {
		return nil, err
	}
	file.Timelines = timelines
	if file.Recipient, err = storeForwardRecipient(pair); err != nil {
		return nil, err
	}
	return file, nil
}

// sfOriginal is a valid original addressed to the pair, with the pair's message id.
func sfOriginal(pair sfPair, mutate func(*wire.Header)) (wire.Header, []byte, error) {
	return meshVectorOriginal(func(h *wire.Header) {
		h.SessionID, h.MessageID = pair.tag, pair.messageID
		if mutate != nil {
			mutate(h)
		}
	})
}

func storeForwardCodec(pair sfPair) (sfCodec, error) {
	var c sfCodec
	original, encoded, err := sfOriginal(pair, nil)
	if err != nil {
		return c, err
	}
	secret, err := transport.MeshAckSecret(pair.secret, pair.messageID)
	if err != nil {
		return c, err
	}
	commitment := transport.MeshCommitment(secret)
	hold, err := transport.HoldPayload(commitment, encoded)
	if err != nil {
		return c, err
	}
	ack := transport.AckPayload(pair.messageID, secret)
	holdEnv, ackEnv := transport.HoldWrap(&original), transport.AckWrap(pair.messageID)
	c = sfCodec{
		OriginalHex: hex.EncodeToString(encoded), PairSecretHex: hex.EncodeToString(pair.secret[:]),
		MessageIDHex: hex.EncodeToString(pair.messageID[:]), AckSecretHex: hex.EncodeToString(secret[:]),
		CommitmentHex: hex.EncodeToString(commitment[:]), HoldPayloadHex: hex.EncodeToString(hold),
		HoldEnvelope: meshEnvelopeOf(&holdEnv), AckPayloadHex: hex.EncodeToString(ack), AckEnvelope: meshEnvelopeOf(&ackEnv),
	}
	limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassStoreForward)
	prefix := lumosconstants.StoreForwardLayoutKindLen + lumosconstants.StoreForwardLayoutCommitmentLen
	c.LargestOriginal = int(limit) - prefix
	c.TooLargeOriginal = c.LargestOriginal + 1
	if _, err := transport.HoldPayload(commitment, make([]byte, c.LargestOriginal)); err != nil {
		return c, fmt.Errorf("store-forward: the largest hold should be allowed: %w", err)
	}
	if _, err := transport.HoldPayload(commitment, make([]byte, c.TooLargeOriginal)); err == nil {
		return c, fmt.Errorf("store-forward: one byte over the limit should be refused")
	}
	shapes := []struct {
		name    string
		payload []byte
	}{
		{"empty", nil},
		{"a bare hold kind", []byte{lumosconstants.StoreForwardLayoutKindHold}},
		{"a hold with no original behind the commitment", hold[:prefix]},
		{"a hold with one byte of original", hold[:prefix+1]},
		{"an unknown kind", append([]byte{3}, hold[1:]...)},
		{"an ack one byte short", ack[:len(ack)-1]},
		{"an ack one byte long", append(append([]byte{}, ack...), 0)},
		{"an ack with the hold kind", append([]byte{lumosconstants.StoreForwardLayoutKindHold}, ack[1:]...)},
		{"the hold itself", hold},
		{"the ack itself", ack},
	}
	for _, s := range shapes {
		m := sfMalformed{Name: s.name, PayloadHex: hex.EncodeToString(s.payload), ExpectKind: -1}
		if kind, ok := transport.StoreForwardKind(s.payload); ok {
			m.ExpectKind = int(kind)
		}
		_, _, herr := transport.DecodeHold(s.payload)
		_, _, aerr := transport.DecodeAck(s.payload)
		m.ExpectHoldOK, m.ExpectAckOK = herr == nil, aerr == nil
		c.Malformed = append(c.Malformed, m)
	}
	return c, nil
}

func storeForwardWindows() []sfWindow {
	expiry := transport.MeshExpiry(meshVectorNow)
	var out []sfWindow
	for _, ttl := range []int64{lumosconstants.StoreForwardTTLSecDefault, lumosconstants.StoreForwardTTLSecMin, lumosconstants.StoreForwardTTLSecMax} {
		for _, e := range []uint32{expiry, expiry - 42, 0, ^uint32(0)} {
			out = append(out, sfWindow{TTLSec: ttl, ExpirySeconds: e, ExpectDeadline: transport.HoldDeadlineWith(e, ttl)})
		}
	}
	return out
}

// sfHold is a fresh hold for a tag byte and an id byte; the commitment secret is testonly from both.
func sfHold(tag, id byte) (wire.Header, []byte, [16]byte, [32]byte, error) {
	original, encoded, err := meshVectorOriginal(func(h *wire.Header) {
		h.SessionID = testonly16(fmt.Sprintf("hold tag %d", tag))
		h.MessageID = testonly16(fmt.Sprintf("hold message %d", id))
	})
	if err != nil {
		return wire.Header{}, nil, [16]byte{}, [32]byte{}, err
	}
	var secret [32]byte
	copy(secret[:], testonlyBytes(fmt.Sprintf("hold secret %d %d", tag, id), 32))
	payload, err := transport.HoldPayload(transport.MeshCommitment(secret), encoded)
	return transport.HoldWrap(&original), payload, original.MessageID, secret, err
}

// a timeline step the generator will run; the expectations are filled from the reference.
type sfStepSpec struct {
	op        string
	now       int64
	tag, id   byte
	neighbour int
	load      transport.MeshLoad
	mine      bool
	mineBlk   bool
	nbrBlk    bool
	seen      bool
	hop       int // -1: the fresh hold as wrapped; otherwise the hop byte to set
	wrongKey  bool
}

type sfTimelineSpec struct {
	name                   string
	envelopes, bytes, tags int
	ttl                    int64
	per, total             int
	steps                  []sfStepSpec
}

func sfTimelineSpecs(payloadLen int) []sfTimelineSpec {
	const T = meshVectorNow
	ttl, minTTL := int64(lumosconstants.StoreForwardTTLSecDefault), int64(lumosconstants.StoreForwardTTLSecMin)
	skew := int64(lumosconstants.MeshClockSkewSecDefault)
	window := int64(lumosconstants.MeshRelayWindowSecDefault)
	hold := func(tag, id byte, n int, load transport.MeshLoad) sfStepSpec {
		return sfStepSpec{op: "hold", now: T, tag: tag, id: id, neighbour: n, load: load, hop: -1}
	}
	normal, paused := transport.MeshLoadNormal, transport.MeshLoadPaused
	return []sfTimelineSpec{
		{name: "the tag's envelope quota leaves another tag untouched", envelopes: 2, bytes: 1 << 20, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 2, 1, normal), hold(1, 3, 1, normal), hold(2, 1, 1, normal)}},
		{name: "the tag's byte quota counts the stored payload", envelopes: 50, bytes: 2*payloadLen + 1, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 2, 1, normal), hold(1, 3, 1, normal), hold(2, 1, 1, normal)}},
		{name: "a duplicate changes nothing", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 1, 2, normal)}},
		{name: "paused admits nothing new, keeps what it holds and offers nothing; resumed it holds again", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 2, 1, paused), {op: "sweep", now: T + 10}, {op: "offer", now: T + 10, load: paused},
				hold(1, 2, 1, normal), {op: "offer", now: T + 10, load: normal}}},
		{name: "the sweep deletes one second after the deadline plus the skew", envelopes: 50, bytes: 1 << 20, ttl: minTTL, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(2, 1, 1, normal), {op: "sweep", now: T + minTTL + skew}, {op: "sweep", now: T + minTTL + skew + 1},
				{op: "hold", now: T + minTTL + skew + 1, tag: 1, id: 2, neighbour: 1, load: normal, hop: -1}}},
		{name: "the tag cap evicts every hold of the tag least recently touched; an ack touches its tag", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 2, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 2, 1, normal), hold(2, 1, 1, normal), hold(1, 3, 1, normal), hold(3, 1, 1, normal),
				{op: "ack", now: T, tag: 1, id: 1}, hold(4, 1, 1, normal)}},
		{name: "an ack opens only its own commitment", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(2, 1, 1, normal), {op: "ack", now: T, tag: 1, id: 1, wrongKey: true},
				{op: "ack", now: T, tag: 1, id: 1}, {op: "ack", now: T, tag: 2, id: 1}, {op: "ack", now: T, tag: 1, id: 1}}},
		{name: "offers pass the relay limits under the neighbour each hold came from, oldest first", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 8, per: 1, total: 10,
			steps: []sfStepSpec{hold(1, 1, 1, normal), hold(1, 2, 1, normal), hold(2, 1, 2, normal), {op: "offer", now: T, load: normal},
				{op: "offer", now: T, load: normal}, {op: "offer", now: T + window, load: normal}, {op: "offer", now: T + window, load: transport.MeshLoadConstrained}}},
		{name: "a delivery, a released copy and a drop touch nothing", envelopes: 50, bytes: 1 << 20, ttl: ttl, tags: 8, per: 5, total: 50,
			steps: []sfStepSpec{{op: "hold", now: T, tag: 1, id: 1, neighbour: 1, load: normal, mine: true, hop: -1},
				{op: "hold", now: T, tag: 1, id: 1, neighbour: 1, load: normal, hop: 0},
				{op: "hold", now: T, tag: 1, id: 1, neighbour: 1, load: normal, nbrBlk: true, hop: -1},
				{op: "hold", now: T, tag: 1, id: 1, neighbour: 1, load: normal, mine: true, seen: true, hop: -1},
				{op: "hold", now: T, tag: 1, id: 1, neighbour: 1, load: normal, mine: true, mineBlk: true, hop: -1},
				hold(1, 1, 1, normal)}},
	}
}

func storeForwardTimelines() ([]sfTimeline, error) {
	_, payload, _, _, err := sfHold(1, 1)
	if err != nil {
		return nil, err
	}
	var out []sfTimeline
	for _, spec := range sfTimelineSpecs(len(payload)) {
		tl, err := runStoreForwardTimeline(spec)
		if err != nil {
			return nil, err
		}
		out = append(out, tl)
	}
	return out, nil
}

func runStoreForwardTimeline(spec sfTimelineSpec) (sfTimeline, error) {
	s := transport.NewHeldStoreWith(spec.envelopes, spec.bytes, spec.ttl, spec.tags)
	l := transport.NewMeshLimiterWith(spec.per, spec.total, 50, 8)
	out := sfTimeline{Name: spec.name, Envelopes: spec.envelopes, Bytes: spec.bytes, TTLSec: spec.ttl, Tags: spec.tags,
		LimiterPerNeighbour: spec.per, LimiterTotal: spec.total}
	for _, st := range spec.steps {
		step := sfStep{Op: st.op, NowSec: st.now, ExpectOfferedIDs: []string{}}
		switch st.op {
		case "hold":
			env, payload, _, _, err := sfHold(st.tag, st.id)
			if err != nil {
				return out, err
			}
			if st.hop >= 0 {
				env.HopLimit = uint8(st.hop)
			}
			view := transport.MeshView{
				NeighbourBlocked: st.nbrBlk,
				Mine:             func([16]byte) (bool, bool) { return st.mine, st.mineBlk },
				Seen:             func(transport.DedupKey) bool { return st.seen },
			}
			d := s.Hold(&env, payload, st.now, view, meshLimitNeighbour(st.neighbour), st.load)
			e := meshEnvelopeOf(&env)
			step.Envelope, step.PayloadHex, step.Neighbour, step.Load = &e, hex.EncodeToString(payload), st.neighbour, st.load.String()
			step.Mine, step.MineBlocked, step.NeighbourBlocked, step.Seen = st.mine, st.mineBlk, st.nbrBlk, st.seen
			step.Expect = string(d.Verdict)
		case "ack":
			_, _, id, secret, err := sfHold(st.tag, st.id)
			if err != nil {
				return out, err
			}
			if st.wrongKey {
				secret[0] ^= 0xFF
			}
			step.MessageIDHex, step.AckSecretHex = hex.EncodeToString(id[:]), hex.EncodeToString(secret[:])
			step.Expect = string(s.Ack(id, secret, st.now))
		case "sweep":
			step.ExpectSwept = s.Sweep(st.now)
		case "offer":
			step.Load = st.load.String()
			for _, h := range s.Offer(st.now, l, st.load) {
				if h.Header.HopLimit != transport.HoldHopReleased {
					return out, fmt.Errorf("store-forward: an offer must be released")
				}
				step.ExpectOfferedIDs = append(step.ExpectOfferedIDs, hex.EncodeToString(h.Header.MessageID[:]))
			}
		default:
			return out, fmt.Errorf("store-forward: unknown op %q", st.op)
		}
		step.ExpectEnvelopes, step.ExpectBytes, step.ExpectTags, step.ExpectLimiterTotal = s.Envelopes(), s.Bytes(), s.Tags(), l.Total()
		out.Steps = append(out.Steps, step)
	}
	return out, nil
}

type sfRecipientSpec struct {
	name     string
	original func(*wire.Header)
	envelope func(*wire.Header)
	payload  func([]byte) []byte
	zeros    int
	now      int64
	mine     bool
	mineBlk  bool
	nbrBlk   bool
	seen     bool
	spoil    bool
}

func sfRecipientSpecs() []sfRecipientSpec {
	deadline := meshVectorNow + lumosconstants.StoreForwardTTLSecDefault
	skew := int64(lumosconstants.MeshClockSkewSecDefault)
	prefix := lumosconstants.StoreForwardLayoutKindLen + lumosconstants.StoreForwardLayoutCommitmentLen
	return []sfRecipientSpec{
		{name: "mine: deliver and ack", mine: true},
		{name: "mine at the deadline plus the skew, long past the mesh expiry: deliver", mine: true, now: deadline + skew},
		{name: "mine one second later: expired", mine: true, now: deadline + skew + 1},
		{name: "a spoilt commitment cannot stop delivery or change the ack", mine: true, spoil: true},
		{name: "mine, released by a holder: deliver", mine: true, envelope: func(h *wire.Header) { h.HopLimit = transport.HoldHopReleased }},
		{name: "not mine and fresh: hold"},
		{name: "not mine, released: drop_spent", envelope: func(h *wire.Header) { h.HopLimit = transport.HoldHopReleased }},
		{name: "hop byte above one", envelope: func(h *wire.Header) { h.HopLimit = 2 }},
		{name: "budget above the ceiling", original: func(h *wire.Header) { h.HopLimit = 6 }},
		{name: "from a blocked neighbour", mine: true, nbrBlk: true},
		{name: "for a person this phone blocked", mine: true, mineBlk: true},
		{name: "seen before, mine: delivered once", mine: true, seen: true},
		{name: "seen before, not mine: still hold", seen: true},
		{name: "not a STORE_FORWARD envelope", envelope: func(h *wire.Header) { h.Type = lumosconstants.MessageClassMeshRelay }},
		{name: "an ack is not a hold", payload: func([]byte) []byte { return transport.AckPayload([16]byte{}, [32]byte{}) }},
		{name: "an unknown kind", payload: func(p []byte) []byte { p[0] = 3; return p }},
		{name: "no original behind the commitment", payload: func(p []byte) []byte { return p[:prefix] }},
		{name: "the original does not decode", payload: func(p []byte) []byte { return p[:prefix+20] }},
		{name: "payload over the class limit", zeros: 32769},
		{name: "a profile is never held", original: func(h *wire.Header) {
			h.Type = lumosconstants.MessageClassProfileFull
			h.Flags, _ = transport.RequiredFlags(h.Type)
		}},
		{name: "flags disagree with the class", original: func(h *wire.Header) { h.Flags = lumosconstants.FrameFlagLocalOnlyDefault }},
		{name: "message id differs", envelope: func(h *wire.Header) { h.MessageID[15] ^= 1 }},
		{name: "expiry differs", envelope: func(h *wire.Header) { h.ExpirySeconds++ }},
		{name: "expiry further ahead than TTL plus skew", now: meshVectorNow - skew - 1},
		{name: "expiry exactly TTL plus skew ahead", now: meshVectorNow - skew},
	}
}

func storeForwardRecipient(pair sfPair) ([]sfRecipient, error) {
	secret, err := transport.MeshAckSecret(pair.secret, pair.messageID)
	if err != nil {
		return nil, err
	}
	var out []sfRecipient
	for _, s := range sfRecipientSpecs() {
		original, encoded, err := sfOriginal(pair, s.original)
		if err != nil {
			return nil, err
		}
		commitment := transport.MeshCommitment(secret)
		if s.spoil {
			commitment[0] ^= 0xFF
		}
		payload, err := transport.HoldPayload(commitment, encoded)
		if err != nil {
			return nil, err
		}
		env := transport.HoldWrap(&original)
		if s.envelope != nil {
			s.envelope(&env)
		}
		c := sfRecipient{Name: s.name, NowSec: s.now, MineBlocked: s.mineBlk, NeighbourBlocked: s.nbrBlk, Seen: s.seen}
		if c.NowSec == 0 {
			c.NowSec = meshVectorNow
		}
		switch {
		case s.zeros > 0:
			payload = make([]byte, s.zeros)
			c.PayloadZeros = s.zeros
		case s.payload != nil:
			payload = s.payload(payload)
			c.PayloadHex = hex.EncodeToString(payload)
		default:
			c.PayloadHex = hex.EncodeToString(payload)
		}
		c.Envelope = meshEnvelopeOf(&env)
		if s.mine {
			c.PairSecretHex = hex.EncodeToString(pair.secret[:])
		}
		view := transport.MeshView{
			NeighbourBlocked: s.nbrBlk,
			Mine:             func([16]byte) (bool, bool) { return s.mine, s.mineBlk },
			Seen:             func(transport.DedupKey) bool { return s.seen },
		}
		lookup := func([16]byte) ([32]byte, bool) { return pair.secret, s.mine }
		r := transport.HoldReceive(&env, payload, c.NowSec, view, lookup)
		c.ExpectVerdict = string(r.Decision.Verdict)
		if r.Decision.Verdict == transport.HoldDeliver {
			c.ExpectOriginalHex = hex.EncodeToString(r.Decision.Encoded)
			c.ExpectAckHex = hex.EncodeToString(r.Ack)
			ackEnv := meshEnvelopeOf(&r.AckHeader)
			c.ExpectAckEnvelope = &ackEnv
		}
		out = append(out, c)
	}
	return out, nil
}

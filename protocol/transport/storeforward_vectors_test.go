// Lumos - protocol/transport / Replays transport/store_forward.json: the codec, the hold window, the holder timelines and the recipient's receipt.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, TRS-TST-001, TRS-CONST-005
// ADRs: ADR-017, ADR-004
// Threading: test-only
// Notes: The Go reference wrote the file; this proves the committed copy is
// what the reference still does. A stale constants_hash or any drift fails
// here; Java and Swift replay the same file step for step.

package transport

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/schema"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

type storeForwardVectorFile struct {
	ConstantsHash string `json:"constants_hash"`
	Register      struct {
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
	Codec struct {
		OriginalHex      string             `json:"original_hex"`
		PairSecretHex    string             `json:"pair_secret_hex"`
		MessageIDHex     string             `json:"message_id_hex"`
		AckSecretHex     string             `json:"ack_secret_hex"`
		CommitmentHex    string             `json:"commitment_hex"`
		HoldPayloadHex   string             `json:"hold_payload_hex"`
		HoldEnvelope     meshVectorEnvelope `json:"hold_envelope"`
		AckPayloadHex    string             `json:"ack_payload_hex"`
		AckEnvelope      meshVectorEnvelope `json:"ack_envelope"`
		TooLargeOriginal int                `json:"hold_refused_for_original_len"`
		LargestOriginal  int                `json:"hold_allowed_for_original_len"`
		Malformed        []struct {
			Name         string `json:"name"`
			PayloadHex   string `json:"payload_hex"`
			ExpectKind   int    `json:"expect_kind"`
			ExpectHoldOK bool   `json:"expect_hold_decodes"`
			ExpectAckOK  bool   `json:"expect_ack_decodes"`
		} `json:"malformed"`
	} `json:"codec"`
	Window []struct {
		TTLSec         int64  `json:"ttl_sec"`
		ExpirySeconds  uint32 `json:"expiry_seconds"`
		ExpectDeadline int64  `json:"expect_deadline"`
	} `json:"window"`
	Timelines []struct {
		Name                string `json:"name"`
		Envelopes           int    `json:"envelopes"`
		Bytes               int    `json:"bytes"`
		TTLSec              int64  `json:"ttl_sec"`
		Tags                int    `json:"tags"`
		LimiterPerNeighbour int    `json:"limiter_per_neighbour"`
		LimiterTotal        int    `json:"limiter_total"`
		Steps               []struct {
			Op                 string              `json:"op"`
			NowSec             int64               `json:"now_sec"`
			Neighbour          int                 `json:"neighbour"`
			Load               string              `json:"load"`
			Envelope           *meshVectorEnvelope `json:"envelope"`
			PayloadHex         string              `json:"payload_hex"`
			Mine               bool                `json:"mine"`
			MineBlocked        bool                `json:"mine_blocked"`
			NeighbourBlocked   bool                `json:"neighbour_blocked"`
			Seen               bool                `json:"seen"`
			MessageIDHex       string              `json:"message_id_hex"`
			AckSecretHex       string              `json:"ack_secret_hex"`
			Expect             string              `json:"expect"`
			ExpectSwept        int                 `json:"expect_swept"`
			ExpectOfferedIDs   []string            `json:"expect_offered_message_ids_hex"`
			ExpectEnvelopes    int                 `json:"expect_envelopes"`
			ExpectBytes        int                 `json:"expect_bytes"`
			ExpectTags         int                 `json:"expect_tags"`
			ExpectLimiterTotal int                 `json:"expect_limiter_total"`
		} `json:"steps"`
	} `json:"holder_timelines"`
	Recipient []struct {
		Name              string              `json:"name"`
		Envelope          meshVectorEnvelope  `json:"envelope"`
		PayloadHex        string              `json:"payload_hex"`
		PayloadZeros      int                 `json:"payload_zeros"`
		NowSec            int64               `json:"now_sec"`
		PairSecretHex     string              `json:"pair_secret_hex"`
		MineBlocked       bool                `json:"mine_blocked"`
		NeighbourBlocked  bool                `json:"neighbour_blocked"`
		Seen              bool                `json:"seen"`
		ExpectVerdict     string              `json:"expect_verdict"`
		ExpectOriginalHex string              `json:"expect_original_hex"`
		ExpectAckHex      string              `json:"expect_ack_hex"`
		ExpectAckEnvelope *meshVectorEnvelope `json:"expect_ack_envelope"`
	} `json:"recipient"`
}

func loadStoreForwardVectors(t *testing.T) *storeForwardVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "store_forward.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f storeForwardVectorFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	if declared, err := reg.String("constants_hash"); err != nil || f.ConstantsHash != declared {
		t.Fatal("vector constants_hash does not match the register - stale vectors (TRS-CONST-005)")
	}
	return &f
}

func unhex32(t *testing.T, s string) (out [32]byte) {
	t.Helper()
	copy(out[:], unhex(t, s))
	return out
}

func unhex16(t *testing.T, s string) (out [16]byte) {
	t.Helper()
	copy(out[:], unhex(t, s))
	return out
}

func TestTheStoreForwardCodecMatchesTheCommittedVectors(t *testing.T) {
	f := loadStoreForwardVectors(t)
	r := f.Register
	if r.TTLSec != lumosconstants.StoreForwardTTLSecDefault || r.QuotaEnvelopes != lumosconstants.StoreForwardQuotaEnvelopes ||
		r.QuotaBytes != lumosconstants.StoreForwardQuotaBytes || r.TagsMax != lumosconstants.StoreForwardTagsMaxDefault ||
		r.KindHold != lumosconstants.StoreForwardLayoutKindHold || r.KindAck != lumosconstants.StoreForwardLayoutKindAck ||
		r.AckTotalLen != lumosconstants.StoreForwardLayoutAckTotalLen || r.HoldHopFresh != int(HoldHopFresh) || r.HoldHopReleased != int(HoldHopReleased) {
		t.Fatal("the file's register values are not this build's")
	}
	c := f.Codec
	encoded := unhex(t, c.OriginalHex)
	inner, err := wire.Decode(encoded)
	if err != nil {
		t.Fatal(err)
	}
	secret, err := MeshAckSecret(unhex32(t, c.PairSecretHex), unhex16(t, c.MessageIDHex))
	if err != nil || hex.EncodeToString(secret[:]) != c.AckSecretHex {
		t.Fatal("the ack secret")
	}
	commitment := MeshCommitment(secret)
	if hex.EncodeToString(commitment[:]) != c.CommitmentHex {
		t.Fatal("the commitment")
	}
	hold, err := HoldPayload(commitment, encoded)
	if err != nil || hex.EncodeToString(hold) != c.HoldPayloadHex || envelopeOf(t, c.HoldEnvelope) != HoldWrap(&inner.Header) {
		t.Fatal("the hold payload or envelope")
	}
	gotC, gotO, err := DecodeHold(hold)
	if err != nil || gotC != commitment || !bytes.Equal(gotO, encoded) {
		t.Fatal("the hold does not decode back")
	}
	id := unhex16(t, c.MessageIDHex)
	ack := AckPayload(id, secret)
	if hex.EncodeToString(ack) != c.AckPayloadHex || envelopeOf(t, c.AckEnvelope) != AckWrap(id) {
		t.Fatal("the ack payload or envelope")
	}
	if gotID, gotS, err := DecodeAck(ack); err != nil || gotID != id || gotS != secret {
		t.Fatal("the ack does not decode back")
	}
	if _, err := HoldPayload(commitment, make([]byte, c.LargestOriginal)); err != nil {
		t.Fatal("the largest hold is allowed")
	}
	if _, err := HoldPayload(commitment, make([]byte, c.TooLargeOriginal)); err == nil {
		t.Fatal("one byte over is refused")
	}
	for _, m := range c.Malformed {
		payload := unhex(t, m.PayloadHex)
		kind := -1
		if k, ok := StoreForwardKind(payload); ok {
			kind = int(k)
		}
		_, _, herr := DecodeHold(payload)
		_, _, aerr := DecodeAck(payload)
		if kind != m.ExpectKind || (herr == nil) != m.ExpectHoldOK || (aerr == nil) != m.ExpectAckOK {
			t.Fatalf("%s: kind %d hold %v ack %v", m.Name, kind, herr == nil, aerr == nil)
		}
	}
	if len(f.Window) == 0 {
		t.Fatal("no window cases")
	}
	for _, w := range f.Window {
		if HoldDeadlineWith(w.ExpirySeconds, w.TTLSec) != w.ExpectDeadline {
			t.Fatalf("deadline(%d, %d) = %d, want %d", w.ExpirySeconds, w.TTLSec, HoldDeadlineWith(w.ExpirySeconds, w.TTLSec), w.ExpectDeadline)
		}
	}
}

func TestTheHolderTimelinesMatchTheCommittedVectors(t *testing.T) {
	f := loadStoreForwardVectors(t)
	if len(f.Timelines) == 0 {
		t.Fatal("no timelines: an empty family proves nothing")
	}
	for _, tl := range f.Timelines {
		s := NewHeldStoreWith(tl.Envelopes, tl.Bytes, tl.TTLSec, tl.Tags)
		l := NewMeshLimiterWith(tl.LimiterPerNeighbour, tl.LimiterTotal, 50, 8)
		for i, st := range tl.Steps {
			var got string
			var swept int
			var offered []string
			switch st.Op {
			case "hold":
				env := envelopeOf(t, *st.Envelope)
				view := MeshView{
					NeighbourBlocked: st.NeighbourBlocked,
					Mine:             func([16]byte) (bool, bool) { return st.Mine, st.MineBlocked },
					Seen:             func(DedupKey) bool { return st.Seen },
				}
				got = string(s.Hold(&env, unhex(t, st.PayloadHex), st.NowSec, view, neighbour(byte(st.Neighbour)), loadOf(t, st.Load)).Verdict)
			case "ack":
				got = string(s.Ack(unhex16(t, st.MessageIDHex), unhex32(t, st.AckSecretHex), st.NowSec))
			case "sweep":
				swept = s.Sweep(st.NowSec)
			case "offer":
				for _, h := range s.Offer(st.NowSec, l, loadOf(t, st.Load)) {
					if h.Header.HopLimit != HoldHopReleased {
						t.Fatalf("%s, step %d: an offer goes out released", tl.Name, i+1)
					}
					offered = append(offered, hex.EncodeToString(h.Header.MessageID[:]))
				}
			default:
				t.Fatalf("unknown op %q", st.Op)
			}
			if got != st.Expect || swept != st.ExpectSwept || len(offered) != len(st.ExpectOfferedIDs) ||
				s.Envelopes() != st.ExpectEnvelopes || s.Bytes() != st.ExpectBytes || s.Tags() != st.ExpectTags || l.Total() != st.ExpectLimiterTotal {
				t.Fatalf("%s, step %d (%s): got %q swept %d offered %d envelopes %d bytes %d tags %d total %d; want %q %d %d %d %d %d %d",
					tl.Name, i+1, st.Op, got, swept, len(offered), s.Envelopes(), s.Bytes(), s.Tags(), l.Total(),
					st.Expect, st.ExpectSwept, len(st.ExpectOfferedIDs), st.ExpectEnvelopes, st.ExpectBytes, st.ExpectTags, st.ExpectLimiterTotal)
			}
			for j := range offered {
				if offered[j] != st.ExpectOfferedIDs[j] {
					t.Fatalf("%s, step %d: offer %d is %s, want %s", tl.Name, i+1, j, offered[j], st.ExpectOfferedIDs[j])
				}
			}
		}
	}
}

func TestTheRecipientReceiptsMatchTheCommittedVectors(t *testing.T) {
	f := loadStoreForwardVectors(t)
	if len(f.Recipient) == 0 {
		t.Fatal("no recipient cases")
	}
	for _, c := range f.Recipient {
		env := envelopeOf(t, c.Envelope)
		payload := unhex(t, c.PayloadHex)
		if c.PayloadZeros > 0 {
			payload = make([]byte, c.PayloadZeros)
		}
		mine := c.PairSecretHex != ""
		view := MeshView{
			NeighbourBlocked: c.NeighbourBlocked,
			Mine:             func([16]byte) (bool, bool) { return mine, c.MineBlocked },
			Seen:             func(DedupKey) bool { return c.Seen },
		}
		lookup := func([16]byte) ([32]byte, bool) { return unhex32(t, c.PairSecretHex), mine }
		r := HoldReceive(&env, payload, c.NowSec, view, lookup)
		if string(r.Decision.Verdict) != c.ExpectVerdict {
			t.Fatalf("%s: got %s, want %s", c.Name, r.Decision.Verdict, c.ExpectVerdict)
		}
		if r.Decision.Verdict != HoldDeliver {
			if r.Ack != nil {
				t.Fatalf("%s: only a delivery acks", c.Name)
			}
			continue
		}
		if hex.EncodeToString(r.Decision.Encoded) != c.ExpectOriginalHex || hex.EncodeToString(r.Ack) != c.ExpectAckHex ||
			c.ExpectAckEnvelope == nil || envelopeOf(t, *c.ExpectAckEnvelope) != r.AckHeader {
			t.Fatalf("%s: the delivered original or the ack differ", c.Name)
		}
	}
}

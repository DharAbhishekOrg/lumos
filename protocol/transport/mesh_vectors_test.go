// Lumos - protocol/transport / The committed mesh relay vectors, replayed.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
// ADRs: ADR-017, ADR-004
// Threading: test-only
// Notes: Reads the COMMITTED file, so a hand-edited case, a stale
// constants_hash or drift fails here; Java and Swift replay the same file.

package transport

import (
	"crypto/ecdh"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/schema"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

type meshVectorEnvelope struct {
	Type          int    `json:"type"`
	Flags         int    `json:"flags"`
	MessageIDHex  string `json:"message_id_hex"`
	ExpirySeconds uint32 `json:"expiry_seconds"`
	HopLimit      int    `json:"hop_limit"`
}

type meshVectorFile struct {
	ConstantsHash string `json:"constants_hash"`
	Derivations   []struct {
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
	} `json:"derivations"`
	ZeroSecret struct {
		Refused bool `json:"refused"`
	} `json:"zero_secret"`
	FirstEnvelope struct {
		OriginalHex string             `json:"original_hex"`
		Envelope    meshVectorEnvelope `json:"envelope"`
		ExpiryAt    int64              `json:"expiry_for_now_sec"`
		Expiry      uint32             `json:"expect_expiry"`
	} `json:"first_envelope"`
	Relay []struct {
		Name             string             `json:"name"`
		Envelope         meshVectorEnvelope `json:"envelope"`
		PayloadHex       string             `json:"payload_hex"`
		PayloadZeros     int                `json:"payload_zeros"`
		NowSec           int64              `json:"now_sec"`
		NeighbourBlocked bool               `json:"neighbour_blocked"`
		Mine             bool               `json:"mine"`
		MineBlocked      bool               `json:"mine_blocked"`
		Seen             bool               `json:"seen"`
		ExpectVerdict    string             `json:"expect_verdict"`
		ExpectHops       int                `json:"expect_forward_hops"`
	} `json:"relay"`
}

func loadMeshVectors(t *testing.T) *meshVectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "mesh_relay.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f meshVectorFile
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

func unhex(t *testing.T, s string) []byte {
	t.Helper()
	b, err := hex.DecodeString(s)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func envelopeOf(t *testing.T, e meshVectorEnvelope) wire.Header {
	t.Helper()
	h := wire.Header{Version: lumosconstants.ProtocolVersionEncoded, Type: lumosconstants.MessageClass(e.Type),
		Flags: uint16(e.Flags), ExpirySeconds: e.ExpirySeconds, HopLimit: uint8(e.HopLimit)}
	copy(h.MessageID[:], unhex(t, e.MessageIDHex))
	return h
}

func TestTheMeshDerivationsMatchTheCommittedVectors(t *testing.T) {
	f := loadMeshVectors(t)
	if len(f.Derivations) == 0 || !f.ZeroSecret.Refused {
		t.Fatal("derivations missing or the zero secret not refused")
	}
	for _, d := range f.Derivations {
		a, _ := ecdh.X25519().NewPrivateKey(unhex(t, d.PrivateAHex))
		b, _ := ecdh.X25519().NewPrivateKey(unhex(t, d.PrivateBHex))
		ab, _ := a.ECDH(b.PublicKey())
		ba, _ := b.ECDH(a.PublicKey())
		if hex.EncodeToString(ab) != d.PairSecretHex || hex.EncodeToString(ba) != d.PairSecretHex {
			t.Fatalf("%s: pair secret", d.Name)
		}
		var secret [32]byte
		copy(secret[:], ab)
		if MeshWindow(d.UnixSec) != d.Window {
			t.Fatalf("%s: window", d.Name)
		}
		tag, _ := MeshTag(secret, d.Window)
		prev, _ := MeshTag(secret, d.Window-1)
		var id [16]byte
		copy(id[:], unhex(t, d.MessageIDHex))
		ack, _ := MeshAckSecret(secret, id)
		c := MeshCommitment(ack)
		if hex.EncodeToString(tag[:]) != d.TagHex || hex.EncodeToString(prev[:]) != d.PreviousTagHex ||
			hex.EncodeToString(ack[:]) != d.AckSecretHex || hex.EncodeToString(c[:]) != d.CommitmentHex {
			t.Fatalf("%s: derivation drift", d.Name)
		}
	}
}

func TestTheMeshRelayVerdictsMatchTheCommittedVectors(t *testing.T) {
	f := loadMeshVectors(t)
	original, err := wire.Decode(unhex(t, f.FirstEnvelope.OriginalHex))
	if err != nil {
		t.Fatal(err)
	}
	if got := MeshWrap(&original.Header); got != envelopeOf(t, f.FirstEnvelope.Envelope) {
		t.Fatalf("first envelope %+v", got)
	}
	if MeshExpiry(f.FirstEnvelope.ExpiryAt) != f.FirstEnvelope.Expiry {
		t.Fatal("expiry")
	}
	for _, c := range f.Relay {
		env := envelopeOf(t, c.Envelope)
		payload := unhex(t, c.PayloadHex)
		if c.PayloadZeros > 0 {
			payload = make([]byte, c.PayloadZeros)
		}
		view := MeshView{
			NeighbourBlocked: c.NeighbourBlocked,
			Mine:             func([16]byte) (bool, bool) { return c.Mine, c.MineBlocked },
			Seen:             func(DedupKey) bool { return c.Seen },
		}
		d := MeshCheck(&env, payload, c.NowSec, view)
		if string(d.Verdict) != c.ExpectVerdict || int(d.ForwardHops) != c.ExpectHops {
			t.Fatalf("%s: got %s/%d, want %s/%d", c.Name, d.Verdict, d.ForwardHops, c.ExpectVerdict, c.ExpectHops)
		}
	}
}

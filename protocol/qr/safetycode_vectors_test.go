// Lumos - protocol/qr / Go conformance to the safety-code vectors (CR-020), and the privacy shape of a code.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-005, ADR-019
// Threading: any
// Notes: WP-06 S11d2a. The committed-file direction: every codec case gives
// its digest, tag and bytes and decodes back; every decode case gives its
// result; every check case gives its verdict from the phone's own two keys.
// The shape test holds CR-020's 42 bytes and that no identity key appears in
// a code.
package qr

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/crypto/safety"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

type safetyVectors struct {
	PayloadLen int    `json:"payload_len"`
	SkewSec    uint64 `json:"clock_skew_sec"`
	TagInfo    string `json:"tag_info"`
	Codec      []struct {
		Name         string `json:"name"`
		IdentityAHex string `json:"identity_a_ed_pub_hex"`
		IdentityBHex string `json:"identity_b_ed_pub_hex"`
		NonceHex     string `json:"nonce_hex"`
		ExpiresAt    uint64 `json:"expires_at"`
		CombinedHex  string `json:"combined_hex"`
		TagHex       string `json:"tag_hex"`
		PayloadHex   string `json:"payload_hex"`
	} `json:"codec"`
	Decode []struct {
		Name       string `json:"name"`
		PayloadHex string `json:"payload_hex"`
		Expected   string `json:"expected"`
	} `json:"decode"`
	Check []struct {
		Name       string `json:"name"`
		PayloadHex string `json:"payload_hex"`
		OwnHex     string `json:"own_identity_ed_pub_hex"`
		PeerHex    string `json:"peer_identity_ed_pub_hex"`
		NowSec     uint64 `json:"now_sec"`
		Expected   string `json:"expected"`
	} `json:"check"`
}

func loadSafety(t *testing.T) safetyVectors {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "safety_code.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var v safetyVectors
	if err := json.Unmarshal(raw, &v); err != nil {
		t.Fatal(err)
	}
	if len(v.Codec) == 0 || len(v.Decode) == 0 || len(v.Check) == 0 {
		t.Fatal("no cases")
	}
	return v
}

func TestConformanceSafetyCodecVectors(t *testing.T) {
	v := loadSafety(t)
	if v.PayloadLen != SafetyCodeLen || v.SkewSec != lumosconstants.MeshClockSkewSecDefault ||
		v.TagInfo != lumosconstants.SafetyCodeTagInfoValue {
		t.Fatalf("file says %d/%d/%q, the reference differs", v.PayloadLen, v.SkewSec, v.TagInfo)
	}
	for _, c := range v.Codec {
		a, b := mustHex(t, c.IdentityAHex), mustHex(t, c.IdentityBHex)
		combined, err := safety.Combined(a, b)
		if err != nil {
			t.Fatal(err)
		}
		if hex.EncodeToString(combined[:]) != c.CombinedHex {
			t.Errorf("%s: combined = %x", c.Name, combined)
		}
		var nonce [SafetyNonceLen]byte
		copy(nonce[:], mustHex(t, c.NonceHex))
		code := MakeSafetyCode(combined, nonce, c.ExpiresAt)
		if hex.EncodeToString(code.Tag[:]) != c.TagHex {
			t.Errorf("%s: tag = %x", c.Name, code.Tag)
		}
		want := mustHex(t, c.PayloadHex)
		if got := EncodeSafety(code); !bytes.Equal(got, want) {
			t.Errorf("%s: EncodeSafety = %x, want %x", c.Name, got, want)
		}
		back, res := DecodeSafety(want)
		if res != OK || back != code {
			t.Errorf("%s: DecodeSafety = %v, %v", c.Name, back, res)
		}
	}
}

func TestConformanceSafetyDecodeVectors(t *testing.T) {
	for _, c := range loadSafety(t).Decode {
		if _, got := DecodeSafety(mustHex(t, c.PayloadHex)); string(got) != c.Expected {
			t.Errorf("%s: DecodeSafety gives %s, want %s", c.Name, got, c.Expected)
		}
	}
}

func TestConformanceSafetyCheckVectors(t *testing.T) {
	for _, c := range loadSafety(t).Check {
		code, res := DecodeSafety(mustHex(t, c.PayloadHex))
		if res != OK {
			t.Fatalf("%s: payload does not decode: %s", c.Name, res)
		}
		combined, err := safety.Combined(mustHex(t, c.OwnHex), mustHex(t, c.PeerHex))
		if err != nil {
			t.Fatal(err)
		}
		if got := CheckSafety(code, combined, c.NowSec); string(got) != c.Expected {
			t.Errorf("%s: CheckSafety gives %s, want %s", c.Name, got, c.Expected)
		}
	}
}

func TestASafetyCodeIs42BytesAndCarriesNoKey(t *testing.T) {
	if SafetyCodeLen != 42 { // lumoslint:allow-literal - CR-020's payload size, written down here on purpose
		t.Fatalf("SafetyCodeLen = %d", SafetyCodeLen)
	}
	for _, c := range loadSafety(t).Codec {
		payload := mustHex(t, c.PayloadHex)
		for _, key := range []string{c.IdentityAHex, c.IdentityBHex, c.CombinedHex} {
			if bytes.Contains(payload, mustHex(t, key)[:8]) {
				t.Errorf("%s: the code carries part of a key or the digest", c.Name)
			}
		}
	}
}

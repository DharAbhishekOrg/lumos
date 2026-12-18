// Lumos - protocol/qr / Go conformance to the meet-by-code QR vectors (CR-018), and the privacy shape of a code.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-019
// Threading: any
// Notes: WP-06 S11a. The committed-file direction: every codec case encodes
// to its bytes and decodes back; every decode case gives its result; every
// scan case gives its expiry verdict; every token timeline replays through a
// fresh TokenBook. The size test holds CR-018's 38 bytes and the promise that
// a fresh token changes the code.
package qr

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

type qrVectors struct {
	PayloadLen int    `json:"payload_len"`
	SkewSec    uint64 `json:"clock_skew_sec"`
	Codec      []struct {
		Name       string `json:"name"`
		PayloadHex string `json:"payload_hex"`
		Fields     struct {
			EIDHex    string `json:"eid_hex"`
			TokenHex  string `json:"token_hex"`
			ExpiresAt uint64 `json:"expires_at"`
		} `json:"fields"`
	} `json:"codec"`
	Decode []struct {
		Name       string `json:"name"`
		PayloadHex string `json:"payload_hex"`
		Expected   string `json:"expected"`
	} `json:"decode"`
	Scan []struct {
		Name      string `json:"name"`
		ExpiresAt uint64 `json:"expires_at"`
		NowSec    uint64 `json:"now_sec"`
		Expired   bool   `json:"expired"`
	} `json:"scan"`
	Tokens []struct {
		Name   string `json:"name"`
		TTLSec uint64 `json:"ttl_sec"`
		Steps  []struct {
			Op                string `json:"op"`
			NowSec            uint64 `json:"now_sec"`
			TokenHex          string `json:"token_hex"`
			ExpectedExpiresAt uint64 `json:"expected_expires_at"`
			Expected          *bool  `json:"expected"`
		} `json:"steps"`
	} `json:"tokens"`
}

func loadQR(t *testing.T) qrVectors {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "qr_bootstrap.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var v qrVectors
	if err := json.Unmarshal(raw, &v); err != nil {
		t.Fatal(err)
	}
	if len(v.Codec) == 0 || len(v.Decode) == 0 || len(v.Scan) == 0 || len(v.Tokens) == 0 {
		t.Fatal("no cases")
	}
	return v
}

func mustHex(t *testing.T, s string) []byte {
	t.Helper()
	b, err := hex.DecodeString(s)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func TestConformanceQRCodecVectors(t *testing.T) {
	v := loadQR(t)
	if v.PayloadLen != PayloadLen || v.SkewSec != lumosconstants.MeshClockSkewSecDefault {
		t.Fatalf("file says %d/%d, the reference %d", v.PayloadLen, v.SkewSec, PayloadLen)
	}
	for _, c := range v.Codec {
		var m Meet
		copy(m.EID[:], mustHex(t, c.Fields.EIDHex))
		copy(m.Token[:], mustHex(t, c.Fields.TokenHex))
		m.ExpiresAt = c.Fields.ExpiresAt
		want := mustHex(t, c.PayloadHex)
		if got := Encode(m); !bytes.Equal(got, want) {
			t.Errorf("%s: Encode = %x, want %x", c.Name, got, want)
		}
		back, res := Decode(want)
		if res != OK || back != m {
			t.Errorf("%s: Decode = %v, %v", c.Name, back, res)
		}
	}
}

func TestConformanceQRDecodeVectors(t *testing.T) {
	for _, c := range loadQR(t).Decode {
		if _, got := Decode(mustHex(t, c.PayloadHex)); string(got) != c.Expected {
			t.Errorf("%s: Decode gives %s, want %s", c.Name, got, c.Expected)
		}
	}
}

func TestConformanceQRScanVectors(t *testing.T) {
	for _, c := range loadQR(t).Scan {
		if got := Expired(Meet{ExpiresAt: c.ExpiresAt}, c.NowSec); got != c.Expired {
			t.Errorf("%s: Expired = %v, want %v", c.Name, got, c.Expired)
		}
	}
}

func TestConformanceQRTokenVectors(t *testing.T) {
	for _, c := range loadQR(t).Tokens {
		book := NewTokenBook(c.TTLSec)
		for i, s := range c.Steps {
			var tok [TokenLen]byte
			if s.TokenHex != "" {
				copy(tok[:], mustHex(t, s.TokenHex))
			}
			switch s.Op {
			case "show":
				if got := book.Show(tok, s.NowSec); got != s.ExpectedExpiresAt {
					t.Errorf("%s step %d: show expires %d, want %d", c.Name, i, got, s.ExpectedExpiresAt)
				}
			case "accept":
				if got := book.Accept(tok, s.NowSec); got != *s.Expected {
					t.Errorf("%s step %d: accept %v, want %v", c.Name, i, got, *s.Expected)
				}
			case "clear":
				book.Clear()
			default:
				t.Fatalf("%s: unknown op %q", c.Name, s.Op)
			}
		}
	}
}

// CR-018: 38 bytes, inside QR_BOOTSTRAP_MAX_BYTES, and nothing but fresh values.
func TestACodeIsCR018SizedAndAFreshTokenChangesIt(t *testing.T) {
	if PayloadLen != 38 || PayloadLen > lumosconstants.QRBootstrapMaxBytesDefault {
		t.Fatalf("payload %d bytes: CR-018 says 38", PayloadLen)
	}
	a := Meet{Token: [TokenLen]byte{1}, ExpiresAt: 100}
	b := Meet{Token: [TokenLen]byte{2}, ExpiresAt: 100}
	if bytes.Equal(Encode(a), Encode(b)) {
		t.Fatal("a fresh token must change the code")
	}
}

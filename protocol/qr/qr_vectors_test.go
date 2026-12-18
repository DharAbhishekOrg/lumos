// Lumos - protocol/qr / Go conformance to the meet-by-code QR vectors, and the privacy shape of a code.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-019
// Threading: any
// Notes: WP-06 S11a. The committed-file direction: every codec case encodes
// to its text and decodes back; every decode case gives its result; every
// token timeline replays through a fresh TokenBook. The size test holds the
// ADR's promise that a code is small and carries no lasting identifier.
package qr

import (
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

type qrVectors struct {
	Prefix     string `json:"prefix"`
	PayloadLen int    `json:"payload_len"`
	Codec      []struct {
		Name   string `json:"name"`
		Text   string `json:"text"`
		Fields struct {
			EIDHex    string `json:"eid_hex"`
			TokenHex  string `json:"token_hex"`
			ExpiresAt uint32 `json:"expires_at"`
		} `json:"fields"`
	} `json:"codec"`
	Decode []struct {
		Name     string `json:"name"`
		Text     string `json:"text"`
		Expected string `json:"expected"`
	} `json:"decode"`
	Tokens []struct {
		Name   string `json:"name"`
		TTLSec uint32 `json:"ttl_sec"`
		Steps  []struct {
			Op                string `json:"op"`
			NowSec            uint32 `json:"now_sec"`
			TokenHex          string `json:"token_hex"`
			ExpectedExpiresAt uint32 `json:"expected_expires_at"`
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
	if len(v.Codec) == 0 || len(v.Decode) == 0 || len(v.Tokens) == 0 {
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
	if v.Prefix != Prefix || v.PayloadLen != PayloadLen {
		t.Fatalf("file says %q/%d, the reference %q/%d", v.Prefix, v.PayloadLen, Prefix, PayloadLen)
	}
	for _, c := range v.Codec {
		var m Meet
		copy(m.EID[:], mustHex(t, c.Fields.EIDHex))
		copy(m.Token[:], mustHex(t, c.Fields.TokenHex))
		m.ExpiresAt = c.Fields.ExpiresAt
		if got := Encode(m); got != c.Text {
			t.Errorf("%s: Encode = %q, want %q", c.Name, got, c.Text)
		}
		back, res := Decode(c.Text)
		if res != OK || back != m {
			t.Errorf("%s: Decode = %v, %v", c.Name, back, res)
		}
	}
}

func TestConformanceQRDecodeVectors(t *testing.T) {
	for _, c := range loadQR(t).Decode {
		if _, got := Decode(c.Text); string(got) != c.Expected {
			t.Errorf("%s: Decode gives %s, want %s", c.Name, got, c.Expected)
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

// ADR-019 decision 2: small, and nothing but the fresh values.
func TestACodeIsSmallAndCarriesNoLastingIdentifier(t *testing.T) {
	if PayloadLen >= 40 || PayloadLen > lumosconstants.QRBootstrapMaxBytesDefault {
		t.Fatalf("payload %d bytes: the ADR promises under 40", PayloadLen)
	}
	// Two codes from the same phone a moment apart share only the EID it is
	// advertising anyway; the token differs every time it is shown.
	a := Meet{Token: [TokenLen]byte{1}, ExpiresAt: 100}
	b := Meet{Token: [TokenLen]byte{2}, ExpiresAt: 100}
	if Encode(a) == Encode(b) {
		t.Fatal("a fresh token must change the code")
	}
}

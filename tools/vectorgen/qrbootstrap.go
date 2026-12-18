// Lumos - tools/vectorgen / The meet-by-code QR vectors: the codec, what decoding refuses, and the one-use token.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-019
// Threading: n/a
// Notes: WP-06 S11a (ADR-019 decision 3.6). Codec cases give the fields and
// the exact text Encode writes; Decode of that text must give the fields
// back. Decode cases are texts a scanner may meet and the result each must
// give. Token timelines drive the shown phone's TokenBook step by step on its
// own clock. Every case is replayed through the Go reference before the file
// can be written, and each name's promise is asserted, so the file never says
// what the reference does not do. Java and Swift replay the same cases.
package main

import (
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"math"
	"strings"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/hello"
	"github.com/dharabhishekorg/lumos/protocol/qr"
)

type qrFields struct {
	EIDHex    string `json:"eid_hex"`
	TokenHex  string `json:"token_hex"`
	ExpiresAt uint32 `json:"expires_at"`
}

type qrCodecCase struct {
	Name        string   `json:"name"`
	Description string   `json:"description"`
	Fields      qrFields `json:"fields"`
	Text        string   `json:"text"`
}

type qrDecodeCase struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	Text        string `json:"text"`
	Expected    string `json:"expected"`
}

type qrTokenStep struct {
	Op                string `json:"op"`
	NowSec            uint32 `json:"now_sec,omitempty"`
	TokenHex          string `json:"token_hex,omitempty"`
	ExpectedExpiresAt uint32 `json:"expected_expires_at,omitempty"`
	Expected          *bool  `json:"expected,omitempty"`
}

type qrTokenCase struct {
	Name        string        `json:"name"`
	Description string        `json:"description"`
	TTLSec      uint32        `json:"ttl_sec"`
	Steps       []qrTokenStep `json:"steps"`
}

type qrFile struct {
	fileMeta
	Prefix     string         `json:"prefix"`
	PayloadLen int            `json:"payload_len"`
	Codec      []qrCodecCase  `json:"codec"`
	Decode     []qrDecodeCase `json:"decode"`
	Tokens     []qrTokenCase  `json:"tokens"`
}

func (f *qrFile) implementsIDs() []string { return f.Implements }

func qrMeet(label string, expires uint32) qr.Meet {
	var m qr.Meet
	copy(m.EID[:], testonlyBytes("qr|eid|"+label, hello.EIDLen))
	copy(m.Token[:], testonlyBytes("qr|token|"+label, qr.TokenLen))
	m.ExpiresAt = expires
	return m
}

// qrRaw is the text of an arbitrary payload, for decode cases that break one rule.
func qrRaw(b []byte) string {
	return qr.Prefix + base64.RawURLEncoding.EncodeToString(b)
}

func buildQRCodec() ([]qrCodecCase, error) {
	specs := []struct {
		name, description string
		meet              qr.Meet
	}{
		{"typical", "A code shown at a typical moment.", qrMeet("typical", 1_766_000_000)},
		{"expiry_zero", "Expiry 0 still encodes; whether it is valid is the shown phone's call.", qrMeet("zero", 0)},
		{"expiry_max", "The largest expiry the 4 bytes hold.", qrMeet("max", math.MaxUint32)},
	}
	out := make([]qrCodecCase, 0, len(specs))
	for _, s := range specs {
		text := qr.Encode(s.meet)
		back, res := qr.Decode(text)
		if res != qr.OK || back != s.meet {
			return nil, fmt.Errorf("qr codec %s: round trip gave %v", s.name, res)
		}
		out = append(out, qrCodecCase{
			Name: s.name, Description: s.description, Text: text,
			Fields: qrFields{
				EIDHex: hex.EncodeToString(s.meet.EID[:]), TokenHex: hex.EncodeToString(s.meet.Token[:]),
				ExpiresAt: s.meet.ExpiresAt,
			},
		})
	}
	return out, nil
}

func buildQRDecode() ([]qrDecodeCase, error) {
	good := qr.Encode(qrMeet("typical", 1_766_000_000))
	raw := make([]byte, qr.PayloadLen)
	copy(raw, testonlyBytes("qr|raw", qr.PayloadLen))
	raw[0], raw[1] = qr.Version, qr.KindMeet
	v2 := append([]byte(nil), raw...)
	v2[0] = 2
	venue := append([]byte(nil), raw...)
	venue[1] = 2
	// The last character of 34 bytes in base64url carries 2 data bits and 4
	// unused ones; flipping its lowest bit keeps the data and breaks the
	// canonical form, which every decoder must refuse alike.
	alphabet := "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
	last := strings.IndexByte(alphabet, good[len(good)-1])
	nonCanonical := good[:len(good)-1] + string(alphabet[last^1])
	specs := []struct {
		name, description, text string
		want                    qr.Result
	}{
		{"well_formed", "The text Encode writes.", good, qr.OK},
		{"non_canonical_tail", "Unused bits in the last character must be zero: one text per code.", nonCanonical, qr.Malformed},
		{"empty", "Nothing scanned.", "", qr.Malformed},
		{"no_prefix", "The payload without the prefix.", good[len(qr.Prefix):], qr.Malformed},
		{"lowercase_prefix", "The prefix is exact, upper case.", "lumos:" + good[len(qr.Prefix):], qr.Malformed},
		{"padded", "Base64url without padding only.", good + "=", qr.Malformed},
		{"trailing_space", "Nothing may follow the payload.", good + " ", qr.Malformed},
		{"standard_base64_char", "The standard alphabet's '+' is not base64url.", good[:len(good)-1] + "+", qr.Malformed},
		{"one_byte_short", "A payload one byte short.", qrRaw(raw[:qr.PayloadLen-1]), qr.Malformed},
		{"one_byte_long", "A payload one byte long.", qrRaw(append(append([]byte(nil), raw...), 0)), qr.Malformed},
		{"web_link", "Another app's code.", "https://example.com/" + good[len(qr.Prefix):], qr.Malformed},
		{"version_2", "A later version's payload is refused, not guessed at.", qrRaw(v2), qr.UnsupportedVersion},
		{"venue_kind", "A venue code (WP-08) is not a meet code.", qrRaw(venue), qr.UnsupportedKind},
	}
	out := make([]qrDecodeCase, 0, len(specs))
	for _, s := range specs {
		if _, got := qr.Decode(s.text); got != s.want {
			return nil, fmt.Errorf("qr decode %s: got %s, want %s", s.name, got, s.want)
		}
		out = append(out, qrDecodeCase{Name: s.name, Description: s.description, Text: s.text, Expected: string(s.want)})
	}
	return out, nil
}

func qrShow(label string, now uint32) qrTokenStep {
	return qrTokenStep{Op: "show", NowSec: now, TokenHex: hex.EncodeToString(testonlyBytes("qr|token|"+label, qr.TokenLen))}
}

func qrAccept(label string, now uint32, want bool) qrTokenStep {
	w := want
	return qrTokenStep{Op: "accept", NowSec: now, TokenHex: hex.EncodeToString(testonlyBytes("qr|token|"+label, qr.TokenLen)), Expected: &w}
}

// replayQRTokens runs one timeline through the reference, filling each show's expiry.
func replayQRTokens(c *qrTokenCase) error {
	book := qr.NewTokenBook(c.TTLSec)
	for i := range c.Steps {
		s := &c.Steps[i]
		var tok [qr.TokenLen]byte
		if s.TokenHex != "" {
			b, err := hex.DecodeString(s.TokenHex)
			if err != nil {
				return err
			}
			copy(tok[:], b)
		}
		switch s.Op {
		case "show":
			s.ExpectedExpiresAt = book.Show(tok, s.NowSec)
		case "accept":
			if got := book.Accept(tok, s.NowSec); got != *s.Expected {
				return fmt.Errorf("qr tokens %s step %d: accept gave %v", c.Name, i, got)
			}
		case "clear":
			book.Clear()
		default:
			return fmt.Errorf("qr tokens %s: unknown op %q", c.Name, s.Op)
		}
	}
	return nil
}

func buildQRTokens() ([]qrTokenCase, error) {
	ttl := uint32(lumosconstants.QRBootstrapTTLSecDefault)
	cases := []qrTokenCase{
		{Name: "used_once", Description: "The shown token is accepted once, inside its time; a second use is refused.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), qrAccept("a", 1001, true), qrAccept("a", 1002, false)}},
		{Name: "last_second_then_expired", Description: "Valid up to the second before its expiry; refused at it.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), qrAccept("a", 1000+ttl, false),
				qrShow("b", 2345), qrAccept("b", 2345+ttl-1, true)}},
		{Name: "a_new_code_replaces_the_old", Description: "Showing a new code forgets the one before it.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), qrShow("b", 1010),
				qrAccept("a", 1011, false), qrAccept("b", 1012, true)}},
		{Name: "visible_nearby_off_clears", Description: "Turning Visible Nearby off forgets the code.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), {Op: "clear"}, qrAccept("a", 1001, false)}},
		{Name: "a_wrong_token_does_not_use_up_the_code", Description: "A wrong token is refused; the right one still works after it.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), qrAccept("stranger", 1001, false), qrAccept("a", 1002, true)}},
		{Name: "nothing_shown", Description: "With no code shown, nothing is accepted - not even an all-zero token.",
			TTLSec: ttl, Steps: []qrTokenStep{qrAccept("a", 1000, false),
				{Op: "accept", NowSec: 1000, TokenHex: hex.EncodeToString(make([]byte, qr.TokenLen)), Expected: new(bool)}}},
		{Name: "shortest_ttl", Description: "The register's shortest time still works the same way.",
			TTLSec: uint32(lumosconstants.QRBootstrapTTLSecMin), Steps: []qrTokenStep{qrShow("a", 4321),
				qrAccept("a", 4321+uint32(lumosconstants.QRBootstrapTTLSecMin), false)}},
	}
	for i := range cases {
		if err := replayQRTokens(&cases[i]); err != nil {
			return nil, err
		}
	}
	return cases, nil
}

func buildQRBootstrapVectors(constantsHash string) (*qrFile, error) {
	codec, err := buildQRCodec()
	if err != nil {
		return nil, err
	}
	decode, err := buildQRDecode()
	if err != nil {
		return nil, err
	}
	tokens, err := buildQRTokens()
	if err != nil {
		return nil, err
	}
	return &qrFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"SRS-TRN-014", "TRS-TRN-014", "SRS-NFR-PRI-002", "TRS-TST-001"},
			KeyProvenance: KeyProvenance,
			Notes: "The meet-by-code QR (ADR-019). The text is prefix then base64url without padding of " +
				"payload_len bytes: version (1), kind (1 = meet), the 12-byte EID, the 16-byte token, and " +
				"the expiry as 4-byte big-endian Unix seconds. codec: Encode(fields) must equal text and " +
				"Decode(text) must give the fields. decode: Decode(text) must give expected, one of ok, " +
				"malformed, unsupported_version, unsupported_kind. tokens: a fresh TokenBook(ttl_sec) per " +
				"case; show(token, now) returns expected_expires_at; accept(token, now) returns expected; " +
				"clear forgets the code.",
		},
		Prefix: qr.Prefix, PayloadLen: qr.PayloadLen,
		Codec: codec, Decode: decode, Tokens: tokens,
	}, nil
}

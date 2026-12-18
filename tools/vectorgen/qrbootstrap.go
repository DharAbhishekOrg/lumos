// Lumos - tools/vectorgen / The meet-by-code QR vectors (CR-018): the payload, what decoding refuses, expiry, and the one-use token.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-019
// Threading: n/a
// Notes: WP-06 S11a (ADR-019 decision 3.6, CR-018). Codec cases give the
// fields and the exact 38 bytes Encode writes; Decode of those bytes must give
// the fields back. Decode cases are payloads a scanner may meet and the result
// each must give (length first, then version, then kind). Scan cases are the
// scanner's expiry check with the allowed clock skew. Token timelines drive
// the shown phone's TokenBook on its own clock. Every case is replayed through
// the Go reference before the file can be written, and each name's promise is
// asserted, so the file never says what the reference does not do. Java and
// Swift replay the same cases.
package main

import (
	"encoding/hex"
	"fmt"
	"math"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/hello"
	"github.com/dharabhishekorg/lumos/protocol/qr"
)

type qrFields struct {
	EIDHex    string `json:"eid_hex"`
	TokenHex  string `json:"token_hex"`
	ExpiresAt uint64 `json:"expires_at"`
}

type qrCodecCase struct {
	Name        string   `json:"name"`
	Description string   `json:"description"`
	Fields      qrFields `json:"fields"`
	PayloadHex  string   `json:"payload_hex"`
}

type qrDecodeCase struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	PayloadHex  string `json:"payload_hex"`
	Expected    string `json:"expected"`
}

type qrScanCase struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	ExpiresAt   uint64 `json:"expires_at"`
	NowSec      uint64 `json:"now_sec"`
	Expired     bool   `json:"expired"`
}

type qrTokenStep struct {
	Op                string `json:"op"`
	NowSec            uint64 `json:"now_sec,omitempty"`
	TokenHex          string `json:"token_hex,omitempty"`
	ExpectedExpiresAt uint64 `json:"expected_expires_at,omitempty"`
	Expected          *bool  `json:"expected,omitempty"`
}

type qrTokenCase struct {
	Name        string        `json:"name"`
	Description string        `json:"description"`
	TTLSec      uint64        `json:"ttl_sec"`
	Steps       []qrTokenStep `json:"steps"`
}

type qrFile struct {
	fileMeta
	PayloadLen int            `json:"payload_len"`
	SkewSec    uint64         `json:"clock_skew_sec"`
	Codec      []qrCodecCase  `json:"codec"`
	Decode     []qrDecodeCase `json:"decode"`
	Scan       []qrScanCase   `json:"scan"`
	Tokens     []qrTokenCase  `json:"tokens"`
}

func (f *qrFile) implementsIDs() []string { return f.Implements }

func qrMeet(label string, expires uint64) qr.Meet {
	var m qr.Meet
	copy(m.EID[:], testonlyBytes("qr|eid|"+label, hello.EIDLen))
	copy(m.Token[:], testonlyBytes("qr|token|"+label, qr.TokenLen))
	m.ExpiresAt = expires
	return m
}

func buildQRCodec() ([]qrCodecCase, error) {
	specs := []struct {
		name, description string
		meet              qr.Meet
	}{
		{"typical", "A code shown at a typical moment.", qrMeet("typical", 1_766_000_000)},
		{"expiry_zero", "Expiry 0 still encodes; whether it is valid is the scanner's and the shown phone's call.", qrMeet("zero", 0)},
		{"expiry_max", "The largest expiry the 8 bytes hold.", qrMeet("max", math.MaxUint64)},
	}
	out := make([]qrCodecCase, 0, len(specs))
	for _, s := range specs {
		payload := qr.Encode(s.meet)
		back, res := qr.Decode(payload)
		if res != qr.OK || back != s.meet || len(payload) != qr.PayloadLen {
			return nil, fmt.Errorf("qr codec %s: round trip gave %v", s.name, res)
		}
		out = append(out, qrCodecCase{
			Name: s.name, Description: s.description, PayloadHex: hex.EncodeToString(payload),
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
	with := func(i int, v byte) []byte {
		b := append([]byte(nil), good...)
		b[i] = v
		return b
	}
	both := with(0, 2)
	both[1] = 2
	specs := []struct {
		name, description string
		payload           []byte
		want              qr.Result
	}{
		{"well_formed", "The bytes Encode writes.", good, qr.OK},
		{"empty", "Nothing scanned.", []byte{}, qr.WrongLength},
		{"one_byte_short", "One byte short.", good[:qr.PayloadLen-1], qr.WrongLength},
		{"one_byte_long", "One byte long.", append(append([]byte(nil), good...), 0), qr.WrongLength},
		{"text_wrapped", "A text wrapper is not the payload (CR-018: binary, no wrapper).",
			append([]byte("LUMOS:"), good...), qr.WrongLength},
		{"version_0", "Version 0 is refused.", with(0, 0), qr.UnsupportedVersion},
		{"version_2", "A later version's payload is refused, not guessed at.", with(0, 2), qr.UnsupportedVersion},
		{"wrong_length_and_version", "Length is checked before version.", append(with(0, 9), 0), qr.WrongLength},
		{"kind_0", "Kind 0 is refused.", with(1, 0), qr.UnsupportedKind},
		{"safety_code_kind_reserved", "Kind 2 is reserved for the safety-code scan, not read here.", with(1, 2), qr.UnsupportedKind},
		{"version_before_kind", "With both wrong, the version is reported first.", both, qr.UnsupportedVersion},
	}
	out := make([]qrDecodeCase, 0, len(specs))
	for _, s := range specs {
		if _, got := qr.Decode(s.payload); got != s.want {
			return nil, fmt.Errorf("qr decode %s: got %s, want %s", s.name, got, s.want)
		}
		out = append(out, qrDecodeCase{
			Name: s.name, Description: s.description, PayloadHex: hex.EncodeToString(s.payload), Expected: string(s.want),
		})
	}
	return out, nil
}

func buildQRScan() ([]qrScanCase, error) {
	skew := uint64(lumosconstants.MeshClockSkewSecDefault)
	const at = 1_766_000_000
	specs := []qrScanCase{
		{Name: "before_expiry", Description: "A fresh code is read.", ExpiresAt: at, NowSec: at - 77},
		{Name: "at_expiry", Description: "At its expiry it is still read.", ExpiresAt: at, NowSec: at},
		{Name: "inside_the_skew", Description: "Past the expiry by no more than the allowed clock skew, it is still read.",
			ExpiresAt: at, NowSec: at + skew},
		{Name: "past_the_skew", Description: "One second past expiry plus skew, it is refused before anything connects.",
			ExpiresAt: at, NowSec: at + skew + 1, Expired: true},
	}
	for _, s := range specs {
		var m qr.Meet
		m.ExpiresAt = s.ExpiresAt
		if qr.Expired(m, s.NowSec) != s.Expired {
			return nil, fmt.Errorf("qr scan %s: reference disagrees", s.Name)
		}
	}
	return specs, nil
}

func qrShow(label string, now uint64) qrTokenStep {
	return qrTokenStep{Op: "show", NowSec: now, TokenHex: hex.EncodeToString(testonlyBytes("qr|token|"+label, qr.TokenLen))}
}

func qrAccept(label string, now uint64, want bool) qrTokenStep {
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
	ttl := uint64(lumosconstants.QRBootstrapTTLSecDefault)
	shortest := uint64(lumosconstants.QRBootstrapTTLSecMin)
	cases := []qrTokenCase{
		{Name: "used_once", Description: "The shown token is accepted once, inside its time; a second use is refused.",
			TTLSec: ttl, Steps: []qrTokenStep{qrShow("a", 1000), qrAccept("a", 1001, true), qrAccept("a", 1002, false)}},
		{Name: "last_second_then_expired", Description: "Valid up to the second before its expiry on the shown phone's clock; refused at it.",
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
		{Name: "shortest_ttl", Description: "The register's shortest time works the same way.",
			TTLSec: shortest, Steps: []qrTokenStep{qrShow("a", 4321), qrAccept("a", 4321+shortest, false)}},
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
	scan, err := buildQRScan()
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
			Notes: "The meet-by-code QR payload as CR-018 lays it out, carried as binary in the QR with no " +
				"text wrapper: version (1), kind (1 = meet; 2 reserved), the 12-byte EID, the 16-byte token, " +
				"the expiry as 8-byte big-endian Unix seconds - payload_len bytes. codec: Encode(fields) must " +
				"equal payload_hex and Decode must give the fields. decode: Decode(payload_hex) must give " +
				"expected, one of ok, wrong_length, unsupported_version, unsupported_kind (checked in that " +
				"order). scan: the scanner refuses a code when now_sec > expires_at + clock_skew_sec. tokens: a " +
				"fresh TokenBook(ttl_sec) per case on the shown phone's clock; show(token, now) returns " +
				"expected_expires_at; accept(token, now) returns expected; clear forgets the code.",
		},
		PayloadLen: qr.PayloadLen, SkewSec: uint64(lumosconstants.MeshClockSkewSecDefault),
		Codec: codec, Decode: decode, Scan: scan, Tokens: tokens,
	}, nil
}

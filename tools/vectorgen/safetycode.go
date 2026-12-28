// Lumos - tools/vectorgen / The safety-code vectors (CR-020): the tag, the payload, what decoding refuses, and what a scan says.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-TST-001
// ADRs: ADR-005, ADR-019
// Threading: n/a
// Notes: WP-06 S11d2a. Codec cases give a pair of identity keys, a nonce and
// an expiry, the pair's combined safety digest, the tag and the exact 42
// bytes EncodeSafety writes; DecodeSafety of those bytes gives the fields
// back. Decode cases are payloads a scanner may meet and the result each must
// give (length, then version, then kind). Check cases scan one code against a
// phone's own pair: the same pair either way round matches; any changed
// byte, another pair, or an expired code does not, and expiry is reported
// first. Every case is replayed through the Go reference before the file can
// be written; Java and Swift replay the same cases.
package main

import (
	"encoding/hex"
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/crypto/safety"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/qr"
)

type safetyCodecCase struct {
	Name         string `json:"name"`
	Description  string `json:"description"`
	IdentityAHex string `json:"identity_a_ed_pub_hex"`
	IdentityBHex string `json:"identity_b_ed_pub_hex"`
	NonceHex     string `json:"nonce_hex"`
	ExpiresAt    uint64 `json:"expires_at"`
	CombinedHex  string `json:"combined_hex"`
	TagHex       string `json:"tag_hex"`
	PayloadHex   string `json:"payload_hex"`
}

type safetyDecodeCase struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	PayloadHex  string `json:"payload_hex"`
	Expected    string `json:"expected"`
}

type safetyCheckCase struct {
	Name        string `json:"name"`
	Description string `json:"description"`
	PayloadHex  string `json:"payload_hex"`
	OwnAHex     string `json:"own_identity_ed_pub_hex"`
	OwnBHex     string `json:"peer_identity_ed_pub_hex"`
	NowSec      uint64 `json:"now_sec"`
	Expected    string `json:"expected"`
}

type safetyCodeFile struct {
	fileMeta
	PayloadLen int                `json:"payload_len"`
	SkewSec    uint64             `json:"clock_skew_sec"`
	TagInfo    string             `json:"tag_info"`
	Codec      []safetyCodecCase  `json:"codec"`
	Decode     []safetyDecodeCase `json:"decode"`
	Check      []safetyCheckCase  `json:"check"`
}

func (f *safetyCodeFile) implementsIDs() []string { return f.Implements }

func safetyKey(label string) []byte { return testonlyBytes("safety-code|key|"+label, 32) }

func safetyNonce(label string) [qr.SafetyNonceLen]byte {
	var n [qr.SafetyNonceLen]byte
	copy(n[:], testonlyBytes("safety-code|nonce|"+label, qr.SafetyNonceLen))
	return n
}

func safetyPayload(a, b []byte, nonceLabel string, expires uint64) ([]byte, error) {
	combined, err := safety.Combined(a, b)
	if err != nil {
		return nil, err
	}
	return qr.EncodeSafety(qr.MakeSafetyCode(combined, safetyNonce(nonceLabel), expires)), nil
}

func buildSafetyCodec() ([]safetyCodecCase, error) {
	specs := []struct {
		name, description, a, b, nonce string
		expires                        uint64
	}{
		{"typical", "A code shown at a typical moment.", "alice", "bob", "typical", 1_766_000_180},
		{"keys_reversed", "The other phone of the same pair: the same digest, so the same tag for the same nonce.",
			"bob", "alice", "typical", 1_766_000_180},
		{"another_nonce", "The same pair with a fresh nonce: a different tag.", "alice", "bob", "fresh", 1_766_000_180},
	}
	out := make([]safetyCodecCase, 0, len(specs))
	for _, s := range specs {
		a, b := safetyKey(s.a), safetyKey(s.b)
		combined, err := safety.Combined(a, b)
		if err != nil {
			return nil, err
		}
		code := qr.MakeSafetyCode(combined, safetyNonce(s.nonce), s.expires)
		payload := qr.EncodeSafety(code)
		back, res := qr.DecodeSafety(payload)
		if res != qr.OK || back != code || len(payload) != qr.SafetyCodeLen {
			return nil, fmt.Errorf("safety codec %s: round trip gave %v", s.name, res)
		}
		out = append(out, safetyCodecCase{
			Name: s.name, Description: s.description,
			IdentityAHex: hex.EncodeToString(a), IdentityBHex: hex.EncodeToString(b),
			NonceHex: hex.EncodeToString(code.Nonce[:]), ExpiresAt: s.expires,
			CombinedHex: hex.EncodeToString(combined[:]), TagHex: hex.EncodeToString(code.Tag[:]),
			PayloadHex: hex.EncodeToString(payload),
		})
	}
	if out[0].PayloadHex != out[1].PayloadHex {
		return nil, fmt.Errorf("safety codec: the two phones of one pair made different codes")
	}
	if out[0].TagHex == out[2].TagHex {
		return nil, fmt.Errorf("safety codec: a fresh nonce did not change the tag")
	}
	return out, nil
}

func buildSafetyDecode() ([]safetyDecodeCase, error) {
	good, err := safetyPayload(safetyKey("alice"), safetyKey("bob"), "typical", 1_766_000_180)
	if err != nil {
		return nil, err
	}
	with := func(i int, v byte) []byte {
		b := append([]byte(nil), good...)
		b[i] = v
		return b
	}
	meet := qr.Encode(qrMeet("typical", 1_766_000_000))
	specs := []struct {
		name, description string
		payload           []byte
		want              qr.Result
	}{
		{"well_formed", "The bytes EncodeSafety writes.", good, qr.OK},
		{"empty", "Nothing scanned.", []byte{}, qr.WrongLength},
		{"one_byte_short", "One byte short.", good[:qr.SafetyCodeLen-1], qr.WrongLength},
		{"one_byte_long", "One byte long.", append(append([]byte(nil), good...), 0), qr.WrongLength},
		{"a_meet_code", "A meet-by-code QR (38 bytes) is not a safety code.", meet, qr.WrongLength},
		{"version_0", "Version 0 is refused.", with(0, 0), qr.UnsupportedVersion},
		{"version_2", "A later version is refused, not guessed at.", with(0, 2), qr.UnsupportedVersion},
		{"kind_meet", "Kind 1 at this length is refused: a safety code is kind 2.", with(1, qr.KindMeet), qr.UnsupportedKind},
		{"kind_0", "Kind 0 is refused.", with(1, 0), qr.UnsupportedKind},
	}
	out := make([]safetyDecodeCase, 0, len(specs))
	for _, s := range specs {
		if _, got := qr.DecodeSafety(s.payload); got != s.want {
			return nil, fmt.Errorf("safety decode %s: got %s, want %s", s.name, got, s.want)
		}
		out = append(out, safetyDecodeCase{
			Name: s.name, Description: s.description, PayloadHex: hex.EncodeToString(s.payload), Expected: string(s.want),
		})
	}
	return out, nil
}

func buildSafetyCheck() ([]safetyCheckCase, error) {
	const shownAt, expires = 1_766_000_000, 1_766_000_180
	alice, bob, mallory := safetyKey("alice"), safetyKey("bob"), safetyKey("mallory")
	good, err := safetyPayload(alice, bob, "typical", expires)
	if err != nil {
		return nil, err
	}
	flip := func(i int) []byte {
		b := append([]byte(nil), good...)
		b[i] ^= 0x01
		return b
	}
	skew := uint64(lumosconstants.MeshClockSkewSecDefault)
	tagAt := 2 + qr.SafetyNonceLen
	specs := []struct {
		name, description string
		payload           []byte
		own, peer         []byte
		now               uint64
		want              qr.Check
	}{
		{"same_pair_other_phone", "Bob scans Alice's code from his side: his own key first.", good, bob, alice, shownAt, qr.Match},
		{"same_pair_same_order", "The order of the keys never matters.", good, alice, bob, shownAt, qr.Match},
		{"within_skew", "Past the expiry but inside the allowed clock skew still counts.", good, bob, alice, expires + skew, qr.Match},
		{"another_pair", "A phone whose chat pinned another key (someone in between).", good, bob, mallory, shownAt, qr.Mismatch},
		{"tag_changed", "One bit of the tag changed.", flip(tagAt), bob, alice, shownAt, qr.Mismatch},
		{"nonce_changed", "One bit of the nonce changed: the tag no longer fits it.", flip(2), bob, alice, shownAt, qr.Mismatch},
		{"expiry_changed", "One bit of the expiry changed: the tag covers it.", flip(qr.SafetyCodeLen - 1), bob, alice, shownAt, qr.Mismatch},
		{"expired", "Past the expiry and the skew: ask for a fresh code.", good, bob, alice, expires + skew + 1, qr.CodeExpired},
		{"expired_before_mismatch", "Expired and from another pair: expiry is reported first.", good, bob, mallory, expires + skew + 1, qr.CodeExpired},
	}
	out := make([]safetyCheckCase, 0, len(specs))
	for _, s := range specs {
		code, res := qr.DecodeSafety(s.payload)
		if res != qr.OK {
			return nil, fmt.Errorf("safety check %s: payload did not decode (%s)", s.name, res)
		}
		combined, err := safety.Combined(s.own, s.peer)
		if err != nil {
			return nil, err
		}
		if got := qr.CheckSafety(code, combined, s.now); got != s.want {
			return nil, fmt.Errorf("safety check %s: got %s, want %s", s.name, got, s.want)
		}
		out = append(out, safetyCheckCase{
			Name: s.name, Description: s.description, PayloadHex: hex.EncodeToString(s.payload),
			OwnAHex: hex.EncodeToString(s.own), OwnBHex: hex.EncodeToString(s.peer), NowSec: s.now, Expected: string(s.want),
		})
	}
	return out, nil
}

func buildSafetyCodeVectors(constantsHash string) (*safetyCodeFile, error) {
	codec, err := buildSafetyCodec()
	if err != nil {
		return nil, err
	}
	decode, err := buildSafetyDecode()
	if err != nil {
		return nil, err
	}
	check, err := buildSafetyCheck()
	if err != nil {
		return nil, err
	}
	return &safetyCodeFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"SRS-IDN-005", "TRS-CRY-014", "SRS-NFR-PRI-002", "TRS-TST-001"},
			KeyProvenance: KeyProvenance,
			Notes: "The safety code as CR-020 lays it out, binary in the QR with no wrapper: version (1), kind (2), " +
				"a 16-byte nonce, the tag, the expiry as 8-byte big-endian Unix seconds - payload_len bytes. " +
				"combined = SHA-256(SAFETY_NUMBER_KDF_INFO || lo || hi) over the two Ed25519 identity keys in " +
				"sorted order; tag = HMAC-SHA256(key = combined, tag_info || nonce || expiry as 8 bytes BE) " +
				"truncated to SAFETY_CODE_TAG_BYTES. codec: the fields give combined_hex, tag_hex and payload_hex, " +
				"and decoding payload_hex gives them back. decode: decoding payload_hex gives expected, one of ok, " +
				"wrong_length, unsupported_version, unsupported_kind (checked in that order). check: decode " +
				"payload_hex, compute combined from the phone's own two keys, and expect expected: expired when " +
				"now_sec > expires_at + clock_skew_sec (reported before the tag is looked at), else match when " +
				"the recomputed tag equals the code's in constant time, else mismatch.",
		},
		PayloadLen: qr.SafetyCodeLen, SkewSec: uint64(lumosconstants.MeshClockSkewSecDefault),
		TagInfo: lumosconstants.SafetyCodeTagInfoValue,
		Codec:   codec, Decode: decode, Check: check,
	}, nil
}

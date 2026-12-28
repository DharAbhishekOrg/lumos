// Lumos - protocol/qr / The safety code (CR-020): a QR that proves two phones hold the same pair of identities.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
// ADRs: ADR-005, ADR-019
// Threading: any (stateless)
// Notes: WP-06 S11d2a, the reference for Java and Swift. Kind 2 of the QR
// payload, 42 bytes, binary, no wrapper: version (1), kind (2), a fresh
// 16-byte nonce, a SAFETY_CODE_TAG_BYTES tag, and the expiry as 8-byte
// big-endian Unix seconds. The tag is HMAC-SHA256 keyed by the pair's combined
// safety digest (safety.Combined) over SAFETY_CODE_TAG_INFO, the nonce and the
// expiry, truncated. The scanning phone recomputes it from its own two keys
// for that chat and compares in constant time: equal means the safety numbers
// match. The code holds no EID, no alias and no key, and a photographed code
// proves nothing new: its tag is bound to one pair, one nonce and one expiry.
package qr

import (
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/binary"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

const (
	// KindSafety marks a safety code (CR-020).
	KindSafety byte = 2
	// SafetyNonceLen is the fresh random nonce's length.
	SafetyNonceLen = 16
	// SafetyTagLen is the truncated HMAC tag's length (SAFETY_CODE_TAG_BYTES).
	SafetyTagLen = lumosconstants.SafetyCodeTagBytesDefault
	// SafetyCodeLen is the whole payload: version, kind, nonce, tag, expiry.
	SafetyCodeLen = 2 + SafetyNonceLen + SafetyTagLen + 8
)

// SafetyCode is a decoded safety code.
type SafetyCode struct {
	Nonce     [SafetyNonceLen]byte
	Tag       [SafetyTagLen]byte
	ExpiresAt uint64 // Unix seconds
}

// Check is what a scanned safety code says about this chat.
type Check string

const (
	// Match: the other phone holds the same pair of identities.
	Match Check = "match"
	// Mismatch: it does not (or the code is for another chat).
	Mismatch Check = "mismatch"
	// CodeExpired: the code has run out; ask for a fresh one.
	CodeExpired Check = "expired"
)

// SafetyTag computes the tag for a pair's combined digest, a nonce and an expiry.
func SafetyTag(combined [sha256.Size]byte, nonce [SafetyNonceLen]byte, expiresAt uint64) [SafetyTagLen]byte {
	mac := hmac.New(sha256.New, combined[:])
	mac.Write([]byte(lumosconstants.SafetyCodeTagInfoValue))
	mac.Write(nonce[:])
	mac.Write(binary.BigEndian.AppendUint64(nil, expiresAt))
	var tag [SafetyTagLen]byte
	copy(tag[:], mac.Sum(nil))
	return tag
}

// MakeSafetyCode builds the code a phone shows.
func MakeSafetyCode(combined [sha256.Size]byte, nonce [SafetyNonceLen]byte, expiresAt uint64) SafetyCode {
	return SafetyCode{Nonce: nonce, Tag: SafetyTag(combined, nonce, expiresAt), ExpiresAt: expiresAt}
}

// EncodeSafety writes a safety code's SafetyCodeLen bytes.
func EncodeSafety(c SafetyCode) []byte {
	b := make([]byte, 0, SafetyCodeLen)
	b = append(b, Version, KindSafety)
	b = append(b, c.Nonce[:]...)
	b = append(b, c.Tag[:]...)
	return binary.BigEndian.AppendUint64(b, c.ExpiresAt)
}

// DecodeSafety reads a safety code: length first, then version, then kind.
func DecodeSafety(b []byte) (SafetyCode, Result) {
	var c SafetyCode
	if len(b) != SafetyCodeLen {
		return c, WrongLength
	}
	if b[0] != Version {
		return c, UnsupportedVersion
	}
	if b[1] != KindSafety {
		return c, UnsupportedKind
	}
	copy(c.Nonce[:], b[2:2+SafetyNonceLen])
	copy(c.Tag[:], b[2+SafetyNonceLen:2+SafetyNonceLen+SafetyTagLen])
	c.ExpiresAt = binary.BigEndian.Uint64(b[SafetyCodeLen-8:])
	return c, OK
}

// CheckSafety says whether a scanned code matches this phone's pair for the chat.
// An expired code is reported as such before its tag is looked at, so the
// person is told to ask for a fresh one rather than told the numbers differ.
func CheckSafety(c SafetyCode, combined [sha256.Size]byte, nowSec uint64) Check {
	if nowSec > c.ExpiresAt+lumosconstants.MeshClockSkewSecDefault {
		return CodeExpired
	}
	want := SafetyTag(combined, c.Nonce, c.ExpiresAt)
	if subtle.ConstantTimeCompare(want[:], c.Tag[:]) != 1 {
		return Mismatch
	}
	return Match
}

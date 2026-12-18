// Lumos - protocol/qr / The meet-by-code QR payload (CR-018), and the shown phone's one-use token.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
// ADRs: ADR-019, ADR-002
// Threading: TokenBook is not safe for concurrent use; callers serialise it
// Notes: WP-06 S11a, the reference for Java and Swift, exactly as CR-018
// (accepted 2026-12-18) lays it out: version (1), kind (1 = meet by code; 2
// is reserved for the safety-code scan and refused here like any other), the
// shower's current rotating EID (12), a fresh one-use token (QR_TOKEN_BYTES)
// and the expiry, absolute Unix seconds, 8 bytes big-endian - 38 bytes, far
// inside QR_BOOTSTRAP_MAX_BYTES. The QR carries these bytes as binary (byte
// mode), with no text wrapper. A payload of the wrong length, version or kind
// is refused before anything connects, and the scanner refuses a code when
// now > expiry + MESH_CLOCK_SKEW_SEC. No key, alias, photo or stored
// identifier is ever in it (SRS-NFR-PRI-002). The shown phone is the
// authority on its token: TokenBook keeps the one code it is showing, accepts
// its token once and only before the expiry on its own clock, and forgets it
// when a new code is shown or Visible Nearby turns off. The token travels only
// inside the sealed link after both HELLOs (ADR-019 decision 3); that wiring
// is the app's, not this package's.
package qr

import (
	"crypto/subtle"
	"encoding/binary"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/hello"
)

const (
	// Version is the only payload version this build writes and reads.
	Version byte = 1
	// KindMeet is the meet-by-code kind (CR-018; 2 is reserved for the safety-code scan).
	KindMeet byte = 1
	// TokenLen is the rendezvous token width (QR_TOKEN_BYTES).
	TokenLen = lumosconstants.QRTokenBytesDefault
	// PayloadLen is version, kind, EID, token and an 8-byte expiry (38).
	PayloadLen = 2 + hello.EIDLen + TokenLen + 8
)

// Result is what Decode made of the scanned bytes.
type Result string

const (
	// OK is a well-formed meet-by-code payload of this version.
	OK Result = "ok"
	// WrongLength is any payload that is not exactly PayloadLen bytes.
	WrongLength Result = "wrong_length"
	// UnsupportedVersion is a payload of another version.
	UnsupportedVersion Result = "unsupported_version"
	// UnsupportedKind is a payload of another kind (the reserved safety-code scan, say).
	UnsupportedKind Result = "unsupported_kind"
)

// Meet is what a meet-by-code QR carries.
type Meet struct {
	EID       [hello.EIDLen]byte
	Token     [TokenLen]byte
	ExpiresAt uint64 // Unix seconds
}

// Encode writes the QR payload for m.
func Encode(m Meet) []byte {
	b := make([]byte, 0, PayloadLen)
	b = append(b, Version, KindMeet)
	b = append(b, m.EID[:]...)
	b = append(b, m.Token[:]...)
	return binary.BigEndian.AppendUint64(b, m.ExpiresAt)
}

// Decode reads scanned bytes. Only OK comes with a usable Meet; the length is
// checked first, then the version, then the kind.
func Decode(b []byte) (Meet, Result) {
	var m Meet
	if len(b) != PayloadLen {
		return m, WrongLength
	}
	if b[0] != Version {
		return m, UnsupportedVersion
	}
	if b[1] != KindMeet {
		return m, UnsupportedKind
	}
	copy(m.EID[:], b[2:2+hello.EIDLen])
	copy(m.Token[:], b[2+hello.EIDLen:2+hello.EIDLen+TokenLen])
	m.ExpiresAt = binary.BigEndian.Uint64(b[PayloadLen-8:])
	return m, OK
}

// Expired is the scanner's check: a code is refused when now is past its
// expiry by more than the allowed clock skew (MESH_CLOCK_SKEW_SEC), so two
// phones whose clocks differ a little still agree on a fresh code.
func Expired(m Meet, nowSec uint64) bool {
	return nowSec > m.ExpiresAt+lumosconstants.MeshClockSkewSecDefault
}

// TokenBook is the shown phone's record of the one code it is showing.
type TokenBook struct {
	ttl       uint64
	token     [TokenLen]byte
	expiresAt uint64
	live      bool
}

// NewTokenBook keeps codes for ttlSec seconds (QR_BOOTSTRAP_TTL_SEC).
func NewTokenBook(ttlSec uint64) *TokenBook {
	return &TokenBook{ttl: ttlSec}
}

// Show starts showing a new code with a fresh token; any earlier code is
// forgotten. It returns the code's expiry for the payload.
func (t *TokenBook) Show(token [TokenLen]byte, nowSec uint64) uint64 {
	t.token = token
	t.expiresAt = nowSec + t.ttl
	t.live = true
	return t.expiresAt
}

// Accept reports whether token is the code being shown and is still valid on
// this phone's own clock, and uses it up: a token is accepted at most once.
func (t *TokenBook) Accept(token [TokenLen]byte, nowSec uint64) bool {
	if !t.live || nowSec >= t.expiresAt {
		return false
	}
	if subtle.ConstantTimeCompare(t.token[:], token[:]) != 1 {
		return false
	}
	t.live = false
	return true
}

// Clear forgets the code: Visible Nearby turned off, or the person closed it.
func (t *TokenBook) Clear() {
	t.live = false
	t.token = [TokenLen]byte{}
}

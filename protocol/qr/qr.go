// Lumos - protocol/qr / The meet-by-code QR: what the code carries, and the shown phone's one-use token.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
// ADRs: ADR-019, ADR-002
// Threading: TokenBook is not safe for concurrent use; callers serialise it
// Notes: WP-06 S11a, the reference for Java and Swift (ADR-019 decisions 2
// and 3). A meet-by-code QR is a pointer, never an identity: version, kind,
// the phone's current rotating EID, a fresh random one-use token and an
// absolute expiry - 34 bytes, far inside QR_BOOTSTRAP_MAX_BYTES - and no key,
// alias, photo or stored identifier (SRS-NFR-PRI-002). The QR holds them as
// text, the prefix "LUMOS:" then base64url without padding, so every
// platform's scanner reads the same string. Decode accepts only exactly that
// shape. The shown phone is the authority on the token: TokenBook keeps the
// one code it is showing, accepts its token once and only before it expires,
// and forgets it when a new code is shown or Visible Nearby turns off. The
// token is checked inside the sealed link after both HELLOs (decision 3), so
// it is never sent in clear; that wiring is the app's, not this package's.
package qr

import (
	"crypto/subtle"
	"encoding/base64"
	"encoding/binary"
	"strings"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/hello"
)

const (
	// Version is the only payload version this build writes and reads.
	Version byte = 1
	// KindMeet is the meet-by-code kind (ADR-019 decision 1; venue codes are WP-08's).
	KindMeet byte = 1
	// Prefix starts every Lumos QR text.
	Prefix = "LUMOS:"
	// TokenLen is the rendezvous token width (QR_TOKEN_BYTES).
	TokenLen = lumosconstants.QRTokenBytesDefault
	// PayloadLen is version, kind, EID, token and a 4-byte expiry.
	PayloadLen = 2 + hello.EIDLen + TokenLen + 4
)

// Result is what Decode made of a text.
type Result string

const (
	// OK is a well-formed meet-by-code payload of this version.
	OK Result = "ok"
	// Malformed is anything that is not exactly "LUMOS:" and the base64url of PayloadLen bytes.
	Malformed Result = "malformed"
	// UnsupportedVersion is a well-shaped payload of another version.
	UnsupportedVersion Result = "unsupported_version"
	// UnsupportedKind is a well-shaped payload of another kind (a venue code, say).
	UnsupportedKind Result = "unsupported_kind"
)

// Meet is what a meet-by-code QR carries.
type Meet struct {
	EID       [hello.EIDLen]byte
	Token     [TokenLen]byte
	ExpiresAt uint32 // Unix seconds
}

var encoding = base64.RawURLEncoding.Strict()

// Encode writes the QR text for m.
func Encode(m Meet) string {
	b := make([]byte, 0, PayloadLen)
	b = append(b, Version, KindMeet)
	b = append(b, m.EID[:]...)
	b = append(b, m.Token[:]...)
	b = binary.BigEndian.AppendUint32(b, m.ExpiresAt)
	return Prefix + encoding.EncodeToString(b)
}

// Decode reads a QR text. Only OK comes with a usable Meet.
func Decode(text string) (Meet, Result) {
	var m Meet
	body, found := strings.CutPrefix(text, Prefix)
	if !found || len(body) != encoding.EncodedLen(PayloadLen) {
		return m, Malformed
	}
	b, err := encoding.DecodeString(body)
	if err != nil || len(b) != PayloadLen {
		return m, Malformed
	}
	if b[0] != Version {
		return m, UnsupportedVersion
	}
	if b[1] != KindMeet {
		return m, UnsupportedKind
	}
	copy(m.EID[:], b[2:2+hello.EIDLen])
	copy(m.Token[:], b[2+hello.EIDLen:2+hello.EIDLen+TokenLen])
	m.ExpiresAt = binary.BigEndian.Uint32(b[PayloadLen-4:])
	return m, OK
}

// TokenBook is the shown phone's record of the one code it is showing.
type TokenBook struct {
	ttl       uint32
	token     [TokenLen]byte
	expiresAt uint32
	live      bool
}

// NewTokenBook keeps codes for ttlSec seconds (QR_BOOTSTRAP_TTL_SEC).
func NewTokenBook(ttlSec uint32) *TokenBook {
	return &TokenBook{ttl: ttlSec}
}

// Show starts showing a new code with a fresh token; any earlier code is
// forgotten. It returns the code's expiry for the payload.
func (t *TokenBook) Show(token [TokenLen]byte, nowSec uint32) uint32 {
	t.token = token
	t.expiresAt = nowSec + t.ttl
	t.live = true
	return t.expiresAt
}

// Accept reports whether token is the code being shown and is still valid,
// and uses it up: a token is accepted at most once.
func (t *TokenBook) Accept(token [TokenLen]byte, nowSec uint32) bool {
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

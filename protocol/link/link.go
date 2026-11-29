// Lumos - protocol/link / The local link key and its sealed frames (HELLO v2).
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-PROTO-003, TRS-CRY-001, TRS-CRY-011, TRS-CRY-013, TRS-CRY-014, SRS-NFR-PRI-002
// ADRs: ADR-015
// Threading: serial-per-link
// Notes: CR-011, rule for rule. When both HELLO v2 exchanges on a link have
// finished, Derive computes two per-direction ChaCha20-Poly1305 keys from
// three X25519 results - ephemeral-ephemeral, and each side's identity DH key
// against the other's ephemeral - salted by the SHA-256 of all four
// handshake payloads exactly as sent. "Lower" and "higher" are the two phones
// ordered by peer identifier, so both compute the same thing without talking.
// The ephemeral key in the peer's ACK must equal the one in the peer's HELLO
// that this side answered; any all-zero DH result fails closed. Every
// intermediate (DH results, ikm, okm) is wiped, and the caller wipes the
// ephemeral private key once Derive returns. After the handshake, Sealer and
// Opener carry every frame: the full encoded header is the AAD (TRS-PROTO-003)
// and the nonce is 8 zero bytes then the header's sequence, which the sealer
// counts up from 0 and the opener requires to rise (TRS-CRY-011). One stable
// error code for every AEAD failure (TRS-CRY-013).
package link

import (
	"bytes"
	"crypto/ecdh"
	"crypto/hkdf"
	"crypto/sha256"
	"encoding/binary"
	"math"

	"github.com/dharabhishekorg/lumos/protocol/crypto/aead"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
	"github.com/dharabhishekorg/lumos/protocol/hello"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// KeyLen is one direction's link key width.
const KeyLen = aead.KeySize

const (
	tagLen     = 16
	nonceLen   = lumosconstants.LinkAeadNonceLayoutTotalLen
	zeroPrefix = lumosconstants.LinkAeadNonceLayoutZeroPrefixLen
	headerLen  = lumosconstants.FrameHeaderLenBytesDefault
	ephAt      = 148 // ephemeral offset inside hello_v2: after binding_sig
)

// TagLen is what sealing adds to a payload; the class bound covers the result.
const TagLen = tagLen

// Side is one phone's half of the link: its sent payloads and its secrets.
type Side struct {
	// Hello is this side's HELLO exactly as sent (the one the peer's ACK answered).
	Hello []byte
	// Ack is this side's ACK exactly as sent (the answer to the peer's HELLO).
	Ack []byte
	// PeerID is this side's SRS-IDN-002 identifier.
	PeerID []byte
}

// Input is everything Derive needs, from this side's point of view.
type Input struct {
	Own  Side
	Peer Side
	// OwnIdentityDH and OwnEphemeral are this side's X25519 private keys.
	OwnIdentityDH *ecdh.PrivateKey
	OwnEphemeral  *ecdh.PrivateKey
	// PeerHelloAnswered is the peer's HELLO this side answered; its ephemeral
	// key must equal the one in Peer.Ack.
	PeerHelloAnswered []byte
}

// Keys are the two directions' keys, from this side's point of view.
type Keys struct {
	Send [KeyLen]byte
	Recv [KeyLen]byte
}

// Wipe zeroes both keys.
func (k *Keys) Wipe() {
	aead.Zero(k.Send[:])
	aead.Zero(k.Recv[:])
}

// Transcript is the HKDF salt: SHA-256(LINK_TRANSCRIPT_INFO | hello_lower |
// ack_lower | hello_higher | ack_higher).
func Transcript(lower, higher Side) [32]byte {
	h := sha256.New()
	h.Write([]byte(lumosconstants.LinkTranscriptInfoValue))
	h.Write(lower.Hello)
	h.Write(lower.Ack)
	h.Write(higher.Hello)
	h.Write(higher.Ack)
	var out [32]byte
	copy(out[:], h.Sum(nil))
	return out
}

// Derive computes this side's send and receive keys for a finished v2 link.
func Derive(in Input) (*Keys, error) {
	if err := checkPayloads(in); err != nil {
		return nil, err
	}
	cmp := bytes.Compare(in.Own.PeerID, in.Peer.PeerID)
	if cmp == 0 {
		return nil, linkErr(lumoserrors.ErrHelloSignatureInvalid, "a link to oneself")
	}
	ownIsLower := cmp < 0
	ikm, err := keyMaterial(in, ownIsLower)
	if err != nil {
		return nil, err
	}
	lower, higher := in.Own, in.Peer
	if !ownIsLower {
		lower, higher = in.Peer, in.Own
	}
	salt := Transcript(lower, higher)
	okm, err := hkdf.Key(sha256.New, ikm, salt[:], lumosconstants.LinkKeyKdfInfoValue, 2*KeyLen)
	aead.Zero(ikm)
	if err != nil {
		return nil, linkErr(lumoserrors.ErrCryptoAeadAuthFailed, "hkdf")
	}
	keys := &Keys{}
	if ownIsLower {
		copy(keys.Send[:], okm[:KeyLen])
		copy(keys.Recv[:], okm[KeyLen:])
	} else {
		copy(keys.Recv[:], okm[:KeyLen])
		copy(keys.Send[:], okm[KeyLen:])
	}
	aead.Zero(okm)
	return keys, nil
}

// checkPayloads demands a v2 link whose ephemeral keys are consistent.
func checkPayloads(in Input) error {
	for _, payload := range [][]byte{in.Own.Hello, in.Own.Ack, in.Peer.Hello, in.Peer.Ack, in.PeerHelloAnswered} {
		if len(payload) < 2 || payload[1] != lumosconstants.HelloV2LayoutHelloVersion {
			return linkErr(lumoserrors.ErrHelloMalformed, "not a hello v2 link")
		}
	}
	if len(in.Own.Hello) != hello.HelloV2Len || len(in.Peer.Hello) != hello.HelloV2Len ||
		len(in.PeerHelloAnswered) != hello.HelloV2Len ||
		len(in.Own.Ack) != hello.AckV2Len || len(in.Peer.Ack) != hello.AckV2Len {
		return linkErr(lumoserrors.ErrHelloMalformed, "hello v2 lengths")
	}
	if !bytes.Equal(eph(in.Peer.Ack), eph(in.PeerHelloAnswered)) {
		return linkErr(lumoserrors.ErrHelloSignatureInvalid, "ephemeral differs between hello and ack")
	}
	if !bytes.Equal(in.Peer.Hello, in.PeerHelloAnswered) {
		return linkErr(lumoserrors.ErrHelloSignatureInvalid, "transcript hello differs from the answered one")
	}
	own := in.OwnEphemeral.PublicKey().Bytes()
	if !bytes.Equal(eph(in.Own.Ack), own) || !bytes.Equal(eph(in.Own.Hello), own) {
		return linkErr(lumoserrors.ErrHelloMalformed, "own ephemeral not in own payloads")
	}
	return nil
}

// eph is the ephemeral key inside a v2 payload.
func eph(payload []byte) []byte {
	return payload[ephAt : ephAt+hello.EphLen]
}

// keyMaterial is X3DH_F_PREFIX | DH1 | DH2 | DH3, the DH results wiped.
func keyMaterial(in Input, ownIsLower bool) ([]byte, error) {
	peerEph, err := ecdh.X25519().NewPublicKey(eph(in.Peer.Ack))
	if err != nil {
		return nil, linkErr(lumoserrors.ErrHelloMalformed, "peer ephemeral")
	}
	peerID, err := ecdh.X25519().NewPublicKey(in.Peer.Ack[52:84])
	if err != nil {
		return nil, linkErr(lumoserrors.ErrHelloMalformed, "peer identity dh")
	}
	// DH1 = eph_lower x eph_higher; DH2 = id_lower x eph_higher; DH3 = eph_lower x id_higher.
	type pair struct {
		priv *ecdh.PrivateKey
		pub  *ecdh.PublicKey
	}
	steps := []pair{{in.OwnEphemeral, peerEph}, {in.OwnIdentityDH, peerEph}, {in.OwnEphemeral, peerID}}
	if !ownIsLower {
		steps = []pair{{in.OwnEphemeral, peerEph}, {in.OwnEphemeral, peerID}, {in.OwnIdentityDH, peerEph}}
	}
	// Capacity for all of it up front, so no append leaves a copy behind unwiped.
	ikm := make([]byte, 0, lumosconstants.X3dhFPrefixLen+3*32)
	ikm = append(ikm, bytes.Repeat([]byte{lumosconstants.X3dhFPrefixFillByte}, lumosconstants.X3dhFPrefixLen)...)
	for _, step := range steps {
		out, err := dh(step.priv, step.pub)
		if err != nil {
			aead.Zero(ikm)
			return nil, err
		}
		ikm = append(ikm, out...)
		aead.Zero(out)
	}
	return ikm, nil
}

func dh(priv *ecdh.PrivateKey, pub *ecdh.PublicKey) ([]byte, error) {
	out, err := priv.ECDH(pub)
	if err != nil {
		// Go's X25519 refuses the all-zero result itself.
		return nil, linkErr(lumoserrors.ErrHelloMalformed, "low-order point")
	}
	var zero [32]byte
	if bytes.Equal(out, zero[:]) {
		return nil, linkErr(lumoserrors.ErrHelloMalformed, "low-order point")
	}
	return out, nil
}

// Nonce is the 12-byte AEAD nonce for a sequence: 8 zero bytes then the sequence.
func Nonce(sequence uint32) []byte {
	out := make([]byte, nonceLen)
	binary.BigEndian.PutUint32(out[zeroPrefix:], sequence)
	return out
}

// Sealer seals one direction's frames.
type Sealer struct {
	key    [KeyLen]byte
	next   uint64
	closed bool
}

// NewSealer starts a direction at sequence 0.
func NewSealer(key [KeyLen]byte) *Sealer {
	return &Sealer{key: key}
}

// Seal encodes a frame whose payload is the sealed plaintext. The header's
// Sequence is set here, from the counter; the class bound covers the ciphertext.
func (s *Sealer) Seal(header wire.Header, plaintext []byte) ([]byte, error) {
	if s.closed || s.next > math.MaxUint32-1 {
		s.closed = true
		return nil, linkErr(lumoserrors.ErrCryptoAeadAuthFailed, "link sequence exhausted")
	}
	header.Sequence = uint32(s.next)
	frame := &wire.Frame{Header: header, Payload: make([]byte, len(plaintext)+tagLen)}
	encoded, err := wire.Encode(frame)
	if err != nil {
		return nil, err
	}
	sealed, err := aead.Seal(s.key[:], Nonce(header.Sequence), plaintext, encoded[:headerLen])
	if err != nil {
		return nil, err
	}
	copy(encoded[headerLen:], sealed)
	s.next++
	return encoded, nil
}

// Opener opens the other direction's frames.
type Opener struct {
	key      [KeyLen]byte
	accepted bool
	last     uint32
	closed   bool
}

// NewOpener starts a direction with nothing accepted yet.
func NewOpener(key [KeyLen]byte) *Opener {
	return &Opener{key: key}
}

// Open decodes and authenticates one frame. A sequence not above the last
// accepted is ERR_CRYPTO_REPLAY; any AEAD failure is ERR_CRYPTO_AEAD_AUTH_FAILED
// and closes this opener for good.
func (o *Opener) Open(encoded []byte) (*wire.Frame, error) {
	if o.closed {
		return nil, linkErr(lumoserrors.ErrCryptoAeadAuthFailed, "aead rejected")
	}
	frame, err := wire.Decode(encoded)
	if err != nil {
		return nil, err
	}
	if o.accepted && frame.Header.Sequence <= o.last {
		return nil, linkErr(lumoserrors.ErrCryptoReplay, "sequence not above the last accepted")
	}
	plaintext, err := aead.Open(o.key[:], Nonce(frame.Header.Sequence), frame.Payload, encoded[:headerLen])
	if err != nil {
		o.closed = true
		return nil, linkErr(lumoserrors.ErrCryptoAeadAuthFailed, "aead rejected")
	}
	o.accepted = true
	o.last = frame.Header.Sequence
	frame.Payload = plaintext
	return frame, nil
}

func linkErr(code, detail string) error {
	return &wire.Error{Code: code, Detail: detail}
}

// Lumos - tools/vectorgen / The cross-language HELLO v2 link key and sealed-frame family (CR-011).
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-PROTO-003, TRS-PROTO-017, TRS-CRY-001, TRS-CRY-011, TRS-CRY-013, TRS-CRY-014, TRS-TST-001
// ADRs: ADR-015
// Threading: any
// Notes: ADR-015 option C as known answers. A full dual HELLO v2 exchange is
// pinned byte for byte (the hello_exchange parties, now with per-link
// ephemeral keys), then every step of the key schedule - the transcript
// salt, the three DH results, both direction keys - recomputed here
// independently of package link and required to agree with it, then sealed
// frames each way. Negatives are the attacks on the link: a swapped
// ephemeral key, a low-order key, a v1 link asked for keys, a tampered
// header or ciphertext, a reflected frame, a replayed or older sequence, and
// a v2 HELLO answered with a v1 ACK. A v1 peer's step-down is pinned too.
//
// This file is NOT prescribed by TRS Sec. 18.4; see ExtensionFiles in suite.go.
package main

import (
	"bytes"
	"crypto/ecdh"
	"crypto/hkdf"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
	"github.com/dharabhishekorg/lumos/protocol/hello"
	"github.com/dharabhishekorg/lumos/protocol/link"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// linkParty is a hello party plus its ephemeral key for the pinned link.
type linkParty struct {
	helloParty
	EphScalarHex string `json:"testonly_eph_scalar_hex"`
	EphPublicHex string `json:"eph_public_hex"`
}

// linkFrame is one sealed frame.
type linkFrame struct {
	From         string `json:"from"`
	Sequence     uint32 `json:"sequence"`
	MessageType  int    `json:"message_type"`
	Flags        int    `json:"flags"`
	SessionIDHex string `json:"session_id_hex"`
	MessageIDHex string `json:"message_id_hex"`
	Expiry       uint32 `json:"expiry_seconds"`
	HopLimit     int    `json:"hop_limit"`
	PlaintextHex string `json:"plaintext_hex"`
	FrameHex     string `json:"frame_hex"`
}

// linkNegative is one rejection. Modes:
//   - derive: Derive from the initiator's side, with each given field replacing
//     the pinned one (peer_hello_answered_hex replaces the peer's HELLO in the
//     transcript too, as the two are the same bytes);
//   - open: the responder opens frame_hex fresh (nothing accepted yet);
//   - open_after: the responder first opens every frame in before_hex, then frame_hex;
//   - verify_ack: hello.VerifyAck(own_hello_hex, payload_hex).
type linkNegative struct {
	Name                 string   `json:"name"`
	Mode                 string   `json:"mode"`
	PeerAckHex           string   `json:"peer_ack_hex,omitempty"`
	PeerHelloAnsweredHex string   `json:"peer_hello_answered_hex,omitempty"`
	OwnHelloHex          string   `json:"own_hello_hex,omitempty"`
	OwnAckHex            string   `json:"own_ack_hex,omitempty"`
	BeforeHex            []string `json:"before_hex,omitempty"`
	FrameHex             string   `json:"frame_hex,omitempty"`
	PayloadHex           string   `json:"payload_hex,omitempty"`
	ExpectedError        string   `json:"expected_error"`
	Description          string   `json:"description"`
}

// linkStepDown pins a v2 side meeting a v1 peer.
type linkStepDown struct {
	V1HelloHex      string `json:"v1_peer_hello_hex"`
	AckHex          string `json:"ack_hex"`
	Restart         bool   `json:"restart"`
	RestartNonceHex string `json:"restart_nonce_hex"`
	RestartHelloHex string `json:"restart_hello_hex"`
	Description     string `json:"description"`
}

// linkFile is the emitted session/link_v2.json.
type linkFile struct {
	fileMeta
	Initiator linkParty     `json:"initiator"`
	Responder linkParty     `json:"responder"`
	Exchange  helloExchange `json:"exchange"`
	Keys      struct {
		Lower            string `json:"lower"`
		TranscriptHex    string `json:"transcript_hex"`
		DH1Hex           string `json:"dh1_hex"`
		DH2Hex           string `json:"dh2_hex"`
		DH3Hex           string `json:"dh3_hex"`
		LowerToHigherHex string `json:"key_lower_to_higher_hex"`
		HigherToLowerHex string `json:"key_higher_to_lower_hex"`
	} `json:"keys"`
	Frames    []linkFrame    `json:"frames"`
	StepDown  linkStepDown   `json:"v1_step_down"`
	Negatives []linkNegative `json:"negatives"`
}

func (f *linkFile) implementsIDs() []string { return f.Implements }

// buildLinkParty makes the hello party speak v2 with a deterministic ephemeral.
func buildLinkParty(name string, caps uint16, eid []byte) (*builtParty, *ecdh.PrivateKey, *ecdh.PrivateKey, linkParty, error) {
	p, err := buildHelloParty(name, caps, 0, eid)
	if err != nil {
		return nil, nil, nil, linkParty{}, err
	}
	scalar, err := hex.DecodeString(p.party.XScalarHex)
	if err != nil {
		return nil, nil, nil, linkParty{}, err
	}
	idDH, err := ecdh.X25519().NewPrivateKey(scalar)
	if err != nil {
		return nil, nil, nil, linkParty{}, err
	}
	ephScalar := testonlyBytes("link/"+name+"/eph-scalar", 32)
	eph, err := ecdh.X25519().NewPrivateKey(ephScalar)
	if err != nil {
		return nil, nil, nil, linkParty{}, err
	}
	p.fields.HelloVersion = lumosconstants.HelloV2LayoutHelloVersion
	copy(p.fields.Ephemeral[:], eph.PublicKey().Bytes())
	return p, idDH, eph, linkParty{helloParty: p.party, EphScalarHex: hex.EncodeToString(ephScalar),
		EphPublicHex: hex.EncodeToString(eph.PublicKey().Bytes())}, nil
}

func linkFrameFor(from string, sealer *link.Sealer, plaintext []byte) (linkFrame, []byte, error) {
	header := wire.Header{
		Type:          lumosconstants.MessageClassInterestRequest,
		Flags:         lumosconstants.FrameFlagLocalOnlyDefault,
		SessionID:     testonly16("link|session|" + from),
		MessageID:     testonly16(fmt.Sprintf("link|message|%s|%x", from, plaintext[:4])),
		ExpirySeconds: lumosconstants.MeshFrameTTLSecDefault,
	}
	encoded, err := sealer.Seal(header, plaintext)
	if err != nil {
		return linkFrame{}, nil, err
	}
	decoded, err := wire.Decode(encoded)
	if err != nil {
		return linkFrame{}, nil, err
	}
	h := decoded.Header
	return linkFrame{From: from, Sequence: h.Sequence, MessageType: int(h.Type), Flags: int(h.Flags),
		SessionIDHex: hex.EncodeToString(h.SessionID[:]), MessageIDHex: hex.EncodeToString(h.MessageID[:]),
		Expiry: h.ExpirySeconds, HopLimit: int(h.HopLimit), PlaintextHex: hex.EncodeToString(plaintext),
		FrameHex: hex.EncodeToString(encoded)}, encoded, nil
}

// independentKeys recomputes the schedule without package link.
func independentKeys(lowerEph, lowerID *ecdh.PrivateKey, higherEphPub, higherIDPub []byte,
	lower, higher link.Side) (dh1, dh2, dh3, okm []byte, salt [32]byte, err error) {
	hEph, err := ecdh.X25519().NewPublicKey(higherEphPub)
	if err != nil {
		return
	}
	hID, err := ecdh.X25519().NewPublicKey(higherIDPub)
	if err != nil {
		return
	}
	if dh1, err = lowerEph.ECDH(hEph); err != nil {
		return
	}
	if dh2, err = lowerID.ECDH(hEph); err != nil {
		return
	}
	if dh3, err = lowerEph.ECDH(hID); err != nil {
		return
	}
	h := sha256.New()
	h.Write([]byte(lumosconstants.LinkTranscriptInfoValue))
	for _, b := range [][]byte{lower.Hello, lower.Ack, higher.Hello, higher.Ack} {
		h.Write(b)
	}
	copy(salt[:], h.Sum(nil))
	ikm := append(bytes.Repeat([]byte{0xFF}, 32), dh1...)
	ikm = append(append(ikm, dh2...), dh3...)
	okm, err = hkdf.Key(sha256.New, ikm, salt[:], lumosconstants.LinkKeyKdfInfoValue, 64)
	return
}

func expectLinkError(n linkNegative, base link.Input, responderOpen func() *link.Opener) error {
	unhex := func(v string) []byte {
		out, _ := hex.DecodeString(v)
		return out
	}
	var got error
	switch n.Mode {
	case "derive":
		in := base
		if n.PeerAckHex != "" {
			in.Peer.Ack = unhex(n.PeerAckHex)
		}
		if n.PeerHelloAnsweredHex != "" {
			in.PeerHelloAnswered = unhex(n.PeerHelloAnsweredHex)
			in.Peer.Hello = in.PeerHelloAnswered
		}
		if n.OwnHelloHex != "" {
			in.Own.Hello = unhex(n.OwnHelloHex)
		}
		if n.OwnAckHex != "" {
			in.Own.Ack = unhex(n.OwnAckHex)
		}
		_, got = link.Derive(in)
	case "open":
		_, got = responderOpen().Open(unhex(n.FrameHex))
	case "open_after":
		o := responderOpen()
		for _, b := range n.BeforeHex {
			if _, err := o.Open(unhex(b)); err != nil {
				return fmt.Errorf("negative %s: setup frame refused: %w", n.Name, err)
			}
		}
		_, got = o.Open(unhex(n.FrameHex))
	case "verify_ack":
		_, got = hello.VerifyAck(unhex(n.OwnHelloHex), unhex(n.PayloadHex))
	default:
		return fmt.Errorf("negative %s: unknown mode %s", n.Name, n.Mode)
	}
	var we *wire.Error
	if got == nil || !errors.As(got, &we) || we.Code != n.ExpectedError {
		return fmt.Errorf("negative %s: expected %s, got %v", n.Name, n.ExpectedError, got)
	}
	return nil
}

// buildLinkVectors emits the link family.
func buildLinkVectors(constantsHash string) (*linkFile, error) {
	ini, iID, iEph, iParty, err := buildLinkParty("initiator", 0x0003, testonlyBytes("hello/initiator/eid", hello.EIDLen))
	if err != nil {
		return nil, err
	}
	res, rID, rEph, rParty, err := buildLinkParty("responder-hintless", 0x0001, make([]byte, hello.EIDLen))
	if err != nil {
		return nil, err
	}
	var iNonce, rNonce [16]byte
	copy(iNonce[:], testonlyBytes("link/initiator/nonce", hello.NonceLen))
	copy(rNonce[:], testonlyBytes("link/responder/nonce", hello.NonceLen))

	iEx := hello.NewExchange(ini.ed, ini.fields)
	rEx := hello.NewExchange(res.ed, res.fields)
	iHello := iEx.Start(iNonce)
	rAck, err := rEx.OnHello(iHello)
	if err != nil {
		return nil, err
	}
	iPeer, err := iEx.OnAck(rAck)
	if err != nil {
		return nil, err
	}
	rHello := rEx.Start(rNonce)
	iAck, err := iEx.OnHello(rHello)
	if err != nil {
		return nil, err
	}
	rPeer, err := rEx.OnAck(iAck)
	if err != nil {
		return nil, err
	}
	iSide := link.Side{Hello: iHello, Ack: iAck, PeerID: rPeer.ID}
	rSide := link.Side{Hello: rHello, Ack: rAck, PeerID: iPeer.ID}
	iIn := link.Input{Own: iSide, Peer: rSide, OwnIdentityDH: iID, OwnEphemeral: iEph, PeerHelloAnswered: rHello}
	rIn := link.Input{Own: rSide, Peer: iSide, OwnIdentityDH: rID, OwnEphemeral: rEph, PeerHelloAnswered: iHello}
	iKeys, err := link.Derive(iIn)
	if err != nil {
		return nil, err
	}
	rKeys, err := link.Derive(rIn)
	if err != nil {
		return nil, err
	}
	if iKeys.Send != rKeys.Recv || iKeys.Recv != rKeys.Send || iKeys.Send == iKeys.Recv {
		return nil, fmt.Errorf("link: the two sides disagree on the keys")
	}

	file := &linkFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements: []string{"TRS-PROTO-003", "TRS-PROTO-017", "TRS-CRY-001", "TRS-CRY-011",
				"TRS-CRY-013", "TRS-CRY-014", "TRS-TST-001"},
			KeyProvenance: KeyProvenance,
			Notes: "CR-011 / ADR-015 option C. A dual HELLO v2 exchange (HELLO_V2_LAYOUT / " +
				"HELLO_ACK_V2_LAYOUT), then the link key schedule step by step (lower = the " +
				"side with the smaller peer identifier; DH1 = eph_lower x eph_higher, DH2 = " +
				"id_lower x eph_higher, DH3 = eph_lower x id_higher; salt = SHA-256(" +
				"LINK_TRANSCRIPT_INFO | hello_lower | ack_lower | hello_higher | ack_higher); " +
				"HKDF-SHA-256(salt, X3DH_F_PREFIX | DH1 | DH2 | DH3, LINK_KEY_KDF_INFO, 64)), " +
				"then ChaCha20-Poly1305 frames each way: AAD = the encoded header, nonce = 8 " +
				"zero bytes | sequence (LINK_AEAD_NONCE_LAYOUT). CryptoKit randomises Ed25519 " +
				"signatures, so the iPhone verifies the committed handshake bytes and derives " +
				"from them rather than reproducing them.",
		},
		Initiator: iParty,
		Responder: rParty,
		Exchange: helloExchange{
			InitiatorNonceHex: hex.EncodeToString(iNonce[:]), InitiatorHelloHex: hex.EncodeToString(iHello),
			ResponderAckHex: hex.EncodeToString(rAck), ResponderNonceHex: hex.EncodeToString(rNonce[:]),
			ResponderHelloHex: hex.EncodeToString(rHello), InitiatorAckHex: hex.EncodeToString(iAck),
		},
	}

	// The schedule, recomputed without package link.
	lowerIsInitiator := bytes.Compare(iSide.PeerID, rSide.PeerID) < 0
	lowerName, lower, higher := "responder", rSide, iSide
	lEph, lID, hEphPub, hIDPub := rEph, rID, iEph.PublicKey().Bytes(), iID.PublicKey().Bytes()
	if lowerIsInitiator {
		lowerName, lower, higher = "initiator", iSide, rSide
		lEph, lID, hEphPub, hIDPub = iEph, iID, rEph.PublicKey().Bytes(), rID.PublicKey().Bytes()
	}
	dh1, dh2, dh3, okm, salt, err := independentKeys(lEph, lID, hEphPub, hIDPub, lower, higher)
	if err != nil {
		return nil, err
	}
	if salt != link.Transcript(lower, higher) {
		return nil, fmt.Errorf("link: transcript disagrees with the independent computation")
	}
	lowerKeys := iKeys
	if !lowerIsInitiator {
		lowerKeys = rKeys
	}
	if !bytes.Equal(okm[:32], lowerKeys.Send[:]) || !bytes.Equal(okm[32:], lowerKeys.Recv[:]) {
		return nil, fmt.Errorf("link: keys disagree with the independent computation")
	}
	file.Keys.Lower = lowerName
	file.Keys.TranscriptHex = hex.EncodeToString(salt[:])
	file.Keys.DH1Hex = hex.EncodeToString(dh1)
	file.Keys.DH2Hex = hex.EncodeToString(dh2)
	file.Keys.DH3Hex = hex.EncodeToString(dh3)
	file.Keys.LowerToHigherHex = hex.EncodeToString(okm[:32])
	file.Keys.HigherToLowerHex = hex.EncodeToString(okm[32:])

	// Frames: two from the initiator, one back.
	iSeal, rSeal := link.NewSealer(iKeys.Send), link.NewSealer(rKeys.Send)
	f0, f0b, err := linkFrameFor("initiator", iSeal, []byte("lumos link frame zero"))
	if err != nil {
		return nil, err
	}
	f1, f1b, err := linkFrameFor("initiator", iSeal, []byte("lumos link frame one"))
	if err != nil {
		return nil, err
	}
	back, backb, err := linkFrameFor("responder", rSeal, []byte("lumos link reply"))
	if err != nil {
		return nil, err
	}
	file.Frames = []linkFrame{f0, f1, back}
	responderOpen := func() *link.Opener { return link.NewOpener(rKeys.Recv) }
	for _, b := range [][]byte{f0b, f1b} {
		if _, err := responderOpen().Open(b); err != nil {
			return nil, fmt.Errorf("link: own frame does not open: %w", err)
		}
	}
	if _, err := link.NewOpener(iKeys.Recv).Open(backb); err != nil {
		return nil, fmt.Errorf("link: reply does not open: %w", err)
	}

	// v1 step-down: a v2 side meets an old v1 phone.
	old, err := buildHelloParty("old-v1-phone", 0x0001, 0, make([]byte, hello.EIDLen))
	if err != nil {
		return nil, err
	}
	oldHello := hello.NewExchange(old.ed, old.fields).Start(nonceFill(0x11))
	sd := hello.NewExchange(ini.ed, ini.fields)
	sd.Start(iNonce)
	sdAck, err := sd.OnHello(oldHello)
	if err != nil {
		return nil, err
	}
	restart := sd.Restart()
	restartNonce := nonceFill(0x22)
	restartHello := sd.Start(restartNonce)
	if !restart || len(sdAck) != hello.AckLen || len(restartHello) != hello.HelloLen {
		return nil, fmt.Errorf("link: v1 step-down did not step down")
	}
	file.StepDown = linkStepDown{V1HelloHex: hex.EncodeToString(oldHello), AckHex: hex.EncodeToString(sdAck),
		Restart: restart, RestartNonceHex: hex.EncodeToString(restartNonce[:]),
		RestartHelloHex: hex.EncodeToString(restartHello),
		Description: "The initiator (v2, its HELLO already sent with the pinned nonce) receives an " +
			"old phone's v1 HELLO: it answers with a v1 ACK, reports a restart, and its next HELLO " +
			"is v1. Such a link may grant a card; Derive refuses it keys."}

	// Negatives.
	swappedEph := res.fields
	other, err := ecdh.X25519().NewPrivateKey(testonlyBytes("link/responder/other-eph", 32))
	if err != nil {
		return nil, err
	}
	copy(swappedEph.Ephemeral[:], other.PublicKey().Bytes())
	swappedAck := hello.BuildAck(&swappedEph, iHello, res.ed)
	lowOrder := res.fields
	lowOrder.Ephemeral = [32]byte{}
	lowOrderAck := hello.BuildAck(&lowOrder, iHello, res.ed)
	lowOrderHello := hello.NewExchange(res.ed, lowOrder).Start(rNonce)
	tamperedHeader := append([]byte(nil), f0b...)
	tamperedHeader[53] ^= 0x01 // expiry seconds
	tamperedBody := append([]byte(nil), f0b...)
	tamperedBody[len(tamperedBody)-1] ^= 0x01
	v1Fields := res.fields
	v1Fields.HelloVersion = 1
	v1AckToV2 := hello.BuildAck(&v1Fields, iHello, res.ed)

	file.Negatives = []linkNegative{
		{Name: "ephemeral_differs_between_hello_and_ack", Mode: "derive",
			PeerAckHex: hex.EncodeToString(swappedAck), ExpectedError: lumoserrors.ErrHelloSignatureInvalid,
			Description: "The responder's ACK (validly signed) carries another ephemeral key than the HELLO the initiator answered."},
		{Name: "low_order_ephemeral", Mode: "derive",
			PeerAckHex: hex.EncodeToString(lowOrderAck), PeerHelloAnsweredHex: hex.EncodeToString(lowOrderHello),
			ExpectedError: lumoserrors.ErrHelloMalformed,
			Description:   "An all-zero ephemeral key: the DH result is zero and nothing is derived."},
		{Name: "v1_link_asked_for_keys", Mode: "derive",
			OwnHelloHex: hex.EncodeToString(restartHello), ExpectedError: lumoserrors.ErrHelloMalformed,
			Description: "A link that stepped down to v1 has no keys."},
		{Name: "tampered_header", Mode: "open", FrameHex: hex.EncodeToString(tamperedHeader),
			ExpectedError: lumoserrors.ErrCryptoAeadAuthFailed,
			Description:   "One header bit flipped (expiry): the header is the AAD (TRS-PROTO-003)."},
		{Name: "tampered_ciphertext", Mode: "open", FrameHex: hex.EncodeToString(tamperedBody),
			ExpectedError: lumoserrors.ErrCryptoAeadAuthFailed, Description: "One tag bit flipped."},
		{Name: "reflected_frame", Mode: "open", FrameHex: hex.EncodeToString(backb),
			ExpectedError: lumoserrors.ErrCryptoAeadAuthFailed,
			Description:   "The responder's own frame sent back to it: the other direction's key does not open it."},
		{Name: "replayed_sequence", Mode: "open_after", BeforeHex: []string{hex.EncodeToString(f0b)},
			FrameHex: hex.EncodeToString(f0b), ExpectedError: lumoserrors.ErrCryptoReplay,
			Description: "Frame 0 again after frame 0 was accepted."},
		{Name: "older_sequence", Mode: "open_after", BeforeHex: []string{hex.EncodeToString(f1b)},
			FrameHex: hex.EncodeToString(f0b), ExpectedError: lumoserrors.ErrCryptoReplay,
			Description: "Frame 0 after frame 1: a sequence must rise (TRS-CRY-011)."},
		{Name: "v1_ack_to_a_v2_hello", Mode: "verify_ack", OwnHelloHex: hex.EncodeToString(iHello),
			PayloadHex: hex.EncodeToString(v1AckToV2), ExpectedError: lumoserrors.ErrHelloMalformed,
			Description: "An ACK must be the version of the HELLO it answers: no silent downgrade."},
	}
	for _, n := range file.Negatives {
		if err := expectLinkError(n, iIn, responderOpen); err != nil {
			return nil, err
		}
	}
	return file, nil
}

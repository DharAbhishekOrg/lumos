// Lumos - protocol/link / The link family replayed from the committed file, and the edges it cannot show.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-PROTO-003, TRS-CRY-011, TRS-CRY-013, TRS-TST-001, TRS-CONST-005
// ADRs: ADR-015
// Threading: any
// Notes: The committed-file direction: the HELLO v2 exchange replays through
// the real Exchange from the committed seeds, nonces and ephemeral scalars,
// both sides derive the committed keys, the committed frames open to the
// committed plaintexts and reseal byte for byte, and every negative fails
// with its exact code. Then what a file cannot pin: the sealer's counter and
// its end, a closed opener staying closed, a link to oneself.
package link

import (
	"crypto/ecdh"
	"crypto/ed25519"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/crypto/x3dh"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
	"github.com/dharabhishekorg/lumos/protocol/hello"
	"github.com/dharabhishekorg/lumos/protocol/schema"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

type vParty struct {
	EdSeedHex      string `json:"testonly_ed_seed_hex"`
	XScalarHex     string `json:"testonly_x_scalar_hex"`
	EphScalarHex   string `json:"testonly_eph_scalar_hex"`
	CapabilityBits uint16 `json:"capability_bits"`
	EidHex         string `json:"eid_hex"`
	PeerIDHex      string `json:"peer_id_hex"`
}

type vFile struct {
	ConstantsHash string `json:"constants_hash"`
	Initiator     vParty `json:"initiator"`
	Responder     vParty `json:"responder"`
	Exchange      struct {
		InitiatorNonceHex string `json:"initiator_nonce_hex"`
		InitiatorHelloHex string `json:"initiator_hello_hex"`
		ResponderAckHex   string `json:"responder_ack_hex"`
		ResponderNonceHex string `json:"responder_nonce_hex"`
		ResponderHelloHex string `json:"responder_hello_hex"`
		InitiatorAckHex   string `json:"initiator_ack_hex"`
	} `json:"exchange"`
	Keys struct {
		Lower            string `json:"lower"`
		LowerToHigherHex string `json:"key_lower_to_higher_hex"`
		HigherToLowerHex string `json:"key_higher_to_lower_hex"`
	} `json:"keys"`
	Frames []struct {
		From         string `json:"from"`
		Sequence     uint32 `json:"sequence"`
		PlaintextHex string `json:"plaintext_hex"`
		FrameHex     string `json:"frame_hex"`
	} `json:"frames"`
	Negatives []struct {
		Name                 string   `json:"name"`
		Mode                 string   `json:"mode"`
		PeerAckHex           string   `json:"peer_ack_hex"`
		PeerHelloAnsweredHex string   `json:"peer_hello_answered_hex"`
		OwnHelloHex          string   `json:"own_hello_hex"`
		OwnAckHex            string   `json:"own_ack_hex"`
		BeforeHex            []string `json:"before_hex"`
		FrameHex             string   `json:"frame_hex"`
		PayloadHex           string   `json:"payload_hex"`
		ExpectedError        string   `json:"expected_error"`
	} `json:"negatives"`
}

func unhex(t *testing.T, v string) []byte {
	t.Helper()
	out, err := hex.DecodeString(v)
	if err != nil {
		t.Fatalf("not hex: %v", err)
	}
	return out
}

func load(t *testing.T) vFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "session", "link_v2.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var f vFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	if declared, _ := reg.String("constants_hash"); f.ConstantsHash != declared {
		t.Fatal("stale vectors (TRS-CONST-005)")
	}
	if len(f.Negatives) == 0 {
		t.Fatal("a family without negatives proves nothing")
	}
	return f
}

type side struct {
	ex  *hello.Exchange
	id  *ecdh.PrivateKey
	eph *ecdh.PrivateKey
}

func party(t *testing.T, p vParty) side {
	t.Helper()
	ed := ed25519.NewKeyFromSeed(unhex(t, p.EdSeedHex))
	id, err := ecdh.X25519().NewPrivateKey(unhex(t, p.XScalarHex))
	if err != nil {
		t.Fatal(err)
	}
	eph, err := ecdh.X25519().NewPrivateKey(unhex(t, p.EphScalarHex))
	if err != nil {
		t.Fatal(err)
	}
	f := hello.Fields{HelloVersion: 2, ProtocolVersion: lumosconstants.ProtocolVersionEncoded,
		CapabilityBits: p.CapabilityBits}
	copy(f.EID[:], unhex(t, p.EidHex))
	copy(f.Ed25519Public[:], ed.Public().(ed25519.PublicKey))
	copy(f.X25519Public[:], id.PublicKey().Bytes())
	copy(f.BindingSig[:], x3dh.SignIdentityDH(ed, id.PublicKey()))
	copy(f.Ephemeral[:], eph.PublicKey().Bytes())
	return side{ex: hello.NewExchange(ed, f), id: id, eph: eph}
}

func nonce(t *testing.T, v string) (n [16]byte) {
	copy(n[:], unhex(t, v))
	return n
}

// replay runs the committed exchange and returns both sides' inputs.
func replay(t *testing.T, f vFile) (Input, Input) {
	t.Helper()
	ini, res := party(t, f.Initiator), party(t, f.Responder)
	iHello := ini.ex.Start(nonce(t, f.Exchange.InitiatorNonceHex))
	rAck, err := res.ex.OnHello(iHello)
	if err != nil {
		t.Fatal(err)
	}
	iPeer, err := ini.ex.OnAck(rAck)
	if err != nil {
		t.Fatal(err)
	}
	rHello := res.ex.Start(nonce(t, f.Exchange.ResponderNonceHex))
	iAck, err := ini.ex.OnHello(rHello)
	if err != nil {
		t.Fatal(err)
	}
	rPeer, err := res.ex.OnAck(iAck)
	if err != nil {
		t.Fatal(err)
	}
	for name, pair := range map[string][2][]byte{
		"initiator hello": {iHello, unhex(t, f.Exchange.InitiatorHelloHex)},
		"responder ack":   {rAck, unhex(t, f.Exchange.ResponderAckHex)},
		"responder hello": {rHello, unhex(t, f.Exchange.ResponderHelloHex)},
		"initiator ack":   {iAck, unhex(t, f.Exchange.InitiatorAckHex)},
	} {
		if hex.EncodeToString(pair[0]) != hex.EncodeToString(pair[1]) {
			t.Fatalf("%s differs from the committed bytes", name)
		}
	}
	iSide := Side{Hello: iPeer.HelloBytes, Ack: iAck, PeerID: rPeer.ID}
	rSide := Side{Hello: rPeer.HelloBytes, Ack: rAck, PeerID: iPeer.ID}
	return Input{Own: iSide, Peer: rSide, OwnIdentityDH: ini.id, OwnEphemeral: ini.eph, PeerHelloAnswered: rHello},
		Input{Own: rSide, Peer: iSide, OwnIdentityDH: res.id, OwnEphemeral: res.eph, PeerHelloAnswered: iHello}
}

func TestConformanceLinkKeysAndFramesReplayByteForByte(t *testing.T) {
	f := load(t)
	iIn, rIn := replay(t, f)
	iKeys, err := Derive(iIn)
	if err != nil {
		t.Fatal(err)
	}
	rKeys, err := Derive(rIn)
	if err != nil {
		t.Fatal(err)
	}
	lowToHigh, highToLow := unhex(t, f.Keys.LowerToHigherHex), unhex(t, f.Keys.HigherToLowerHex)
	iSend, iRecv := lowToHigh, highToLow
	if f.Keys.Lower != "initiator" {
		iSend, iRecv = highToLow, lowToHigh
	}
	if hex.EncodeToString(iKeys.Send[:]) != hex.EncodeToString(iSend) ||
		hex.EncodeToString(iKeys.Recv[:]) != hex.EncodeToString(iRecv) ||
		iKeys.Send != rKeys.Recv || iKeys.Recv != rKeys.Send {
		t.Fatal("derived keys differ from the committed ones")
	}
	iSeal, rSeal := NewSealer(iKeys.Send), NewSealer(rKeys.Send)
	rOpen, iOpen := NewOpener(rKeys.Recv), NewOpener(iKeys.Recv)
	for _, fr := range f.Frames {
		sealer, opener := iSeal, rOpen
		if fr.From == "responder" {
			sealer, opener = rSeal, iOpen
		}
		committed := unhex(t, fr.FrameHex)
		opened, err := opener.Open(committed)
		if err != nil {
			t.Fatalf("committed frame %d does not open: %v", fr.Sequence, err)
		}
		if hex.EncodeToString(opened.Payload) != fr.PlaintextHex || opened.Header.Sequence != fr.Sequence {
			t.Fatal("opened frame differs from the committed plaintext")
		}
		header := opened.Header
		resealed, err := sealer.Seal(header, opened.Payload)
		if err != nil {
			t.Fatal(err)
		}
		if hex.EncodeToString(resealed) != fr.FrameHex {
			t.Fatalf("frame %d reseals differently", fr.Sequence)
		}
	}
}

func TestConformanceLinkNegativesFailWithTheirCodes(t *testing.T) {
	f := load(t)
	iIn, rIn := replay(t, f)
	rKeys, err := Derive(rIn)
	if err != nil {
		t.Fatal(err)
	}
	for _, n := range f.Negatives {
		var got error
		switch n.Mode {
		case "derive":
			in := iIn
			if n.PeerAckHex != "" {
				in.Peer.Ack = unhex(t, n.PeerAckHex)
			}
			if n.PeerHelloAnsweredHex != "" {
				in.PeerHelloAnswered = unhex(t, n.PeerHelloAnsweredHex)
				in.Peer.Hello = in.PeerHelloAnswered
			}
			if n.OwnHelloHex != "" {
				in.Own.Hello = unhex(t, n.OwnHelloHex)
			}
			if n.OwnAckHex != "" {
				in.Own.Ack = unhex(t, n.OwnAckHex)
			}
			_, got = Derive(in)
		case "open":
			_, got = NewOpener(rKeys.Recv).Open(unhex(t, n.FrameHex))
		case "open_after":
			o := NewOpener(rKeys.Recv)
			for _, b := range n.BeforeHex {
				if _, err := o.Open(unhex(t, b)); err != nil {
					t.Fatalf("%s: setup frame refused: %v", n.Name, err)
				}
			}
			_, got = o.Open(unhex(t, n.FrameHex))
		case "verify_ack":
			_, got = hello.VerifyAck(unhex(t, n.OwnHelloHex), unhex(t, n.PayloadHex))
		default:
			t.Fatalf("%s: unknown mode %s", n.Name, n.Mode)
		}
		var we *wire.Error
		if got == nil || !errors.As(got, &we) || we.Code != n.ExpectedError {
			t.Errorf("%s: expected %s, got %v", n.Name, n.ExpectedError, got)
		}
	}
}

func TestTheSealerCountsFromZeroAndStopsAtTheEnd(t *testing.T) {
	var key [KeyLen]byte
	s := NewSealer(key)
	h := wire.Header{Type: lumosconstants.MessageClassInterestRequest, Flags: lumosconstants.FrameFlagLocalOnlyDefault,
		ExpirySeconds: lumosconstants.MeshFrameTTLSecDefault}
	o := NewOpener(key)
	for want := uint32(0); want < 3; want++ {
		h.Sequence = 99 // the caller's value is ignored: the counter decides
		frame, err := s.Seal(h, []byte("x"))
		if err != nil {
			t.Fatal(err)
		}
		opened, err := o.Open(frame)
		if err != nil || opened.Header.Sequence != want {
			t.Fatalf("frame %d: %v", want, err)
		}
	}
	s.next = math.MaxUint32
	if _, err := s.Seal(h, []byte("x")); err == nil {
		t.Fatal("the last sequence must close the link, not wrap")
	}
	s.next = 0
	if _, err := s.Seal(h, []byte("x")); err == nil {
		t.Fatal("a closed sealer stays closed")
	}
}

func TestAnOpenerThatFailedStaysClosedAndTheBoundCoversTheTag(t *testing.T) {
	var key, other [KeyLen]byte
	other[0] = 1
	h := wire.Header{Type: lumosconstants.MessageClassInterestRequest, Flags: lumosconstants.FrameFlagLocalOnlyDefault,
		ExpirySeconds: lumosconstants.MeshFrameTTLSecDefault}
	good, err := NewSealer(key).Seal(h, []byte("x"))
	if err != nil {
		t.Fatal(err)
	}
	bad, err := NewSealer(other).Seal(h, []byte("y"))
	if err != nil {
		t.Fatal(err)
	}
	o := NewOpener(key)
	if _, err := o.Open(bad); err == nil {
		t.Fatal("a wrong key must not open")
	}
	var we *wire.Error
	if _, err := o.Open(good); !errors.As(err, &we) || we.Code != lumoserrors.ErrCryptoAeadAuthFailed {
		t.Fatalf("after one AEAD failure the link is closed, got %v", err)
	}
	limit, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassInterestRequest)
	if _, err := NewSealer(key).Seal(h, make([]byte, limit-TagLen)); err != nil {
		t.Fatalf("a plaintext of bound minus the tag fits: %v", err)
	}
	if _, err := NewSealer(key).Seal(h, make([]byte, limit-TagLen+1)); err == nil {
		t.Fatal("the class bound covers the ciphertext")
	}
}

func TestALinkToOneselfHasNoKeys(t *testing.T) {
	f := load(t)
	iIn, _ := replay(t, f)
	iIn.Peer.PeerID = iIn.Own.PeerID
	if _, err := Derive(iIn); err == nil {
		t.Fatal("a link to oneself must not derive")
	}
}

func TestConformanceAV1PeerStepsTheLinkDown(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "session", "link_v2.json"))
	if err != nil {
		t.Fatal(err)
	}
	var file struct {
		Exchange struct {
			InitiatorNonceHex string `json:"initiator_nonce_hex"`
		} `json:"exchange"`
		StepDown struct {
			V1HelloHex      string `json:"v1_peer_hello_hex"`
			AckHex          string `json:"ack_hex"`
			Restart         bool   `json:"restart"`
			RestartNonceHex string `json:"restart_nonce_hex"`
			RestartHelloHex string `json:"restart_hello_hex"`
		} `json:"v1_step_down"`
	}
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatal(err)
	}
	f := load(t)
	ini := party(t, f.Initiator)
	ini.ex.Start(nonce(t, file.Exchange.InitiatorNonceHex))
	ack, err := ini.ex.OnHello(unhex(t, file.StepDown.V1HelloHex))
	if err != nil {
		t.Fatal(err)
	}
	if hex.EncodeToString(ack) != file.StepDown.AckHex || ini.ex.Restart() != file.StepDown.Restart {
		t.Fatal("the v1 answer differs from the committed one")
	}
	if got := ini.ex.Start(nonce(t, file.StepDown.RestartNonceHex)); hex.EncodeToString(got) != file.StepDown.RestartHelloHex {
		t.Fatal("the stepped-down HELLO differs from the committed one")
	}
	if ini.ex.Version() != 1 {
		t.Fatal("the link now speaks v1")
	}
}

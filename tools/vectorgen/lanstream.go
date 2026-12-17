// Lumos - tools/vectorgen / The Wi-Fi link's stream vectors: frames back to back, split anywhere.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, TRS-TST-001
// ADRs: ADR-018, ADR-007, ADR-004
// Threading: n/a
// Notes: WP-06 S9 (ADR-018 decision 3, build order step 2). Each case is the
// bytes as they arrive on one connection, cut into chunks at chosen places,
// and what a reader must return after each chunk: the whole frames, in order,
// or the stable error that ends the stream. Every case is replayed through
// the Go StreamReader before the file can be written, so the file never
// promises what the reference does not do. Java and Swift replay the same
// chunks and must return the same frames and codes.
package main

import (
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"math"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// lanStreamStep is one chunk and what the reader returns for it.
type lanStreamStep struct {
	ChunkHex      string   `json:"chunk_hex"`
	FramesHex     []string `json:"frames_hex"`
	ExpectedError string   `json:"expected_error,omitempty"`
	BufferedBytes int      `json:"buffered_bytes"`
}

type lanStreamCase struct {
	Name        string          `json:"name"`
	Description string          `json:"description"`
	Steps       []lanStreamStep `json:"steps"`
}

type lanStreamFile struct {
	fileMeta
	HeaderLen int             `json:"header_len"`
	Cases     []lanStreamCase `json:"cases"`
}

func (f *lanStreamFile) implementsIDs() []string { return f.Implements }

// lanFrame encodes one frame for the stream cases.
func lanFrame(name string, class lumosconstants.MessageClass, flags uint16, payloadLen int) ([]byte, error) {
	f := &wire.Frame{
		Header: wire.Header{
			Type:          class,
			Flags:         flags,
			SessionID:     testonly16("lan|session|" + name),
			MessageID:     testonly16("lan|message|" + name),
			Sequence:      1,
			ExpirySeconds: lumosconstants.MeshFrameTTLSecDefault,
		},
		Payload: testonlyBytes("lan|payload|"+name, payloadLen),
	}
	return wire.Encode(f)
}

// lanCase replays chunks through the reference and records each step.
func lanCase(name, description string, chunks [][]byte) (lanStreamCase, error) {
	r := wire.NewStreamReader()
	c := lanStreamCase{Name: name, Description: description}
	for i, chunk := range chunks {
		frames, err := r.Feed(chunk)
		step := lanStreamStep{ChunkHex: hex.EncodeToString(chunk), FramesHex: []string{}, BufferedBytes: r.Buffered()}
		for _, f := range frames {
			step.FramesHex = append(step.FramesHex, hex.EncodeToString(f))
		}
		if err != nil {
			var we *wire.Error
			if !errors.As(err, &we) {
				return c, fmt.Errorf("lan %s step %d: untyped error %w", name, i, err)
			}
			step.ExpectedError = we.Code
		}
		c.Steps = append(c.Steps, step)
	}
	return c, nil
}

func concatBytes(parts ...[]byte) []byte {
	var out []byte
	for _, p := range parts {
		out = append(out, p...)
	}
	return out
}

// buildLanStreamVectors emits the family.
func buildLanStreamVectors(constantsHash string) (*lanStreamFile, error) {
	headerLen := int(lumosconstants.FrameHeaderLenBytesDefault)
	critical := uint16(lumosconstants.FrameFlagCriticalDefault)

	hb, err := lanFrame("heartbeat", lumosconstants.MessageClassHeartbeat, critical, 8)
	if err != nil {
		return nil, err
	}
	text, err := lanFrame("text", lumosconstants.MessageClassTextMessage, critical|uint16(lumosconstants.FrameFlagRelayEligibleDefault), 96)
	if err != nil {
		return nil, err
	}
	receipt, err := lanFrame("receipt", lumosconstants.MessageClassDeliveryReceipt, critical, 24)
	if err != nil {
		return nil, err
	}
	empty, err := lanFrame("empty", lumosconstants.MessageClassHeartbeat, critical, 0)
	if err != nil {
		return nil, err
	}

	// An unknown class 0xEE, NOT critical: it passes to be skipped (TRS-PROTO-006).
	unknownSkippable := append([]byte(nil), hb...)
	unknownSkippable[3] = 0xEE
	binary.BigEndian.PutUint16(unknownSkippable[4:6], 0)

	// The same unknown class marked critical: the stream ends.
	unknownCritical := append([]byte(nil), hb...)
	unknownCritical[3] = 0xEE

	// A heartbeat declaring a payload far over its class bound: refused on the
	// header alone, before any payload is buffered (TRS-PROTO-007).
	oversized := append([]byte(nil), hb[:headerLen]...)
	hbMax, _ := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClassHeartbeat)
	binary.BigEndian.PutUint32(oversized[48:52], uint32(hbMax+1))

	// An unknown non-critical class declaring more than any class allows.
	unknownHuge := append([]byte(nil), unknownSkippable[:headerLen]...)
	binary.BigEndian.PutUint32(unknownHuge[48:52], math.MaxUint32) // the largest the field can declare

	badMagic := append([]byte(nil), hb...)
	badMagic[0] ^= 0xFF

	badHeaderLen := append([]byte(nil), hb...)
	binary.BigEndian.PutUint16(badHeaderLen[6:8], uint16(headerLen+1))

	type spec struct {
		name, description string
		chunks            [][]byte
	}
	byteByByte := make([][]byte, len(hb))
	for i := range hb {
		byteByByte[i] = hb[i : i+1]
	}
	specs := []spec{
		{"one_frame_one_read", "A whole frame in one read comes out whole.",
			[][]byte{hb}},
		{"three_frames_one_read", "Frames back to back in one read come out in order, no prefix between them.",
			[][]byte{concatBytes(hb, text, receipt)}},
		{"byte_by_byte", "One frame arriving a byte at a time comes out once, on its last byte.",
			byteByByte},
		{"split_inside_header", "A read that ends inside the fixed header waits for the rest.",
			[][]byte{hb[:headerLen/2], hb[headerLen/2:]}},
		{"split_inside_payload", "A read that ends inside the payload waits for the rest.",
			[][]byte{text[:headerLen+10], text[headerLen+10:]}},
		{"frame_and_a_half", "A read with one frame and the start of the next returns the first and keeps the rest.",
			[][]byte{concatBytes(hb, text[:20]), text[20:]}},
		{"empty_payload", "A frame with no payload is just its header.",
			[][]byte{concatBytes(empty, hb)}},
		{"unknown_noncritical_passes", "An unknown non-critical class is returned for the caller to skip, and the stream goes on.",
			[][]byte{concatBytes(unknownSkippable, hb)}},
		{"unknown_critical_ends_stream", "An unknown class marked critical ends the stream; the frame before it stands.",
			[][]byte{concatBytes(hb, unknownCritical), receipt}},
		{"oversized_refused_on_header", "A payload declared over its class bound is refused on the header alone, before the payload arrives.",
			[][]byte{oversized}},
		{"unknown_class_bounded", "An unknown non-critical class may not declare more than the largest class bound.",
			[][]byte{unknownHuge}},
		{"bad_magic_ends_stream", "A frame that does not start with the magic ends the stream; nothing after it is read.",
			[][]byte{concatBytes(hb, badMagic[:1]), badMagic[1:]}},
		{"bad_header_length_ends_stream", "A header that declares another header length ends the stream.",
			[][]byte{badHeaderLen}},
	}

	file := &lanStreamFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"TRS-TRN-007", "TRS-PROTO-007", "TRS-PROTO-006", "TRS-TST-001"},
			KeyProvenance: KeyProvenance,
			Notes: "The Wi-Fi local link's byte stream (ADR-018 decision 3): frames back to back, " +
				"exactly as encoded, no prefix. Feed each step's chunk_hex in order; after it the " +
				"reader must have returned exactly frames_hex (whole encoded frames, in order) and " +
				"hold buffered_bytes. A step with expected_error ends the stream with that stable " +
				"code; frames returned before it stand, and every later step returns the same " +
				"error with no frames. Headers are checked as soon as their fixed bytes are present, " +
				"so an over-bound declaration is refused before its payload is buffered; an unknown " +
				"non-critical class is bounded by the largest bound any class has.",
		},
		HeaderLen: headerLen,
	}
	for _, s := range specs {
		c, err := lanCase(s.name, s.description, s.chunks)
		if err != nil {
			return nil, err
		}
		file.Cases = append(file.Cases, c)
	}

	// The reference must have done what each name promises.
	want := map[string]string{
		"unknown_critical_ends_stream":  lumoserrors.ErrFrameUnknownType,
		"oversized_refused_on_header":   lumoserrors.ErrFramePayloadTooLarge,
		"unknown_class_bounded":         lumoserrors.ErrFramePayloadTooLarge,
		"bad_magic_ends_stream":         lumoserrors.ErrFrameBadMagic,
		"bad_header_length_ends_stream": lumoserrors.ErrFrameBadHeaderLength,
	}
	for _, c := range file.Cases {
		got := ""
		for _, s := range c.Steps {
			if s.ExpectedError != "" {
				got = s.ExpectedError
				break
			}
		}
		if got != want[c.Name] {
			return nil, fmt.Errorf("lan %s: ends with %q, want %q", c.Name, got, want[c.Name])
		}
	}
	return file, nil
}

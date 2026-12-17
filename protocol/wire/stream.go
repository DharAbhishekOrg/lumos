// Lumos - protocol/wire / Frames back to back on a byte stream: the Wi-Fi link's reader.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, SRS-TRN-003
// ADRs: ADR-018, ADR-007
// Threading: serial-per-link
// Notes: ADR-018 decision 3 (WP-06 S9): on the Wi-Fi local link, frames
// travel back to back on one TCP connection exactly as Encode writes them -
// no fragmenter (that exists only for the GATT MTU) and no length prefix. A
// stream arrives in arbitrary pieces, so the reader buffers and returns each
// frame once it is whole. Each header is checked the moment its fixed bytes
// are present (magic, the TRS-PROTO-006 rule order of validateHeader, then the
// class bound), so a frame over its bound is refused BEFORE its payload is
// buffered (TRS-PROTO-007). An unknown non-critical class still passes to be
// skipped by the caller, as Decode allows; its payload is bounded by the
// largest bound any class has, so a stranger cannot make a phone hold an
// unbounded declaration. The first bad header ends the stream: frames already
// returned stand, and every later Feed returns the same error, because a
// stream that lost its framing cannot be resynchronised safely.
package wire

import (
	"encoding/binary"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
)

// largestClassBound is the biggest payload any defined class allows: the bound
// on an unknown non-critical class's declaration on a stream.
var largestClassBound = func() int64 {
	var largest int64
	for c := 0; c <= 0xFF; c++ {
		if max, ok := lumosconstants.MaxPayloadBytes(lumosconstants.MessageClass(c)); ok && max > largest {
			largest = max
		}
	}
	return largest
}()

// StreamReader splits a byte stream into whole encoded frames.
type StreamReader struct {
	buf    []byte
	failed error
}

// NewStreamReader returns a reader for one connection.
func NewStreamReader() *StreamReader {
	return &StreamReader{}
}

// Feed appends the bytes that arrived and returns every frame now whole, in
// order, each exactly as encoded (header and payload). After the first bad
// header it returns the frames before it together with the error, and every
// later call returns the error alone.
func (r *StreamReader) Feed(data []byte) ([][]byte, error) {
	if r.failed != nil {
		return nil, r.failed
	}
	r.buf = append(r.buf, data...)
	var frames [][]byte
	for {
		total, err := r.nextFrameLength()
		if err != nil {
			r.failed = err
			r.buf = nil
			return frames, err
		}
		if total == 0 || int64(len(r.buf)) < total {
			return frames, nil
		}
		frame := make([]byte, total)
		copy(frame, r.buf[:total])
		r.buf = r.buf[total:]
		frames = append(frames, frame)
	}
}

// Buffered is how many bytes wait for the rest of their frame.
func (r *StreamReader) Buffered() int {
	return len(r.buf)
}

// nextFrameLength checks the header at the front of the buffer and returns the
// frame's whole length, or 0 when the header is not complete yet.
func (r *StreamReader) nextFrameLength() (int64, error) {
	b := r.buf
	if len(b) >= 2 && binary.BigEndian.Uint16(b[0:2]) != lumosconstants.FrameMagicDefault {
		return 0, wireErr(lumoserrors.ErrFrameBadMagic, "magic 0x%04X", binary.BigEndian.Uint16(b[0:2]))
	}
	if len(b) < headerLen {
		return 0, nil
	}
	var h Header
	h.Version = b[2]
	h.Type = lumosconstants.MessageClass(b[3])
	h.Flags = binary.BigEndian.Uint16(b[4:6])
	declaredHeaderLen := binary.BigEndian.Uint16(b[6:8])
	payloadLen := int64(binary.BigEndian.Uint32(b[48:52]))
	if err := validateHeader(h, declaredHeaderLen, b[57]); err != nil {
		return 0, err
	}
	bound := largestClassBound
	if max, ok := lumosconstants.MaxPayloadBytes(h.Type); ok {
		bound = max
	}
	if payloadLen > bound {
		return 0, wireErr(lumoserrors.ErrFramePayloadTooLarge,
			"declared payload %d exceeds class %s bound %d on the stream", payloadLen, h.Type, bound)
	}
	return int64(headerLen) + payloadLen, nil
}

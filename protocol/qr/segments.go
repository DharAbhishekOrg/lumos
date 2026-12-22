// Lumos - protocol/qr / Reading a QR's bytes from its data codewords, whatever modes the drawing phone chose.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014
// ADRs: ADR-019
// Threading: stateless
// Notes: WP-06 S11c, the reference for Java and Swift. A scanner gets a QR's
// data codewords (after error correction) from its decoder: Android from
// ZXing's raw bytes, the iPhone from the CIQRCodeDescriptor the camera gives.
// The codewords are segments (ISO/IEC 18004 7.4): a 4-bit mode, a character
// count whose width depends on the mode and the symbol version, then the data,
// and an end marker. The meet-by-code payload is binary, and the phone that
// draws it chooses the modes: ZXing (Android) writes one byte-mode segment,
// but Core Image (iPhone) may switch to numeric or alphanumeric mode for a run
// of digits or capitals, or to Kanji mode for Shift-JIS byte pairs. Every
// phone must get the same bytes from every code, so this reads all four data
// modes back to the bytes they stand for: numeric and alphanumeric as their
// ASCII characters, Kanji as its two Shift-JIS bytes, byte mode as itself. An
// ECI segment only says how to show the bytes as text and never changes them
// (ZXing writes one whenever a character set is named), so its designator
// (one to three bytes, 7.4.2.1) is read past. Structured append, FNC1 and the
// Hanzi mode are never in a Lumos code and refuse it, as does a stream cut
// inside a segment, an ECI designator that is not one of the three forms,
// a value outside its mode's range, no bytes at all, or more than
// QR_BOOTSTRAP_MAX_BYTES. Fewer than four bits left is an implied end marker
// (7.4.9). Whether the bytes are a valid code is Decode's question, next.
package qr

import "github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"

// The segment modes a Lumos code may use (ISO/IEC 18004 table 2).
const (
	modeEnd          = 0b0000
	modeECI          = 0b0111
	modeNumeric      = 0b0001
	modeAlphanumeric = 0b0010
	modeByte         = 0b0100
	modeKanji        = 0b1000
)

// alphanumeric is the 45-character set of alphanumeric mode, in value order.
const alphanumeric = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

// countBits is the character-count width for a mode at a version (table 3).
func countBits(mode, version int) int {
	band := 0 // versions 1-9
	if version >= 27 {
		band = 2
	} else if version >= 10 {
		band = 1
	}
	switch mode {
	case modeNumeric:
		return [3]int{10, 12, 14}[band]
	case modeAlphanumeric:
		return [3]int{9, 11, 13}[band]
	case modeByte:
		return [3]int{8, 16, 16}[band]
	default: // Kanji
		return [3]int{8, 10, 12}[band]
	}
}

type bits struct {
	b   []byte
	pos int
}

func (s *bits) read(n int) (int, bool) {
	if s.pos+n > len(s.b)*8 {
		return 0, false
	}
	v := 0
	for i := 0; i < n; i++ {
		v = v<<1 | int(s.b[s.pos>>3]>>(7-uint(s.pos&7))&1)
		s.pos++
	}
	return v, true
}

// ReadSegments returns the bytes a QR's data codewords carry, or false.
func ReadSegments(codewords []byte, version int) ([]byte, bool) {
	if version < 1 || version > 40 {
		return nil, false
	}
	s := &bits{b: codewords}
	var out []byte
	for {
		mode, ok := s.read(4)
		if !ok || mode == modeEnd {
			break
		}
		if out, ok = readSegment(s, mode, version, out); !ok || len(out) > lumosconstants.QRBootstrapMaxBytesDefault {
			return nil, false
		}
	}
	return out, len(out) > 0
}

// readSegment reads one segment of the given mode and appends its bytes.
func readSegment(s *bits, mode, version int, out []byte) ([]byte, bool) {
	if mode == modeECI {
		return out, skipECI(s)
	}
	read, known := map[int]func(*bits, int, []byte) ([]byte, bool){
		modeNumeric: readNumeric, modeAlphanumeric: readAlphanumeric, modeByte: readBytes, modeKanji: readKanji,
	}[mode]
	if !known {
		return nil, false
	}
	count, ok := s.read(countBits(mode, version))
	if !ok {
		return nil, false
	}
	return read(s, count, out)
}

// skipECI reads past an ECI designator: 0xxxxxxx, 10xxxxxx + 1 byte, or
// 110xxxxx + 2 bytes (7.4.2.1); any other first byte, or a cut, refuses.
func skipECI(s *bits) bool {
	first, ok := s.read(8)
	if !ok {
		return false
	}
	more := 0
	switch {
	case first&0x80 == 0:
	case first&0xC0 == 0x80:
		more = 8
	case first&0xE0 == 0xC0:
		more = 16
	default:
		return false
	}
	_, ok = s.read(more)
	return ok
}

// appendByte appends v as one byte, refusing anything outside 0-255.
func appendByte(out []byte, v int) ([]byte, bool) {
	if v < 0 || v > 0xFF {
		return nil, false
	}
	return append(out, byte(v)), true
}

const decimalDigits = "0123456789"

// numeric: groups of three digits in 10 bits, a tail of two in 7 or one in 4.
func readNumeric(s *bits, count int, out []byte) ([]byte, bool) {
	widths := [4]int{0, 4, 7, 10}
	// lumoslint:allow-literal - 10, 100 and 1000 are the ISO/IEC 18004 numeric group bounds, not register values.
	limits := [4]int{1, 10, 100, 1000}
	for count > 0 {
		digits := min(count, 3)
		v, ok := s.read(widths[digits])
		if !ok || v >= limits[digits] {
			return nil, false
		}
		for d := digits - 1; d >= 0; d-- {
			out = append(out, decimalDigits[v/limits[d]%10])
		}
		count -= digits
	}
	return out, true
}

// alphanumeric: pairs in 11 bits (first*45 + second), a single last in 6.
func readAlphanumeric(s *bits, count int, out []byte) ([]byte, bool) {
	for ; count >= 2; count -= 2 {
		v, ok := s.read(11)
		if !ok || v >= len(alphanumeric)*len(alphanumeric) {
			return nil, false
		}
		out = append(out, alphanumeric[v/len(alphanumeric)], alphanumeric[v%len(alphanumeric)])
	}
	if count == 1 {
		v, ok := s.read(6)
		if !ok || v >= len(alphanumeric) {
			return nil, false
		}
		out = append(out, alphanumeric[v])
	}
	return out, true
}

func readBytes(s *bits, count int, out []byte) ([]byte, bool) {
	for ; count > 0; count-- {
		v, ok := s.read(8)
		if !ok {
			return nil, false
		}
		if out, ok = appendByte(out, v); !ok {
			return nil, false
		}
	}
	return out, true
}

// readKanji turns 13 bits back into a Shift-JIS pair (8.4.5).
func readKanji(s *bits, count int, out []byte) ([]byte, bool) {
	for ; count > 0; count-- {
		v, ok := s.read(13)
		if !ok {
			return nil, false
		}
		sjis := (v/0xC0)<<8 | v%0xC0
		if sjis < 0x1F00 {
			sjis += 0x8140
		} else {
			sjis += 0xC140
		}
		if out, ok = appendByte(out, sjis>>8); !ok {
			return nil, false
		}
		if out, ok = appendByte(out, sjis&0xFF); !ok {
			return nil, false
		}
	}
	return out, true
}

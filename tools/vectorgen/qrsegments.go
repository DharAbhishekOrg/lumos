// Lumos - tools/vectorgen / The QR segment vectors: the bytes every phone must read from a code's data codewords, whatever modes drew it.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, TRS-TST-001
// ADRs: ADR-019
// Threading: n/a
// Notes: WP-06 S11c. Each case is a QR's data codewords (what a decoder gives
// after error correction) at a symbol version, and either the exact bytes they
// carry or a refusal. The codewords are written here by a segment writer that
// follows ISO/IEC 18004 7.4 directly (mode, count of the version's width, the
// mode's packing, end marker, bit and codeword padding) and is separate from
// the reader under test, protocol/qr.ReadSegments; the expected bytes are the
// segments' own contents, not the reader's output. Every case is replayed
// through the reader before the file can be written. The mixed cases are how
// Core Image may draw a code (numeric, alphanumeric or Kanji runs between byte
// runs); byte_only and eci_iso_8859_1_then_byte are how ZXing draws one. Java
// and Swift replay the same file.
package main

import (
	"encoding/hex"
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/qr"
)

type qrSegmentCase struct {
	Name         string `json:"name"`
	Description  string `json:"description"`
	Version      int    `json:"version"`
	CodewordsHex string `json:"codewords_hex"`
	Expected     string `json:"expected"`
	BytesHex     string `json:"bytes_hex,omitempty"`
}

type qrSegmentFile struct {
	fileMeta
	MaxBytes int             `json:"max_bytes"`
	Cases    []qrSegmentCase `json:"cases"`
}

func (f *qrSegmentFile) implementsIDs() []string { return f.Implements }

// bitWriter packs bits most-significant first.
type bitWriter struct{ bits []byte }

func (w *bitWriter) put(v, n int) {
	for i := n - 1; i >= 0; i-- {
		w.bits = append(w.bits, byte(v>>uint(i)&1))
	}
}

// codewords ends the stream (end marker as far as capacity allows), pads to a
// byte, then pads with 0xEC 0x11 to capacity codewords (7.4.9, 7.4.10).
func (w *bitWriter) codewords(capacity int) []byte {
	if room := capacity*8 - len(w.bits); room > 0 {
		w.put(0, min(4, room))
	}
	for len(w.bits)%8 != 0 {
		w.bits = append(w.bits, 0)
	}
	out := make([]byte, 0, capacity)
	for i := 0; i < len(w.bits); i += 8 {
		var b byte
		for _, bit := range w.bits[i : i+8] {
			b = b<<1 | bit
		}
		out = append(out, b)
	}
	for pad := byte(0xEC); len(out) < capacity; pad ^= 0xEC ^ 0x11 {
		out = append(out, pad)
	}
	return out
}

// The data codewords of a level-M symbol (table 7), for the versions used here.
var dataCodewordsM = map[int]int{1: 16, 2: 28, 3: 44, 4: 64, 5: 86, 10: 216, 40: 2331}

// A segment the writer draws, and the bytes it stands for.
type qrSegment struct {
	mode    int
	content []byte // digits, alphanumeric characters, bytes, or Shift-JIS pairs
}

func numeric(s string) qrSegment      { return qrSegment{0b0001, []byte(s)} }
func alphanumeric(s string) qrSegment { return qrSegment{0b0010, []byte(s)} }
func byteSeg(b []byte) qrSegment      { return qrSegment{0b0100, b} }
func kanji(b ...byte) qrSegment       { return qrSegment{0b1000, b} }

func segCountBits(mode, version int) int {
	band := 0
	if version >= 27 {
		band = 2
	} else if version >= 10 {
		band = 1
	}
	return map[int][3]int{0b0001: {10, 12, 14}, 0b0010: {9, 11, 13}, 0b0100: {8, 16, 16}, 0b1000: {8, 10, 12}}[mode][band]
}

const alnumSet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

func alnumValue(c byte) int {
	for i := 0; i < len(alnumSet); i++ {
		if alnumSet[i] == c {
			return i
		}
	}
	panic(fmt.Sprintf("%q is not alphanumeric", c))
}

func (w *bitWriter) segment(s qrSegment, version int) {
	w.put(s.mode, 4)
	c := s.content
	switch s.mode {
	case 0b0001:
		w.put(len(c), segCountBits(s.mode, version))
		for i := 0; i < len(c); i += 3 {
			group := c[i:min(i+3, len(c))]
			v := 0
			for _, d := range group {
				v = v*10 + int(d-'0')
			}
			w.put(v, [4]int{0, 4, 7, 10}[len(group)])
		}
	case 0b0010:
		w.put(len(c), segCountBits(s.mode, version))
		for i := 0; i+1 < len(c); i += 2 {
			w.put(alnumValue(c[i])*45+alnumValue(c[i+1]), 11)
		}
		if len(c)%2 == 1 {
			w.put(alnumValue(c[len(c)-1]), 6)
		}
	case 0b0100:
		w.put(len(c), segCountBits(s.mode, version))
		for _, b := range c {
			w.put(int(b), 8)
		}
	default: // Kanji (8.4.5)
		w.put(len(c)/2, segCountBits(s.mode, version))
		for i := 0; i < len(c); i += 2 {
			sjis := int(c[i])<<8 | int(c[i+1])
			if sjis >= 0x8140 && sjis <= 0x9FFC {
				sjis -= 0x8140
			} else {
				sjis -= 0xC140
			}
			w.put((sjis>>8)*0xC0+sjis&0xFF, 13)
		}
	}
}

func drawSegments(version int, segs ...qrSegment) (codewords, content []byte) {
	w := &bitWriter{}
	for _, s := range segs {
		w.segment(s, version)
		content = append(content, s.content...)
	}
	return w.codewords(dataCodewordsM[version]), content
}

// rawStream writes bit fields as given, for the refusals no encoder would draw.
func rawStream(capacity int, fields ...[2]int) []byte {
	w := &bitWriter{}
	for _, f := range fields {
		w.put(f[0], f[1])
	}
	return w.codewords(capacity)
}

func buildQRSegmentCases() ([]qrSegmentCase, error) {
	payload := qr.Encode(qrMeet("typical", 1_766_000_000))
	type okSpec struct {
		name, description string
		version           int
		segs              []qrSegment
	}
	oks := []okSpec{
		{"byte_only", "One byte-mode segment, as ZXing draws a code (Android).", 3,
			[]qrSegment{byteSeg(payload)}},
		{"alphanumeric_then_byte", "A run of capitals and ':' in alphanumeric mode, then bytes: how Core Image may draw the text_wrapped payload (iPhone).", 4,
			[]qrSegment{alphanumeric("LUMOS:"), byteSeg(payload)}},
		{"numeric_groups", "Digit runs in numeric mode between bytes: groups of three, and the two- and one-digit tails.", 4,
			[]qrSegment{byteSeg([]byte{0x01, 0x01}), numeric("0123456789"), byteSeg([]byte{0xFF}), numeric("12345"), byteSeg([]byte{0x00}), numeric("1234")}},
		{"alphanumeric_odd", "An odd-length alphanumeric run ends with a six-bit single character.", 2,
			[]qrSegment{alphanumeric("LUMOS"), byteSeg([]byte{0x80})}},
		{"alphanumeric_full_set", "Every alphanumeric character, so each maps to its own ASCII byte.", 5,
			[]qrSegment{alphanumeric(alnumSet)}},
		{"kanji_both_ranges", "Kanji mode back to its Shift-JIS byte pairs, from both ranges (0x8140-0x9FFC and 0xE040-0xEBBF).", 2,
			// lumoslint:allow-literal - Shift-JIS byte pairs from both Kanji ranges (ISO/IEC 18004 8.4.5), not register values.
			[]qrSegment{byteSeg([]byte{0x01}), kanji(0x93, 0x5F, 0xE4, 0xAA, 0x81, 0x40, 0xEB, 0xBF), byteSeg([]byte{0x02})}},
		{"version_10_widths", "All four modes at version 10, where the counts widen (numeric 12, alphanumeric 11, byte 16, Kanji 10 bits).", 10,
			[]qrSegment{numeric("98765"), alphanumeric("AB:"), byteSeg(payload), kanji(0x93, 0x5F)}},
		{"version_40_widths", "All four modes at version 40 (numeric 14, alphanumeric 13, byte 16, Kanji 12 bits).", 40,
			// lumoslint:allow-literal - a Shift-JIS byte pair (ISO/IEC 18004 8.4.5), not a register value.
			[]qrSegment{numeric("4242"), alphanumeric("Q"), byteSeg(payload), kanji(0xE4, 0xAA)}},
		{"max_bytes", "Exactly max_bytes bytes, every value, at version 40.", 40,
			[]qrSegment{byteSeg(func() []byte {
				b := make([]byte, lumosconstants.QRBootstrapMaxBytesDefault)
				for i := range b {
					b[i] = byte(255 - i)
				}
				return b
			}())}},
	}
	var out []qrSegmentCase
	for _, s := range oks {
		codewords, content := drawSegments(s.version, s.segs...)
		if len(codewords) != dataCodewordsM[s.version] {
			return nil, fmt.Errorf("qr segments %s: %d bits do not fit version %d", s.name, len(codewords)*8, s.version)
		}
		out = append(out, qrSegmentCase{Name: s.name, Description: s.description, Version: s.version,
			CodewordsHex: hex.EncodeToString(codewords), Expected: "ok", BytesHex: hex.EncodeToString(content)})
	}
	// ECI only says how to show bytes as text; the bytes are the same (7.4.2.1).
	eciSpecs := []struct {
		name, description string
		designator        [2]int
	}{
		{"eci_iso_8859_1_then_byte", "ECI 000001 (ISO-8859-1) before the bytes: how ZXing draws a code when a character set is named.", [2]int{1, 8}},
		{"eci_utf8_then_byte", "ECI 000026 (UTF-8) before the bytes: the bytes are still the bytes.", [2]int{26, 8}},
		{"eci_two_byte_designator", "A two-byte ECI designator (10xxxxxx xxxxxxxx).", [2]int{0x8000 | 899, 16}},
		{"eci_three_byte_designator", "A three-byte ECI designator (110xxxxx + two bytes).", [2]int{0xC00000 | 70000, 24}},
	}
	for _, e := range eciSpecs {
		w := &bitWriter{}
		w.put(0b0111, 4)
		w.put(e.designator[0], e.designator[1])
		w.segment(byteSeg(payload), 3)
		out = append(out, qrSegmentCase{Name: e.name, Description: e.description, Version: 3,
			CodewordsHex: hex.EncodeToString(w.codewords(44)), Expected: "ok", BytesHex: hex.EncodeToString(payload)})
	}
	// The end marker may be left out when fewer than four bits remain (7.4.9).
	noEnd := &bitWriter{}
	noEnd.segment(byteSeg(payload[:12]), 1)
	noEnd.segment(numeric("7"), 1)
	if room := 16*8 - len(noEnd.bits); room >= 4 {
		return nil, fmt.Errorf("qr segments no_end_marker: %d bits left", room)
	}
	out = append(out, qrSegmentCase{Name: "no_end_marker", Description: "Fewer than four bits left after the last segment: the end marker is implied.",
		Version: 1, CodewordsHex: hex.EncodeToString(noEnd.codewords(16)), Expected: "ok",
		BytesHex: hex.EncodeToString(append(append([]byte(nil), payload[:12]...), '7'))})

	type refuseSpec struct {
		name, description string
		version           int
		codewords         []byte
	}
	byteStream, _ := drawSegments(3, byteSeg(payload))
	over, _ := drawSegments(40, byteSeg(make([]byte, lumosconstants.QRBootstrapMaxBytesDefault+1)))
	refusals := []refuseSpec{
		{"eci_bad_designator", "An ECI designator starting 111 is not one of the three forms.", 1,
			rawStream(16, [2]int{0b0111, 4}, [2]int{0xE0, 8}, [2]int{0b0100, 4}, [2]int{1, 8}, [2]int{0x41, 8})},
		// lumoslint:allow-literal - 0x78 is a cut two-byte ECI designator (ISO/IEC 18004 7.4.2.1), not a register value.
		{"eci_cut", "The stream ends inside a two-byte ECI designator.", 1, []byte{0x78, 0x10}},
		{"structured_append", "Structured append is never in a Lumos code.", 1, rawStream(16, [2]int{0b0011, 4}, [2]int{0, 16})},
		{"fnc1_first", "FNC1 is never in a Lumos code.", 1, rawStream(16, [2]int{0b0101, 4})},
		{"hanzi", "The Hanzi mode is never in a Lumos code.", 1, rawStream(16, [2]int{0b1101, 4}, [2]int{1, 4}, [2]int{1, 8}, [2]int{0, 13})},
		{"cut_in_count", "The stream ends inside a count.", 1, []byte{0x40}},
		{"cut_in_data", "A byte segment promises ten bytes and carries three.", 1, []byte{0x40, 0xA0, 0x10, 0x20, 0x30}},
		{"kanji_cut", "A Kanji character cut short.", 1, []byte{0x80, 0x10, 0x00}},
		{"numeric_group_over_999", "Three digits packed as 1000.", 1, rawStream(16, [2]int{0b0001, 4}, [2]int{3, 10}, [2]int{1000, 10})},
		// lumoslint:allow-literal - 100 is one past the two-digit numeric bound (ISO/IEC 18004 7.4.3), not a register value.
		{"numeric_pair_over_99", "Two digits packed as 100.", 1, rawStream(16, [2]int{0b0001, 4}, [2]int{2, 10}, [2]int{100, 7})},
		{"numeric_single_over_9", "One digit packed as 10.", 1, rawStream(16, [2]int{0b0001, 4}, [2]int{1, 10}, [2]int{10, 4})},
		{"alphanumeric_pair_over_2024", "Two characters packed past 44*45+44.", 1, rawStream(16, [2]int{0b0010, 4}, [2]int{2, 9}, [2]int{2025, 11})},
		{"alphanumeric_single_over_44", "One character packed as 45.", 1, rawStream(16, [2]int{0b0010, 4}, [2]int{1, 9}, [2]int{45, 6})},
		{"no_bytes", "Only the end marker and padding.", 1, rawStream(16)},
		{"empty_segment_only", "A byte segment of length 0 carries nothing.", 1, rawStream(16, [2]int{0b0100, 4}, [2]int{0, 8})},
		{"over_max_bytes", "One byte more than max_bytes.", 40, over},
		{"version_0", "A good stream at a version that does not exist.", 0, byteStream},
		{"version_41", "A good stream at a version that does not exist.", 41, byteStream},
	}
	for _, s := range refusals {
		out = append(out, qrSegmentCase{Name: s.name, Description: s.description, Version: s.version,
			CodewordsHex: hex.EncodeToString(s.codewords), Expected: "refused"})
	}
	for _, c := range out {
		codewords, _ := hex.DecodeString(c.CodewordsHex)
		got, ok := qr.ReadSegments(codewords, c.Version)
		if c.Expected == "refused" && ok {
			return nil, fmt.Errorf("qr segments %s: the reader accepted %x", c.Name, got)
		}
		if c.Expected == "ok" && (!ok || hex.EncodeToString(got) != c.BytesHex) {
			return nil, fmt.Errorf("qr segments %s: the reader gave %x, %v", c.Name, got, ok)
		}
	}
	return out, nil
}

func buildQRSegmentVectors(constantsHash string) (*qrSegmentFile, error) {
	cases, err := buildQRSegmentCases()
	if err != nil {
		return nil, err
	}
	return &qrSegmentFile{
		fileMeta: fileMeta{
			SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
			Implements:    []string{"SRS-TRN-014", "TRS-TRN-014", "TRS-TST-001"},
			KeyProvenance: KeyProvenance,
			Notes: "A QR's data codewords (after error correction) at a symbol version, as a decoder gives " +
				"them: Android from ZXing's raw bytes, the iPhone from CIQRCodeDescriptor.errorCorrectedPayload. " +
				"Reading must give bytes_hex exactly when expected is ok, and nothing when it is refused. " +
				"Numeric and alphanumeric segments read as their ASCII characters, Kanji as its Shift-JIS " +
				"byte pair, byte mode as itself; an ECI segment's designator (one to three bytes) is read past, " +
				"since it never changes the bytes. Structured append, FNC1 and Hanzi refuse the code, as does " +
				"a stream cut inside a segment or a designator, a value outside its mode's range, no bytes, more than " +
				"max_bytes, or a version outside 1-40. Fewer than four bits left is an implied end marker.",
		},
		MaxBytes: lumosconstants.QRBootstrapMaxBytesDefault,
		Cases:    cases,
	}, nil
}

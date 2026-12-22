// Lumos - protocol/qr / Go conformance to the QR segment vectors: the same bytes from every code, whatever modes drew it.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-014, TRS-TRN-014, TRS-TST-001
// ADRs: ADR-019
// Threading: any
// Notes: WP-06 S11c. The committed-file direction: every ok case reads to its
// bytes exactly, every refused case reads to nothing. Java and Swift replay
// the same file.
package qr

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
)

func TestQRSegmentVectors(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "qr_segments.json"))
	if err != nil {
		t.Fatal(err)
	}
	var file struct {
		MaxBytes int `json:"max_bytes"`
		Cases    []struct {
			Name         string `json:"name"`
			Version      int    `json:"version"`
			CodewordsHex string `json:"codewords_hex"`
			Expected     string `json:"expected"`
			BytesHex     string `json:"bytes_hex"`
		} `json:"cases"`
	}
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatal(err)
	}
	if file.MaxBytes != lumosconstants.QRBootstrapMaxBytesDefault {
		t.Fatalf("max_bytes %d, constants %d", file.MaxBytes, lumosconstants.QRBootstrapMaxBytesDefault)
	}
	oks, refusals := 0, 0
	for _, c := range file.Cases {
		codewords, err := hex.DecodeString(c.CodewordsHex)
		if err != nil {
			t.Fatalf("%s: %v", c.Name, err)
		}
		got, ok := ReadSegments(codewords, c.Version)
		switch c.Expected {
		case "ok":
			oks++
			want, _ := hex.DecodeString(c.BytesHex)
			if !ok || !bytes.Equal(got, want) {
				t.Errorf("%s: got %x %v, want %x", c.Name, got, ok, want)
			}
		case "refused":
			refusals++
			if ok {
				t.Errorf("%s: read %x, want a refusal", c.Name, got)
			}
		default:
			t.Errorf("%s: unknown expectation %q", c.Name, c.Expected)
		}
	}
	if oks < 14 || refusals < 18 {
		t.Fatalf("only %d ok and %d refused cases: an emptied family proves nothing", oks, refusals)
	}
}

// Lumos - protocol/wire / Go conformance to the Wi-Fi link's stream vectors.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, TRS-TST-001
// ADRs: ADR-018
// Threading: any
// Notes: WP-06 S9a. The committed-file direction: every case's chunks replay
// through a fresh StreamReader and each step must return exactly the
// committed frames, buffered count and stable code. A second test cuts the
// same back-to-back bytes at every possible point and requires the same
// frames, so no split can change what comes out.
package wire

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"testing"
)

type lanStreamVectors struct {
	HeaderLen int `json:"header_len"`
	Cases     []struct {
		Name  string `json:"name"`
		Steps []struct {
			ChunkHex      string   `json:"chunk_hex"`
			FramesHex     []string `json:"frames_hex"`
			ExpectedError string   `json:"expected_error"`
			BufferedBytes int      `json:"buffered_bytes"`
		} `json:"steps"`
	} `json:"cases"`
}

func loadLanStream(t *testing.T) lanStreamVectors {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "lan_stream.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var v lanStreamVectors
	if err := json.Unmarshal(raw, &v); err != nil {
		t.Fatal(err)
	}
	if len(v.Cases) == 0 {
		t.Fatal("no cases")
	}
	return v
}

func TestConformanceLanStreamVectors(t *testing.T) {
	v := loadLanStream(t)
	if v.HeaderLen != headerLen {
		t.Fatalf("header_len %d, this build's header is %d", v.HeaderLen, headerLen)
	}
	for _, c := range v.Cases {
		r := NewStreamReader()
		for i, s := range c.Steps {
			frames, err := r.Feed(mustHex(t, s.ChunkHex))
			if len(frames) != len(s.FramesHex) {
				t.Fatalf("%s step %d: %d frames, want %d", c.Name, i, len(frames), len(s.FramesHex))
			}
			for j, f := range frames {
				if hex.EncodeToString(f) != s.FramesHex[j] {
					t.Fatalf("%s step %d frame %d differs", c.Name, i, j)
				}
			}
			code := ""
			var we *Error
			if errors.As(err, &we) {
				code = we.Code
			} else if err != nil {
				t.Fatalf("%s step %d: untyped error %v", c.Name, i, err)
			}
			if code != s.ExpectedError {
				t.Fatalf("%s step %d: code %q, want %q", c.Name, i, code, s.ExpectedError)
			}
			if r.Buffered() != s.BufferedBytes {
				t.Fatalf("%s step %d: %d buffered, want %d", c.Name, i, r.Buffered(), s.BufferedBytes)
			}
		}
	}
}

func TestEverySplitOfTheSameBytesGivesTheSameFrames(t *testing.T) {
	v := loadLanStream(t)
	var stream []byte
	var want [][]byte
	for _, c := range v.Cases {
		if c.Name != "three_frames_one_read" {
			continue
		}
		stream = mustHex(t, c.Steps[0].ChunkHex)
		for _, f := range c.Steps[0].FramesHex {
			want = append(want, mustHex(t, f))
		}
	}
	if stream == nil {
		t.Fatal("three_frames_one_read is missing")
	}
	for cut := 0; cut <= len(stream); cut++ {
		r := NewStreamReader()
		a, errA := r.Feed(stream[:cut])
		b, errB := r.Feed(stream[cut:])
		if errA != nil || errB != nil {
			t.Fatalf("cut %d: %v %v", cut, errA, errB)
		}
		got := append(a, b...)
		if len(got) != len(want) {
			t.Fatalf("cut %d: %d frames, want %d", cut, len(got), len(want))
		}
		for i := range want {
			if !bytes.Equal(got[i], want[i]) {
				t.Fatalf("cut %d: frame %d differs", cut, i)
			}
		}
		if r.Buffered() != 0 {
			t.Fatalf("cut %d: %d bytes left over", cut, r.Buffered())
		}
	}
}

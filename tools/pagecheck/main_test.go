// Lumos - tools/pagecheck / The 16 KB rules on hand-built ELF files and APKs, including the shapes measured on real libraries.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-AND-001, TRS-CICD-001
// ADRs: -
// Threading: test-only
// Notes: Each ELF here is built byte by byte with exactly the program headers
// under test. Two copy the segment layouts measured on 2026-12-22 from
// CameraX 1.7.0's libsurface_util_jni.so and Lazysodium 5.2.0's
// libsodium.so (64-bit): both have a GNU_RELRO end off the 16 KB grid and no
// writable data after it in that page, and both must pass; moving writable
// data into that page must fail. The APK cases cover the stored-entry
// offset rule, compressed entries, 32-bit libraries and non-library paths.
package main

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type prog struct {
	typ, flags         uint32
	vaddr, memsz, algn uint64
}

const (
	ptLoad  = 1
	ptRelro = 0x6474e552
	pfR     = 4
	pfW     = 2
	pfX     = 1
)

// buildELF writes a 64-bit little-endian shared object holding only program headers.
func buildELF(progs ...prog) []byte {
	var b bytes.Buffer
	b.Write([]byte{0x7f, 'E', 'L', 'F', 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0})
	le := binary.LittleEndian
	put := func(v any) { _ = binary.Write(&b, le, v) }
	put(uint16(3))   // ET_DYN
	put(uint16(183)) // EM_AARCH64
	put(uint32(1))
	put(uint64(0))  // entry
	put(uint64(64)) // phoff
	put(uint64(0))  // shoff
	put(uint32(0))
	put(uint16(64))
	put(uint16(56))
	put(uint16(len(progs)))
	put(uint16(64))
	put(uint16(0))
	put(uint16(0))
	for _, p := range progs {
		put(p.typ)
		put(p.flags)
		put(uint64(0)) // offset
		put(p.vaddr)
		put(p.vaddr)
		put(uint64(0)) // filesz
		put(p.memsz)
		put(p.algn)
	}
	return b.Bytes()
}

func problems(t *testing.T, raw []byte) []string {
	t.Helper()
	got, err := checkELF(raw)
	if err != nil {
		t.Fatal(err)
	}
	return got
}

func TestTheMeasuredLibraryShapesPass(t *testing.T) {
	cameraxSurfaceUtil := buildELF(
		prog{ptLoad, pfR | pfX, 0x0, 0x9b0, 0x4000},
		prog{ptLoad, pfR | pfW, 0x49b0, 0x650, 0x4000},
		prog{ptRelro, pfR, 0x49b0, 0x650, 1},
	)
	lazysodium := buildELF(
		prog{ptLoad, pfR, 0x0, 0x1ee48, 0x4000},
		prog{ptLoad, pfR | pfX, 0x22e48, 0x20d88, 0x4000},
		prog{ptLoad, pfR | pfW, 0x47bd0, 0x1430, 0x4000},
		prog{ptLoad, pfR | pfW, 0x4c388, 0x5f8, 0x4000},
		prog{ptRelro, pfR, 0x47bd0, 0x1430, 1},
	)
	for name, raw := range map[string][]byte{"camerax": cameraxSurfaceUtil, "lazysodium": lazysodium} {
		if got := problems(t, raw); len(got) != 0 {
			t.Errorf("%s: %v", name, got)
		}
	}
}

func TestA4KBAlignedSegmentFails(t *testing.T) {
	got := problems(t, buildELF(prog{ptLoad, pfR | pfX, 0, 0x1000, 0x1000}))
	if len(got) != 1 || !strings.Contains(got[0], "not 16 KB") {
		t.Fatalf("got %v", got)
	}
}

func TestWritableDataInTheRelroEndPageFails(t *testing.T) {
	// The Lazysodium shape with its second writable segment moved into RELRO's last page.
	got := problems(t, buildELF(
		prog{ptLoad, pfR | pfW, 0x47bd0, 0x1430, 0x4000},
		prog{ptLoad, pfR | pfW, 0x49100, 0x5f8, 0x4000},
		prog{ptRelro, pfR, 0x47bd0, 0x1430, 1},
	))
	if len(got) != 1 || !strings.Contains(got[0], "writable data follows") {
		t.Fatalf("got %v", got)
	}
	// RELRO covering only the start of one writable segment: its tail shares the page.
	got = problems(t, buildELF(
		prog{ptLoad, pfR | pfW, 0x8000, 0x3000, 0x4000},
		prog{ptRelro, pfR, 0x8000, 0x1000, 1},
	))
	if len(got) != 1 {
		t.Fatalf("got %v", got)
	}
}

func TestARelroEndOnThe16KBGridPasses(t *testing.T) {
	got := problems(t, buildELF(
		prog{ptLoad, pfR | pfW, 0xC000, 0x8000, 0x4000},
		prog{ptRelro, pfR, 0xC000, 0x4000, 1},
	))
	if len(got) != 0 {
		t.Fatalf("got %v", got)
	}
}

type apkEntry struct {
	name   string
	data   []byte
	stored bool
	align  int // a stored entry's data starts at a multiple of this, plus one when odd is wanted
}

// writeZip writes the entries, padding each stored entry's extra field by pads[i] bytes.
func writeZip(t *testing.T, entries []apkEntry, pads []int) []byte {
	t.Helper()
	var buf bytes.Buffer
	w := zip.NewWriter(&buf)
	for i, e := range entries {
		h := &zip.FileHeader{Name: e.name, Method: zip.Deflate}
		if e.stored {
			h.Method = zip.Store
			h.Extra = append([]byte{0x35, 0xD9, byte(pads[i]), byte(pads[i] >> 8)}, make([]byte, pads[i])...)
		}
		f, err := w.CreateHeader(h)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := f.Write(e.data); err != nil {
			t.Fatal(err)
		}
	}
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

// buildAPK pads stored entries, as zipalign does, until each one's data
// starts where it asks: measured from the written zip, not predicted.
func buildAPK(t *testing.T, entries []apkEntry) string {
	t.Helper()
	pads := make([]int, len(entries))
	var raw []byte
	for range entries {
		raw = writeZip(t, entries, pads)
		r, err := zip.NewReader(bytes.NewReader(raw), int64(len(raw)))
		if err != nil {
			t.Fatal(err)
		}
		for i, f := range r.File {
			if !entries[i].stored {
				continue
			}
			off, err := f.DataOffset()
			if err != nil {
				t.Fatal(err)
			}
			pads[i] += (entries[i].align - int(off)%entries[i].align) % entries[i].align
		}
	}
	raw = writeZip(t, entries, pads)
	path := filepath.Join(t.TempDir(), "app.apk")
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

func TestTheAPKRules(t *testing.T) {
	good := buildELF(prog{ptLoad, pfR | pfX, 0, 0x1000, 0x4000})
	bad := buildELF(prog{ptLoad, pfR | pfX, 0, 0x1000, 0x1000})
	apk := buildAPK(t, []apkEntry{
		{"classes.dex", []byte("dex"), false, 0},
		{"lib/arm64-v8a/libaligned.so", good, true, pageSize},
		{"lib/x86_64/liboffset.so", good, true, 4096 + 1}, // lands on a multiple of 4097, never of 16 KB here
		{"lib/x86_64/libcompressed.so", good, false, 0},
		{"lib/armeabi-v7a/libold.so", bad, false, 0},
		{"assets/notalib.so", bad, false, 0},
	})
	got, err := checkAPK(apk)
	if err != nil {
		t.Fatal(err)
	}
	verdict := map[string]string{}
	for _, f := range got {
		switch {
		case !f.judged:
			verdict[f.path] = "skip"
		case len(f.problems) == 0:
			verdict[f.path] = "ok"
		default:
			verdict[f.path] = "fail"
		}
	}
	want := map[string]string{
		"lib/arm64-v8a/libaligned.so": "ok",
		"lib/x86_64/liboffset.so":     "fail",
		"lib/x86_64/libcompressed.so": "ok",
		"lib/armeabi-v7a/libold.so":   "skip",
	}
	if len(verdict) != len(want) {
		t.Fatalf("judged %v, want %v (assets/ is not a library)", verdict, want)
	}
	for k, v := range want {
		if verdict[k] != v {
			t.Errorf("%s: %s, want %s", k, verdict[k], v)
		}
	}
}

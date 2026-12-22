// Lumos - tools/pagecheck / Every 64-bit native library in an APK meets Google Play's 16 KB page-size rule.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-AND-001, TRS-CICD-001
// ADRs: -
// Threading: main-safe
// Notes: Google Play requires apps targeting Android 15+ to support 16 KB
// memory pages on 64-bit devices, and from 1 February 2027 refuses updates
// that do not. CR-002 measured Lazysodium by hand; the owner asked
// (2026-12-22) that the libraries stay store-safe as they change, so this
// measures every build instead. For each APK given, every lib/arm64-v8a and
// lib/x86_64 shared object must have (1) every PT_LOAD segment aligned to at
// least 16 KB; (2) if its PT_GNU_RELRO segment does not end on a 16 KB
// boundary, no writable bytes after that end in the same 16 KB page, the case
// that crashes at runtime when the linker makes the whole page read-only; and
// (3) if it is stored uncompressed, its data starting on a 16 KB boundary in
// the APK so it can be mapped in place. 32-bit libraries are outside the rule
// and are listed, not judged. Exit status 1 on any failure, 2 on bad usage.
package main

import (
	"archive/zip"
	"bytes"
	"debug/elf"
	"fmt"
	"io"
	"os"
	"sort"
	"strings"
)

// pageSize is Android's 16 KB page (Google Play's requirement).
const pageSize = 16 * 1024

// abis64 are the 64-bit ABIs the rule applies to.
var abis64 = map[string]bool{"arm64-v8a": true, "x86_64": true}

// finding is one library's verdict.
type finding struct {
	path     string
	problems []string
	judged   bool
}

func main() {
	if len(os.Args) < 2 {
		fmt.Fprintln(os.Stderr, "usage: pagecheck APK...")
		os.Exit(2)
	}
	failed := false
	for _, apk := range os.Args[1:] {
		findings, err := checkAPK(apk)
		if err != nil {
			fmt.Fprintf(os.Stderr, "pagecheck: %s: %v\n", apk, err)
			os.Exit(1)
		}
		judged := 0
		for _, f := range findings {
			switch {
			case !f.judged:
				fmt.Printf("  skip  %s (32-bit, outside the rule)\n", f.path)
			case len(f.problems) == 0:
				judged++
				fmt.Printf("  ok    %s\n", f.path)
			default:
				judged++
				failed = true
				for _, p := range f.problems {
					fmt.Printf("  FAIL  %s: %s\n", f.path, p)
				}
			}
		}
		fmt.Printf("%s: %d 64-bit native libraries checked\n", apk, judged)
	}
	if failed {
		fmt.Println("pagecheck: a native library would not run on, or be accepted for, 16 KB-page devices")
		os.Exit(1)
	}
}

// checkAPK judges every native library in one APK, in path order.
func checkAPK(path string) ([]finding, error) {
	r, err := zip.OpenReader(path)
	if err != nil {
		return nil, err
	}
	defer func() { _ = r.Close() }()
	var out []finding
	for _, f := range r.File {
		parts := strings.Split(f.Name, "/")
		if len(parts) != 3 || parts[0] != "lib" || !strings.HasSuffix(f.Name, ".so") {
			continue
		}
		fd := finding{path: f.Name, judged: abis64[parts[1]]}
		if fd.judged {
			fd.problems, err = checkEntry(f)
			if err != nil {
				return nil, fmt.Errorf("%s: %w", f.Name, err)
			}
		}
		out = append(out, fd)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].path < out[j].path })
	return out, nil
}

func checkEntry(f *zip.File) ([]string, error) {
	var problems []string
	if f.Method == zip.Store {
		offset, err := f.DataOffset()
		if err != nil {
			return nil, err
		}
		if offset%pageSize != 0 {
			problems = append(problems, fmt.Sprintf("stored uncompressed at offset %#x, not on a 16 KB boundary", offset))
		}
	}
	rc, err := f.Open()
	if err != nil {
		return nil, err
	}
	defer func() { _ = rc.Close() }()
	raw, err := io.ReadAll(rc)
	if err != nil {
		return nil, err
	}
	elfProblems, err := checkELF(raw)
	if err != nil {
		return nil, err
	}
	return append(problems, elfProblems...), nil
}

// checkELF applies rules (1) and (2) to one shared object.
func checkELF(raw []byte) ([]string, error) {
	file, err := elf.NewFile(bytes.NewReader(raw))
	if err != nil {
		return nil, err
	}
	var problems []string
	var relro []*elf.Prog
	for _, p := range file.Progs {
		switch p.Type {
		case elf.PT_LOAD:
			if p.Align < pageSize {
				problems = append(problems, fmt.Sprintf("LOAD segment at %#x is aligned to %#x, not 16 KB", p.Vaddr, p.Align))
			}
		case elf.PT_GNU_RELRO:
			relro = append(relro, p)
		}
	}
	for _, r := range relro {
		end := r.Vaddr + r.Memsz
		if end%pageSize == 0 {
			continue
		}
		pageEnd := end - end%pageSize + pageSize
		for _, p := range file.Progs {
			if p.Type != elf.PT_LOAD || p.Flags&elf.PF_W == 0 {
				continue
			}
			if p.Vaddr < pageEnd && p.Vaddr+p.Memsz > end {
				problems = append(problems, fmt.Sprintf(
					"GNU_RELRO ends at %#x, not on a 16 KB boundary, and writable data follows in the same page (crashes when the page is made read-only)", end))
				break
			}
		}
	}
	return problems, nil
}

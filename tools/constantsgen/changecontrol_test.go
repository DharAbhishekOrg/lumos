// Lumos - tools/constantsgen / The register's hash must be carried by an accepted change request.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-CONST-003, TRS-PROTO-016
// ADRs: ADR-004
// Threading: any
// Notes: TRS-CONST-003 says a frozen constant moves only under an approved CR,
// with every vector regenerated and the full conformance suite rerun. The
// regeneration and the rerun were already enforced (TestDeclaredHashMatchesContent,
// the vector suite, the conformance workflow on every pull request). This test
// closes the remaining gap: a register whose constants_hash is not recorded, as
// "Register hash after", by a CR whose status is ACCEPTED fails CI. So a register
// edit cannot merge without the CR that authorises it. Acceptance itself stays the
// owner's act; the gate makes forgetting the CR impossible, not forging it.
// The same CR must carry a "Versioning and compatibility" section: the
// TRS-PROTO-016 review, written down where the owner accepts it.
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"testing"
)

var (
	crAcceptedLine = regexp.MustCompile(`(?m)^- \*\*Status:\*\* \*\*ACCEPTED\*\*`)
	crHashAfter    = regexp.MustCompile("(?m)^- \\*\\*Register hash after:\\*\\* `(sha256:[0-9a-f]{64})`")
	crCompatReview = regexp.MustCompile(`(?m)^## Versioning and compatibility\s*$`)
)

// acceptedCRsCarrying returns the accepted CRs in dir that record hash as their
// register hash after.
func acceptedCRsCarrying(dir, hash string) ([]string, error) {
	files, err := filepath.Glob(filepath.Join(dir, "CR-*.md"))
	if err != nil {
		return nil, fmt.Errorf("list change requests: %w", err)
	}
	var found []string
	for _, f := range files {
		body, err := os.ReadFile(f)
		if err != nil {
			return nil, fmt.Errorf("read %s: %w", f, err)
		}
		if !crAcceptedLine.Match(body) {
			continue
		}
		for _, m := range crHashAfter.FindAllSubmatch(body, -1) {
			if string(m[1]) == hash {
				found = append(found, strings.TrimSuffix(filepath.Base(f), ".md"))
			}
		}
	}
	sort.Strings(found)
	return found, nil
}

func TestTheRegisterHashIsCarriedByAnAcceptedChangeRequest(t *testing.T) {
	declared, err := loadRegister(t).DeclaredHash()
	if err != nil {
		t.Fatalf("DeclaredHash: %v", err)
	}
	dir, err := filepath.Abs(filepath.Join("..", "..", "docs", "change-requests"))
	if err != nil {
		t.Fatalf("resolve change-request dir: %v", err)
	}
	crs, err := acceptedCRsCarrying(dir, declared)
	if err != nil {
		t.Fatal(err)
	}
	if len(crs) == 0 {
		t.Fatalf("constants_hash %s is recorded by no accepted change request (TRS-CONST-003).\n"+
			"Raise a CR, get the owner's acceptance, and record the new hash in it as:\n"+
			"- **Register hash after:** `%s`", declared, declared)
	}
	if len(crs) > 1 {
		t.Errorf("constants_hash %s is claimed by more than one CR %v: each register change has exactly one", declared, crs)
	}
	for _, cr := range crs {
		body, err := os.ReadFile(filepath.Join(dir, cr+".md"))
		if err != nil {
			t.Fatal(err)
		}
		if !crCompatReview.Match(body) {
			t.Errorf("%s moves the register but has no \"## Versioning and compatibility\" section (TRS-PROTO-016)", cr)
		}
	}
}

func TestTheChangeControlGateRefusesWhatItShould(t *testing.T) {
	const hash = "sha256:" + "ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12"
	const other = "sha256:" + "cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34"
	cases := []struct {
		name string
		body string
		want int
	}{
		{"accepted and carrying the hash", "- **Status:** **ACCEPTED** by the owner.\n- **Register hash after:** `" + hash + "`\n", 1},
		{"proposed, not accepted", "- **Status:** **PROPOSED**\n- **Register hash after:** `" + hash + "`\n", 0},
		{"accepted, but another hash", "- **Status:** **ACCEPTED**\n- **Register hash after:** `" + other + "`\n", 0},
		{"accepted, no hash recorded", "- **Status:** **ACCEPTED**\n", 0},
		{"the hash only mentioned in prose", "- **Status:** **ACCEPTED**\nThe hash was `" + hash + "` once.\n", 0},
		{"rejected", "- **Status:** **REJECTED**\n- **Register hash after:** `" + hash + "`\n", 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			dir := t.TempDir()
			if err := os.WriteFile(filepath.Join(dir, "CR-901.md"), []byte(c.body), 0o600); err != nil {
				t.Fatal(err)
			}
			got, err := acceptedCRsCarrying(dir, hash)
			if err != nil {
				t.Fatal(err)
			}
			if len(got) != c.want {
				t.Errorf("found %v, want %d", got, c.want)
			}
		})
	}
}

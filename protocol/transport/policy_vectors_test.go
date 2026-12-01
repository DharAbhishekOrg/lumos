// Lumos - protocol/transport / The committed send-policy vectors, replayed.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-TST-001
// ADRs: ADR-004, ADR-017
// Threading: test-only
// Notes: Reads the COMMITTED file, so a hand-edited row, a stale
// constants_hash or a policy drift fails here; Java and Swift replay the
// same file against their own generated tables.

package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/schema"
)

type policyVectorFile struct {
	ConstantsHash string `json:"constants_hash"`
	Classes       []struct {
		Code          int               `json:"code"`
		Defined       bool              `json:"defined"`
		RequiredFlags uint16            `json:"required_flags"`
		Plans         map[string]string `json:"plans"`
		RefuseCode    string            `json:"refuse_code"`
		FlagChecks    []struct {
			Flags     uint16 `json:"flags"`
			Agree     bool   `json:"agree"`
			RelayCode string `json:"relay_code"`
		} `json:"flag_checks"`
	} `json:"classes"`
}

var vectorActions = map[string]Action{
	"send": Send, "queue_outbox": QueueOutbox, "queue_local_outbox": QueueLocalOutbox, "drop": Drop, "refuse": Refuse,
}

func TestCommittedPolicyMatchesTheReference(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join("..", "..", "test-vectors", "transport", "route_policy.json"))
	if err != nil {
		t.Fatalf("committed vector file must exist: %v", err)
	}
	var file policyVectorFile
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatalf("unparseable vector file: %v", err)
	}
	reg, err := schema.LoadRegister(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	if declared, err := reg.String("constants_hash"); err != nil || file.ConstantsHash != declared {
		t.Fatal("vector constants_hash does not match the register - stale vectors (TRS-CONST-005)")
	}
	defined := 0
	for _, c := range file.Classes {
		mc := lumosconstants.MessageClass(c.Code)
		if c.Defined != mc.Known() {
			t.Fatalf("class %d: defined %v, reference %v", c.Code, c.Defined, mc.Known())
		}
		if c.Defined {
			defined++
		}
		if flags, _ := RequiredFlags(mc); flags != c.RequiredFlags {
			t.Errorf("class %d: required flags %#x, vector %#x", c.Code, flags, c.RequiredFlags)
		}
		if len(c.Plans) != len(vectorPaths) {
			t.Fatalf("class %d: %d plans, want one per path", c.Code, len(c.Plans))
		}
		for path, action := range c.Plans {
			d := Plan(mc, vectorPaths[path])
			if d.Action != vectorActions[action] || (d.Action == Refuse && d.Code != c.RefuseCode) {
				t.Errorf("class %d on %s: %+v, vector %s %s", c.Code, path, d, action, c.RefuseCode)
			}
		}
		for _, f := range c.FlagChecks {
			if FlagsAgree(mc, f.Flags) != f.Agree || RelayAllowed(mc, f.Flags) != f.RelayCode {
				t.Errorf("class %d flags %#x: agree %v relay %q, vector %v %q", c.Code, f.Flags,
					FlagsAgree(mc, f.Flags), RelayAllowed(mc, f.Flags), f.Agree, f.RelayCode)
			}
		}
	}
	if defined != len(lumosconstants.MessageClassNames) {
		t.Fatalf("the file covers %d defined classes", defined)
	}
}

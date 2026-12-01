// Lumos - tools/vectorgen / The send-policy vector family.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-TST-001
// ADRs: ADR-004, ADR-017
// Threading: build-time
// Notes: For every defined message class, and for undefined codes at the
// edges, the file pins the routing flags its frames carry, the send plan on
// each path, and for every routing-flag combination (with and without the
// non-routing bits) whether a receiver accepts the flags and what the relay
// guard answers. Every row comes from the reference; consumers recompute it
// from their generated table and must agree.

package main

import (
	"fmt"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/transport"
)

type policyFlagCheck struct {
	Flags     uint16 `json:"flags"`
	Agree     bool   `json:"agree"`
	RelayCode string `json:"relay_code"`
}

type policyClass struct {
	Code          int               `json:"code"`
	Defined       bool              `json:"defined"`
	RequiredFlags uint16            `json:"required_flags"`
	Plans         map[string]string `json:"plans"`
	RefuseCode    string            `json:"refuse_code"`
	FlagChecks    []policyFlagCheck `json:"flag_checks"`
}

// routePolicyVectorsFile is the emitted transport/route_policy.json.
type routePolicyVectorsFile struct {
	fileMeta
	Classes []policyClass `json:"classes"`
}

func (f *routePolicyVectorsFile) implementsIDs() []string { return f.Implements }

var policyActions = map[transport.Action]string{
	transport.Send: "send", transport.QueueOutbox: "queue_outbox", transport.QueueLocalOutbox: "queue_local_outbox",
	transport.Drop: "drop", transport.Refuse: "refuse",
}

// undefinedClassCodes are codes no class uses, at the edges and between
// the class ranges.
var undefinedClassCodes = []int{0, 8, 20, 47, 255}

func policyFlagCombos() []uint16 {
	const local, mesh = lumosconstants.FrameFlagLocalOnlyDefault, lumosconstants.FrameFlagRelayEligibleDefault
	noise := uint16(lumosconstants.FrameFlagCriticalDefault | lumosconstants.FrameFlagCompressedDefault)
	var out []uint16
	for _, f := range []uint16{0, local, mesh, local | mesh} {
		out = append(out, f, f|noise)
	}
	return out
}

func policyRow(code int) policyClass {
	mc := lumosconstants.MessageClass(code)
	row := policyClass{Code: code, Defined: mc.Known(), Plans: map[string]string{}}
	row.RequiredFlags, _ = transport.RequiredFlags(mc)
	for _, p := range []transport.Path{transport.NoPath, transport.BLEPath, transport.FastLocalPath, transport.RelayPath} {
		d := transport.Plan(mc, p)
		row.Plans[orchestratorPaths[p]] = policyActions[d.Action]
		if d.Code != "" {
			row.RefuseCode = d.Code
		}
	}
	for _, f := range policyFlagCombos() {
		row.FlagChecks = append(row.FlagChecks, policyFlagCheck{Flags: f, Agree: transport.FlagsAgree(mc, f), RelayCode: transport.RelayAllowed(mc, f)})
	}
	return row
}

// buildRoutePolicyVectors emits transport/route_policy.json.
func buildRoutePolicyVectors(constantsHash string) (*routePolicyVectorsFile, error) {
	file := &routePolicyVectorsFile{fileMeta: fileMeta{
		SchemaVersion: 1, Generator: GeneratorName, ConstantsHash: constantsHash,
		Implements:    []string{"TRS-TRN-001", "TRS-TRN-011", "SRS-TRN-004", "SRS-TRN-009", "SRS-MSH-005"},
		KeyProvenance: KeyProvenance,
		Notes: "The CR-013 send policy per message class code. required_flags: the routing bits a " +
			"class's frames carry - FRAME_FLAG_LOCAL_ONLY exactly when route is not relay, " +
			"FRAME_FLAG_RELAY_ELIGIBLE exactly when mesh is true (0 for an undefined code). plans: " +
			"what happens to a frame given the route's current path (none, ble, fast_local, relay): " +
			"send on a nearby path always; send on the relay only for route relay; otherwise the " +
			"class's queue kind (queue_outbox, queue_local_outbox) or drop; refuse with refuse_code " +
			"for an undefined code. flag_checks: for each routing-flag combination, also with " +
			"CRITICAL and COMPRESSED set (which never change a routing decision): agree is whether " +
			"the routing bits equal required_flags (never for an undefined code); relay_code is the " +
			"relay guard's answer - empty when the frame may go to the internet relay, " +
			"ERR_TRANSPORT_LOCAL_ONLY_VIOLATION for a non-relay class or a LOCAL_ONLY frame, " +
			"ERR_FRAME_UNKNOWN_TYPE for an undefined code. Senders never choose routing flags; " +
			"receivers drop a frame whose flags disagree, before routing.",
	}}
	for code := 0; code < 256; code++ {
		if lumosconstants.MessageClass(code).Known() {
			file.Classes = append(file.Classes, policyRow(code))
		}
	}
	for _, code := range undefinedClassCodes {
		if lumosconstants.MessageClass(code).Known() {
			return nil, fmt.Errorf("undefined class code %d is now defined; pick another", code)
		}
		file.Classes = append(file.Classes, policyRow(code))
	}
	return file, nil
}

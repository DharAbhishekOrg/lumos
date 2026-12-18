// Lumos - tools/constantsgen / The generated route table: the accepted CR-013 table, and the contradictions refused.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-009, SRS-MSH-005, TRS-CONST-003, TRS-TST-001
// ADRs: ADR-004, ADR-017
// Threading: test-only
// Notes: acceptedRoutes is transcribed by hand from CR-013's table, not read
// from the register, so a slip in the register fails here. The negative
// cases prove generation refuses a contradictory rule instead of emitting it.

package main

import (
	"strings"
	"testing"
)

type acceptedRoute struct {
	route string
	mesh  bool
	queue string
}

var acceptedRoutes = map[string]acceptedRoute{
	"HELLO": {"control", false, "none"}, "HELLO_ACK": {"control", false, "none"},
	"INTEREST_REQUEST": {"local", false, "none"}, "INTEREST_RESPONSE": {"local", false, "none"},
	"PROFILE_PREVIEW": {"local", false, "none"}, "PROFILE_FULL": {"local", false, "local_outbox"},
	"RELAY_ROUTE": {"local", false, "local_outbox"},
	// CR-019 (owner-accepted 2026-12-19): this link only, never queued or meshed.
	"QR_RENDEZVOUS": {"control", false, "none"},
	"TEXT_MESSAGE":  {"relay", true, "outbox"}, "DELIVERY_RECEIPT": {"relay", true, "outbox"},
	"READ_RECEIPT": {"relay", true, "outbox"}, "TYPING": {"local", false, "none"},
	"OBJECT_META": {"local", true, "local_outbox"}, "OBJECT_CHUNK": {"local", true, "local_outbox"},
	"OBJECT_ACK": {"local", true, "local_outbox"}, "OBJECT_CANCEL": {"local", true, "local_outbox"},
	"VOICE_META": {"local", true, "local_outbox"},
	"MESH_RELAY": {"control", false, "none"}, "STORE_FORWARD": {"control", false, "none"},
	"VENUE_PACKAGE_HINT": {"local", false, "none"}, "VENUE_ROOM_EVENT": {"local", false, "none"},
	"VOUCHER_TOKEN": {"local", false, "none"}, "HEARTBEAT": {"control", false, "none"},
	"ERROR": {"control", false, "none"},
}

func TestTheRegisterCarriesTheAcceptedRouteTable(t *testing.T) {
	_, m, _ := buildModel(t)
	if len(m.MessageClass) != len(acceptedRoutes) {
		t.Fatalf("register has %d classes, CR-013 routes %d", len(m.MessageClass), len(acceptedRoutes))
	}
	for _, c := range m.MessageClass {
		want, ok := acceptedRoutes[c.Name]
		if !ok {
			t.Errorf("class %s has no accepted route", c.Name)
			continue
		}
		if c.Route != want.route || c.Mesh != want.mesh || c.Queue != want.queue {
			t.Errorf("class %s: register %s/%v/%s, CR-013 %s/%v/%s", c.Name, c.Route, c.Mesh, c.Queue, want.route, want.mesh, want.queue)
		}
	}
	if err := ValidateClassRoutes(m); err != nil {
		t.Fatal(err)
	}
}

func TestNothingPrivateLeavesTheRoomByRelayOrMesh(t *testing.T) {
	_, m, _ := buildModel(t)
	for _, c := range m.MessageClass {
		switch c.Name {
		case "PROFILE_PREVIEW", "PROFILE_FULL", "INTEREST_REQUEST", "INTEREST_RESPONSE":
			if c.Mesh || c.Route == "relay" {
				t.Errorf("%s may leave the nearby link: SRS-MSH-005", c.Name)
			}
		case "OBJECT_META", "OBJECT_CHUNK", "OBJECT_ACK", "OBJECT_CANCEL", "VOICE_META":
			if c.Route == "relay" {
				t.Errorf("%s may use the internet relay: SRS-TRN-009", c.Name)
			}
		}
	}
}

func TestContradictoryRoutesFailGeneration(t *testing.T) {
	cases := map[string]EnumMember{
		"unknown route":         {Name: "X", Route: "internet", Queue: "none"},
		"unknown queue":         {Name: "X", Route: "local", Queue: "later"},
		"missing route":         {Name: "X", Queue: "none"},
		"meshed control frame":  {Name: "X", Route: "control", Mesh: true, Queue: "none"},
		"queued control frame":  {Name: "X", Route: "control", Queue: "local_outbox"},
		"local in any-path box": {Name: "X", Route: "local", Queue: "outbox"},
		"relay in local box":    {Name: "X", Route: "relay", Queue: "local_outbox"},
	}
	for name, member := range cases {
		err := ValidateClassRoutes(&Model{MessageClass: []EnumMember{member}})
		if err == nil {
			t.Errorf("%s: generation accepted a contradictory rule", name)
		}
	}
}

func TestEveryLanguageEmitsEveryClassRule(t *testing.T) {
	_, m, _ := buildModel(t)
	files, err := EmitClassRouteFiles(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(files) != 3 {
		t.Fatalf("want Go, Java and Swift route tables, got %d files", len(files))
	}
	for _, f := range files {
		body := string(f.Content)
		for _, c := range m.MessageClass {
			var needle string
			switch {
			case strings.HasSuffix(f.Path, ".go"):
				needle = "MessageClass" + upperCamel(c.Name) + ":"
			case strings.HasSuffix(f.Path, ".java"):
				needle = "MessageClass." + c.Name + ","
			default:
				needle = "." + swiftCase(c.Name) + ": Rule("
			}
			if !strings.Contains(body, needle) {
				t.Errorf("%s: no rule for %s", f.Path, c.Name)
			}
		}
	}
}

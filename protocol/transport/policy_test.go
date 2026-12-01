// Lumos - protocol/transport / The send policy: exhaustive over every class code, path and routing-flag combination.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-TST-001
// ADRs: ADR-004, ADR-017
// Threading: test-only
// Notes: Every one of the 256 possible class codes is tried on every path
// with every routing-flag combination, so the privacy properties are proven
// over the whole input space, not over examples. The vector replay pins the
// same table for Java and Swift.

package transport

import (
	"testing"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
)

var allPaths = []Path{NoPath, BLEPath, FastLocalPath, RelayPath}

// flagCombos is every routing-flag setting, each also with the non-routing
// bits set, which must not change a routing decision.
func flagCombos() []uint16 {
	const local, mesh = lumosconstants.FrameFlagLocalOnlyDefault, lumosconstants.FrameFlagRelayEligibleDefault
	noise := uint16(lumosconstants.FrameFlagCriticalDefault | lumosconstants.FrameFlagCompressedDefault)
	var out []uint16
	for _, f := range []uint16{0, local, mesh, local | mesh} {
		out = append(out, f, f|noise)
	}
	return out
}

func everyClassCode() []lumosconstants.MessageClass {
	out := make([]lumosconstants.MessageClass, 0, 256)
	for c := 0; c < 256; c++ {
		out = append(out, lumosconstants.MessageClass(c))
	}
	return out
}

func TestRequiredFlagsFollowTheTableAndAlwaysAgree(t *testing.T) {
	for _, mc := range everyClassCode() {
		flags, ok := RequiredFlags(mc)
		rule, known := lumosconstants.RouteOf(mc)
		if ok != known || ok != mc.Known() {
			t.Fatalf("class %d: RequiredFlags ok=%v but the table says %v", mc, ok, known)
		}
		if !ok {
			for _, f := range flagCombos() {
				if FlagsAgree(mc, f) {
					t.Fatalf("unknown class %d agreed with flags %#x", mc, f)
				}
			}
			continue
		}
		if (flags&lumosconstants.FrameFlagLocalOnlyDefault != 0) != (rule.Route != lumosconstants.RouteRelay) {
			t.Errorf("class %d: LOCAL_ONLY must be set exactly when the class is not relay-eligible", mc)
		}
		if (flags&lumosconstants.FrameFlagRelayEligibleDefault != 0) != rule.Mesh {
			t.Errorf("class %d: RELAY_ELIGIBLE must be set exactly when the class may ride the mesh", mc)
		}
		agreeing := 0
		for _, f := range flagCombos() {
			if FlagsAgree(mc, f) {
				agreeing++
				if f&routingFlags != flags {
					t.Errorf("class %d agreed with the wrong routing flags %#x", mc, f)
				}
			}
		}
		if agreeing != 2 {
			t.Errorf("class %d: exactly one routing setting (with and without other bits) must agree, got %d", mc, agreeing)
		}
	}
}

func TestNothingNonRelayIsEverSentOrAllowedOnTheRelay(t *testing.T) { // SRS-TRN-009
	for _, mc := range everyClassCode() {
		rule, known := lumosconstants.RouteOf(mc)
		relayClass := known && rule.Route == lumosconstants.RouteRelay
		if d := Plan(mc, RelayPath); d.Action == Send && !relayClass {
			t.Errorf("class %d was planned onto the internet relay", mc)
		}
		for _, f := range flagCombos() {
			code := RelayAllowed(mc, f)
			allowed := code == ""
			wantAllowed := relayClass && f&lumosconstants.FrameFlagLocalOnlyDefault == 0
			if allowed != wantAllowed {
				t.Errorf("class %d flags %#x: relay allowed=%v, want %v", mc, f, allowed, wantAllowed)
			}
			switch {
			case !known && code != lumoserrors.ErrFrameUnknownType:
				t.Errorf("unknown class %d: code %q", mc, code)
			case known && !allowed && code != lumoserrors.ErrTransportLocalOnlyViolation:
				t.Errorf("class %d flags %#x: refused with %q", mc, f, code)
			}
		}
	}
}

func TestPlanFollowsThePathAndTheQueueKind(t *testing.T) {
	for _, mc := range everyClassCode() {
		rule, known := lumosconstants.RouteOf(mc)
		for _, p := range allPaths {
			d := Plan(mc, p)
			if !known {
				if d.Action != Refuse || d.Code != lumoserrors.ErrFrameUnknownType {
					t.Errorf("unknown class %d on path %d: %+v", mc, p, d)
				}
				continue
			}
			sendable := p == BLEPath || p == FastLocalPath || (p == RelayPath && rule.Route == lumosconstants.RouteRelay)
			want := Drop
			switch {
			case sendable:
				want = Send
			case rule.Queue == lumosconstants.QueueOutbox:
				want = QueueOutbox
			case rule.Queue == lumosconstants.QueueLocalOutbox:
				want = QueueLocalOutbox
			}
			if d.Action != want || d.Code != "" {
				t.Errorf("class %d path %d: %+v, want action %d", mc, p, d, want)
			}
		}
	}
}

func TestPrivateAndMediaClassesStayNearby(t *testing.T) { // SRS-MSH-005, SRS-TRN-009
	for _, mc := range []lumosconstants.MessageClass{
		lumosconstants.MessageClassProfilePreview, lumosconstants.MessageClassProfileFull,
		lumosconstants.MessageClassInterestRequest, lumosconstants.MessageClassInterestResponse,
	} {
		flags, _ := RequiredFlags(mc)
		if flags != lumosconstants.FrameFlagLocalOnlyDefault {
			t.Errorf("class %d must be local-only and never meshed, flags %#x", mc, flags)
		}
	}
	for _, mc := range []lumosconstants.MessageClass{
		lumosconstants.MessageClassObjectMeta, lumosconstants.MessageClassObjectChunk,
		lumosconstants.MessageClassVoiceMeta,
	} {
		if d := Plan(mc, RelayPath); d.Action != QueueLocalOutbox {
			t.Errorf("media class %d with only the relay must wait in the local outbox, got %+v", mc, d)
		}
	}
	if d := Plan(lumosconstants.MessageClassTextMessage, NoPath); d.Action != QueueOutbox {
		t.Errorf("text with no path must wait in the outbox, got %+v", d)
	}
}

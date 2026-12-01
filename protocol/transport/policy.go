// Lumos - protocol/transport / The per-class send policy: routing flags, the send plan and the relay guard (CR-013).
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005
// ADRs: ADR-004, ADR-017
// Threading: any
// Notes: Every decision reads the generated CR-013 table (lumosconstants.RouteOf);
// nothing here lists classes by hand. Senders never choose routing flags:
// RequiredFlags computes them from the class, so a frame whose flags disagree
// with its class can only come from outside, and FlagsAgree lets a receiver
// drop it before routing. Plan never puts a frame on a path its class
// forbids: a local-only frame with no local path waits in the local outbox
// (or is dropped when it is worthless later), it is never downgraded to the
// relay. RelayAllowed is the last line before the internet: anything but a
// relay-class frame with LOCAL_ONLY clear is refused with
// ERR_TRANSPORT_LOCAL_ONLY_VIOLATION, a P0 privacy invariant (SRS-TRN-009).
// Control frames are link-scoped: the HELLO handshake is sent by the link
// layer on the link it builds, not planned here.

package transport

import (
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumoserrors"
)

// routingFlags are the two header bits the class decides.
const routingFlags = lumosconstants.FrameFlagLocalOnlyDefault | lumosconstants.FrameFlagRelayEligibleDefault

// RequiredFlags is the routing flags a class's frames carry: LOCAL_ONLY
// exactly when the class may not use the internet relay, RELAY_ELIGIBLE
// exactly when a mesh relay may carry it. ok is false for a class this
// protocol version does not define.
func RequiredFlags(mc lumosconstants.MessageClass) (flags uint16, ok bool) {
	rule, ok := lumosconstants.RouteOf(mc)
	if !ok {
		return 0, false
	}
	if rule.Route != lumosconstants.RouteRelay {
		flags |= lumosconstants.FrameFlagLocalOnlyDefault
	}
	if rule.Mesh {
		flags |= lumosconstants.FrameFlagRelayEligibleDefault
	}
	return flags, true
}

// FlagsAgree reports whether a frame's routing flags are the ones its class
// requires. The other bits (CRITICAL, COMPRESSED, reserved) are not routing
// and are judged elsewhere. An unknown class never agrees.
func FlagsAgree(mc lumosconstants.MessageClass, flags uint16) bool {
	want, ok := RequiredFlags(mc)
	return ok && flags&routingFlags == want
}

// Action is what to do with a frame now.
type Action int

// Actions.
const (
	// Send it over the current path.
	Send Action = iota
	// QueueOutbox keeps it, persisted, for any eligible path later.
	QueueOutbox
	// QueueLocalOutbox keeps it, persisted, for a nearby path later.
	QueueLocalOutbox
	// Drop discards it: it has no value later, or no route ever.
	Drop
	// Refuse rejects a frame of a class this version does not define.
	Refuse
)

// Decision is a send plan for one frame.
type Decision struct {
	Action Action
	// Code is the register error code when Action is Refuse.
	Code string
}

// localPath reports whether a path is a nearby link.
func localPath(p Path) bool { return p == BLEPath || p == FastLocalPath }

// Plan decides what happens to a frame of a class given the route's current
// path (PathOf the orchestrator's state).
func Plan(mc lumosconstants.MessageClass, p Path) Decision {
	rule, ok := lumosconstants.RouteOf(mc)
	if !ok {
		return Decision{Action: Refuse, Code: lumoserrors.ErrFrameUnknownType}
	}
	switch {
	case localPath(p):
		return Decision{Action: Send}
	case rule.Route == lumosconstants.RouteRelay && p == RelayPath:
		return Decision{Action: Send}
	}
	switch rule.Queue {
	case lumosconstants.QueueOutbox:
		return Decision{Action: QueueOutbox}
	case lumosconstants.QueueLocalOutbox:
		return Decision{Action: QueueLocalOutbox}
	default:
		return Decision{Action: Drop}
	}
}

// RelayAllowed is the guard before anything reaches the internet relay. It
// returns "" when the frame may go, otherwise the register error code:
// ERR_FRAME_UNKNOWN_TYPE for an undefined class, and
// ERR_TRANSPORT_LOCAL_ONLY_VIOLATION for a class that is not relay-eligible
// or a frame flagged LOCAL_ONLY. The send is refused, never downgraded.
func RelayAllowed(mc lumosconstants.MessageClass, flags uint16) string {
	rule, ok := lumosconstants.RouteOf(mc)
	switch {
	case !ok:
		return lumoserrors.ErrFrameUnknownType
	case rule.Route != lumosconstants.RouteRelay || flags&lumosconstants.FrameFlagLocalOnlyDefault != 0:
		return lumoserrors.ErrTransportLocalOnlyViolation
	}
	return ""
}

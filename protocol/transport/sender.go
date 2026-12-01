// Lumos - protocol/transport / One outgoing frame across path changes: identity kept, retries bounded per path.
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-005, SRS-TRN-007, SRS-TRN-008, SRS-NFR-REL-008, TRS-TRN-011
// ADRs: ADR-004
// Threading: any
// Notes: A Sender is the life of one frame. Its identity - conversation,
// message id, sequence and class - is fixed at creation and is the same on
// every path it ever tries, so the receiver's dedup and the chat store see
// one message however many paths carried it (the message half of
// TRS-TRN-008; media object state comes with media wiring). Each path keeps
// its own S1 health; the retry budget restarts on a new path, never on the
// same one. A move is one of: send now (after a jittered wait) on the
// offered path; wait for an open breaker or an OS-down path; leave the path
// for the class's queue when there is no route, the class may not use it,
// or the path's budget is spent - queued, never errored (SRS-TRN-008); or
// done once the path accepted it. Nothing here loops: every failure either
// consumes budget or waits on the breaker's clock. Pure: time and the
// random draw are inputs.

package transport

import "github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"

// Identity is what stays the same on every path.
type Identity struct {
	Conversation [16]byte
	MessageID    [16]byte
	Seq          uint32
	Class        lumosconstants.MessageClass
}

// MoveKind is what the caller does next with the frame.
type MoveKind int

// Moves.
const (
	// SendNow: send on Move.Path after Move.WaitMS.
	SendNow MoveKind = iota
	// WaitForPath: the path is not usable now; ask again after Move.WaitMS
	// (0 when only the OS can bring it back).
	WaitForPath
	// ToOutbox, ToLocalOutbox and Discard: the frame leaves this path for
	// the class's queue kind (or is dropped when it is worthless later).
	ToOutbox
	ToLocalOutbox
	Discard
	// Rejected: a class this protocol version does not define.
	Rejected
	// Delivered: a path accepted it; nothing more to do.
	Delivered
)

// Move is the sender's decision for one offer.
type Move struct {
	Kind   MoveKind
	Path   Path
	WaitMS int64
}

// Sender is one outgoing frame's state. Path health is NOT here: it belongs
// to the route toward the peer and is shared by every frame on it, so the
// caller passes each path's Health in and keeps the one handed back.
type Sender struct {
	ID             Identity
	Path           Path
	AttemptsOnPath int
	// Exhausted marks paths whose budget this frame spent. The frame does
	// not try such a path again until it has proven healthy since (closed,
	// no failures - some other frame got through).
	Exhausted [4]bool
	Done      bool
}

// NewSender starts a frame with no path yet.
func NewSender(id Identity) Sender { return Sender{ID: id} }

// DualSendAllowed reports whether a class's frame may be in flight on two
// paths at once (during a migration overlap). Only relay-class frames - text
// and its receipts - may: they are small and every receiver deduplicates
// them twice over (transport and chat store). Media and control never are.
func DualSendAllowed(mc lumosconstants.MessageClass) bool {
	rule, ok := lumosconstants.RouteOf(mc)
	return ok && rule.Route == lumosconstants.RouteRelay
}

// leave is where a frame goes when this path cannot carry it.
func (s Sender) leave(d Decision) (Sender, Move) {
	s.Path = NoPath
	s.AttemptsOnPath = 0
	switch d.Action {
	case QueueOutbox:
		return s, Move{Kind: ToOutbox}
	case QueueLocalOutbox:
		return s, Move{Kind: ToLocalOutbox}
	case Refuse:
		return s, Move{Kind: Rejected}
	default:
		return s, Move{Kind: Discard}
	}
}

// provenHealthy reports whether a path has shown it works since this frame
// gave up on it.
func provenHealthy(h Health) bool {
	return h.Circuit == Closed && h.ConsecutiveFailures == 0 && !h.OSDown
}

// Offer asks what to do now that the route's path is p, whose shared health
// is h. It returns the frame's new state, the move and the path's new health
// (a half-open probe takes the path's single probe slot).
func (s Sender) Offer(p Path, h Health, nowMS int64, draw uint16) (Sender, Move, Health) {
	if s.Done {
		return s, Move{Kind: Delivered, Path: s.Path}, h
	}
	d := Plan(s.ID.Class, p)
	if d.Action != Send {
		s, m := s.leave(d)
		return s, m, h
	}
	if s.Exhausted[p] {
		if !provenHealthy(h) {
			s, m := s.leave(Plan(s.ID.Class, NoPath))
			return s, m, h
		}
		s.Exhausted[p] = false
	}
	if p != s.Path {
		// Migration: the same identity, a fresh budget on the new path.
		s.Path = p
		s.AttemptsOnPath = 0
	}
	if !h.Usable(nowMS) {
		wait := int64(0)
		if !h.OSDown && h.Effective(nowMS) == Open {
			wait = h.OpenedAtMS + halfOpenAfterMS - nowMS
		}
		return s, Move{Kind: WaitForPath, Path: p, WaitMS: wait}, h
	}
	delay, ok := NextAttempt(s.AttemptsOnPath, draw)
	if !ok {
		// This path's budget is spent: the frame leaves it and never loops.
		s.Exhausted[p] = true
		s, m := s.leave(Plan(s.ID.Class, NoPath))
		return s, m, h
	}
	s.AttemptsOnPath++
	if h.Effective(nowMS) == HalfOpen {
		h = h.Step(ProbeStarted, nowMS)
	}
	return s, Move{Kind: SendNow, Path: p, WaitMS: delay}, h
}

// Report records the outcome of the last SendNow on the frame's current
// path, whose shared health is h, and returns both.
func (s Sender) Report(accepted bool, h Health, nowMS int64) (Sender, Health) {
	if s.Done || s.Path == NoPath {
		return s, h
	}
	if accepted {
		s.Done = true
		return s, h.Step(AttemptSucceeded, nowMS)
	}
	return s, h.Step(AttemptFailed, nowMS)
}

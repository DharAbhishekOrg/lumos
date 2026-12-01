// Lumos - protocol/transport / The route state machine toward one peer (TRS 11, Figure 5).
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-PAT-002
// ADRs: ADR-004, ADR-017
// Threading: any
// Notes: The deterministic ladder of TRS 11: IDLE -> BLE_DISCOVER (while
// Visible Nearby) -> SECURE_SESSION (HELLO) -> LOCAL_ACTIVE (BLE) ->
// FAST_LOCAL (only after FAST_PATH_HEALTH_TEST) -> on departure
// REMOTE_RELAY (matched only) -> QUEUED (no eligible path) -> QR_HANDOFF
// (manual, final fallback). It is the only writer of route state: adapters
// report typed events and never promote themselves (EDP guardrail), and no
// state is entered without the event that proves it - a session only on a
// completed HELLO, the fast path only on consecutive healthy probes, the
// relay only when the relay reported itself reachable. Failures fall back
// down the same ladder; a failed session attempt yields a jittered retry
// delay from the S1 policy, and none once the budget is spent. Pure: the
// random draw arrives with the event, so three platforms agree step for step.

package transport

import "github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"

// State is where the route toward one peer stands.
type State int

// States, in ladder order.
const (
	Idle State = iota
	BLEDiscover
	SecureSession
	LocalActive
	FastLocal
	RemoteRelay
	Queued
	QRHandoff
)

// Path is the transport a state actually sends over.
type Path int

// Paths.
const (
	NoPath Path = iota
	BLEPath
	FastLocalPath
	RelayPath
)

// Event is one typed report from an adapter or the user.
type Event int

// Events.
const (
	// VisibleOn and VisibleOff: the user turned Visible Nearby on or off.
	VisibleOn Event = iota
	VisibleOff
	// PeerDiscovered: BLE discovery saw this peer.
	PeerDiscovered
	// SessionEstablished: the HELLO exchange completed (Input.FastCapable
	// says whether both sides offered a fast local path).
	SessionEstablished
	// SessionFailed: the HELLO exchange failed or timed out.
	SessionFailed
	// FastProbeSucceeded and FastProbeFailed: one health-test HEARTBEAT
	// round trip over the candidate fast path.
	FastProbeSucceeded
	FastProbeFailed
	// FastPathLost: the OS or the breaker took the fast path away.
	FastPathLost
	// LocalLinkLost: the BLE link to the peer went away.
	LocalLinkLost
	// RelayUp and RelayDown: the internet relay became reachable or not.
	RelayUp
	RelayDown
	// Matched: the two people matched; remote text becomes possible.
	Matched
	// QRRequested, QRCompleted and QRCancelled: the manual QR handoff.
	QRRequested
	QRCompleted
	QRCancelled
)

// Input is one event with the data some events carry.
type Input struct {
	Event Event
	// FastCapable accompanies SessionEstablished.
	FastCapable bool
	// Draw is a uniform 16-bit random number for SessionFailed's backoff.
	Draw uint16
}

// Route is the whole state toward one peer. The zero value is IDLE,
// invisible, unmatched, relay down.
type Route struct {
	State           State
	Visible         bool
	IsMatched       bool
	RelayReachable  bool
	FastCapable     bool
	FastProbeStreak int
	SessionFailures int
	// RetryAfterMS is set by a failed session attempt: the jittered wait the
	// discovery adapter observes before reporting this peer again, or -1
	// once the retry budget is spent - then PeerDiscovered is ignored until
	// the user turns Visible Nearby on again. Zero means nothing pending.
	RetryAfterMS int64
}

// noRetry marks a spent retry budget.
const noRetry = -1

// PathOf is what a state really sends over. States that are only trying
// (discovering, handshaking) or waiting have no path: nothing claims a
// delivery route it does not have.
func PathOf(s State) Path {
	switch s {
	case LocalActive:
		return BLEPath
	case FastLocal:
		return FastLocalPath
	case RemoteRelay:
		return RelayPath
	default:
		return NoPath
	}
}

// AttemptTimeoutMS is one send attempt's budget on a path
// (PATH_ATTEMPT_TIMEOUT_MS, CR-013), and 0 for NoPath.
func AttemptTimeoutMS(p Path) int64 {
	switch p {
	case BLEPath:
		return lumosconstants.PathAttemptTimeoutMSBLE
	case FastLocalPath:
		return lumosconstants.PathAttemptTimeoutMSFastLocal
	case RelayPath:
		return lumosconstants.PathAttemptTimeoutMSRelay
	default:
		return 0
	}
}

// onLocalLink reports whether a state needs the local radio.
func onLocalLink(s State) bool {
	return s == BLEDiscover || inSession(s)
}

// inSession reports whether a state holds (or is building) a local session.
func inSession(s State) bool {
	return s == SecureSession || s == LocalActive || s == FastLocal
}

// fallback is where the route lands with no local link: the relay for a
// matched peer when it is reachable (SRS-TRN-010), the queue for a matched
// peer when it is not (SRS-TRN-008), otherwise discovery while visible, or
// idle.
func (r Route) fallback() State {
	switch {
	case r.IsMatched && r.RelayReachable:
		return RemoteRelay
	case r.IsMatched:
		return Queued
	case r.Visible:
		return BLEDiscover
	default:
		return Idle
	}
}

// dropLocal leaves the local link: the fast-path evidence goes with it.
func (r Route) dropLocal() Route {
	r.FastCapable = false
	r.FastProbeStreak = 0
	r.State = r.fallback()
	return r
}

// Step applies one input and returns the new route. It never mutates its
// receiver, and an input that proves nothing in the current state leaves
// the state where it is.
func (r Route) Step(in Input) Route {
	switch in.Event {
	case VisibleOn:
		return r.visibleOn()
	case VisibleOff:
		return r.visibleOff()
	case PeerDiscovered:
		return r.peerDiscovered()
	case SessionEstablished:
		return r.sessionEstablished(in.FastCapable)
	case SessionFailed:
		return r.handshakeFailed(in.Draw)
	case FastProbeSucceeded:
		return r.probeSucceeded()
	case FastProbeFailed, FastPathLost:
		return r.fastPathDown()
	case LocalLinkLost:
		return r.localLinkLost(in.Draw)
	case RelayUp:
		return r.relay(true)
	case RelayDown:
		return r.relay(false)
	case Matched:
		return r.matched()
	case QRRequested:
		return r.qrRequested()
	case QRCompleted, QRCancelled:
		return r.qrDone()
	}
	return r
}

// visibleOn is a user action: it also restarts a spent retry budget.
func (r Route) visibleOn() Route {
	r.Visible = true
	r.SessionFailures = 0
	r.RetryAfterMS = 0
	if r.State == Idle {
		r.State = BLEDiscover
	}
	return r
}

func (r Route) visibleOff() Route {
	r.Visible = false
	if onLocalLink(r.State) {
		return r.dropLocal()
	}
	return r
}

func (r Route) peerDiscovered() Route {
	discovering := r.State == BLEDiscover || r.State == RemoteRelay || r.State == Queued
	if r.Visible && discovering && r.RetryAfterMS != noRetry {
		r.State = SecureSession
	}
	return r
}

func (r Route) sessionEstablished(fastCapable bool) Route {
	if r.State != SecureSession {
		return r
	}
	r.State = LocalActive
	r.FastCapable = fastCapable
	r.FastProbeStreak = 0
	r.SessionFailures = 0
	r.RetryAfterMS = 0
	return r
}

func (r Route) handshakeFailed(draw uint16) Route {
	if r.State != SecureSession {
		return r
	}
	return r.sessionFailed(draw)
}

func (r Route) probeSucceeded() Route {
	if r.State != LocalActive || !r.FastCapable {
		return r
	}
	r.FastProbeStreak++
	if r.FastProbeStreak >= lumosconstants.FastPathHealthTestRequiredSuccesses {
		r.State = FastLocal
	}
	return r
}

// fastPathDown falls back to BLE, never to nothing (SRS-NFR-REL-012).
func (r Route) fastPathDown() Route {
	if r.State == LocalActive || r.State == FastLocal {
		r.State = LocalActive
		r.FastProbeStreak = 0
	}
	return r
}

func (r Route) localLinkLost(draw uint16) Route {
	switch r.State {
	case SecureSession:
		return r.sessionFailed(draw)
	case LocalActive, FastLocal:
		return r.dropLocal()
	}
	return r
}

// relay records the relay's reachability; it moves the route only out of
// the state that was waiting on it.
func (r Route) relay(up bool) Route {
	waitingOn := Queued
	if !up {
		waitingOn = RemoteRelay
	}
	r.RelayReachable = up
	if r.State == waitingOn {
		r.State = r.fallback()
	}
	return r
}

func (r Route) matched() Route {
	r.IsMatched = true
	if !inSession(r.State) && r.State != QRHandoff {
		r.State = r.fallback()
	}
	return r
}

// qrRequested: QR is the manual, final fallback, never while the radio is
// in use.
func (r Route) qrRequested() Route {
	if !onLocalLink(r.State) {
		r.State = QRHandoff
	}
	return r
}

func (r Route) qrDone() Route {
	if r.State == QRHandoff {
		r.State = r.fallback()
	}
	return r
}

// sessionFailed falls back down the ladder and sets the jittered retry wait
// from the S1 policy; past the retry budget it sets none.
func (r Route) sessionFailed(draw uint16) Route {
	r.SessionFailures++
	r = r.dropLocal()
	if delay, ok := NextAttempt(r.SessionFailures, draw); ok {
		r.RetryAfterMS = delay
	} else {
		r.RetryAfterMS = noRetry
	}
	return r
}

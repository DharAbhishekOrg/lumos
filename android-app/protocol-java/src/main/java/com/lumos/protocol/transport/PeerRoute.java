/*
 * Lumos - android-app/protocol-java / The route state machine toward one peer (TRS 11, Figure 5), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-PAT-002
 * ADRs: ADR-004, ADR-017
 * Threading: any
 * Notes: The Go reference (protocol/transport/orchestrator.go) rule for rule,
 * held to it by the committed transport/orchestrator_timelines.json. An
 * immutable value; the random draw arrives with the event. The orchestrator
 * is the only writer of route state: adapters report events and never
 * promote themselves, and no state is entered without the event that proves
 * it. A spent retry budget stops automatic retries until the user turns
 * Visible Nearby on again.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;

/**
 * The whole route state toward one peer. {@link #initial()} is idle, invisible, unmatched, relay
 * unreachable.
 *
 * @param state where the route stands
 * @param visible Visible Nearby is on
 * @param matched the two people matched
 * @param relayReachable the internet relay reported itself reachable
 * @param fastCapable the HELLO offered a fast local path on both sides
 * @param fastProbeStreak consecutive healthy fast-path probes
 * @param sessionFailures failed HELLO attempts since the last success or user action
 * @param retryAfterMs the wait before discovery may report the peer again; -1 once the budget is
 *     spent; 0 when nothing is pending
 */
public record PeerRoute(
        State state,
        boolean visible,
        boolean matched,
        boolean relayReachable,
        boolean fastCapable,
        int fastProbeStreak,
        int sessionFailures,
        long retryAfterMs) {

    /** Where the route toward one peer stands, in ladder order. */
    public enum State {
        IDLE,
        BLE_DISCOVER,
        SECURE_SESSION,
        LOCAL_ACTIVE,
        FAST_LOCAL,
        REMOTE_RELAY,
        QUEUED,
        QR_HANDOFF
    }

    /** The transport a state really sends over. */
    public enum Path {
        NONE,
        BLE,
        FAST_LOCAL,
        RELAY
    }

    /** One typed report from an adapter or the user. */
    public enum Event {
        VISIBLE_ON,
        VISIBLE_OFF,
        PEER_DISCOVERED,
        SESSION_ESTABLISHED,
        SESSION_FAILED,
        FAST_PROBE_SUCCEEDED,
        FAST_PROBE_FAILED,
        FAST_PATH_LOST,
        LOCAL_LINK_LOST,
        RELAY_UP,
        RELAY_DOWN,
        MATCHED,
        QR_REQUESTED,
        QR_COMPLETED,
        QR_CANCELLED
    }

    /** The retry-wait marker for a spent budget. */
    public static final long NO_RETRY = -1L;

    /** @return the zero route */
    public static PeerRoute initial() {
        return new PeerRoute(State.IDLE, false, false, false, false, 0, 0, 0L);
    }

    /**
     * @param s a state
     * @return what it really sends over; trying and waiting states have no path
     */
    public static Path pathOf(final State s) {
        return switch (s) {
            case LOCAL_ACTIVE -> Path.BLE;
            case FAST_LOCAL -> Path.FAST_LOCAL;
            case REMOTE_RELAY -> Path.RELAY;
            default -> Path.NONE;
        };
    }

    /**
     * @param p a path
     * @return one send attempt's budget on it (PATH_ATTEMPT_TIMEOUT_MS, CR-013); 0 for none
     */
    public static long attemptTimeoutMs(final Path p) {
        return switch (p) {
            case BLE -> LumosConstants.PATH_ATTEMPT_TIMEOUT_MS_BLE;
            case FAST_LOCAL -> LumosConstants.PATH_ATTEMPT_TIMEOUT_MS_FAST_LOCAL;
            case RELAY -> LumosConstants.PATH_ATTEMPT_TIMEOUT_MS_RELAY;
            case NONE -> 0L;
        };
    }

    private static boolean inSession(final State s) {
        return s == State.SECURE_SESSION || s == State.LOCAL_ACTIVE || s == State.FAST_LOCAL;
    }

    private static boolean onLocalLink(final State s) {
        return s == State.BLE_DISCOVER || inSession(s);
    }

    private State fallback() {
        if (matched && relayReachable) {
            return State.REMOTE_RELAY;
        }
        if (matched) {
            return State.QUEUED;
        }
        return visible ? State.BLE_DISCOVER : State.IDLE;
    }

    private PeerRoute with(final State s) {
        return new PeerRoute(
                s, visible, matched, relayReachable, fastCapable, fastProbeStreak, sessionFailures, retryAfterMs);
    }

    private PeerRoute dropLocal() {
        final PeerRoute off =
                new PeerRoute(state, visible, matched, relayReachable, false, 0, sessionFailures, retryAfterMs);
        return off.with(off.fallback());
    }

    private PeerRoute sessionFailed(final int draw) {
        final int failures = sessionFailures + 1;
        final long wait = RouteHealth.nextAttemptDelayMs(failures, draw);
        final PeerRoute counted =
                new PeerRoute(state, visible, matched, relayReachable, fastCapable, fastProbeStreak, failures, wait);
        return counted.dropLocal();
    }

    /**
     * Applies one event. An event that proves nothing in the current state leaves the state where
     * it is.
     *
     * @param event the event
     * @param fastCapableInput read only by SESSION_ESTABLISHED
     * @param draw a uniform 16-bit random number, read only by a failing handshake
     * @return the new route; this value is unchanged
     */
    public PeerRoute step(final Event event, final boolean fastCapableInput, final int draw) {
        return switch (event) {
            case VISIBLE_ON -> visibleOn();
            case VISIBLE_OFF -> visibleOff();
            case PEER_DISCOVERED -> peerDiscovered();
            case SESSION_ESTABLISHED -> sessionEstablished(fastCapableInput);
            case SESSION_FAILED -> handshakeFailed(draw);
            case FAST_PROBE_SUCCEEDED -> probeSucceeded();
            case FAST_PROBE_FAILED, FAST_PATH_LOST -> fastPathDown();
            case LOCAL_LINK_LOST -> localLinkLost(draw);
            case RELAY_UP -> relay(true);
            case RELAY_DOWN -> relay(false);
            case MATCHED -> matchedNow();
            case QR_REQUESTED -> qrRequested();
            case QR_COMPLETED, QR_CANCELLED -> qrDone();
        };
    }

    private PeerRoute handshakeFailed(final int draw) {
        return state == State.SECURE_SESSION ? sessionFailed(draw) : this;
    }

    /** QR is the manual, final fallback: never while the radio is in use. */
    private PeerRoute qrRequested() {
        return onLocalLink(state) ? this : with(State.QR_HANDOFF);
    }

    private PeerRoute qrDone() {
        return state == State.QR_HANDOFF ? with(fallback()) : this;
    }

    /** A user action: it also restarts a spent retry budget. */
    private PeerRoute visibleOn() {
        final State next = state == State.IDLE ? State.BLE_DISCOVER : state;
        return new PeerRoute(next, true, matched, relayReachable, fastCapable, fastProbeStreak, 0, 0L);
    }

    private PeerRoute visibleOff() {
        final PeerRoute hidden = new PeerRoute(
                state, false, matched, relayReachable, fastCapable, fastProbeStreak, sessionFailures, retryAfterMs);
        return onLocalLink(state) ? hidden.dropLocal() : hidden;
    }

    private PeerRoute peerDiscovered() {
        final boolean discovering = state == State.BLE_DISCOVER || state == State.REMOTE_RELAY || state == State.QUEUED;
        return visible && discovering && retryAfterMs != NO_RETRY ? with(State.SECURE_SESSION) : this;
    }

    private PeerRoute sessionEstablished(final boolean offeredFastPath) {
        if (state != State.SECURE_SESSION) {
            return this;
        }
        return new PeerRoute(State.LOCAL_ACTIVE, visible, matched, relayReachable, offeredFastPath, 0, 0, 0L);
    }

    private PeerRoute fastPathDown() {
        if (state != State.LOCAL_ACTIVE && state != State.FAST_LOCAL) {
            return this;
        }
        return new PeerRoute(
                State.LOCAL_ACTIVE, visible, matched, relayReachable, fastCapable, 0, sessionFailures, retryAfterMs);
    }

    private PeerRoute localLinkLost(final int draw) {
        if (state == State.SECURE_SESSION) {
            return sessionFailed(draw);
        }
        return state == State.LOCAL_ACTIVE || state == State.FAST_LOCAL ? dropLocal() : this;
    }

    private PeerRoute relay(final boolean up) {
        final PeerRoute next =
                new PeerRoute(state, visible, matched, up, fastCapable, fastProbeStreak, sessionFailures, retryAfterMs);
        final State waitingOn = up ? State.QUEUED : State.REMOTE_RELAY;
        return state == waitingOn ? next.with(next.fallback()) : next;
    }

    private PeerRoute matchedNow() {
        final PeerRoute m = new PeerRoute(
                state, visible, true, relayReachable, fastCapable, fastProbeStreak, sessionFailures, retryAfterMs);
        return !inSession(state) && state != State.QR_HANDOFF ? m.with(m.fallback()) : m;
    }

    private PeerRoute probeSucceeded() {
        if (state != State.LOCAL_ACTIVE || !fastCapable) {
            return this;
        }
        final int streak = fastProbeStreak + 1;
        final State next = streak >= LumosConstants.FAST_PATH_HEALTH_TEST_REQUIRED_SUCCESSES ? State.FAST_LOCAL : state;
        return new PeerRoute(
                next, visible, matched, relayReachable, fastCapable, streak, sessionFailures, retryAfterMs);
    }
}

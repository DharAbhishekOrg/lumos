/*
 * Lumos - android-app/protocol-java / One route's health: retry budget, jittered backoff and circuit breaker, mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002
 * ADRs: ADR-004
 * Threading: any
 * Notes: The Go reference (protocol/transport/health.go) line for line, held
 * to it by the committed transport/route_health.json vectors. An immutable
 * value: time and the random draw are inputs, so the Android orchestrator
 * waits the same milliseconds and opens, probes and closes on the same step
 * as iOS and the reference. Equal jitter in integer arithmetic; no floats.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;

/**
 * One route's breaker state. The {@link #fresh()} value is a healthy, closed, available route.
 *
 * @param circuit the breaker state as last stepped
 * @param consecutiveFailures failures since the last success
 * @param openedAtMs when the breaker last opened
 * @param probeInFlight true while the one half-open probe runs
 * @param osDown true while the platform reports the path unavailable
 */
public record RouteHealth(
        Circuit circuit, int consecutiveFailures, long openedAtMs, boolean probeInFlight, boolean osDown) {

    /** A route's breaker state. */
    public enum Circuit {
        /** Used normally. */
        CLOSED,
        /** Refused until the half-open window has passed. */
        OPEN,
        /** The window has passed; exactly one probe may run. */
        HALF_OPEN
    }

    /** One typed input. */
    public enum Event {
        /** A send over this route was accepted by the route. */
        ATTEMPT_SUCCEEDED,
        /** A send over this route failed. */
        ATTEMPT_FAILED,
        /** The orchestrator sent the one half-open probe. */
        PROBE_STARTED,
        /** The platform reports the path cannot be used now. */
        OS_UNAVAILABLE,
        /** The platform reports the path usable again. */
        OS_AVAILABLE
    }

    /** RETRY_BUDGET_PER_PATH: attempts one frame gets on one route, the first send included. */
    public static final int RETRY_BUDGET = LumosConstants.RETRY_BUDGET_PER_PATH_DEFAULT;

    private static final long HALF_OPEN_AFTER_MS = LumosConstants.CIRCUIT_BREAKER_HALF_OPEN_AFTER_SEC * 1000L;
    private static final int JITTER_SHIFT = 16;
    private static final int DRAW_MASK = 0xFFFF;

    /** @return a healthy, closed, available route */
    public static RouteHealth fresh() {
        return new RouteHealth(Circuit.CLOSED, 0, 0L, false, false);
    }

    /**
     * @param nowMs the clock
     * @return the breaker state at nowMs: OPEN past its window is HALF_OPEN
     */
    public Circuit effective(final long nowMs) {
        if (circuit == Circuit.OPEN && nowMs - openedAtMs >= HALF_OPEN_AFTER_MS) {
            return Circuit.HALF_OPEN;
        }
        return circuit;
    }

    /**
     * @param nowMs the clock
     * @return whether the orchestrator may send over the route now
     */
    public boolean usable(final long nowMs) {
        if (osDown) {
            return false;
        }
        return switch (effective(nowMs)) {
            case CLOSED -> true;
            case HALF_OPEN -> !probeInFlight;
            case OPEN -> false;
        };
    }

    /**
     * @param event the input
     * @param nowMs the clock
     * @return the new health; this value is unchanged
     */
    public RouteHealth step(final Event event, final long nowMs) {
        return switch (event) {
            case ATTEMPT_SUCCEEDED -> new RouteHealth(Circuit.CLOSED, 0, openedAtMs, false, osDown);
            case ATTEMPT_FAILED -> failed(nowMs);
            case PROBE_STARTED ->
                effective(nowMs) == Circuit.HALF_OPEN
                        ? new RouteHealth(Circuit.HALF_OPEN, consecutiveFailures, openedAtMs, true, osDown)
                        : this;
            case OS_UNAVAILABLE -> new RouteHealth(circuit, consecutiveFailures, openedAtMs, probeInFlight, true);
            case OS_AVAILABLE -> new RouteHealth(circuit, consecutiveFailures, openedAtMs, probeInFlight, false);
        };
    }

    private RouteHealth failed(final long nowMs) {
        final int failures = consecutiveFailures + 1;
        if (effective(nowMs) == Circuit.HALF_OPEN || failures >= LumosConstants.CIRCUIT_BREAKER_OPEN_AFTER_FAILS) {
            return new RouteHealth(Circuit.OPEN, failures, nowMs, false, osDown);
        }
        return new RouteHealth(circuit, failures, openedAtMs, false, osDown);
    }

    /**
     * @param attempt the retry number, 0 for the first retry
     * @return base_ms * factor^attempt, capped at cap_ms
     */
    public static long backoffMs(final int attempt) {
        long delay = LumosConstants.RETRY_BACKOFF_BASE_MS;
        for (int i = 0; i < attempt && delay < LumosConstants.RETRY_BACKOFF_CAP_MS; i++) {
            delay *= LumosConstants.RETRY_BACKOFF_FACTOR;
        }
        return Math.min(delay, LumosConstants.RETRY_BACKOFF_CAP_MS);
    }

    /**
     * @param attempt the retry number, 0 for the first retry
     * @param draw a uniform 16-bit random number (only the low 16 bits are used)
     * @return half the delay plus that half times draw/65536 (equal jitter)
     */
    public static long jitteredBackoffMs(final int attempt, final int draw) {
        final long half = backoffMs(attempt) / 2;
        return half + ((half * (draw & DRAW_MASK)) >> JITTER_SHIFT);
    }

    /**
     * The wait before a frame's next attempt on a route, or -1 when the budget is spent and the frame
     * must leave the route for the next eligible one or the queue (it never loops).
     *
     * @param attemptsUsed attempts already made, the first send included
     * @param draw a uniform 16-bit random number
     * @return the delay in milliseconds, or -1 past the budget
     */
    public static long nextAttemptDelayMs(final int attemptsUsed, final int draw) {
        if (attemptsUsed >= RETRY_BUDGET) {
            return -1L;
        }
        if (attemptsUsed == 0) {
            return 0L;
        }
        return jitteredBackoffMs(attemptsUsed - 1, draw);
    }
}

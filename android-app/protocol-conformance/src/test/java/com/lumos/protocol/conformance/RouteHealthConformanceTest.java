/*
 * Lumos - android-app/protocol-conformance / The route-health family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002, TRS-TST-001
 * ADRs: ADR-004
 * Threading: test-only
 * Notes: Backoff table, retry budget and breaker timelines from the
 * committed transport/route_health.json, plus the two safety properties
 * re-asserted on this platform: every jittered delay sits in [half, whole)
 * for every draw at both ends, and no attempt past the budget is allowed.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.transport.RouteHealth;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Holds the Java route-health mirror to the committed golden vectors. */
public class RouteHealthConformanceTest {

    private static final String FILE = "test-vectors/transport/route_health.json";
    private static final int MAX_DRAW = 0xFFFF;
    private static final int ATTEMPTS_TO_SWEEP = 12;

    @Test
    void committedBackoffTableMatches() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "backoff").isEmpty(), "an empty backoff table proves nothing");
        for (final JsonElement e : Vectors.arr(root, "backoff")) {
            final JsonObject c = Vectors.obj(e);
            final int attempt = Vectors.i(c, "attempt");
            final int draw = Vectors.i(c, "draw");
            assertEquals(Vectors.l(c, "backoff_ms"), RouteHealth.backoffMs(attempt), "attempt " + attempt);
            assertEquals(
                    Vectors.l(c, "jittered_ms"),
                    RouteHealth.jitteredBackoffMs(attempt, draw),
                    "attempt " + attempt + " draw " + draw);
        }
    }

    @Test
    void committedRetryBudgetMatches() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(Vectors.i(root, "retry_budget"), RouteHealth.RETRY_BUDGET, "retry_budget");
        assertFalse(Vectors.arr(root, "next_attempt").isEmpty(), "an empty budget table proves nothing");
        for (final JsonElement e : Vectors.arr(root, "next_attempt")) {
            final JsonObject c = Vectors.obj(e);
            final long delay = RouteHealth.nextAttemptDelayMs(Vectors.i(c, "attempts_used"), Vectors.i(c, "draw"));
            final String label = "used " + Vectors.i(c, "attempts_used") + " draw " + Vectors.i(c, "draw");
            assertEquals(Vectors.b(c, "ok"), delay >= 0, label + ": ok");
            if (delay >= 0) {
                assertEquals(Vectors.l(c, "delay_ms"), delay, label + ": delay");
            }
        }
    }

    @Test
    void committedTimelinesReplayStepForStep() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "timelines").isEmpty(), "an empty timeline set proves nothing");
        for (final JsonElement t : Vectors.arr(root, "timelines")) {
            final JsonObject timeline = Vectors.obj(t);
            final String name = Vectors.str(timeline, "name");
            RouteHealth health = RouteHealth.fresh();
            int index = 0;
            for (final JsonElement s : Vectors.arr(timeline, "steps")) {
                final JsonObject step = Vectors.obj(s);
                final long now = Vectors.l(step, "now_ms");
                final RouteHealth.Event event =
                        RouteHealth.Event.valueOf(Vectors.str(step, "event").toUpperCase(Locale.ROOT));
                health = health.step(event, now);
                final String at = name + " step " + index;
                assertEquals(
                        Vectors.str(step, "expect_circuit"),
                        health.effective(now).name().toLowerCase(Locale.ROOT),
                        at + ": circuit");
                assertEquals(Vectors.i(step, "expect_failures"), health.consecutiveFailures(), at + ": failures");
                assertEquals(Vectors.b(step, "expect_usable"), health.usable(now), at + ": usable");
                index++;
            }
        }
    }

    @Test
    void jitterStaysInsideHalfToWholeForEveryEdgeDraw() {
        for (int attempt = 0; attempt < ATTEMPTS_TO_SWEEP; attempt++) {
            final long whole = RouteHealth.backoffMs(attempt);
            for (final int draw : new int[] {0, 1, MAX_DRAW / 2, MAX_DRAW}) {
                final long got = RouteHealth.jitteredBackoffMs(attempt, draw);
                assertTrue(got >= whole / 2 && got < whole, "attempt " + attempt + " draw " + draw + ": " + got);
            }
        }
        assertEquals(LumosConstants.RETRY_BACKOFF_CAP_MS, RouteHealth.backoffMs(Integer.MAX_VALUE), "cap");
    }

    @Test
    void noAttemptPastTheBudget() {
        assertEquals(-1L, RouteHealth.nextAttemptDelayMs(RouteHealth.RETRY_BUDGET, 0), "past the budget");
        assertEquals(0L, RouteHealth.nextAttemptDelayMs(0, MAX_DRAW), "the first send does not wait");
    }
}

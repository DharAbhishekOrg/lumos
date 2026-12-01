/*
 * Lumos - android-app/protocol-conformance / The route state machine family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-TRN-009, TRS-PAT-002, TRS-TST-001
 * ADRs: ADR-004
 * Threading: test-only
 * Notes: Paths, per-path timeouts, the requirement scenes and the seeded walks
 * from the committed transport/orchestrator_timelines.json, compared after
 * every step; plus the invariants re-asserted on this platform at every step.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.transport.PeerRoute;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Holds the Java route state machine to the committed golden vectors. */
public class PeerRouteConformanceTest {

    private static final String FILE = "test-vectors/transport/orchestrator_timelines.json";

    private static String name(final Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    private static <E extends Enum<E>> E named(final Class<E> type, final String vectorName) {
        return Enum.valueOf(type, vectorName.toUpperCase(Locale.ROOT));
    }

    @Test
    void committedPathsAndTimeoutsMatch() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(PeerRoute.State.values().length, Vectors.arr(root, "paths").size(), "one path row per state");
        for (final JsonElement e : Vectors.arr(root, "paths")) {
            final JsonObject c = Vectors.obj(e);
            final PeerRoute.State s = named(PeerRoute.State.class, Vectors.str(c, "state"));
            assertEquals(Vectors.str(c, "path"), name(PeerRoute.pathOf(s)), Vectors.str(c, "state"));
        }
        for (final JsonElement e : Vectors.arr(root, "attempt_timeouts")) {
            final JsonObject c = Vectors.obj(e);
            final PeerRoute.Path p = named(PeerRoute.Path.class, Vectors.str(c, "path"));
            assertEquals(Vectors.l(c, "timeout_ms"), PeerRoute.attemptTimeoutMs(p), Vectors.str(c, "path"));
        }
        assertEquals(
                PeerRoute.Event.values().length, Vectors.arr(root, "events").size(), "event list");
    }

    @Test
    void committedTimelinesReplayStepForStep() {
        replay(Vectors.load(FILE), "timelines");
    }

    @Test
    void committedWalksReplayStepForStep() {
        replay(Vectors.load(FILE), "walks");
    }

    private static void replay(final JsonObject root, final String section) {
        assertFalse(Vectors.arr(root, section).isEmpty(), "an empty " + section + " set proves nothing");
        for (final JsonElement t : Vectors.arr(root, section)) {
            final JsonObject timeline = Vectors.obj(t);
            final String name = Vectors.str(timeline, "name");
            PeerRoute route = PeerRoute.initial();
            int index = 0;
            for (final JsonElement s : Vectors.arr(timeline, "steps")) {
                final JsonObject step = Vectors.obj(s);
                route = route.step(
                        named(PeerRoute.Event.class, Vectors.str(step, "event")),
                        Vectors.b(step, "fast_capable"),
                        Vectors.i(step, "draw"));
                final String at = name + " step " + index + " (" + Vectors.str(step, "event") + ")";
                assertEquals(Vectors.str(step, "expect_state"), name(route.state()), at + ": state");
                assertEquals(Vectors.str(step, "expect_path"), name(PeerRoute.pathOf(route.state())), at + ": path");
                assertEquals(Vectors.l(step, "expect_retry_after_ms"), route.retryAfterMs(), at + ": retry");
                assertInvariants(route, at);
                index++;
            }
        }
    }

    private static void assertInvariants(final PeerRoute r, final String at) {
        final PeerRoute.State s = r.state();
        if (s == PeerRoute.State.REMOTE_RELAY || s == PeerRoute.State.QUEUED) {
            assertTrue(r.matched(), at + ": only a matched peer is relayed or queued");
        }
        if (s == PeerRoute.State.REMOTE_RELAY) {
            assertTrue(r.relayReachable(), at + ": relay state without a reachable relay");
        }
        if (s == PeerRoute.State.FAST_LOCAL) {
            assertTrue(
                    r.fastCapable() && r.fastProbeStreak() >= LumosConstants.FAST_PATH_HEALTH_TEST_REQUIRED_SUCCESSES,
                    at + ": fast path without a passed health test");
        }
        if (PeerRoute.pathOf(s) == PeerRoute.Path.BLE || PeerRoute.pathOf(s) == PeerRoute.Path.FAST_LOCAL) {
            assertTrue(r.visible(), at + ": using the radio while not visible");
        }
        assertTrue(r.sessionFailures() <= LumosConstants.RETRY_BUDGET_PER_PATH_DEFAULT, at + ": retries past budget");
    }
}

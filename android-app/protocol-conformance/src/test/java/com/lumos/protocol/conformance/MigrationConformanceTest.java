/*
 * Lumos - android-app/protocol-conformance / The dedup and migration family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-005, SRS-TRN-006, TRS-TRN-010, SRS-TRN-008, SRS-NFR-REL-008, TRS-TST-001
 * ADRs: ADR-004
 * Threading: test-only
 * Notes: Dedup timelines, the dual-send classes, and every sender scene and
 * walk from the committed transport/dedup_migration.json, compared after
 * every step, with the frame's identity checked unchanged at every step.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.transport.FrameDedup;
import com.lumos.protocol.transport.FrameSender;
import com.lumos.protocol.transport.PeerRoute;
import com.lumos.protocol.transport.RouteHealth;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Holds the Java dedup and sender to the committed golden vectors. */
public class MigrationConformanceTest {

    private static final String FILE = "test-vectors/transport/dedup_migration.json";
    private static final int ID_BYTES = 16;
    private static final int CLASS_CODES = 256;

    private static byte[] id(final int first) {
        final byte[] b = new byte[ID_BYTES];
        b[0] = (byte) first;
        return b;
    }

    private static PeerRoute.Path path(final String name) {
        return PeerRoute.Path.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static String name(final Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    @Test
    void committedDedupTimelinesAndDualSendMatch() {
        final JsonObject root = Vectors.load(FILE);
        final Set<Integer> dual = new HashSet<>();
        for (final JsonElement e : Vectors.arr(root, "dual_send_classes")) {
            dual.add(e.getAsInt());
        }
        for (int c = 0; c < CLASS_CODES; c++) {
            assertEquals(dual.contains(c), FrameSender.dualSendAllowed(c), "class " + c + ": dual send");
        }
        assertFalse(Vectors.arr(root, "dedup").isEmpty(), "an empty dedup section proves nothing");
        for (final JsonElement t : Vectors.arr(root, "dedup")) {
            final JsonObject tl = Vectors.obj(t);
            final FrameDedup d = new FrameDedup(Vectors.i(tl, "limit"), Vectors.l(tl, "window_ms"));
            int index = 0;
            for (final JsonElement s : Vectors.arr(tl, "steps")) {
                final JsonObject step = Vectors.obj(s);
                final boolean admitted = d.admit(
                        FrameDedup.keyOf(id(Vectors.i(step, "conversation")), id(Vectors.i(step, "message"))),
                        Vectors.l(step, "now_ms"));
                final String at = Vectors.str(tl, "name") + " step " + index;
                assertEquals(Vectors.b(step, "expect_admit"), admitted, at + ": admit");
                assertEquals(Vectors.i(step, "expect_len"), d.size(), at + ": size");
                index++;
            }
        }
    }

    @Test
    void committedSenderScenesReplayStepForStep() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "senders").isEmpty(), "an empty sender section proves nothing");
        for (final JsonElement sc : Vectors.arr(root, "senders")) {
            replayScene(Vectors.obj(sc));
        }
    }

    private static void replayScene(final JsonObject scene) {
        final FrameSender.Identity identity =
                new FrameSender.Identity(new byte[ID_BYTES], id(9), 1, Vectors.i(scene, "class"));
        FrameSender s = FrameSender.start(identity);
        final RouteHealth[] health = new RouteHealth[PeerRoute.Path.values().length];
        for (int i = 0; i < health.length; i++) {
            health[i] = RouteHealth.fresh();
        }
        int index = 0;
        for (final JsonElement e : Vectors.arr(scene, "steps")) {
            final JsonObject step = Vectors.obj(e);
            final String at = Vectors.str(scene, "name") + " step " + index;
            final long now = Vectors.l(step, "now_ms");
            PeerRoute.Path touched = path(Vectors.str(step, "path"));
            switch (Vectors.str(step, "op")) {
                case "offer" -> {
                    final FrameSender.Offered o =
                            s.offer(touched, health[touched.ordinal()], now, Vectors.i(step, "draw"));
                    s = o.sender();
                    health[touched.ordinal()] = o.health();
                    assertEquals(Vectors.str(step, "expect_move"), name(o.move().kind()), at + ": move");
                    assertEquals(
                            Vectors.str(step, "expect_move_path"), name(o.move().path()), at + ": move path");
                    assertEquals(Vectors.l(step, "expect_wait_ms"), o.move().waitMs(), at + ": wait");
                }
                case "report" -> {
                    touched = s.path();
                    final FrameSender.Reported r =
                            s.report(Vectors.b(step, "accepted"), health[touched.ordinal()], now);
                    s = r.sender();
                    health[touched.ordinal()] = r.health();
                }
                default ->
                    health[touched.ordinal()] = health[touched.ordinal()].step(
                            Vectors.b(step, "available")
                                    ? RouteHealth.Event.OS_AVAILABLE
                                    : RouteHealth.Event.OS_UNAVAILABLE,
                            now);
            }
            final RouteHealth h = health[touched.ordinal()];
            assertEquals(Vectors.str(step, "expect_sender_path"), name(s.path()), at + ": sender path");
            assertEquals(Vectors.i(step, "expect_attempts"), s.attemptsOnPath(), at + ": attempts");
            assertEquals(Vectors.b(step, "expect_done"), s.done(), at + ": done");
            assertEquals(Vectors.str(step, "expect_circuit"), name(h.effective(now)), at + ": circuit");
            assertEquals(Vectors.i(step, "expect_failures"), h.consecutiveFailures(), at + ": failures");
            assertSame(identity, s.identity(), at + ": identity");
            index++;
        }
    }
}

/*
 * Lumos - android-app/protocol-conformance / The mesh relay-limit family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-010, SRS-MSH-004, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, TRS-TST-001
 * ADRs: ADR-017, ADR-004
 * Threading: test-only
 * Notes: The register values against this build's constants, every limiter
 * timeline step for step (outcome and counts after each step), and the
 * composed relay step from the committed transport/mesh_limits.json.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.transport.MeshLimiter;
import com.lumos.protocol.transport.MeshRelay;
import com.lumos.protocol.wire.Frame;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

/** Holds the Java relay limits to the committed golden vectors. */
public class MeshLimiterConformanceTest {

    private static final String FILE = "test-vectors/transport/mesh_limits.json";

    private static ByteBuffer neighbour(final int index) {
        final byte[] identity = new byte[MeshLimiter.NEIGHBOUR_BYTES];
        identity[0] = (byte) index;
        return MeshLimiter.neighbour(identity);
    }

    private static MeshLimiter.Load load(final JsonObject o) {
        final MeshLimiter.Load load = MeshLimiter.Load.of(Vectors.str(o, "load"));
        assertNotNull(load, "a known load name");
        return load;
    }

    private static Frame.Header envelope(final JsonObject e) {
        final Frame.Header h = new Frame.Header();
        h.type = Vectors.i(e, "type");
        h.flags = Vectors.i(e, "flags");
        h.messageId = Vectors.hex(e, "message_id_hex");
        h.expirySeconds = Vectors.l(e, "expiry_seconds");
        h.hopLimit = Vectors.i(e, "hop_limit");
        return h;
    }

    @Test
    void registerValuesMatchTheGeneratedConstants() {
        final JsonObject register = Vectors.obj(Vectors.load(FILE).get("register"));
        assertEquals(LumosConstants.MESH_RELAY_WINDOW_SEC_DEFAULT, Vectors.i(register, "window_sec"));
        assertEquals(LumosConstants.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_DEFAULT, Vectors.i(register, "per_neighbour"));
        assertEquals(LumosConstants.MESH_RELAY_TOTAL_PER_WINDOW_DEFAULT, Vectors.i(register, "total"));
        assertEquals(LumosConstants.MESH_RELAY_CONSTRAINED_PCT_DEFAULT, Vectors.i(register, "constrained_pct"));
        assertEquals(LumosConstants.MESH_RELAY_NEIGHBOUR_TABLE_DEFAULT, Vectors.i(register, "table"));
        assertEquals(1, MeshLimiter.window(LumosConstants.MESH_RELAY_WINDOW_SEC_DEFAULT));
        assertEquals(0, MeshLimiter.window(-1));
    }

    @Test
    void committedTimelinesMatch() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "timelines").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "timelines")) {
            final JsonObject tl = Vectors.obj(e);
            final String name = Vectors.str(tl, "name");
            final MeshLimiter limiter = new MeshLimiter(
                    Vectors.i(tl, "per_neighbour"),
                    Vectors.i(tl, "total"),
                    Vectors.i(tl, "constrained_pct"),
                    Vectors.i(tl, "table"));
            int step = 0;
            for (final JsonElement se : Vectors.arr(tl, "steps")) {
                step++;
                final JsonObject s = Vectors.obj(se);
                final ByteBuffer n = neighbour(Vectors.i(s, "neighbour"));
                final MeshLimiter.Outcome got = limiter.step(n, Vectors.l(s, "now_sec"), load(s));
                final String at = name + ", step " + step;
                assertEquals(Vectors.str(s, "expect"), got.wire(), at);
                assertEquals(Vectors.i(s, "expect_total"), limiter.total(), at + ": total");
                assertEquals(Vectors.i(s, "expect_neighbour_count"), limiter.countOf(n), at + ": count");
                assertEquals(Vectors.i(s, "expect_neighbours"), limiter.neighbours(), at + ": neighbours");
                assertEquals(Vectors.i(s, "expect_count_of_neighbour_1"), limiter.countOf(neighbour(1)), at + ": one");
            }
        }
    }

    @Test
    void committedComposedStepsMatch() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "composed").isEmpty(), "an empty section proves nothing");
        final MeshLimiter limiter = new MeshLimiter(1, 10, 50, 8);
        for (final JsonElement e : Vectors.arr(root, "composed")) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final MeshRelay.Mine mine = new MeshRelay.Mine(Vectors.b(c, "mine"), false);
            final boolean seen = Vectors.b(c, "seen");
            final MeshRelay.View view = new MeshRelay.View() {
                @Override
                public boolean neighbourBlocked() {
                    return false;
                }

                @Override
                public MeshRelay.Mine mine(final byte[] tag) {
                    return mine;
                }

                @Override
                public boolean seen(final ByteBuffer key) {
                    return seen;
                }
            };
            final MeshRelay.Decision d = MeshLimiter.relayStep(
                    envelope(Vectors.obj(c.get("envelope"))),
                    Vectors.hex(c, "payload_hex"),
                    Vectors.l(c, "now_sec"),
                    view,
                    limiter,
                    neighbour(Vectors.i(c, "neighbour")),
                    load(c));
            assertEquals(Vectors.str(c, "expect_verdict"), d.verdict().wire(), name);
            assertEquals(Vectors.i(c, "expect_forward_hops"), d.forwardHops(), name + ": hops");
            assertEquals(Vectors.i(c, "expect_total"), limiter.total(), name + ": total");
        }
    }
}

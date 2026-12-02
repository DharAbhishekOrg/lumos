/*
 * Lumos - android-app/protocol-conformance / The mesh relay family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, TRS-TST-001
 * ADRs: ADR-017, ADR-004
 * Threading: test-only
 * Notes: The tag and ack derivations (both sides of each pair reach one
 * secret), the first envelope, and every relay verdict from the committed
 * transport/mesh_relay.json.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.transport.MeshRelay;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import org.junit.jupiter.api.Test;

/** Holds the Java mesh relay rules to the committed golden vectors. */
public class MeshRelayConformanceTest {

    private static final String FILE = "test-vectors/transport/mesh_relay.json";
    private static final int SECRET_BYTES = 32;

    @Test
    void committedDerivationsMatch() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "derivations").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "derivations")) {
            final JsonObject d = Vectors.obj(e);
            final String name = Vectors.str(d, "name");
            final byte[] a = Vectors.hex(d, "testonly_private_a_hex");
            final byte[] b = Vectors.hex(d, "testonly_private_b_hex");
            final byte[] ab = LumosCrypto.x25519(a, LumosCrypto.x25519PublicFromPrivate(b));
            final byte[] ba = LumosCrypto.x25519(b, LumosCrypto.x25519PublicFromPrivate(a));
            assertArrayEquals(Vectors.hex(d, "pair_secret_hex"), ab, name + ": pair secret");
            assertArrayEquals(ab, ba, name + ": both sides");
            final long window = Vectors.l(d, "window");
            assertEquals(window, MeshRelay.window(Vectors.l(d, "unix_sec")), name + ": window");
            assertArrayEquals(Vectors.hex(d, "tag_hex"), MeshRelay.tag(ab, window), name + ": tag");
            assertArrayEquals(
                    Vectors.hex(d, "previous_tag_hex"), MeshRelay.tag(ab, window - 1), name + ": previous tag");
            final byte[] ack = MeshRelay.ackSecret(ab, Vectors.hex(d, "message_id_hex"));
            assertArrayEquals(Vectors.hex(d, "ack_secret_hex"), ack, name + ": ack secret");
            assertArrayEquals(Vectors.hex(d, "commitment_hex"), MeshRelay.commitment(ack), name + ": commitment");
        }
        assertTrue(Vectors.b(Vectors.obj(root.get("zero_secret")), "refused"));
        assertThrows(GeneralSecurityException.class, () -> MeshRelay.tag(new byte[SECRET_BYTES], 1));
        assertThrows(GeneralSecurityException.class, () -> MeshRelay.ackSecret(new byte[SECRET_BYTES], new byte[16]));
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

    private static void assertSameHeader(final Frame.Header want, final Frame.Header got) {
        assertEquals(want.type, got.type, "type");
        assertEquals(want.flags, got.flags, "flags");
        assertArrayEquals(want.messageId, got.messageId, "message id");
        assertArrayEquals(new byte[16], got.sessionId, "no session id of its own");
        assertEquals(0, got.sequence, "no sequence of its own");
        assertEquals(want.expirySeconds, got.expirySeconds, "expiry");
        assertEquals(want.hopLimit, got.hopLimit, "hops left");
    }

    @Test
    void committedFirstEnvelopeAndRelayVerdictsMatch() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        final JsonObject first = Vectors.obj(root.get("first_envelope"));
        final Frame original = Frame.decode(Vectors.hex(first, "original_hex"));
        assertSameHeader(envelope(Vectors.obj(first.get("envelope"))), MeshRelay.wrap(original.header()));
        assertEquals(Vectors.l(first, "expect_expiry"), MeshRelay.expiry(Vectors.l(first, "expiry_for_now_sec")));

        assertFalse(Vectors.arr(root, "relay").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "relay")) {
            final JsonObject c = Vectors.obj(e);
            final byte[] payload =
                    c.has("payload_zeros") ? new byte[Vectors.i(c, "payload_zeros")] : Vectors.hex(c, "payload_hex");
            final boolean neighbourBlocked = Vectors.b(c, "neighbour_blocked");
            final MeshRelay.Mine mine = new MeshRelay.Mine(Vectors.b(c, "mine"), Vectors.b(c, "mine_blocked"));
            final boolean seen = Vectors.b(c, "seen");
            final MeshRelay.View view = new MeshRelay.View() {
                @Override
                public boolean neighbourBlocked() {
                    return neighbourBlocked;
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
            final MeshRelay.Decision d =
                    MeshRelay.check(envelope(Vectors.obj(c.get("envelope"))), payload, Vectors.l(c, "now_sec"), view);
            final String name = Vectors.str(c, "name");
            assertEquals(Vectors.str(c, "expect_verdict"), d.verdict().wire(), name);
            assertEquals(Vectors.i(c, "expect_forward_hops"), d.forwardHops(), name + ": hops");
        }
    }
}

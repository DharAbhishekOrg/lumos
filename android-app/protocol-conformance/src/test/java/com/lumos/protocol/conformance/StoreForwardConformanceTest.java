/*
 * Lumos - android-app/protocol-conformance / The store-and-forward family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, TRS-TST-001
 * ADRs: ADR-017, ADR-004
 * Threading: test-only
 * Notes: The register values against this build's constants, the class-49
 * codec and its malformed shapes, the hold window, every holder timeline step
 * for step (outcome and counts after each step), and the recipient's receipt
 * from the committed transport/store_forward.json.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.transport.HeldStore;
import com.lumos.protocol.transport.MeshLimiter;
import com.lumos.protocol.transport.MeshRelay;
import com.lumos.protocol.transport.StoreForward;
import com.lumos.protocol.wire.Frame;
import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Holds the Java store-and-forward to the committed golden vectors. */
public class StoreForwardConformanceTest {

    private static final String FILE = "test-vectors/transport/store_forward.json";
    private static final int CONSTRAINED_PCT = 50;
    private static final int TABLE = 8;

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

    private static void assertSameHeader(final Frame.Header want, final Frame.Header got, final String at) {
        assertEquals(want.type, got.type, at + ": type");
        assertEquals(want.flags, got.flags, at + ": flags");
        assertArrayEquals(want.messageId, got.messageId, at + ": message id");
        assertArrayEquals(new byte[16], got.sessionId, at + ": no session id of its own");
        assertEquals(0, got.sequence, at + ": no sequence of its own");
        assertEquals(want.expirySeconds, got.expirySeconds, at + ": expiry");
        assertEquals(want.hopLimit, got.hopLimit, at + ": hop byte");
    }

    private static MeshRelay.View view(
            final boolean neighbourBlocked, final boolean mine, final boolean mineBlocked, final boolean seen) {
        return new MeshRelay.View() {
            @Override
            public boolean neighbourBlocked() {
                return neighbourBlocked;
            }

            @Override
            public MeshRelay.Mine mine(final byte[] tag) {
                return new MeshRelay.Mine(mine, mineBlocked);
            }

            @Override
            public boolean seen(final ByteBuffer key) {
                return seen;
            }
        };
    }

    @Test
    void registerValuesAndCodecMatch() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        final JsonObject register = Vectors.obj(root.get("register"));
        assertEquals(LumosConstants.STORE_FORWARD_TTL_SEC_DEFAULT, Vectors.i(register, "ttl_sec"));
        assertEquals(LumosConstants.STORE_FORWARD_QUOTA_ENVELOPES, Vectors.i(register, "quota_envelopes"));
        assertEquals(LumosConstants.STORE_FORWARD_QUOTA_BYTES, Vectors.i(register, "quota_bytes"));
        assertEquals(LumosConstants.STORE_FORWARD_TAGS_MAX_DEFAULT, Vectors.i(register, "tags_max"));
        assertEquals(LumosConstants.STORE_FORWARD_LAYOUT_KIND_HOLD, Vectors.i(register, "kind_hold"));
        assertEquals(LumosConstants.STORE_FORWARD_LAYOUT_KIND_ACK, Vectors.i(register, "kind_ack"));
        assertEquals(StoreForward.ACK_LEN, Vectors.i(register, "ack_total_len"));
        assertEquals(StoreForward.HOLD_HOP_FRESH, Vectors.i(register, "hold_hop_fresh"));
        assertEquals(StoreForward.HOLD_HOP_RELEASED, Vectors.i(register, "hold_hop_released"));
        assertNotNull(new HeldStore(), "the register is inside its own bounds");

        final JsonObject c = Vectors.obj(root.get("codec"));
        final byte[] encoded = Vectors.hex(c, "original_hex");
        final Frame.Header original = Frame.decode(encoded).header();
        final byte[] id = Vectors.hex(c, "message_id_hex");
        final byte[] secret = MeshRelay.ackSecret(Vectors.hex(c, "pair_secret_hex"), id);
        assertArrayEquals(Vectors.hex(c, "ack_secret_hex"), secret, "ack secret");
        final byte[] commitment = MeshRelay.commitment(secret);
        assertArrayEquals(Vectors.hex(c, "commitment_hex"), commitment, "commitment");
        final byte[] hold = StoreForward.holdPayload(commitment, encoded);
        assertArrayEquals(Vectors.hex(c, "hold_payload_hex"), hold, "hold payload");
        assertSameHeader(
                envelope(Vectors.obj(c.get("hold_envelope"))), StoreForward.holdWrap(original), "hold envelope");
        final StoreForward.Hold decodedHold = StoreForward.decodeHold(hold);
        assertNotNull(decodedHold);
        assertArrayEquals(commitment, decodedHold.commitment());
        assertArrayEquals(encoded, decodedHold.original());
        final byte[] ack = StoreForward.ackPayload(id, secret);
        assertArrayEquals(Vectors.hex(c, "ack_payload_hex"), ack, "ack payload");
        assertSameHeader(envelope(Vectors.obj(c.get("ack_envelope"))), StoreForward.ackWrap(id), "ack envelope");
        final StoreForward.Ack decodedAck = StoreForward.decodeAck(ack);
        assertNotNull(decodedAck);
        assertArrayEquals(id, decodedAck.messageId());
        assertArrayEquals(secret, decodedAck.ackSecret());
        StoreForward.holdPayload(commitment, new byte[Vectors.i(c, "hold_allowed_for_original_len")]);
        assertThrows(
                IllegalArgumentException.class,
                () -> StoreForward.holdPayload(commitment, new byte[Vectors.i(c, "hold_refused_for_original_len")]));
        assertFalse(Vectors.arr(c, "malformed").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(c, "malformed")) {
            final JsonObject m = Vectors.obj(e);
            final String name = Vectors.str(m, "name");
            final byte[] payload = Vectors.hex(m, "payload_hex");
            assertEquals(Vectors.i(m, "expect_kind"), StoreForward.kind(payload), name + ": kind");
            assertEquals(
                    Vectors.b(m, "expect_hold_decodes"), StoreForward.decodeHold(payload) != null, name + ": hold");
            assertEquals(Vectors.b(m, "expect_ack_decodes"), StoreForward.decodeAck(payload) != null, name + ": ack");
        }
        assertFalse(Vectors.arr(root, "window").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "window")) {
            final JsonObject w = Vectors.obj(e);
            assertEquals(
                    Vectors.l(w, "expect_deadline"),
                    StoreForward.holdDeadline(Vectors.l(w, "expiry_seconds"), Vectors.l(w, "ttl_sec")));
        }
    }

    @Test
    void committedHolderTimelinesMatch() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "holder_timelines").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "holder_timelines")) {
            final JsonObject tl = Vectors.obj(e);
            final String name = Vectors.str(tl, "name");
            final HeldStore store = new HeldStore(
                    Vectors.i(tl, "envelopes"),
                    Vectors.i(tl, "bytes"),
                    Vectors.l(tl, "ttl_sec"),
                    Vectors.i(tl, "tags"));
            final MeshLimiter limiter = new MeshLimiter(
                    Vectors.i(tl, "limiter_per_neighbour"), Vectors.i(tl, "limiter_total"), CONSTRAINED_PCT, TABLE);
            int step = 0;
            for (final JsonElement se : Vectors.arr(tl, "steps")) {
                step++;
                final JsonObject s = Vectors.obj(se);
                final String at = name + ", step " + step;
                final long now = Vectors.l(s, "now_sec");
                String got = null;
                int swept = 0;
                List<HeldStore.HeldEnvelope> offered = List.of();
                switch (Vectors.str(s, "op")) {
                    case "hold" ->
                        got = store.hold(
                                        envelope(Vectors.obj(s.get("envelope"))),
                                        Vectors.hex(s, "payload_hex"),
                                        now,
                                        view(
                                                Vectors.b(s, "neighbour_blocked"),
                                                Vectors.b(s, "mine"),
                                                Vectors.b(s, "mine_blocked"),
                                                Vectors.b(s, "seen")),
                                        neighbour(Vectors.i(s, "neighbour")),
                                        load(s))
                                .verdict()
                                .wire();
                    case "ack" ->
                        got = store.ack(Vectors.hex(s, "message_id_hex"), Vectors.hex(s, "ack_secret_hex"), now)
                                .wire();
                    case "sweep" -> swept = store.sweep(now);
                    case "offer" -> offered = store.offer(now, limiter, load(s));
                    default -> throw new AssertionError(at + ": unknown op");
                }
                assertEquals(Vectors.str(s, "expect"), got, at);
                assertEquals(Vectors.i(s, "expect_swept"), swept, at + ": swept");
                final var ids = Vectors.arr(s, "expect_offered_message_ids_hex");
                assertEquals(ids.size(), offered.size(), at + ": offered");
                for (int j = 0; j < ids.size(); j++) {
                    assertEquals(StoreForward.HOLD_HOP_RELEASED, offered.get(j).header().hopLimit, at + ": released");
                    assertEquals(
                            ids.get(j).getAsString(),
                            Vectors.toHex(offered.get(j).header().messageId),
                            at + ": offer " + j);
                }
                assertEquals(Vectors.i(s, "expect_envelopes"), store.envelopes(), at + ": envelopes");
                assertEquals(Vectors.i(s, "expect_bytes"), store.bytes(), at + ": bytes");
                assertEquals(Vectors.i(s, "expect_tags"), store.tags(), at + ": tags");
                assertEquals(Vectors.i(s, "expect_limiter_total"), limiter.total(), at + ": limiter total");
            }
        }
    }

    @Test
    void committedRecipientReceiptsMatch() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "recipient").isEmpty(), "an empty section proves nothing");
        for (final JsonElement e : Vectors.arr(root, "recipient")) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final String secretHex = Vectors.str(c, "pair_secret_hex");
            final boolean mine = secretHex != null;
            final byte[] secret = mine ? Vectors.hexToBytes(secretHex) : null;
            final byte[] payload =
                    c.has("payload_zeros") ? new byte[Vectors.i(c, "payload_zeros")] : Vectors.hex(c, "payload_hex");
            final StoreForward.Receipt r = StoreForward.receive(
                    envelope(Vectors.obj(c.get("envelope"))),
                    payload,
                    Vectors.l(c, "now_sec"),
                    view(Vectors.b(c, "neighbour_blocked"), mine, Vectors.b(c, "mine_blocked"), Vectors.b(c, "seen")),
                    tag -> secret);
            assertEquals(
                    Vectors.str(c, "expect_verdict"), r.decision().verdict().wire(), name);
            if (r.decision().verdict() != StoreForward.Verdict.DELIVER) {
                assertNull(r.ack(), name + ": only a delivery acks");
                continue;
            }
            assertNotNull(r.ack(), name + ": the ack");
            assertArrayEquals(
                    Vectors.hex(c, "expect_original_hex"), r.decision().encoded(), name + ": original");
            assertArrayEquals(Vectors.hex(c, "expect_ack_hex"), r.ack().payload(), name + ": ack");
            assertSameHeader(
                    envelope(Vectors.obj(c.get("expect_ack_envelope"))), r.ack().header(), name + ": ack envelope");
        }
    }
}

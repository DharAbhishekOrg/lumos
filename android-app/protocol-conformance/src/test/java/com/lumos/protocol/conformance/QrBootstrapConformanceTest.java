/*
 * Lumos - android-app/protocol-conformance / Java conformance to the meet-by-code QR vectors.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
 * ADRs: ADR-019
 * Threading: test-only
 * Notes: WP-06 S11a (CR-018). Every codec case encodes to its bytes and
 * decodes back; every decode case gives its result; every scan case gives its
 * expiry verdict; every token timeline replays through a fresh QrTokenBook.
 * The Go reference and Swift replay the same file.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.QrTokenBook;
import org.junit.jupiter.api.Test;

final class QrBootstrapConformanceTest {

    private static final String FILE = "test-vectors/transport/qr_bootstrap.json";

    @Test
    void everyCodecCaseEncodesToItsBytesAndBack() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(QrBootstrap.PAYLOAD_LEN, Vectors.i(root, "payload_len"));
        assertEquals(LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT, Vectors.i(root, "clock_skew_sec"));
        assertFalse(Vectors.arr(root, "codec").isEmpty());
        for (final JsonElement e : Vectors.arr(root, "codec")) {
            final JsonObject c = Vectors.obj(e);
            final JsonObject f = Vectors.obj(c.get("fields"));
            final QrBootstrap.Meet meet = new QrBootstrap.Meet(
                    Vectors.hex(f, "eid_hex"),
                    Vectors.hex(f, "token_hex"),
                    f.get("expires_at").getAsBigInteger().longValue());
            final String name = Vectors.str(c, "name");
            final byte[] payload = Vectors.hex(c, "payload_hex");
            assertArrayEquals(payload, QrBootstrap.encode(meet), name + ": encode");
            final QrBootstrap.Decoded back = QrBootstrap.decode(payload);
            assertEquals(QrBootstrap.Result.OK, back.result(), name + ": decode");
            assertEquals(meet, back.meet(), name + ": fields");
        }
    }

    @Test
    void everyDecodeCaseGivesItsResult() {
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "decode")) {
            final JsonObject c = Vectors.obj(e);
            final QrBootstrap.Decoded got = QrBootstrap.decode(Vectors.hex(c, "payload_hex"));
            assertEquals(Vectors.str(c, "expected"), got.result().code(), Vectors.str(c, "name"));
            if (got.result() != QrBootstrap.Result.OK) {
                assertNull(got.meet(), Vectors.str(c, "name") + ": no payload unless ok");
            }
        }
    }

    @Test
    void everyScanCaseGivesItsExpiryVerdict() {
        final byte[] eid = new byte[Hello.EID_LEN];
        final byte[] token = new byte[QrBootstrap.TOKEN_LEN];
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "scan")) {
            final JsonObject c = Vectors.obj(e);
            final QrBootstrap.Meet meet = new QrBootstrap.Meet(eid, token, Vectors.l(c, "expires_at"));
            assertEquals(
                    Vectors.b(c, "expired"),
                    QrBootstrap.expired(meet, Vectors.l(c, "now_sec")),
                    Vectors.str(c, "name"));
        }
    }

    @Test
    void everyTokenTimelineReplays() {
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "tokens")) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final QrTokenBook book = new QrTokenBook(Vectors.l(c, "ttl_sec"));
            int step = 0;
            for (final JsonElement s : Vectors.arr(c, "steps")) {
                final JsonObject st = Vectors.obj(s);
                final long now = st.has("now_sec") ? Vectors.l(st, "now_sec") : 0;
                final byte[] token = st.has("token_hex") ? Vectors.hex(st, "token_hex") : new byte[0];
                switch (Vectors.str(st, "op")) {
                    case "show" ->
                        assertEquals(
                                Vectors.l(st, "expected_expires_at"), book.show(token, now), name + " step " + step);
                    case "accept" ->
                        assertEquals(Vectors.b(st, "expected"), book.accept(token, now), name + " step " + step);
                    case "clear" -> book.clear();
                    default -> throw new AssertionError(name + ": unknown op");
                }
                step++;
            }
        }
    }
}

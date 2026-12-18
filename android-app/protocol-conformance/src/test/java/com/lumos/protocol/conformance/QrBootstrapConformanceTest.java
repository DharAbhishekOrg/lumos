/*
 * Lumos - android-app/protocol-conformance / Java conformance to the meet-by-code QR vectors.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
 * ADRs: ADR-019
 * Threading: test-only
 * Notes: WP-06 S11a. Every codec case encodes to its text and decodes back;
 * every decode case gives its result; every token timeline replays through a
 * fresh QrTokenBook. The Go reference and Swift replay the same file.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.QrTokenBook;
import org.junit.jupiter.api.Test;

final class QrBootstrapConformanceTest {

    private static final String FILE = "test-vectors/transport/qr_bootstrap.json";

    @Test
    void everyCodecCaseEncodesToItsTextAndBack() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(QrBootstrap.PREFIX, Vectors.str(root, "prefix"));
        assertEquals(QrBootstrap.PAYLOAD_LEN, Vectors.i(root, "payload_len"));
        assertFalse(Vectors.arr(root, "codec").isEmpty());
        for (final JsonElement e : Vectors.arr(root, "codec")) {
            final JsonObject c = Vectors.obj(e);
            final JsonObject f = Vectors.obj(c.get("fields"));
            final QrBootstrap.Meet meet = new QrBootstrap.Meet(
                    Vectors.hex(f, "eid_hex"), Vectors.hex(f, "token_hex"), Vectors.l(f, "expires_at"));
            final String name = Vectors.str(c, "name");
            assertEquals(Vectors.str(c, "text"), QrBootstrap.encode(meet), name + ": encode");
            final QrBootstrap.Decoded back = QrBootstrap.decode(Vectors.str(c, "text"));
            assertEquals(QrBootstrap.Result.OK, back.result(), name + ": decode");
            assertEquals(meet, back.meet(), name + ": fields");
        }
    }

    @Test
    void everyDecodeCaseGivesItsResult() {
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "decode")) {
            final JsonObject c = Vectors.obj(e);
            final QrBootstrap.Decoded got = QrBootstrap.decode(Vectors.str(c, "text"));
            assertEquals(Vectors.str(c, "expected"), got.result().code(), Vectors.str(c, "name"));
            if (got.result() != QrBootstrap.Result.OK) {
                assertNull(got.meet(), Vectors.str(c, "name") + ": no payload unless ok");
            }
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

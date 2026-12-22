/*
 * Lumos - android-app/protocol-conformance / Java conformance to the QR segment vectors.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-TST-001
 * ADRs: ADR-019
 * Threading: test-only
 * Notes: WP-06 S11c. Every ok case reads to its bytes exactly; every refused
 * case reads to nothing. The Go reference and Swift replay the same file.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrSegments;
import org.junit.jupiter.api.Test;

final class QrSegmentsConformanceTest {

    private static final String FILE = "test-vectors/transport/qr_segments.json";

    @Test
    void everyCaseReadsToItsBytesOrIsRefused() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT, Vectors.i(root, "max_bytes"));
        int oks = 0;
        int refusals = 0;
        for (final JsonElement e : Vectors.arr(root, "cases")) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final byte[] got = QrSegments.read(Vectors.hex(c, "codewords_hex"), Vectors.i(c, "version"));
            if ("ok".equals(Vectors.str(c, "expected"))) {
                oks++;
                assertArrayEquals(Vectors.hex(c, "bytes_hex"), got, name);
            } else {
                refusals++;
                assertEquals(0, got.length, name + ": refused");
            }
        }
        assertTrue(oks >= 14 && refusals >= 18, "an emptied family proves nothing");
    }
}

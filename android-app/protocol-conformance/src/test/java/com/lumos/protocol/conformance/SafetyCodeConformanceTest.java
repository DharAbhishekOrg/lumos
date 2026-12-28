/*
 * Lumos - android-app/protocol-conformance / Java conformance to the safety-code vectors (CR-020).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-TST-001
 * ADRs: ADR-005, ADR-019
 * Threading: test
 * Notes: WP-06 S11d2a. Every codec case gives its digest, tag and bytes and
 * decodes back; every decode case gives its result; every check case gives
 * its verdict from the phone's own two keys. The Go reference wrote the
 * cases; Swift replays the same file.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.SafetyCode;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.Locale;
import org.junit.jupiter.api.Test;

final class SafetyCodeConformanceTest {

    private static final String FILE = "test-vectors/transport/safety_code.json";

    @Test
    void everyCodecCaseGivesItsDigestTagAndBytesAndBack() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(SafetyCode.PAYLOAD_LEN, Vectors.i(root, "payload_len"));
        assertEquals(LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT, Vectors.i(root, "clock_skew_sec"));
        assertEquals(LumosConstants.SAFETY_CODE_TAG_INFO_VALUE, Vectors.str(root, "tag_info"));
        assertFalse(Vectors.arr(root, "codec").isEmpty());
        for (final JsonElement e : Vectors.arr(root, "codec")) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final byte[] combined = SafetyNumber.combined(
                    Vectors.hex(c, "identity_a_ed_pub_hex"), Vectors.hex(c, "identity_b_ed_pub_hex"));
            assertArrayEquals(Vectors.hex(c, "combined_hex"), combined, name);
            final SafetyCode code = SafetyCode.make(combined, Vectors.hex(c, "nonce_hex"), Vectors.l(c, "expires_at"));
            assertArrayEquals(Vectors.hex(c, "tag_hex"), code.tagBytes(), name);
            assertArrayEquals(Vectors.hex(c, "payload_hex"), code.encode(), name);
            final SafetyCode.Decoded back = SafetyCode.decode(Vectors.hex(c, "payload_hex"));
            assertEquals(QrBootstrap.Result.OK, back.result(), name);
            assertArrayEquals(code.nonce(), back.code().nonce(), name);
            assertArrayEquals(code.tagBytes(), back.code().tagBytes(), name);
            assertEquals(code.expiresAt(), back.code().expiresAt(), name);
        }
    }

    @Test
    void everyDecodeCaseGivesItsResult() {
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "decode")) {
            final JsonObject c = Vectors.obj(e);
            final SafetyCode.Decoded got = SafetyCode.decode(Vectors.hex(c, "payload_hex"));
            assertEquals(Vectors.str(c, "expected"), got.result().code(), Vectors.str(c, "name"));
            if (got.result() != QrBootstrap.Result.OK) {
                assertNull(got.code(), Vectors.str(c, "name"));
            }
        }
    }

    @Test
    void everyCheckCaseGivesItsVerdictFromThePhonesOwnKeys() {
        for (final JsonElement e : Vectors.arr(Vectors.load(FILE), "check")) {
            final JsonObject c = Vectors.obj(e);
            final SafetyCode.Decoded got = SafetyCode.decode(Vectors.hex(c, "payload_hex"));
            assertEquals(QrBootstrap.Result.OK, got.result(), Vectors.str(c, "name"));
            final byte[] combined = SafetyNumber.combined(
                    Vectors.hex(c, "own_identity_ed_pub_hex"), Vectors.hex(c, "peer_identity_ed_pub_hex"));
            assertEquals(
                    Vectors.str(c, "expected"),
                    got.code().check(combined, Vectors.l(c, "now_sec")).name().toLowerCase(Locale.ROOT),
                    Vectors.str(c, "name"));
        }
    }
}

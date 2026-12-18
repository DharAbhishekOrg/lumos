/*
 * Lumos - android-app/protocol-java / The meet-by-code QR: what the code carries, as text.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-002
 * Threading: any (stateless)
 * Notes: WP-06 S11a, the Java twin of the Go qr package, decision for
 * decision (ADR-019 decisions 2 and 3). A code is a pointer, never an
 * identity: version, kind, the current rotating EID, a fresh one-use token
 * and an absolute expiry in Unix seconds - 34 bytes, written as "LUMOS:" then
 * base64url without padding. Decoding accepts exactly that shape and nothing
 * else: the text must re-encode to itself, so a lenient decoder cannot accept
 * a text the Go reference refuses. Replayed against
 * test-vectors/transport/qr_bootstrap.json; QrTokenBook is the shown phone's
 * one-use token.
 */

package com.lumos.protocol.qr;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** The meet-by-code QR codec. */
public final class QrBootstrap {

    /** The only payload version this build writes and reads. */
    public static final byte VERSION = 1;
    /** The meet-by-code kind (venue codes are WP-08's). */
    public static final byte KIND_MEET = 1;
    /** Every Lumos QR text starts with this. */
    public static final String PREFIX = "LUMOS:";
    /** The rendezvous token width (QR_TOKEN_BYTES). */
    public static final int TOKEN_LEN = LumosConstants.QR_TOKEN_BYTES_DEFAULT;
    /** Version, kind, EID, token and a 4-byte expiry. */
    public static final int PAYLOAD_LEN = 2 + Hello.EID_LEN + TOKEN_LEN + Integer.BYTES;

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /** What decoding made of a text; code() is the vectors' word for it. */
    public enum Result {
        /** A well-formed meet-by-code payload of this version. */
        OK("ok"),
        /** Anything that is not exactly the prefix and the base64url of PAYLOAD_LEN bytes. */
        MALFORMED("malformed"),
        /** A well-shaped payload of another version. */
        UNSUPPORTED_VERSION("unsupported_version"),
        /** A well-shaped payload of another kind (a venue code, say). */
        UNSUPPORTED_KIND("unsupported_kind");

        private final String code;

        Result(final String code) {
            this.code = code;
        }

        /** @return the stable word the vectors use */
        public String code() {
            return code;
        }
    }

    /**
     * What a meet-by-code QR carries.
     *
     * @param eid the shown phone's current rotating EID
     * @param token the fresh one-use token
     * @param expiresAt the expiry, Unix seconds (an unsigned 32-bit value)
     */
    public record Meet(byte[] eid, byte[] token, long expiresAt) {

        /**
         * Copies the arrays and checks the widths.
         *
         * @param eid the shown phone's current rotating EID
         * @param token the fresh one-use token
         * @param expiresAt the expiry, Unix seconds
         */
        public Meet {
            if (eid.length != Hello.EID_LEN
                    || token.length != TOKEN_LEN
                    || expiresAt < 0
                    || expiresAt > Integer.toUnsignedLong(-1)) {
                throw new IllegalArgumentException("not a meet-by-code payload");
            }
            eid = eid.clone();
            token = token.clone();
        }

        @Override
        public byte[] eid() {
            return eid.clone();
        }

        @Override
        public byte[] token() {
            return token.clone();
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof Meet m
                    && Arrays.equals(eid, m.eid)
                    && Arrays.equals(token, m.token)
                    && expiresAt == m.expiresAt;
        }

        @Override
        public int hashCode() {
            return 31 * (31 * Arrays.hashCode(eid) + Arrays.hashCode(token)) + Long.hashCode(expiresAt);
        }

        @Override
        public String toString() {
            return "Meet[expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * A decoded text: the result, and the payload only when it is OK.
     *
     * @param result what the text was
     * @param meet the payload, or null unless OK
     */
    public record Decoded(Result result, Meet meet) {}

    private QrBootstrap() {}

    /**
     * @param meet the payload
     * @return the QR text
     */
    public static String encode(final Meet meet) {
        final ByteBuffer b = ByteBuffer.allocate(PAYLOAD_LEN);
        b.put(VERSION).put(KIND_MEET).put(meet.eid()).put(meet.token()).putInt((int) meet.expiresAt());
        return PREFIX + ENCODER.encodeToString(b.array());
    }

    /**
     * @param text a scanned text
     * @return what it is; a payload only when OK
     */
    public static Decoded decode(final String text) {
        if (text == null || !text.startsWith(PREFIX)) {
            return new Decoded(Result.MALFORMED, null);
        }
        final String body = text.substring(PREFIX.length());
        final byte[] b;
        try {
            b = DECODER.decode(body.getBytes(StandardCharsets.US_ASCII));
        } catch (final IllegalArgumentException notBase64Url) {
            return new Decoded(Result.MALFORMED, null);
        }
        // One text per code: it must be exactly what encoding writes (no padding, no stray bits).
        if (b.length != PAYLOAD_LEN || !ENCODER.encodeToString(b).equals(body)) {
            return new Decoded(Result.MALFORMED, null);
        }
        if (b[0] != VERSION) {
            return new Decoded(Result.UNSUPPORTED_VERSION, null);
        }
        if (b[1] != KIND_MEET) {
            return new Decoded(Result.UNSUPPORTED_KIND, null);
        }
        final ByteBuffer in = ByteBuffer.wrap(b, 2, PAYLOAD_LEN - 2);
        final byte[] eid = new byte[Hello.EID_LEN];
        final byte[] token = new byte[TOKEN_LEN];
        in.get(eid).get(token);
        return new Decoded(Result.OK, new Meet(eid, token, Integer.toUnsignedLong(in.getInt())));
    }
}

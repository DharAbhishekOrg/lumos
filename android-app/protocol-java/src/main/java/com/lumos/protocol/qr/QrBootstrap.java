/*
 * Lumos - android-app/protocol-java / The meet-by-code QR payload (CR-018).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-002
 * Threading: any (stateless)
 * Notes: WP-06 S11a, the Java twin of the Go qr package, exactly as CR-018
 * (accepted 2026-12-18) lays it out: version (1), kind (1 = meet by code; 2
 * reserved for the safety-code scan and refused like any other), the shower's
 * current rotating EID (12), a fresh one-use token (QR_TOKEN_BYTES) and the
 * expiry, absolute Unix seconds, 8 bytes big-endian - 38 bytes, carried in the
 * QR as binary with no text wrapper. Decoding checks length, then version,
 * then kind, before anything connects; the scanner refuses a code when now >
 * expiry + MESH_CLOCK_SKEW_SEC. No lasting identifier is ever in it
 * (SRS-NFR-PRI-002). Replayed against test-vectors/transport/qr_bootstrap.json;
 * QrTokenBook is the shown phone's one-use token.
 */

package com.lumos.protocol.qr;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** The meet-by-code QR codec. */
public final class QrBootstrap {

    /** The only payload version this build writes and reads. */
    public static final byte VERSION = 1;
    /** The meet-by-code kind (CR-018; 2 is reserved for the safety-code scan). */
    public static final byte KIND_MEET = 1;
    /** The rendezvous token width (QR_TOKEN_BYTES). */
    public static final int TOKEN_LEN = LumosConstants.QR_TOKEN_BYTES_DEFAULT;
    /** Version, kind, EID, token and an 8-byte expiry (38). */
    public static final int PAYLOAD_LEN = 2 + Hello.EID_LEN + TOKEN_LEN + Long.BYTES;

    /** What decoding made of the scanned bytes; code() is the vectors' word for it. */
    public enum Result {
        /** A well-formed meet-by-code payload of this version. */
        OK("ok"),
        /** Any payload that is not exactly PAYLOAD_LEN bytes. */
        WRONG_LENGTH("wrong_length"),
        /** A payload of another version. */
        UNSUPPORTED_VERSION("unsupported_version"),
        /** A payload of another kind (the reserved safety-code scan, say). */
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
     * @param expiresAt the expiry, Unix seconds, read as an unsigned 64-bit value
     */
    public record Meet(byte[] eid, byte[] token, long expiresAt) {

        /**
         * Copies the arrays and checks the widths.
         *
         * @param eid the shown phone's current rotating EID
         * @param token the fresh one-use token
         * @param expiresAt the expiry, Unix seconds (unsigned)
         */
        public Meet {
            if (eid.length != Hello.EID_LEN || token.length != TOKEN_LEN) {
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
            return "Meet[expiresAt=" + Long.toUnsignedString(expiresAt) + "]";
        }
    }

    /**
     * Decoded bytes: the result, and the payload only when it is OK.
     *
     * @param result what the bytes were
     * @param meet the payload, or null unless OK
     */
    public record Decoded(Result result, Meet meet) {}

    private QrBootstrap() {}

    /**
     * @param meet the payload
     * @return the 38 bytes the QR carries
     */
    public static byte[] encode(final Meet meet) {
        return ByteBuffer.allocate(PAYLOAD_LEN)
                .put(VERSION)
                .put(KIND_MEET)
                .put(meet.eid())
                .put(meet.token())
                .putLong(meet.expiresAt())
                .array();
    }

    /**
     * @param b the scanned bytes
     * @return what they are; a payload only when OK
     */
    public static Decoded decode(final byte[] b) {
        if (b == null || b.length != PAYLOAD_LEN) {
            return new Decoded(Result.WRONG_LENGTH, null);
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
        return new Decoded(Result.OK, new Meet(eid, token, in.getLong()));
    }

    /**
     * The scanner's check: refused when now is past the expiry by more than
     * the allowed clock skew (MESH_CLOCK_SKEW_SEC).
     *
     * @param meet the decoded payload
     * @param nowSec now, Unix seconds
     * @return true when the code must be refused as expired
     */
    public static boolean expired(final Meet meet, final long nowSec) {
        return Long.compareUnsigned(nowSec, meet.expiresAt() + LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT) > 0;
    }
}

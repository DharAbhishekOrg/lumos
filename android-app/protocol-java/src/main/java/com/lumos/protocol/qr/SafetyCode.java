/*
 * Lumos - android-app/protocol-java / The safety code (CR-020): a QR that proves two phones hold the same pair of identities.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
 * ADRs: ADR-005, ADR-019
 * Threading: any (stateless)
 * Notes: WP-06 S11d2a, the Java twin of Go protocol/qr/safetycode.go. Kind 2
 * of the QR payload, 42 bytes, binary, no wrapper: version (1), kind (2), a
 * fresh 16-byte nonce, a SAFETY_CODE_TAG_BYTES tag, and the expiry as 8-byte
 * big-endian Unix seconds. The tag is HMAC-SHA256 keyed by the pair's
 * combined safety digest (SafetyNumber.combined) over SAFETY_CODE_TAG_INFO,
 * the nonce and the expiry, truncated. The scanning phone recomputes it from
 * its own two keys for that chat and compares in constant time. The code holds
 * no EID, no alias and no key. Replayed against
 * test-vectors/transport/safety_code.json.
 */

package com.lumos.protocol.qr;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** A decoded or freshly made safety code. */
public final class SafetyCode {

    /** The kind byte of a safety code (CR-020). */
    public static final byte KIND_SAFETY = 2;
    /** The fresh random nonce's length. */
    public static final int NONCE_LEN = 16;
    /** The truncated tag's length (SAFETY_CODE_TAG_BYTES). */
    public static final int TAG_LEN = LumosConstants.SAFETY_CODE_TAG_BYTES_DEFAULT;
    /** The whole payload: version, kind, nonce, tag, expiry. */
    public static final int PAYLOAD_LEN = 2 + NONCE_LEN + TAG_LEN + Long.BYTES;

    /** What a scanned safety code says about this chat. */
    public enum Check {
        /** The other phone holds the same pair of identities. */
        MATCH,
        /** It does not, or the code is for another chat. */
        MISMATCH,
        /** The code has run out; ask for a fresh one. */
        EXPIRED
    }

    /**
     * A decoding result.
     *
     * @param result ok or why not
     * @param code the code, or null unless OK
     */
    public record Decoded(QrBootstrap.Result result, SafetyCode code) {}

    private final byte[] nonce;
    private final byte[] tag;
    private final long expiresAt;

    private SafetyCode(final byte[] nonce, final byte[] tag, final long expiresAt) {
        this.nonce = nonce.clone();
        this.tag = tag.clone();
        this.expiresAt = expiresAt;
    }

    /**
     * Builds the code a phone shows.
     *
     * @param combined the pair's combined safety digest
     * @param nonce NONCE_LEN fresh random bytes
     * @param expiresAt absolute Unix seconds (unsigned)
     * @return the code
     */
    public static SafetyCode make(final byte[] combined, final byte[] nonce, final long expiresAt) {
        if (nonce.length != NONCE_LEN) {
            throw new IllegalArgumentException("the nonce must be " + NONCE_LEN + " bytes");
        }
        return new SafetyCode(nonce, tag(combined, nonce, expiresAt), expiresAt);
    }

    /**
     * The tag for a pair's combined digest, a nonce and an expiry.
     *
     * @param combined the pair's combined safety digest
     * @param nonce the nonce
     * @param expiresAt absolute Unix seconds (unsigned)
     * @return TAG_LEN bytes
     */
    public static byte[] tag(final byte[] combined, final byte[] nonce, final long expiresAt) {
        final byte[] mac = LumosCrypto.hmacSha256(
                combined,
                LumosCrypto.concat(
                        LumosConstants.SAFETY_CODE_TAG_INFO_VALUE.getBytes(StandardCharsets.UTF_8),
                        nonce,
                        ByteBuffer.allocate(Long.BYTES).putLong(expiresAt).array()));
        return Arrays.copyOf(mac, TAG_LEN);
    }

    /** @return the PAYLOAD_LEN bytes to draw */
    public byte[] encode() {
        return ByteBuffer.allocate(PAYLOAD_LEN)
                .put(QrBootstrap.VERSION)
                .put(KIND_SAFETY)
                .put(nonce)
                .put(tag)
                .putLong(expiresAt)
                .array();
    }

    /**
     * Reads a safety code: length first, then version, then kind.
     *
     * @param payload the scanned bytes
     * @return the result and, when OK, the code
     */
    public static Decoded decode(final byte[] payload) {
        if (payload.length != PAYLOAD_LEN) {
            return new Decoded(QrBootstrap.Result.WRONG_LENGTH, null);
        }
        if (payload[0] != QrBootstrap.VERSION) {
            return new Decoded(QrBootstrap.Result.UNSUPPORTED_VERSION, null);
        }
        if (payload[1] != KIND_SAFETY) {
            return new Decoded(QrBootstrap.Result.UNSUPPORTED_KIND, null);
        }
        final ByteBuffer b = ByteBuffer.wrap(payload, 2, PAYLOAD_LEN - 2);
        final byte[] nonce = new byte[NONCE_LEN];
        final byte[] tag = new byte[TAG_LEN];
        b.get(nonce).get(tag);
        return new Decoded(QrBootstrap.Result.OK, new SafetyCode(nonce, tag, b.getLong()));
    }

    /**
     * Whether this code matches this phone's pair for the chat. An expired code
     * is reported first, so the person is told to ask for a fresh one.
     *
     * @param combined this phone's combined safety digest for the chat
     * @param nowSec now, Unix seconds
     * @return match, mismatch or expired
     */
    public Check check(final byte[] combined, final long nowSec) {
        if (Long.compareUnsigned(nowSec, expiresAt + LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT) > 0) {
            return Check.EXPIRED;
        }
        return MessageDigest.isEqual(tag(combined, nonce, expiresAt), tag) ? Check.MATCH : Check.MISMATCH;
    }

    /** @return the nonce */
    public byte[] nonce() {
        return nonce.clone();
    }

    /** @return the tag */
    public byte[] tagBytes() {
        return tag.clone();
    }

    /** @return the expiry, Unix seconds (unsigned) */
    public long expiresAt() {
        return expiresAt;
    }
}

/*
 * Lumos - android-app/protocol-java / The mesh relay rules: rotating tags, the per-hop envelope and the drop checks (ADR-017 A), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-001, SRS-MSH-002, SRS-MSH-003, SRS-MSH-004, SRS-MSH-005, SRS-MSH-010, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002, SRS-MED-017
 * ADRs: ADR-017, ADR-008, ADR-015
 * Threading: any (static and pure; the caller owns the dedup window)
 * Notes: The Go reference (protocol/transport/mesh.go) rule for rule, held to
 * it by the committed transport/mesh_relay.json. The original frame travels
 * untouched inside a MESH_RELAY envelope whose header - sealed hop by hop by
 * the link layer - carries the hops still left. The mesh tag (HKDF over the
 * pair's static X25519 secret and the hour window) addresses a frame without
 * telling a relay who talks to whom; the ack secret opens a SHA-256
 * commitment only the recipient can make. HKDF's empty salt is passed as 32
 * zero bytes, which RFC 5869 defines as the same thing. The checks run in the
 * reference's fixed order so all three platforms drop for the same reason;
 * a relay decodes the original's header and never reads its content.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassLimits;
import com.lumos.protocol.MessageClassRoutes;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

/** ADR-017 option A: what a phone does with a mesh envelope. */
public final class MeshRelay {

    /** The tag's length in bytes: a frame session id. */
    public static final int TAG_BYTES = 16;
    /** The ack secret's length in bytes. */
    public static final int ACK_SECRET_BYTES = LumosConstants.STORE_FORWARD_LAYOUT_ACK_SECRET_LEN;

    private static final int SECRET_BYTES = 32;
    private static final byte[] EMPTY_SALT = new byte[SECRET_BYTES];
    private static final long SEC_PER_EPOCH = LumosConstants.MESH_TAG_EPOCH_SEC_DEFAULT;
    private static final long MAX_U32 = 0xFFFF_FFFFL;

    /** What a phone does with a received envelope, in the order the checks run. */
    public enum Verdict {
        /** Pass it on with one hop fewer. */
        FORWARD("forward"),
        /** It is for this phone: open it, do not forward. */
        DELIVER("deliver"),
        /** Not a MESH_RELAY, or the original does not decode. */
        DROP_MALFORMED("drop_malformed"),
        /** The envelope payload is over its class limit. */
        DROP_TOO_LARGE("drop_too_large"),
        /** The original's class may not ride the mesh. */
        DROP_NOT_MESH("drop_not_mesh"),
        /** The original's flags disagree with its class. */
        DROP_FLAGS("drop_flags"),
        /** Envelope and original differ in message id or expiry. */
        DROP_MISMATCH("drop_mismatch"),
        /** Hops left above the budget, or the budget above the ceiling. */
        DROP_HOP("drop_hop"),
        /** Hops left is zero. */
        DROP_NO_HOPS("drop_no_hops"),
        /** Past its expiry, beyond the skew. */
        DROP_EXPIRED("drop_expired"),
        /** Expiry later than now + TTL + skew. */
        DROP_EXPIRY_FAR("drop_expiry_far"),
        /** From or for a blocked person. */
        DROP_BLOCKED("drop_blocked"),
        /** Already relayed or delivered. */
        DROP_SEEN("drop_seen"),
        /** Valid, not ours, and no hop left to pass it on. */
        DROP_SPENT("drop_spent"),
        /** A forward this phone's relay limits refuse now (S5b, MeshLimiter). */
        DROP_LIMITED("drop_limited");

        private final String wire;

        Verdict(final String wire) {
            this.wire = wire;
        }

        /** @return the vector name */
        public String wire() {
            return wire;
        }
    }

    /**
     * Whether a tag addresses one of this phone's conversations.
     *
     * @param mine it does (current or previous window)
     * @param blocked and that person is blocked
     */
    public record Mine(boolean mine, boolean blocked) {}

    /** What the receiving phone knows, supplied by its caller. */
    public interface View {
        /** @return whether the person on the link it arrived over is blocked */
        boolean neighbourBlocked();

        /**
         * @param tag the original's session id
         * @return whether it is mine, and blocked
         */
        Mine mine(byte[] tag);

        /**
         * @param key the original's (tag, message id) dedup key
         * @return whether it was already relayed or delivered
         */
        boolean seen(ByteBuffer key);
    }

    /**
     * The verdict and the next envelope's hops left (set only for FORWARD).
     *
     * @param verdict what to do
     * @param forwardHops hops left to forward with
     */
    public record Decision(Verdict verdict, int forwardHops) {
        static Decision of(final Verdict v) {
            return new Decision(v, 0);
        }
    }

    private MeshRelay() {}

    /**
     * @param unixSec seconds since 1970
     * @return floor(unixSec / MESH_TAG_EPOCH_SEC); 0 before 1970
     */
    public static long window(final long unixSec) {
        return unixSec < 0 ? 0 : unixSec / SEC_PER_EPOCH;
    }

    private static void refuseZero(final byte[] pairSecret) throws GeneralSecurityException {
        if (pairSecret.length != SECRET_BYTES || MessageDigest.isEqual(pairSecret, EMPTY_SALT)) {
            throw new GeneralSecurityException("mesh: all-zero or malformed pair secret");
        }
    }

    /**
     * @param pairSecret the pair's static X25519 secret
     * @param window the tag window
     * @return the 16-byte mesh tag for that window
     * @throws GeneralSecurityException for an all-zero secret: nothing is derived
     */
    public static byte[] tag(final byte[] pairSecret, final long window) throws GeneralSecurityException {
        refuseZero(pairSecret);
        final byte[] info = ByteBuffer.allocate(LumosConstants.MESH_TAG_KDF_INFO_VALUE.length() + Long.BYTES)
                .put(LumosConstants.MESH_TAG_KDF_INFO_VALUE.getBytes(StandardCharsets.US_ASCII))
                .putLong(window)
                .array();
        return LumosCrypto.hkdf(pairSecret, EMPTY_SALT, info, TAG_BYTES);
    }

    /**
     * @param pairSecret the pair's static X25519 secret
     * @param messageId the message's 16-byte id
     * @return the 32-byte store-and-forward ack secret
     * @throws GeneralSecurityException for an all-zero secret: nothing is derived
     */
    public static byte[] ackSecret(final byte[] pairSecret, final byte[] messageId) throws GeneralSecurityException {
        refuseZero(pairSecret);
        final byte[] info = LumosCrypto.concat(
                LumosConstants.MESH_ACK_KDF_INFO_VALUE.getBytes(StandardCharsets.US_ASCII), messageId);
        return LumosCrypto.hkdf(pairSecret, EMPTY_SALT, info, ACK_SECRET_BYTES);
    }

    /**
     * @param ackSecret an ack secret
     * @return SHA-256 of it: what a relay holds beside the envelope
     */
    public static byte[] commitment(final byte[] ackSecret) {
        return LumosCrypto.sha256(ackSecret);
    }

    /**
     * @param nowSec seconds since 1970
     * @return the latest expiry a sender may give a mesh frame now, clamped to u32
     */
    public static long expiry(final long nowSec) {
        return Math.max(0, Math.min(MAX_U32, nowSec + LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT));
    }

    /**
     * The first envelope header for an original: hops left equal to its
     * budget, its message id and expiry, MESH_RELAY's routing flags, and no
     * session or sequence of its own (the link layer seals and numbers it).
     *
     * @param original the original's header
     * @return a new envelope header
     */
    public static Frame.Header wrap(final Frame.Header original) {
        final Frame.Header env = new Frame.Header();
        env.version = original.version;
        env.type = MessageClass.MESH_RELAY.code();
        env.flags = RoutePolicy.requiredFlags(MessageClass.MESH_RELAY.code());
        env.messageId = original.messageId.clone();
        env.expirySeconds = original.expirySeconds;
        env.hopLimit = original.hopLimit;
        return env;
    }

    /**
     * Runs the ADR-017 relay rules on a received envelope, in the reference's order.
     *
     * @param envelope the envelope header the link opened
     * @param payload its payload: the original's encoded bytes
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @return the decision
     */
    public static Decision check(
            final Frame.Header envelope, final byte[] payload, final long nowSec, final View view) {
        if (envelope.type != MessageClass.MESH_RELAY.code()) {
            return Decision.of(Verdict.DROP_MALFORMED);
        }
        if (payload.length > MessageClassLimits.maxPayloadBytes(MessageClass.MESH_RELAY)) {
            return Decision.of(Verdict.DROP_TOO_LARGE);
        }
        final Frame.Header original;
        try {
            original = Frame.decode(payload).header();
        } catch (final Frame.WireException malformed) {
            return Decision.of(Verdict.DROP_MALFORMED);
        }
        final Verdict shape = shape(original);
        if (shape != null) {
            return Decision.of(shape);
        }
        final Verdict bounds = bounds(envelope, original, nowSec);
        if (bounds != null) {
            return Decision.of(bounds);
        }
        return route(envelope, original, view);
    }

    private static Verdict shape(final Frame.Header original) {
        final MessageClass mc = MessageClass.fromCode(original.type);
        final MessageClassRoutes.Rule rule = mc == null ? null : MessageClassRoutes.ruleOf(mc);
        if (rule == null || !rule.mesh()) {
            return Verdict.DROP_NOT_MESH;
        }
        return RoutePolicy.flagsAgree(original.type, original.flags) ? null : Verdict.DROP_FLAGS;
    }

    private static Verdict bounds(final Frame.Header envelope, final Frame.Header original, final long nowSec) {
        if (!Arrays.equals(envelope.messageId, original.messageId)
                || envelope.expirySeconds != original.expirySeconds) {
            return Verdict.DROP_MISMATCH;
        }
        if (original.hopLimit > LumosConstants.MESH_HOP_ABSOLUTE_CEILING_DEFAULT
                || envelope.hopLimit > original.hopLimit) {
            return Verdict.DROP_HOP;
        }
        if (envelope.hopLimit == 0) {
            return Verdict.DROP_NO_HOPS;
        }
        final long skew = LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT;
        if (nowSec > original.expirySeconds + skew) {
            return Verdict.DROP_EXPIRED;
        }
        if (original.expirySeconds > nowSec + LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT + skew) {
            return Verdict.DROP_EXPIRY_FAR;
        }
        return null;
    }

    private static Decision route(final Frame.Header envelope, final Frame.Header original, final View view) {
        if (view.neighbourBlocked()) {
            return Decision.of(Verdict.DROP_BLOCKED);
        }
        if (view.seen(FrameDedup.keyOf(original.sessionId, original.messageId))) {
            return Decision.of(Verdict.DROP_SEEN);
        }
        final Mine mine = view.mine(original.sessionId.clone());
        if (mine.blocked()) {
            return Decision.of(Verdict.DROP_BLOCKED);
        }
        if (mine.mine()) {
            return Decision.of(Verdict.DELIVER);
        }
        if (envelope.hopLimit <= 1) {
            return Decision.of(Verdict.DROP_SPENT);
        }
        return new Decision(Verdict.FORWARD, envelope.hopLimit - 1);
    }
}

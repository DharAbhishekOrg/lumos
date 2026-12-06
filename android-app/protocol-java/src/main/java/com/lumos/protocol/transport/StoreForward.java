/*
 * Lumos - android-app/protocol-java / Store-and-forward: the class-49 hold and ack payloads, the hold window and the hold checks (ADR-017 A, CR-013, CR-015), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, SRS-MED-017, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002
 * ADRs: ADR-017, ADR-015
 * Threading: any (static and pure; the caller owns the dedup window and the store)
 * Notes: The Go reference (protocol/transport/storeforward.go) rule for rule,
 * held to it by the committed transport/store_forward.json. A hold is kind 1,
 * the SHA-256 commitment of the ack secret only the pair can derive, then the
 * original frame untouched; its header repeats the original's message id and
 * expiry, carries no session id and a hop byte that is 1 when the sender hands
 * it out and 0 when a holder releases it (CR-015 reading 2): a receiver that
 * is not the recipient drops a 0 as drop_spent, so a held copy never becomes a
 * second hold. The hold window is (expiry - MESH_FRAME_TTL_SEC) +
 * STORE_FORWARD_TTL_SEC, judged with MESH_CLOCK_SKEW_SEC (reading 1). The
 * recipient derives the ack from its own pair secret and never trusts the
 * carried commitment. Dedup gates only the delivery: a holder that relayed
 * the text live still holds it. The checks run in the reference's fixed
 * order; a holder decodes the original's header and never reads its content.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassLimits;
import com.lumos.protocol.MessageClassRoutes;
import com.lumos.protocol.wire.Frame;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** The class-49 codec, the hold window and the hold checks. */
public final class StoreForward {

    /** The hop byte of a hold the sender hands out: the receiver may keep it. */
    public static final int HOLD_HOP_FRESH = 1;
    /** The hop byte of a held copy a holder releases: for its recipient only. */
    public static final int HOLD_HOP_RELEASED = 0;
    /** An ack payload's length in bytes. */
    public static final int ACK_LEN = LumosConstants.STORE_FORWARD_LAYOUT_ACK_TOTAL_LEN;

    private static final int KIND_LEN = LumosConstants.STORE_FORWARD_LAYOUT_KIND_LEN;
    private static final int COMMITMENT_LEN = LumosConstants.STORE_FORWARD_LAYOUT_COMMITMENT_LEN;
    private static final int ID_LEN = LumosConstants.STORE_FORWARD_LAYOUT_ACK_MESSAGE_ID_LEN;
    private static final int HOLD_PREFIX_LEN = KIND_LEN + COMMITMENT_LEN;
    private static final byte KIND_HOLD = (byte) LumosConstants.STORE_FORWARD_LAYOUT_KIND_HOLD;
    private static final byte KIND_ACK = (byte) LumosConstants.STORE_FORWARD_LAYOUT_KIND_ACK;
    private static final int CLASS = MessageClass.STORE_FORWARD.code();

    /** What a phone does with a hold it received, or what its store did with one it may keep. */
    public enum Verdict {
        /** Not for this phone and fresh: the store may keep it. */
        HOLD("hold"),
        /** It is for this phone: open it, ack it, keep nothing. */
        DELIVER("deliver"),
        /** Not a STORE_FORWARD, not a hold of the right shape, or the original does not decode. */
        DROP_MALFORMED("drop_malformed"),
        /** The payload is over its class limit. */
        DROP_TOO_LARGE("drop_too_large"),
        /** The original's class may not ride the mesh. */
        DROP_NOT_MESH("drop_not_mesh"),
        /** The original's flags disagree with its class. */
        DROP_FLAGS("drop_flags"),
        /** Envelope and original differ in message id or expiry. */
        DROP_MISMATCH("drop_mismatch"),
        /** The hop byte above one, or the budget above the ceiling. */
        DROP_HOP("drop_hop"),
        /** Past the hold deadline, beyond the skew. */
        DROP_EXPIRED("drop_expired"),
        /** Expiry later than now + TTL + skew. */
        DROP_EXPIRY_FAR("drop_expiry_far"),
        /** From or for a blocked person. */
        DROP_BLOCKED("drop_blocked"),
        /** Already delivered to this phone. */
        DROP_SEEN("drop_seen"),
        /** A released copy that is not for this phone. */
        DROP_SPENT("drop_spent"),
        /** The store kept it. */
        HELD("held"),
        /** The store already holds this (tag, message id). */
        DUPLICATE("duplicate"),
        /** This phone holds nothing new while paused. */
        REFUSED_PAUSED("refused_paused"),
        /** The tag holds its envelope quota. */
        REFUSED_QUOTA_ENVELOPES("refused_quota_envelopes"),
        /** The tag's bytes plus this payload exceed its quota. */
        REFUSED_QUOTA_BYTES("refused_quota_bytes");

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
     * The verdict with what the checks learned on the way.
     *
     * @param verdict what to do
     * @param original the decoded original's header, when it decoded
     * @param commitment the carried commitment, when the payload had a hold's shape
     * @param encoded the original frame's bytes, when the payload had a hold's shape
     */
    public record Decision(Verdict verdict, Frame.Header original, byte[] commitment, byte[] encoded) {
        /**
         * Copies the byte arrays it is given.
         *
         * @param verdict what to do
         * @param original the decoded original's header, when it decoded
         * @param commitment the carried commitment, when the payload had a hold's shape
         * @param encoded the original frame's bytes, when the payload had a hold's shape
         */
        public Decision {
            commitment = commitment == null ? null : commitment.clone();
            encoded = encoded == null ? null : encoded.clone();
        }

        /** @return a copy of the carried commitment, or null */
        @Override
        public byte[] commitment() {
            return commitment == null ? null : commitment.clone();
        }

        /** @return a copy of the original frame's bytes, or null */
        @Override
        public byte[] encoded() {
            return encoded == null ? null : encoded.clone();
        }

        static Decision of(final Verdict v) {
            return new Decision(v, null, null, null);
        }

        Decision with(final Verdict v) {
            return new Decision(v, original, commitment, encoded);
        }
    }

    /**
     * A decoded hold payload.
     *
     * @param commitment the 32-byte commitment
     * @param original the encoded original frame
     */
    public record Hold(byte[] commitment, byte[] original) {
        /**
         * Copies the byte arrays it is given.
         *
         * @param commitment the 32-byte commitment
         * @param original the encoded original frame
         */
        public Hold {
            commitment = commitment.clone();
            original = original.clone();
        }

        /** @return a copy of the commitment */
        @Override
        public byte[] commitment() {
            return commitment.clone();
        }

        /** @return a copy of the encoded original */
        @Override
        public byte[] original() {
            return original.clone();
        }
    }

    /**
     * A decoded ack payload.
     *
     * @param messageId the 16-byte message id
     * @param ackSecret the 32-byte ack secret
     */
    public record Ack(byte[] messageId, byte[] ackSecret) {
        /**
         * Copies the byte arrays it is given.
         *
         * @param messageId the 16-byte message id
         * @param ackSecret the 32-byte ack secret
         */
        public Ack {
            messageId = messageId.clone();
            ackSecret = ackSecret.clone();
        }

        /** @return a copy of the message id */
        @Override
        public byte[] messageId() {
            return messageId.clone();
        }

        /** @return a copy of the ack secret */
        @Override
        public byte[] ackSecret() {
            return ackSecret.clone();
        }
    }

    /**
     * An ack ready to send: its header and payload.
     *
     * @param header the STORE_FORWARD header naming the message id
     * @param payload kind_ack || message id || ack secret
     */
    public record AckFrame(Frame.Header header, byte[] payload) {
        /**
         * Copies the payload it is given.
         *
         * @param header the STORE_FORWARD header naming the message id
         * @param payload kind_ack || message id || ack secret
         */
        public AckFrame {
            payload = payload.clone();
        }

        /** @return a copy of the payload */
        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    /**
     * A hold's decision and, for a delivery, the ack to send back.
     *
     * @param decision the decision
     * @param ack the ack, or null when the pair secret is not known or nothing is delivered
     */
    public record Receipt(Decision decision, AckFrame ack) {}

    /** The recipient's pair secrets, by the original's tag. */
    public interface PairSecrets {
        /**
         * @param tag the original's session id
         * @return the pair secret behind that tag, or null when not known
         */
        byte[] secretFor(byte[] tag);
    }

    private StoreForward() {}

    /**
     * @param payload a class-49 payload
     * @return its kind byte, or -1 for an empty payload
     */
    public static int kind(final byte[] payload) {
        return payload.length < KIND_LEN ? -1 : payload[0] & 0xFF;
    }

    /**
     * The STORE_FORWARD header a sender puts on a hold: the class's routing flags, the original's
     * message id and expiry, no session id or sequence of its own, hop byte 1.
     *
     * @param original the original's header
     * @return a new hold header
     */
    public static Frame.Header holdWrap(final Frame.Header original) {
        final Frame.Header env = new Frame.Header();
        env.version = original.version;
        env.type = CLASS;
        env.flags = RoutePolicy.requiredFlags(CLASS);
        env.messageId = original.messageId.clone();
        env.expirySeconds = original.expirySeconds;
        env.hopLimit = HOLD_HOP_FRESH;
        return env;
    }

    /**
     * @param commitment the 32-byte commitment
     * @param original the encoded original frame
     * @return kind_hold || commitment || original
     * @throws IllegalArgumentException when the hold would exceed the class-49 limit
     */
    public static byte[] holdPayload(final byte[] commitment, final byte[] original) {
        if (commitment.length != COMMITMENT_LEN) {
            throw new IllegalArgumentException("a commitment is 32 bytes");
        }
        final byte[] out = new byte[HOLD_PREFIX_LEN + original.length];
        if (out.length > MessageClassLimits.maxPayloadBytes(MessageClass.STORE_FORWARD)) {
            throw new IllegalArgumentException("store-forward: hold payload over the class limit");
        }
        out[0] = KIND_HOLD;
        System.arraycopy(commitment, 0, out, KIND_LEN, COMMITMENT_LEN);
        System.arraycopy(original, 0, out, HOLD_PREFIX_LEN, original.length);
        return out;
    }

    /**
     * @param payload a class-49 payload
     * @return the hold's commitment and encoded original, or null when the payload is not a hold
     */
    public static Hold decodeHold(final byte[] payload) {
        if (payload.length <= HOLD_PREFIX_LEN || payload[0] != KIND_HOLD) {
            return null;
        }
        return new Hold(
                Arrays.copyOfRange(payload, KIND_LEN, HOLD_PREFIX_LEN),
                Arrays.copyOfRange(payload, HOLD_PREFIX_LEN, payload.length));
    }

    /**
     * The STORE_FORWARD header of an ack: the message id it names, no expiry and no hops.
     *
     * @param messageId the 16-byte message id
     * @return a new ack header
     */
    public static Frame.Header ackWrap(final byte[] messageId) {
        final Frame.Header env = new Frame.Header();
        env.type = CLASS;
        env.flags = RoutePolicy.requiredFlags(CLASS);
        env.messageId = messageId.clone();
        env.hopLimit = HOLD_HOP_RELEASED;
        return env;
    }

    /**
     * @param messageId the 16-byte message id
     * @param ackSecret the 32-byte ack secret
     * @return kind_ack || message id || ack secret
     */
    public static byte[] ackPayload(final byte[] messageId, final byte[] ackSecret) {
        if (messageId.length != ID_LEN || ackSecret.length != MeshRelay.ACK_SECRET_BYTES) {
            throw new IllegalArgumentException("an ack names a 16-byte id with a 32-byte secret");
        }
        final byte[] out = new byte[ACK_LEN];
        out[0] = KIND_ACK;
        System.arraycopy(messageId, 0, out, KIND_LEN, ID_LEN);
        System.arraycopy(ackSecret, 0, out, KIND_LEN + ID_LEN, MeshRelay.ACK_SECRET_BYTES);
        return out;
    }

    /**
     * @param payload a class-49 payload
     * @return the ack's message id and secret, or null unless it is exactly ack_total_len bytes of kind_ack
     */
    public static Ack decodeAck(final byte[] payload) {
        if (payload.length != ACK_LEN || payload[0] != KIND_ACK) {
            return null;
        }
        return new Ack(
                Arrays.copyOfRange(payload, KIND_LEN, KIND_LEN + ID_LEN),
                Arrays.copyOfRange(payload, KIND_LEN + ID_LEN, ACK_LEN));
    }

    /**
     * @param originalExpiry the original's expiry, seconds since 1970
     * @return the last second a hold lives, at the register's TTL
     */
    public static long holdDeadline(final long originalExpiry) {
        return holdDeadline(originalExpiry, LumosConstants.STORE_FORWARD_TTL_SEC_DEFAULT);
    }

    /**
     * @param originalExpiry the original's expiry, seconds since 1970
     * @param ttlSec the hold TTL
     * @return (expiry - MESH_FRAME_TTL_SEC) + ttl: the send time plus the hold TTL
     */
    public static long holdDeadline(final long originalExpiry, final long ttlSec) {
        return originalExpiry - LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT + ttlSec;
    }

    /**
     * Runs the hold rules at the register's TTL, in the reference's order.
     *
     * @param envelope the hold header the link opened
     * @param payload its payload
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @return the decision
     */
    public static Decision check(
            final Frame.Header envelope, final byte[] payload, final long nowSec, final MeshRelay.View view) {
        return check(envelope, payload, nowSec, view, LumosConstants.STORE_FORWARD_TTL_SEC_DEFAULT);
    }

    /**
     * Runs the hold rules with an explicit hold TTL, for stores built with explicit limits.
     *
     * @param envelope the hold header the link opened
     * @param payload its payload
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @param ttlSec the hold TTL
     * @return the decision
     */
    public static Decision check(
            final Frame.Header envelope,
            final byte[] payload,
            final long nowSec,
            final MeshRelay.View view,
            final long ttlSec) {
        final Decision shaped = shape(envelope, payload);
        if (shaped.verdict() != null) {
            return shaped;
        }
        final Verdict bounds = bounds(envelope, shaped.original(), nowSec, ttlSec);
        if (bounds != null) {
            return shaped.with(bounds);
        }
        return shaped.with(route(envelope, shaped.original(), view));
    }

    /** A hold of the right shape whose original is well formed and mesh-eligible; verdict null when it passes. */
    private static Decision shape(final Frame.Header envelope, final byte[] payload) {
        if (envelope.type != CLASS) {
            return Decision.of(Verdict.DROP_MALFORMED);
        }
        if (payload.length > MessageClassLimits.maxPayloadBytes(MessageClass.STORE_FORWARD)) {
            return Decision.of(Verdict.DROP_TOO_LARGE);
        }
        final Hold hold = decodeHold(payload);
        if (hold == null) {
            return Decision.of(Verdict.DROP_MALFORMED);
        }
        final Frame.Header original;
        try {
            original = Frame.decode(hold.original()).header();
        } catch (final Frame.WireException malformed) {
            return new Decision(Verdict.DROP_MALFORMED, null, hold.commitment(), hold.original());
        }
        final Decision d = new Decision(null, original, hold.commitment(), hold.original());
        final MessageClass mc = MessageClass.fromCode(original.type);
        final MessageClassRoutes.Rule rule = mc == null ? null : MessageClassRoutes.ruleOf(mc);
        if (rule == null || !rule.mesh()) {
            return d.with(Verdict.DROP_NOT_MESH);
        }
        if (!RoutePolicy.flagsAgree(original.type, original.flags)) {
            return d.with(Verdict.DROP_FLAGS);
        }
        return d;
    }

    private static Verdict bounds(
            final Frame.Header envelope, final Frame.Header original, final long nowSec, final long ttlSec) {
        if (!Arrays.equals(envelope.messageId, original.messageId)
                || envelope.expirySeconds != original.expirySeconds) {
            return Verdict.DROP_MISMATCH;
        }
        if (original.hopLimit > LumosConstants.MESH_HOP_ABSOLUTE_CEILING_DEFAULT
                || envelope.hopLimit > HOLD_HOP_FRESH) {
            return Verdict.DROP_HOP;
        }
        final long skew = LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT;
        if (nowSec > holdDeadline(original.expirySeconds, ttlSec) + skew) {
            return Verdict.DROP_EXPIRED;
        }
        if (original.expirySeconds > nowSec + LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT + skew) {
            return Verdict.DROP_EXPIRY_FAR;
        }
        return null;
    }

    private static Verdict route(final Frame.Header envelope, final Frame.Header original, final MeshRelay.View view) {
        if (view.neighbourBlocked()) {
            return Verdict.DROP_BLOCKED;
        }
        final MeshRelay.Mine mine = view.mine(original.sessionId.clone());
        if (mine.blocked()) {
            return Verdict.DROP_BLOCKED;
        }
        if (mine.mine()) {
            return view.seen(FrameDedup.keyOf(original.sessionId, original.messageId))
                    ? Verdict.DROP_SEEN
                    : Verdict.DELIVER;
        }
        return envelope.hopLimit == HOLD_HOP_RELEASED ? Verdict.DROP_SPENT : Verdict.HOLD;
    }

    /**
     * The ack a recipient answers a delivered hold with, derived from the pair secret.
     *
     * @param messageId the delivered original's message id
     * @param pairSecret the pair's static X25519 secret
     * @return the ack header and payload
     * @throws GeneralSecurityException for an all-zero secret: nothing is derived
     */
    public static AckFrame ackFor(final byte[] messageId, final byte[] pairSecret) throws GeneralSecurityException {
        final byte[] secret = MeshRelay.ackSecret(pairSecret, messageId);
        return new AckFrame(ackWrap(messageId), ackPayload(messageId, secret));
    }

    /**
     * Runs {@link #check} and, for a delivery, derives the ack from the recipient's own pair secret.
     *
     * @param envelope the hold header the link opened
     * @param payload its payload
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @param secrets the recipient's pair secrets
     * @return the receipt; its ack is null unless a delivery's pair secret is known
     */
    public static Receipt receive(
            final Frame.Header envelope,
            final byte[] payload,
            final long nowSec,
            final MeshRelay.View view,
            final PairSecrets secrets) {
        final Decision d = check(envelope, payload, nowSec, view);
        if (d.verdict() != Verdict.DELIVER || secrets == null) {
            return new Receipt(d, null);
        }
        final byte[] secret = secrets.secretFor(d.original().sessionId.clone());
        if (secret == null) {
            return new Receipt(d, null);
        }
        try {
            return new Receipt(d, ackFor(d.original().messageId, secret));
        } catch (final GeneralSecurityException zero) {
            return new Receipt(d, null);
        }
    }
}

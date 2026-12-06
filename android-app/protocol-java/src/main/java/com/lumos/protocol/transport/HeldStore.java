/*
 * Lumos - android-app/protocol-java / The held-envelope store: per-tag quotas, the tag cap, the commitment-checked ack, TTL and offers (SRS-MSH-006/008, CR-015), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, SRS-NFR-ENV-007, SRS-SAF-002
 * ADRs: ADR-017
 * Threading: confined (one owner; not safe for concurrent use)
 * Notes: The Go reference (protocol/transport/heldstore.go) step for step,
 * held to it by the committed transport/store_forward.json. Quotas are
 * counted per mesh tag in envelopes and stored payload bytes
 * (STORE_FORWARD_QUOTA); the tags a phone holds for are capped by
 * STORE_FORWARD_TAGS_MAX, the tag least recently touched (a hold admitted or
 * an ack accepted) losing every hold it has. A hold goes when an ack opens
 * its commitment or when its deadline plus the clock skew passes. A paused
 * phone keeps what it holds, admits nothing new and offers nothing. Offers
 * are forwards: each passes the relay limits under the neighbour the hold
 * came from and goes out with hop byte 0. Ticks order every scan.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.wire.Frame;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One phone's held envelopes, by tag. */
public final class HeldStore {

    /**
     * One hold as the store offers it: the envelope header with hop byte 0 and the payload as received.
     *
     * @param header the released hold header
     * @param payload the hold payload
     */
    public record HeldEnvelope(Frame.Header header, byte[] payload) {
        /**
         * Copies the payload it is given.
         *
         * @param header the released hold header
         * @param payload the hold payload
         */
        public HeldEnvelope {
            payload = payload.clone();
        }

        /** @return a copy of the payload */
        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    /** What an ack did to the store. */
    public enum AckOutcome {
        /** At least one hold with that id opened and went. */
        DELETED("deleted"),
        /** Holds with that id exist, none opened: they stay to the deadline. */
        NO_MATCH("no_match"),
        /** No hold with that id. */
        UNKNOWN("unknown");

        private final String wire;

        AckOutcome(final String wire) {
            this.wire = wire;
        }

        /** @return the vector name */
        public String wire() {
            return wire;
        }
    }

    private static final class Entry {
        private final ByteBuffer key;
        private final ByteBuffer tag;
        private final byte[] messageId;
        private final byte[] commitment;
        private final long deadline;
        private final ByteBuffer neighbour;
        private final Frame.Header header;
        private final byte[] payload;
        private final long tick;

        Entry(
                final ByteBuffer key,
                final StoreForward.Decision d,
                final long deadline,
                final ByteBuffer neighbour,
                final Frame.Header header,
                final byte[] payload,
                final long tick) {
            this.key = key;
            this.tag = tagKey(d.original().sessionId);
            this.messageId = d.original().messageId.clone();
            this.commitment = d.commitment().clone();
            this.deadline = deadline;
            this.neighbour = neighbour;
            this.header = copy(header);
            this.payload = payload.clone();
            this.tick = tick;
        }
    }

    private static final class Tag {
        private int count;
        private int bytes;
        private long tick;
    }

    private final int envelopes;
    private final int bytes;
    private final long ttlSec;
    private final int tags;
    private long tick;
    private int totalBytes;
    private final Map<ByteBuffer, Entry> byKey = new HashMap<>();
    private final Map<ByteBuffer, Tag> byTag = new HashMap<>();

    /**
     * Uses the register's values.
     *
     * @throws IllegalStateException when the register is outside its own bounds
     */
    public HeldStore() {
        this(
                LumosConstants.STORE_FORWARD_QUOTA_ENVELOPES,
                LumosConstants.STORE_FORWARD_QUOTA_BYTES,
                LumosConstants.STORE_FORWARD_TTL_SEC_DEFAULT,
                LumosConstants.STORE_FORWARD_TAGS_MAX_DEFAULT);
        if (envelopes < LumosConstants.STORE_FORWARD_QUOTA_ENVELOPES_MIN
                || envelopes > LumosConstants.STORE_FORWARD_QUOTA_ENVELOPES_MAX
                || bytes < LumosConstants.STORE_FORWARD_QUOTA_BYTES_MIN
                || bytes > LumosConstants.STORE_FORWARD_QUOTA_BYTES_MAX
                || ttlSec < LumosConstants.STORE_FORWARD_TTL_SEC_MIN
                || ttlSec > LumosConstants.STORE_FORWARD_TTL_SEC_MAX
                || tags < LumosConstants.STORE_FORWARD_TAGS_MAX_MIN
                || tags > LumosConstants.STORE_FORWARD_TAGS_MAX_MAX) {
            throw new IllegalStateException("store-forward: limits outside register bounds");
        }
    }

    /**
     * Explicit limits, for tests and vectors.
     *
     * @param envelopes holds per tag
     * @param bytes payload bytes per tag
     * @param ttlSec the hold TTL
     * @param tags tags held for at once
     */
    public HeldStore(final int envelopes, final int bytes, final long ttlSec, final int tags) {
        this.envelopes = envelopes;
        this.bytes = bytes;
        this.ttlSec = ttlSec;
        this.tags = tags;
    }

    /**
     * @param tag a 16-byte mesh tag
     * @return the key the store counts a tag under
     */
    public static ByteBuffer tagKey(final byte[] tag) {
        return ByteBuffer.wrap(tag.clone()).asReadOnlyBuffer();
    }

    private static Frame.Header copy(final Frame.Header h) {
        final Frame.Header c = new Frame.Header();
        c.version = h.version;
        c.type = h.type;
        c.flags = h.flags;
        c.sessionId = h.sessionId.clone();
        c.messageId = h.messageId.clone();
        c.sequence = h.sequence;
        c.ackBase = h.ackBase;
        c.expirySeconds = h.expirySeconds;
        c.hopLimit = h.hopLimit;
        return c;
    }

    /** @return how many holds the store keeps */
    public int envelopes() {
        return byKey.size();
    }

    /** @return how many payload bytes the store keeps */
    public int bytes() {
        return totalBytes;
    }

    /** @return how many tags the store holds for */
    public int tags() {
        return byTag.size();
    }

    /**
     * @param tag a 16-byte mesh tag
     * @return that tag's holds; 0 when not held for
     */
    public int countOf(final byte[] tag) {
        final Tag t = byTag.get(tagKey(tag));
        return t == null ? 0 : t.count;
    }

    /**
     * @param tag a 16-byte mesh tag
     * @return that tag's payload bytes; 0 when not held for
     */
    public int bytesOf(final byte[] tag) {
        final Tag t = byTag.get(tagKey(tag));
        return t == null ? 0 : t.bytes;
    }

    /**
     * Runs the hold checks at this store's TTL and, for a hold this phone may keep, the store's
     * rules in a fixed order: expired holds are swept, then paused, duplicate, the tag's envelope
     * quota, the tag's byte quota, the tag cap (evicting the tag least recently touched), then
     * held. A delivery and every drop are returned as the checks gave them and the store is not
     * touched. A refusal changes nothing.
     *
     * @param envelope the hold header the link opened
     * @param payload its payload
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @param neighbour the link's peer, from {@link MeshLimiter#neighbour}
     * @param load the phone's state
     * @return the decision
     */
    public StoreForward.Decision hold(
            final Frame.Header envelope,
            final byte[] payload,
            final long nowSec,
            final MeshRelay.View view,
            final ByteBuffer neighbour,
            final MeshLimiter.Load load) {
        final StoreForward.Decision d = StoreForward.check(envelope, payload, nowSec, view, ttlSec);
        if (d.verdict() != StoreForward.Verdict.HOLD) {
            return d;
        }
        sweep(nowSec);
        if (load == MeshLimiter.Load.PAUSED) {
            return d.with(StoreForward.Verdict.REFUSED_PAUSED);
        }
        final ByteBuffer key = FrameDedup.keyOf(d.original().sessionId, d.original().messageId);
        if (byKey.containsKey(key)) {
            return d.with(StoreForward.Verdict.DUPLICATE);
        }
        final ByteBuffer tag = tagKey(d.original().sessionId);
        Tag t = byTag.get(tag);
        if (t != null && t.count >= envelopes) {
            return d.with(StoreForward.Verdict.REFUSED_QUOTA_ENVELOPES);
        }
        if ((t == null ? 0 : t.bytes) + payload.length > bytes) {
            return d.with(StoreForward.Verdict.REFUSED_QUOTA_BYTES);
        }
        if (t == null) {
            if (byTag.size() >= tags) {
                evictOldestTag();
            }
            t = new Tag();
            byTag.put(tag, t);
        }
        tick++;
        final long deadline = StoreForward.holdDeadline(d.original().expirySeconds, ttlSec);
        byKey.put(key, new Entry(key, d, deadline, neighbour, envelope, payload, tick));
        t.count++;
        t.bytes += payload.length;
        t.tick = tick;
        totalBytes += payload.length;
        return d.with(StoreForward.Verdict.HELD);
    }

    /**
     * Opens every hold with that message id whose commitment is SHA-256 of the secret, oldest
     * first, and deletes it; a tag that lost a hold is touched. Expired holds are swept first.
     *
     * @param messageId the 16-byte message id
     * @param ackSecret the 32-byte ack secret
     * @param nowSec this phone's clock, seconds since 1970
     * @return what the ack did
     */
    public AckOutcome ack(final byte[] messageId, final byte[] ackSecret, final long nowSec) {
        sweep(nowSec);
        final byte[] commitment = MeshRelay.commitment(ackSecret);
        AckOutcome outcome = AckOutcome.UNKNOWN;
        for (final Entry e : inTickOrder()) {
            if (!java.util.Arrays.equals(e.messageId, messageId)) {
                continue;
            }
            if (!java.util.Arrays.equals(e.commitment, commitment)) {
                if (outcome == AckOutcome.UNKNOWN) {
                    outcome = AckOutcome.NO_MATCH;
                }
                continue;
            }
            remove(e);
            final Tag t = byTag.get(e.tag);
            if (t != null) {
                tick++;
                t.tick = tick;
            }
            outcome = AckOutcome.DELETED;
        }
        return outcome;
    }

    /**
     * Deletes every hold past its deadline plus the clock skew.
     *
     * @param nowSec this phone's clock, seconds since 1970
     * @return how many went
     */
    public int sweep(final long nowSec) {
        int gone = 0;
        for (final Entry e : inTickOrder()) {
            if (nowSec > e.deadline + LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT) {
                remove(e);
                gone++;
            }
        }
        return gone;
    }

    /**
     * What this phone releases onto a new link, oldest first: nothing while paused; otherwise each
     * hold that passes the relay limits under the neighbour it came from, with hop byte 0. A hold the
     * limiter refuses stays and is offered again next time. Expired holds are swept first.
     *
     * @param nowSec this phone's clock, seconds since 1970
     * @param limiter this phone's forwarding budget
     * @param load the phone's state
     * @return the released envelopes, in order
     */
    public List<HeldEnvelope> offer(final long nowSec, final MeshLimiter limiter, final MeshLimiter.Load load) {
        sweep(nowSec);
        final List<HeldEnvelope> out = new ArrayList<>();
        if (load == MeshLimiter.Load.PAUSED) {
            return out;
        }
        for (final Entry e : inTickOrder()) {
            if (limiter.step(e.neighbour, nowSec, load) != MeshLimiter.Outcome.ADMITTED) {
                continue;
            }
            final Frame.Header header = copy(e.header);
            header.hopLimit = StoreForward.HOLD_HOP_RELEASED;
            out.add(new HeldEnvelope(header, e.payload));
        }
        return out;
    }

    /** Every hold, oldest admission first (ticks are unique). */
    private List<Entry> inTickOrder() {
        final List<Entry> out = new ArrayList<>(byKey.values());
        out.sort(Comparator.comparingLong(e -> e.tick));
        return out;
    }

    /** Forgets one hold and its share of its tag's counts; an empty tag goes with it. */
    private void remove(final Entry e) {
        byKey.remove(e.key);
        totalBytes -= e.payload.length;
        final Tag t = byTag.get(e.tag);
        if (t == null) {
            return;
        }
        t.count--;
        t.bytes -= e.payload.length;
        if (t.count <= 0) {
            byTag.remove(e.tag);
        }
    }

    /** Drops every hold of the tag least recently touched (the smallest tick; ticks are unique). */
    private void evictOldestTag() {
        ByteBuffer oldest = null;
        long oldestTick = 0;
        for (final Map.Entry<ByteBuffer, Tag> e : byTag.entrySet()) {
            if (oldest == null || e.getValue().tick < oldestTick) {
                oldest = e.getKey();
                oldestTick = e.getValue().tick;
            }
        }
        if (oldest == null) {
            return;
        }
        for (final Entry e : inTickOrder()) {
            if (e.tag.equals(oldest)) {
                remove(e);
            }
        }
        byTag.remove(oldest);
    }
}

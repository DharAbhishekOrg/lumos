/*
 * Lumos - android-app/protocol-java / Receiver-side dedup before any domain sees a frame (TRS-TRN-010), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-006, TRS-TRN-010, TRS-LOC-005, SRS-RMT-004
 * ADRs: ADR-004, ADR-017
 * Threading: confined (one owner; not safe for concurrent use)
 * Notes: The Go reference (protocol/transport/dedup.go) step for step, held to
 * it by the committed transport/dedup_migration.json. The key is the
 * transport-independent conversation plus the message id, so the same frame
 * over BLE, a fast path, the mesh and the relay reaches the domain once, and
 * one peer cannot suppress another's message by sending its id first.
 * Bounded by the register's DEDUP_CACHE (ids, days); oldest evicted first.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** The bounded window of recently admitted frames. */
public final class FrameDedup {

    private static final int ID_BYTES = 16;
    private static final long MS_PER_DAY = 24L * 60 * 60 * 1000;

    private record Entry(ByteBuffer key, long expiresMs) {}

    private final int limit;
    private final long windowMs;
    private final Map<ByteBuffer, Long> expiry = new HashMap<>();
    private final ArrayDeque<Entry> order = new ArrayDeque<>();

    /** Uses the register's DEDUP_CACHE. */
    public FrameDedup() {
        this(LumosConstants.DEDUP_CACHE_IDS, LumosConstants.DEDUP_CACHE_DAYS * MS_PER_DAY);
    }

    /**
     * @param limit the most keys remembered
     * @param windowMs how long a key is remembered
     */
    public FrameDedup(final int limit, final long windowMs) {
        this.limit = limit;
        this.windowMs = windowMs;
    }

    /**
     * @param conversation the transport-independent conversation id, 16 bytes
     * @param messageId the message id, 16 bytes
     * @return the dedup key
     */
    public static ByteBuffer keyOf(final byte[] conversation, final byte[] messageId) {
        if (conversation.length != ID_BYTES || messageId.length != ID_BYTES) {
            throw new IllegalArgumentException("ids are 16 bytes");
        }
        final byte[] k = Arrays.copyOf(conversation, ID_BYTES * 2);
        System.arraycopy(messageId, 0, k, ID_BYTES, ID_BYTES);
        return ByteBuffer.wrap(k).asReadOnlyBuffer();
    }

    /** @return how many keys are remembered */
    public int size() {
        return expiry.size();
    }

    private void popOldest() {
        final Entry head = order.removeFirst();
        final Long current = expiry.get(head.key());
        if (current != null && current == head.expiresMs()) {
            expiry.remove(head.key());
        }
    }

    /**
     * Whether a key is remembered and unexpired, changing nothing. A receiver that must commit a
     * frame before remembering it - so a crash mid-commit cannot lose the frame - asks this first and
     * admits after the commit.
     *
     * @param key from {@link #keyOf}
     * @param nowMs the clock
     * @return true for a frame already admitted within its window
     */
    public boolean contains(final ByteBuffer key, final long nowMs) {
        final Long seen = expiry.get(key);
        return seen != null && seen > nowMs;
    }

    /**
     * Reports whether a frame is new and remembers it.
     *
     * @param key from {@link #keyOf}
     * @param nowMs the clock
     * @return true the first time within the window; false for a duplicate, which changes nothing
     */
    public boolean admit(final ByteBuffer key, final long nowMs) {
        while (!order.isEmpty() && order.peekFirst().expiresMs() <= nowMs) {
            popOldest();
        }
        final Long seen = expiry.get(key);
        if (seen != null && seen > nowMs) {
            return false;
        }
        final long exp = nowMs + windowMs;
        expiry.put(key, exp);
        order.addLast(new Entry(key, exp));
        while (expiry.size() > limit) {
            popOldest();
        }
        return true;
    }
}

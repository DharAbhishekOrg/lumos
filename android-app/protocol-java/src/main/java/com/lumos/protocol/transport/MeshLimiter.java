/*
 * Lumos - android-app/protocol-java / The relay limits: how much a phone forwards for each neighbour and in all, per window (SRS-MSH-010, CR-014), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MSH-010, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, SRS-SAF-002
 * ADRs: ADR-017
 * Threading: confined (one owner; not safe for concurrent use)
 * Notes: The Go reference (protocol/transport/meshlimit.go) step for step,
 * held to it by the committed transport/mesh_limits.json. Counts are kept per
 * fixed window (floor of unix seconds / MESH_RELAY_WINDOW_SEC), per neighbour
 * (the keyed link the envelope arrived over) and in all; a higher window
 * resets every count, a clock going backwards refunds nothing. Under load the
 * limits shrink to MESH_RELAY_CONSTRAINED_PCT of themselves (never below one);
 * a paused phone forwards nothing. The neighbour table is bounded by
 * MESH_RELAY_NEIGHBOUR_TABLE: the neighbour admitted least recently goes first,
 * ties by admission order. A refusal changes nothing. Deliveries are never
 * limited: relayStep consults the limiter only for a forward.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.wire.Frame;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/** One phone's forwarding budget, per neighbour and in all. */
public final class MeshLimiter {

    /** The neighbour identity's length in bytes. */
    public static final int NEIGHBOUR_BYTES = 32;

    private static final long WINDOW_SEC = LumosConstants.MESH_RELAY_WINDOW_SEC_DEFAULT;
    private static final int PERCENT =
            100; // lumoslint:allow-literal - the percentage denominator, not a register value

    /** The phone's state, as the platform reports it (S7/S8 wiring). */
    public enum Load {
        /** The register's limits apply. */
        NORMAL("normal"),
        /** Low battery or heat: MESH_RELAY_CONSTRAINED_PCT of the limits apply. */
        CONSTRAINED("constrained"),
        /** Mesh is paused: nothing is forwarded. */
        PAUSED("paused");

        private final String wire;

        Load(final String wire) {
            this.wire = wire;
        }

        /** @return the vector name */
        public String wire() {
            return wire;
        }

        /**
         * @param name a vector name
         * @return the load, or null for an unknown name
         */
        public static Load of(final String name) {
            for (final Load l : values()) {
                if (l.wire.equals(name)) {
                    return l;
                }
            }
            return null;
        }
    }

    /** The limiter's answer to one forward, in the order the checks run. */
    public enum Outcome {
        /** Counted; forward it. */
        ADMITTED("admitted"),
        /** Mesh is paused on this phone. */
        REFUSED_PAUSED("refused_paused"),
        /** This neighbour had its share this window. */
        REFUSED_NEIGHBOUR("refused_neighbour"),
        /** This phone forwarded its total this window. */
        REFUSED_TOTAL("refused_total");

        private final String wire;

        Outcome(final String wire) {
            this.wire = wire;
        }

        /** @return the vector name */
        public String wire() {
            return wire;
        }
    }

    private static final class Seen {
        private int count;
        private long tick;

        Seen(final long tick) {
            this.count = 1;
            this.tick = tick;
        }
    }

    private final int perNeighbour;
    private final int total;
    private final int pct;
    private final int table;
    private long window;
    private long tick;
    private int totalCount;
    private Map<ByteBuffer, Seen> seen = new HashMap<>();

    /**
     * Uses the register's values.
     *
     * @throws IllegalStateException when the register is outside its own bounds
     */
    public MeshLimiter() {
        this(
                LumosConstants.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_DEFAULT,
                LumosConstants.MESH_RELAY_TOTAL_PER_WINDOW_DEFAULT,
                LumosConstants.MESH_RELAY_CONSTRAINED_PCT_DEFAULT,
                LumosConstants.MESH_RELAY_NEIGHBOUR_TABLE_DEFAULT);
        if (perNeighbour < LumosConstants.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_MIN
                || perNeighbour > LumosConstants.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_MAX
                || total < LumosConstants.MESH_RELAY_TOTAL_PER_WINDOW_MIN
                || total > LumosConstants.MESH_RELAY_TOTAL_PER_WINDOW_MAX
                || pct < LumosConstants.MESH_RELAY_CONSTRAINED_PCT_MIN
                || pct > LumosConstants.MESH_RELAY_CONSTRAINED_PCT_MAX
                || table < LumosConstants.MESH_RELAY_NEIGHBOUR_TABLE_MIN
                || table > LumosConstants.MESH_RELAY_NEIGHBOUR_TABLE_MAX) {
            throw new IllegalStateException("mesh: relay limits outside register bounds");
        }
    }

    /**
     * Explicit limits, for tests and vectors.
     *
     * @param perNeighbour forwards per neighbour per window
     * @param total forwards in all per window
     * @param constrainedPct the share of both under load, in percent
     * @param table the most neighbours remembered
     */
    public MeshLimiter(final int perNeighbour, final int total, final int constrainedPct, final int table) {
        this.perNeighbour = perNeighbour;
        this.total = total;
        this.pct = constrainedPct;
        this.table = table;
    }

    /**
     * @param nowSec seconds since 1970
     * @return floor(nowSec / MESH_RELAY_WINDOW_SEC); 0 before 1970
     */
    public static long window(final long nowSec) {
        return nowSec < 0 ? 0 : nowSec / WINDOW_SEC;
    }

    /**
     * @param identity the neighbour's authenticated identity key, 32 bytes
     * @return the neighbour key the limiter counts under
     */
    public static ByteBuffer neighbour(final byte[] identity) {
        if (identity.length != NEIGHBOUR_BYTES) {
            throw new IllegalArgumentException("a neighbour identity is 32 bytes");
        }
        return ByteBuffer.wrap(identity.clone()).asReadOnlyBuffer();
    }

    /** @return how many forwards this window has counted */
    public int total() {
        return totalCount;
    }

    /** @return how many neighbours are remembered */
    public int neighbours() {
        return seen.size();
    }

    /**
     * @param neighbour from {@link #neighbour}
     * @return that neighbour's forwards this window; 0 when not remembered
     */
    public int countOf(final ByteBuffer neighbour) {
        final Seen s = seen.get(neighbour);
        return s == null ? 0 : s.count;
    }

    /**
     * Asks whether one forward for a neighbour may go now, and counts it when it may. The checks run
     * in a fixed order: the window, paused, the neighbour's share, the phone's total. A refusal
     * changes nothing.
     *
     * @param neighbour from {@link #neighbour}
     * @param nowSec this phone's clock, seconds since 1970
     * @param load the phone's state
     * @return the outcome
     */
    public Outcome step(final ByteBuffer neighbour, final long nowSec, final Load load) {
        final long w = window(nowSec);
        if (w > window) {
            window = w;
            totalCount = 0;
            seen = new HashMap<>();
        }
        if (load == Load.PAUSED) {
            return Outcome.REFUSED_PAUSED;
        }
        final boolean constrained = load == Load.CONSTRAINED;
        final int per = constrained ? constrained(perNeighbour) : perNeighbour;
        final int tot = constrained ? constrained(total) : total;
        final Seen s = seen.get(neighbour);
        if (s != null && s.count >= per) {
            return Outcome.REFUSED_NEIGHBOUR;
        }
        if (totalCount >= tot) {
            return Outcome.REFUSED_TOTAL;
        }
        admit(neighbour, s);
        return Outcome.ADMITTED;
    }

    /** floor(limit * pct / PERCENT), never below one. */
    private int constrained(final int limit) {
        final int scaled = limit * pct / PERCENT;
        return scaled < 1 ? 1 : scaled;
    }

    private void admit(final ByteBuffer neighbour, final Seen existing) {
        tick++;
        totalCount++;
        if (existing != null) {
            existing.count++;
            existing.tick = tick;
            return;
        }
        if (seen.size() >= table) {
            evictOldest();
        }
        seen.put(neighbour, new Seen(tick));
    }

    /** Forgets the neighbour admitted least recently (the smallest tick; ticks are unique). */
    private void evictOldest() {
        ByteBuffer oldest = null;
        long oldestTick = 0;
        for (final Map.Entry<ByteBuffer, Seen> e : seen.entrySet()) {
            if (oldest == null || e.getValue().tick < oldestTick) {
                oldest = e.getKey();
                oldestTick = e.getValue().tick;
            }
        }
        if (oldest != null) {
            seen.remove(oldest);
        }
    }

    /**
     * Runs the ADR-017 relay rules and then, for a forward only, this phone's relay limits: a forward
     * the limiter refuses becomes DROP_LIMITED with no hops to pass on. Deliveries and every other
     * verdict are returned as {@link MeshRelay#check} gave them, and the limiter is not asked.
     *
     * @param envelope the envelope header the link opened
     * @param payload its payload: the original's encoded bytes
     * @param nowSec this phone's clock, seconds since 1970
     * @param view what this phone knows
     * @param limiter this phone's forwarding budget
     * @param neighbour the link's peer, from {@link #neighbour}
     * @param load the phone's state
     * @return the decision
     */
    public static MeshRelay.Decision relayStep(
            final Frame.Header envelope,
            final byte[] payload,
            final long nowSec,
            final MeshRelay.View view,
            final MeshLimiter limiter,
            final ByteBuffer neighbour,
            final Load load) {
        final MeshRelay.Decision d = MeshRelay.check(envelope, payload, nowSec, view);
        if (d.verdict() != MeshRelay.Verdict.FORWARD) {
            return d;
        }
        if (limiter.step(neighbour, nowSec, load) != Outcome.ADMITTED) {
            return new MeshRelay.Decision(MeshRelay.Verdict.DROP_LIMITED, 0);
        }
        return d;
    }
}

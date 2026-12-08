/*
 * Lumos - android-app/app / Transport counts for debug builds: how the nearby link and the relay are doing, nothing else.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-015, SRS-TRN-015
 * ADRs: ADR-017
 * Threading: any (atomic counters)
 * Notes: WP-06 S12a. Privacy-scrubbed by construction: only counts since the
 * app started, held in memory. No person, conversation, message, time,
 * address or payload is ever recorded, so nothing here can identify anyone or
 * be joined across people (TRS-TRN-016). Nothing is stored, logged or sent;
 * the apps do not log at all (lumoslint's no-logging rule). The counts are
 * shown only in debug builds, at the foot of the Profile tab (SRS-TRN-015).
 * The route book owns one. The iOS twin is TransportMetrics.swift.
 */

package com.lumos.app.relay;

import java.util.concurrent.atomic.AtomicLong;

/** Counts of what the transports did since the app started. */
public final class TransportMetrics {

    /**
     * The counts at one moment.
     *
     * @param nearbySent items the nearby link delivered
     * @param nearbyFailed items the nearby link could not deliver
     * @param nearbyDuplicates items that arrived again and were dropped
     * @param linksUp times a matched person became reachable on a local link
     * @param linksLost times one stopped being
     * @param relayAnswered relay runs where the relay answered
     * @param relayDown relay runs where it did not
     */
    public record Snapshot(
            long nearbySent,
            long nearbyFailed,
            long nearbyDuplicates,
            long linksUp,
            long linksLost,
            long relayAnswered,
            long relayDown) {

        /** @return one line for a debug screen, in plain words */
        public String summary() {
            return "Nearby: " + nearbySent + " sent, " + nearbyFailed + " failed, " + nearbyDuplicates
                    + " repeats dropped · Links: " + linksUp + " up, " + linksLost + " lost · Internet: "
                    + relayAnswered + " answered, " + relayDown + " not";
        }
    }

    private final AtomicLong nearbySent = new AtomicLong();
    private final AtomicLong nearbyFailed = new AtomicLong();
    private final AtomicLong nearbyDuplicates = new AtomicLong();
    private final AtomicLong linksUp = new AtomicLong();
    private final AtomicLong linksLost = new AtomicLong();
    private final AtomicLong relayAnswered = new AtomicLong();
    private final AtomicLong relayDown = new AtomicLong();

    /**
     * The nearby link reported what became of one item.
     *
     * @param delivered whether it arrived
     */
    public void nearbyOutcome(final boolean delivered) {
        (delivered ? nearbySent : nearbyFailed).incrementAndGet();
    }

    /** An item arrived again and was dropped before the chat store. */
    public void nearbyDuplicate() {
        nearbyDuplicates.incrementAndGet();
    }

    /** A matched person became reachable on a local link (counted on the change). */
    void linkUp() {
        linksUp.incrementAndGet();
    }

    /** A matched person stopped being reachable on a local link. */
    void linkLost() {
        linksLost.incrementAndGet();
    }

    /**
     * A relay run ended.
     *
     * @param answered whether the relay answered
     */
    void relayRun(final boolean answered) {
        (answered ? relayAnswered : relayDown).incrementAndGet();
    }

    /** @return the counts now */
    public Snapshot snapshot() {
        return new Snapshot(
                nearbySent.get(),
                nearbyFailed.get(),
                nearbyDuplicates.get(),
                linksUp.get(),
                linksLost.get(),
                relayAnswered.get(),
                relayDown.get());
    }
}

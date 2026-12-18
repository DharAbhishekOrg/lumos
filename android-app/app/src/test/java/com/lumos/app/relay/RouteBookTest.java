/*
 * Lumos - android-app/app / Tests: the route book follows the orchestrator, whatever order the adapters speak in.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-008, TRS-TRN-015, TRS-TST-001
 * ADRs: ADR-004, ADR-017
 * Threading: test-only
 * Notes: The states asserted here are the ones the Go reference gives for
 * the same event sequences (protocol/transport/orchestrator.go, replayed on
 * every platform by orchestrator_timelines.json).
 */

package com.lumos.app.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.transport.PeerRoute;
import org.junit.jupiter.api.Test;

final class RouteBookTest {

    private static byte[] id(final int n) {
        final byte[] b = new byte[16];
        b[0] = (byte) n;
        return b;
    }

    @Test
    void aMatchWithNoPathIsQueuedAndTheRelayMakesItRemote() {
        final RouteBook book = new RouteBook();
        assertEquals(PeerRoute.State.QUEUED, book.stateOf(id(1)));
        book.relay(true);
        assertEquals(PeerRoute.State.REMOTE_RELAY, book.stateOf(id(1)));
        assertEquals(
                PeerRoute.State.REMOTE_RELAY, book.stateOf(id(2)), "a conversation first touched later starts there");
        book.relay(false);
        assertEquals(PeerRoute.State.QUEUED, book.stateOf(id(1)));
        assertFalse(book.here(id(1)));
    }

    @Test
    void aLinkMakesThemHereAndLosingItFallsBackToTheRelay() {
        final RouteBook book = new RouteBook();
        book.relay(true);
        book.visible(true);
        book.linkUp(id(1));
        assertEquals(PeerRoute.State.LOCAL_ACTIVE, book.stateOf(id(1)));
        assertTrue(book.here(id(1)));
        assertFalse(book.here(id(2)), "only the person whose link is up");
        book.linkLost(id(1));
        assertEquals(PeerRoute.State.REMOTE_RELAY, book.stateOf(id(1)));
        assertFalse(book.here(id(1)));
    }

    @Test
    void visibleNearbyOffEndsEveryLinkAndALinkNeedsItOn() {
        final RouteBook book = new RouteBook();
        book.visible(true);
        book.linkUp(id(1));
        book.linkUp(id(2));
        book.visible(false);
        assertFalse(book.here(id(1)));
        assertFalse(book.here(id(2)));
        assertEquals(PeerRoute.State.QUEUED, book.stateOf(id(1)), "no relay heard yet: queued");
        book.linkUp(id(1));
        assertFalse(book.here(id(1)), "a link report while Visible Nearby is off proves nothing");
    }

    @Test
    void theOrderTheAdaptersSpeakInDoesNotMatter() {
        final RouteBook a = new RouteBook();
        a.visible(true);
        a.relay(true);
        a.linkUp(id(1));
        final RouteBook b = new RouteBook();
        b.relay(true);
        b.visible(true);
        b.linkUp(id(1));
        assertEquals(a.stateOf(id(1)), b.stateOf(id(1)));
        a.relay(true);
        a.visible(true);
        assertEquals(PeerRoute.State.LOCAL_ACTIVE, a.stateOf(id(1)), "repeating a book-wide fact changes nothing");
    }

    @Test
    void theCountsFollowRealChangesAndHoldNoIdentifiers() {
        final RouteBook book = new RouteBook();
        book.visible(true);
        book.linkUp(id(1));
        book.linkUp(id(1));
        book.linkUp(id(2));
        book.linkLost(id(1));
        book.linkLost(id(1));
        book.visible(false);
        book.relay(true);
        book.relay(true);
        book.relay(false);
        book.metrics().nearbyOutcome(true);
        book.metrics().nearbyOutcome(false);
        book.metrics().nearbyDuplicate();
        book.metrics().wifiMet();
        book.metrics().wifiMet();
        book.metrics().wifiCarried();
        final TransportMetrics.Snapshot s = book.metrics().snapshot();
        assertEquals(2, s.linksUp(), "a repeated report is not a new link");
        assertEquals(2, s.linksLost(), "one card gone, one ended by Visible Nearby going off");
        assertEquals(2, s.relayAnswered(), "every run counts, not only changes");
        assertEquals(1, s.relayDown());
        assertEquals(1, s.nearbySent());
        assertEquals(1, s.nearbyFailed());
        assertEquals(1, s.nearbyDuplicates());
        assertEquals(2, s.wifiMet());
        assertEquals(1, s.wifiCarried());
        assertEquals(
                "Nearby: 1 sent, 1 failed, 1 repeats dropped · Links: 2 up, 2 lost · Internet: 2 answered, 1 not"
                        + " · Wi-Fi: 2 met, 1 carried",
                s.summary(),
                "numbers and plain words only");
    }
}

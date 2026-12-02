/*
 * Lumos - android-app/app / The RELAY_ROUTE swap between matched phones, over the nearby consent link.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-RMT-001, SRS-RMT-016, SRS-MAT-005, SRS-MAT-006, SRS-TRN-010
 * ADRs: ADR-002, ADR-016
 * Threading: any for the MatchedLinks.Routes calls; the exchange runs on the relay executor, the desk on its own
 * Notes: Two matched phones can only reach each other through the relay once
 * each holds the other's RELAY_ROUTE (CR-005), and that route can only cross
 * nearby. This connects the consent desk (which owns the consent gate and
 * the link) to the route exchange (which owns what a route says), each on
 * its own serial executor, with explicit hops between them.
 *
 * An offer counts as done only when the link reports it DELIVERED to the
 * peer's phone. Until then it is in flight; if the link reports it
 * unreachable - the person left, or an interest item to them was still
 * queued, or the gate refused - it is forgotten, and the next sign the person
 * is reachable (their card, another item landing) offers it again. A route
 * the relay layer cannot offer yet (no registration before the first relay
 * pass) is simply not offered; the next sign tries again. A route that
 * changes (a re-registration's new routing id) is offered once more. A
 * route from the peer is taken with the state the gate just checked
 * (MATCHED). Nothing here decides consent.
 */

package com.lumos.app.relay;

import com.lumos.app.match.MatchedLinks;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.match.MatchMachine;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** Offers and takes RELAY_ROUTE between matched phones nearby. */
public final class NearbyRoutes implements MatchedLinks.Routes {

    /** Where this phone's routes go: the desk, on its own executor. */
    public interface Sender {
        /**
         * Sends a route through the consent gate.
         *
         * @param peerKey their card key
         * @param route the payload
         * @return false when nothing was sent
         */
        boolean sendRoute(String peerKey, byte[] route);
    }

    private final Executor relay;
    private final Executor desk;
    private final Supplier<RouteExchange> exchange;
    private final Sender sender;

    // Relay-executor state.
    private final Map<String, byte[]> inFlight = new HashMap<>();
    private final Map<String, byte[]> delivered = new HashMap<>();

    /**
     * @param relay the relay executor, where the route exchange lives
     * @param desk the desk's executor
     * @param exchange the route exchange, or null while the chat runtime is not booted
     * @param sender the desk's route sender
     */
    public NearbyRoutes(
            final Executor relay, final Executor desk, final Supplier<RouteExchange> exchange, final Sender sender) {
        this.relay = relay;
        this.desk = desk;
        this.exchange = exchange;
        this.sender = sender;
    }

    @Override
    public void reachable(final String peerKey, final byte[] matchId) {
        final byte[] id = matchId.clone();
        relay.execute(() -> offer(peerKey, id));
    }

    @Override
    public void routeArrived(final String peerKey, final byte[] matchId, final byte[] payload) {
        final byte[] id = matchId.clone();
        final byte[] route = payload.clone();
        relay.execute(() -> {
            final RouteExchange ex = exchange.get();
            if (ex == null) {
                return;
            }
            try {
                ex.take(id, MatchMachine.State.MATCHED, route);
            } catch (final StoreException notStored) {
                // The peer sends it again whenever it changes; nothing is half-taken.
            }
        });
    }

    @Override
    public void routeOutcome(final String peerKey, final boolean wasDelivered) {
        relay.execute(() -> {
            final byte[] sent = inFlight.remove(peerKey);
            if (wasDelivered && sent != null) {
                delivered.put(peerKey, sent);
            }
        });
    }

    /** Relay executor. */
    private void offer(final String peerKey, final byte[] matchId) {
        if (inFlight.containsKey(peerKey)) {
            return;
        }
        final RouteExchange ex = exchange.get();
        if (ex == null) {
            return;
        }
        final Optional<byte[]> route;
        try {
            route = ex.offer(matchId, MatchMachine.State.MATCHED);
        } catch (final StoreException unreadable) {
            return;
        }
        if (!route.isPresent() || Arrays.equals(route.get(), delivered.get(peerKey))) {
            return;
        }
        final byte[] payload = route.get();
        inFlight.put(peerKey, payload);
        desk.execute(() -> {
            if (!sender.sendRoute(peerKey, payload)) {
                relay.execute(() -> inFlight.remove(peerKey));
            }
        });
    }
}

/*
 * Lumos - android-app/app / The route toward each matched person, written only by the orchestrator.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-UX-002, SRS-RMT-018
 * ADRs: ADR-004, ADR-016, ADR-017
 * Threading: any (synchronized; every step is a pure PeerRoute step)
 * Notes: WP-06 S7f, the first adapter step of S7 and the plan's guardrail:
 * "only the orchestrator writes route state; no adapter may promote itself".
 * One PeerRoute (S2, held to the Go reference by the committed timelines)
 * per conversation. Adapters only report events: Visible Nearby on or off;
 * a matched person reachable on a consent link (PEER_DISCOVERED then
 * SESSION_ESTABLISHED); their card gone from the feed (LOCAL_LINK_LOST); the
 * relay reachable or not after a pass (RELAY_UP / RELAY_DOWN). Book-wide
 * events reach every conversation, and a conversation first touched later
 * starts from them, so the order the adapters speak in never matters.
 *
 * "Here now" is the route being in a local session (secure session, BLE or
 * fast local) - no timer of our own, unlike the NearbyPresence window this
 * replaces. Memory only: nothing is stored, logged or sent. The iOS twin is
 * RouteBook.swift (S8f).
 */

package com.lumos.app.relay;

import com.lumos.protocol.transport.PeerRoute;
import java.util.HashMap;
import java.util.Map;

/** The route toward each matched person. */
public final class RouteBook {

    private final Map<String, PeerRoute> routes = new HashMap<>();
    private final TransportMetrics metrics = new TransportMetrics();
    private boolean visible;
    private boolean relayUp;

    private PeerRoute routeOf(final String key) {
        PeerRoute r = routes.get(key);
        if (r == null) {
            r = PeerRoute.initial();
            if (visible) {
                r = r.step(PeerRoute.Event.VISIBLE_ON, false, 0);
            }
            r = r.step(PeerRoute.Event.MATCHED, false, 0);
            if (relayUp) {
                r = r.step(PeerRoute.Event.RELAY_UP, false, 0);
            }
        }
        return r;
    }

    private void step(final String key, final PeerRoute.Event event) {
        routes.put(key, routeOf(key).step(event, false, 0));
    }

    private void stepAll(final PeerRoute.Event event) {
        routes.replaceAll((key, r) -> {
            final PeerRoute next = r.step(event, false, 0);
            if (local(r.state()) && !local(next.state())) {
                metrics.linkLost();
            }
            return next;
        });
    }

    /**
     * Visible Nearby turned on or off.
     *
     * @param on whether it is on
     */
    public synchronized void visible(final boolean on) {
        if (on != visible) {
            visible = on;
            stepAll(on ? PeerRoute.Event.VISIBLE_ON : PeerRoute.Event.VISIBLE_OFF);
        }
    }

    /**
     * A relay pass found the relay reachable or not.
     *
     * @param up whether it answered
     */
    public synchronized void relay(final boolean up) {
        metrics.relayRun(up);
        if (up != relayUp) {
            relayUp = up;
            stepAll(up ? PeerRoute.Event.RELAY_UP : PeerRoute.Event.RELAY_DOWN);
        }
    }

    /**
     * Their consent link is up: they were seen and the sealed session holds.
     *
     * @param matchId the conversation
     */
    public synchronized void linkUp(final byte[] matchId) {
        final String key = Hex.encode(matchId);
        final boolean was = local(routeOf(key).state());
        step(key, PeerRoute.Event.PEER_DISCOVERED);
        step(key, PeerRoute.Event.SESSION_ESTABLISHED);
        if (!was && local(routes.get(key).state())) {
            metrics.linkUp();
        }
    }

    /**
     * Their card left the feed: the local link is gone.
     *
     * @param matchId the conversation
     */
    public synchronized void linkLost(final byte[] matchId) {
        final String key = Hex.encode(matchId);
        final boolean was = local(routeOf(key).state());
        step(key, PeerRoute.Event.LOCAL_LINK_LOST);
        if (was && !local(routes.get(key).state())) {
            metrics.linkLost();
        }
    }

    /** @return the transport counts (debug builds show them; S12a) */
    public TransportMetrics metrics() {
        return metrics;
    }

    /**
     * @param matchId the conversation
     * @return where its route stands now
     */
    public synchronized PeerRoute.State stateOf(final byte[] matchId) {
        return routeOf(Hex.encode(matchId)).state();
    }

    /**
     * @param matchId the conversation
     * @return whether they are reachable on a local link now ("Here now")
     */
    public synchronized boolean here(final byte[] matchId) {
        return local(stateOf(matchId));
    }

    private static boolean local(final PeerRoute.State s) {
        return s == PeerRoute.State.SECURE_SESSION
                || s == PeerRoute.State.LOCAL_ACTIVE
                || s == PeerRoute.State.FAST_LOCAL;
    }
}

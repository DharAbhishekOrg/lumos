/*
 * Lumos - android-app/app / The local Wi-Fi lanes beside Bluetooth: the same-Wi-Fi path and, where it runs, Wi-Fi Aware.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, TRS-TRN-007, SRS-TRN-003, SRS-NFR-REL-012
 * ADRs: ADR-018
 * Threading: link executor for everything but construction, as the engines run there
 * Notes: WP-06 S10 split NearbyDiscovery's one Wi-Fi lane into a list, so
 * Wi-Fi Aware (Android 13+) is a second lane built exactly as the
 * same-Wi-Fi one (S9b) is: its own DiscoveryEngine over its LanLinks, fed by
 * its LanDiscovery. Each lane starts, ticks, stops and carries consent
 * items the same way; a consent item goes by the first lane that holds a
 * link to that person. A lane that cannot run (no Wi-Fi, no permission)
 * simply finds nobody, and Bluetooth carries on.
 */

package com.lumos.app.nearby;

import com.lumos.app.ble.ConsentListener;
import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.MeetDesk;
import com.lumos.app.lan.LanDiscovery;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The local Wi-Fi lanes. */
final class LocalLanes {

    /** One lane: its engine and its service discovery. */
    private record Lane(DiscoveryEngine engine, LanDiscovery lan) {}

    private final List<Lane> lanes = new ArrayList<>();

    /** Adds a lane; construction only. */
    void add(final DiscoveryEngine engine, final LanDiscovery lan) {
        lanes.add(new Lane(engine, lan));
    }

    /** @param into the meet-by-code desks; each lane's engine joins them */
    void desks(final List<MeetDesk> into) {
        lanes.forEach(lane -> into.add(lane.engine.rendezvous()));
    }

    /** Visible Nearby on: each lane's engine and discovery start. */
    void start() {
        for (final Lane lane : lanes) {
            lane.engine.start();
            lane.lan.start();
        }
    }

    /** Each tick: sightings repeated, engines ticked, and who is on a card collected. */
    void tick(final long now, final Set<String> onCards) {
        for (final Lane lane : lanes) {
            lane.lan.resight();
            lane.engine.tick(now);
            lane.engine.cards().forEach(card -> onCards.add(card.peerKey()));
        }
    }

    /** Visible Nearby off: each lane stops. */
    void stop() {
        for (final Lane lane : lanes) {
            lane.lan.stop();
            lane.engine.stop();
        }
    }

    /** @param listener the desk's consent listener, on every lane */
    void onConsent(final ConsentListener listener) {
        lanes.forEach(lane -> lane.engine.setOnConsent(listener));
    }

    /** @return true when a lane with a link to that person took the item */
    boolean send(final String peerKey, final int messageClass, final byte[] id, final byte[] payload, final long now) {
        for (final Lane lane : lanes) {
            if (lane.engine.sendConsent(peerKey, messageClass, id, payload, now)) {
                return true;
            }
        }
        return false;
    }
}

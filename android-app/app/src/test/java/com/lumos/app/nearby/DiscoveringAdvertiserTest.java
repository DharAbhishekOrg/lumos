/*
 * Lumos - android-app/app / Tests: discovery runs exactly while the person is visible and the app is open.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-BAT-002, SRS-NBY-017
 * ADRs: ADR-002
 * Threading: test-only
 * Notes: The Java twin of the iOS DiscoveringAdvertiserTests. The real
 * VisibleNearbyController over a real in-memory store drives the real
 * DiscoveringAdvertiser; the radio and the discovery are stand-ins that
 * record whether they run. SRS-NFR-BAT-002: high-intensity discovery stops
 * when Visible Nearby is turned off or the app leaves the screen, and a radio
 * refusal stops it too.
 */

package com.lumos.app.nearby;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.ble.BleAdvertiser;
import com.lumos.app.ble.BlePermissions;
import com.lumos.app.onboarding.DiscoveryVisibility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DiscoveringAdvertiserTest {

    private static final class Radio implements BleAdvertiser {
        boolean running;

        @Override
        public void startHint(final byte[] serviceData, final byte[] scanResponse, final Listener listener) {
            running = true;
        }

        @Override
        public void startDegraded(final Listener listener) {
            running = true;
        }

        @Override
        public void stop() {
            running = false;
        }
    }

    private static final class Looking implements DiscoveringAdvertiser.Discovery {
        boolean running;

        @Override
        public void start() {
            running = true;
        }

        @Override
        public void stop() {
            running = false;
        }
    }

    private final Fixtures.TestClock clock = new Fixtures.TestClock(1_792_917_000_000L);
    private final Radio radio = new Radio();
    private final Looking discovery = new Looking();
    private Fixtures.Stack stack;
    private VisibleNearbyController controller;

    @BeforeEach
    void open() throws Exception {
        stack = Fixtures.openInMemory(clock);
        final DiscoveringAdvertiser advertiser = new DiscoveringAdvertiser(radio);
        advertiser.attach(discovery);
        controller = new VisibleNearbyController(new DiscoveryVisibility(stack.store()), advertiser, clock, f -> { },
                Runnable::run);
        controller.load();
    }

    @AfterEach
    void close() throws Exception {
        stack.close();
    }

    @Test
    void discoveryRunsExactlyWhileVisibleAndOpen() {
        controller.refresh();
        assertFalse(discovery.running, "off: nobody is looked for");

        controller.turnOn(DiscoveryVisibility.Selection.defaultSession());
        assertTrue(radio.running && discovery.running, "visible and open: seen and seeing");

        controller.setForeground(false);
        assertFalse(radio.running || discovery.running, "leaving the app stops both at once");
        controller.setForeground(true);
        assertTrue(discovery.running, "and coming back resumes both");

        controller.turnOff();
        assertFalse(radio.running || discovery.running, "Turn off stops both at once");
    }

    @Test
    void aRadioRefusalStopsDiscoveryToo() {
        controller.turnOn(DiscoveryVisibility.Selection.defaultSession());
        assertTrue(discovery.running);
        controller.radioFailed(BlePermissions.AdvertiseFailure.PERMISSION_MISSING);
        assertFalse(discovery.running, "no advertising, no looking");
    }

    @Test
    void discoveryThatArrivesLateStartsOnlyIfTheRadioIsOn() {
        final Radio otherRadio = new Radio();
        final DiscoveringAdvertiser advertiser = new DiscoveringAdvertiser(otherRadio);
        final Looking late = new Looking();
        advertiser.attach(late);
        assertFalse(late.running, "the radio is off: arriving starts nothing");
        advertiser.startDegraded(null);
        assertTrue(late.running);
        advertiser.stop();
        final Looking later = new Looking();
        advertiser.attach(later);
        assertFalse(later.running);
    }
}

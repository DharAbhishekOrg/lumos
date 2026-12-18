/*
 * Lumos - android-app/app / Wi-Fi discovery: advert, browse, resight, stop, and two phones meeting.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003, TRS-TST-001
 * ADRs: ADR-018
 * Threading: test-only
 * Notes: WP-06 S9b, the design's unit tests for discovery: a fresh,
 * well-formed instance name on each start and no TXT record; advertising
 * and browsing stop when Visible Nearby turns off; our own advert and names
 * not shaped like ours are ignored; a found phone becomes a hintless
 * "host:port" sighting and is repeated on each tick until lost. The last
 * test runs two real engines over loopback TCP, finding each other only
 * through a shared in-memory directory, and each shows one card. The
 * iPhone twin is LanDiscoveryTests.swift, holding the same rules.
 */

package com.lumos.app.lan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.nearby.PeerFixtures;
import com.lumos.protocol.hello.Hello;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class LanDiscoveryTest {

    private static final String HOST = "192.0.2.7";
    private static final String OTHER = "0123456789abcdef0123456789abcdef";

    /** Records what discovery asks of the directory. */
    private static final class FakeDirectory implements LanDiscovery.Directory {
        final List<String> calls = new ArrayList<>();
        String advertised;
        int advertisedPort;
        LanDiscovery.Browser browser;

        @Override
        public void advertise(final String instanceName, final int port) {
            calls.add("advertise");
            advertised = instanceName;
            advertisedPort = port;
        }

        @Override
        public void stopAdvertising() {
            calls.add("stopAdvertising");
            advertised = null;
        }

        @Override
        public void browse(final LanDiscovery.Browser b) {
            calls.add("browse");
            browser = b;
        }

        @Override
        public void stopBrowsing() {
            calls.add("stopBrowsing");
            browser = null;
        }
    }

    private static final class FakeServer implements LanDiscovery.Server {
        boolean canListen = true;
        boolean open;

        @Override
        public boolean openServer() {
            open = canListen;
            return canListen;
        }

        @Override
        public int port() {
            return open ? 40_123 : -1;
        }

        @Override
        public void close() {
            open = false;
        }
    }

    private final FakeDirectory directory = new FakeDirectory();
    private final FakeServer server = new FakeServer();
    private final List<ScanSighting> seen = new ArrayList<>();
    private final LanDiscovery discovery = new LanDiscovery(directory, server, Runnable::run, seen::add, () -> 1_000L);

    @Test
    void startAdvertisesAFreshWellFormedNameOnTheServersPortAndBrowses() {
        assertTrue(discovery.start());
        assertTrue(server.open);
        assertTrue(LanInstanceName.isWellFormed(directory.advertised));
        assertEquals(discovery.instanceName(), directory.advertised);
        assertEquals(40_123, directory.advertisedPort);
        assertEquals(List.of("advertise", "browse"), directory.calls);
        assertTrue(discovery.start(), "a second start is harmless");
        assertEquals(List.of("advertise", "browse"), directory.calls);
    }

    @Test
    void everyTurnOnGetsANewName() {
        discovery.start();
        final String first = discovery.instanceName();
        discovery.stop();
        discovery.start();
        assertNotEquals(first, discovery.instanceName());
    }

    @Test
    void turningOffWithdrawsTheAdvertStopsBrowsingAndClosesTheServer() {
        discovery.start();
        final LanDiscovery.Browser browser = directory.browser;
        discovery.stop();
        assertNull(discovery.instanceName());
        assertNull(directory.advertised);
        assertFalse(server.open);
        assertEquals(List.of("advertise", "browse", "stopBrowsing", "stopAdvertising"), directory.calls);
        browser.found(OTHER, HOST, 5000);
        discovery.resight();
        assertTrue(seen.isEmpty(), "nothing is sighted while off");
    }

    @Test
    void whenTheServerCannotListenNothingIsAdvertised() {
        server.canListen = false;
        assertFalse(discovery.start());
        assertTrue(directory.calls.isEmpty());
        assertNull(discovery.instanceName());
    }

    @Test
    void ourOwnAdvertAndNamesNotShapedLikeOursAreIgnored() {
        discovery.start();
        directory.browser.found(discovery.instanceName(), HOST, 5000);
        directory.browser.found("Abhi's Pixel", HOST, 5000);
        directory.browser.found(OTHER.toUpperCase(java.util.Locale.ROOT), HOST, 5000);
        directory.browser.found(OTHER, null, 5000);
        directory.browser.found(OTHER, HOST, 0);
        assertTrue(seen.isEmpty());
    }

    @Test
    void aFoundPhoneIsAHintlessSightingAtHostAndPortRepeatedUntilLost() {
        discovery.start();
        directory.browser.found(OTHER, HOST, 5000);
        assertEquals(1, seen.size());
        final ScanSighting s = seen.get(0);
        assertEquals(HOST + ":5000", s.linkToken());
        assertNull(s.serviceData(), "no hint over Wi-Fi");
        assertNull(s.scanResponse());
        assertEquals(LanDiscovery.NO_SIGNAL_DBM, s.rssiDbm());
        discovery.resight();
        discovery.resight();
        assertEquals(3, seen.size(), "each tick repeats a listed phone, as a Bluetooth scan does");
        directory.browser.lost(OTHER);
        discovery.resight();
        assertEquals(3, seen.size(), "a lost phone is no longer repeated");
    }

    // --- Two real phones that find each other only through the directory ---

    /** One in-memory network: adverts registered here are reported to every browser. */
    private static final class SharedNetwork {
        final Map<String, Integer> adverts = new ConcurrentHashMap<>();
        final List<LanDiscovery.Browser> browsers = new CopyOnWriteArrayList<>();

        LanDiscovery.Directory directory() {
            return new LanDiscovery.Directory() {
                private String mine;
                private LanDiscovery.Browser browsing;

                @Override
                public void advertise(final String instanceName, final int port) {
                    mine = instanceName;
                    adverts.put(instanceName, port);
                    for (final LanDiscovery.Browser b : browsers) {
                        b.found(instanceName, loopback(), port);
                    }
                }

                @Override
                public void stopAdvertising() {
                    adverts.remove(mine);
                }

                @Override
                public void browse(final LanDiscovery.Browser browser) {
                    browsing = browser;
                    browsers.add(browser);
                    adverts.forEach((n, p) -> browser.found(n, loopback(), p));
                }

                @Override
                public void stopBrowsing() {
                    browsers.remove(browsing);
                }
            };
        }

        static String loopback() {
            return InetAddress.getLoopbackAddress().getHostAddress();
        }
    }

    private static final LanLinks.Sockets LOOPBACK = new LanLinks.Sockets() {
        @Override
        public ServerSocket listen() throws java.io.IOException {
            return new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        }

        @Override
        public Socket connect(final String host, final int port) throws java.io.IOException {
            return new Socket(host, port);
        }
    };

    private final PeerFixtures fixtures = new PeerFixtures();
    private final AtomicInteger nonce = new AtomicInteger();
    private final List<Phone> phones = new ArrayList<>();

    LanDiscoveryTest() throws Exception {}

    private final class Phone {
        final ExecutorService links = Executors.newSingleThreadExecutor();
        final LanLinks radio = new LanLinks(LOOPBACK, links, System::currentTimeMillis);
        final DiscoveryEngine engine;
        final LanDiscovery lan;

        Phone(final int index, final SharedNetwork network) throws Exception {
            final PeerFixtures.Party party = fixtures.peer(index, 1);
            engine = links.submit(() -> {
                        final DiscoveryEngine e =
                                new DiscoveryEngine(radio, party::freshExchange, this::nextNonce, 10_000);
                        radio.bind(e);
                        e.start();
                        return e;
                    })
                    .get();
            lan = new LanDiscovery(network.directory(), radio, links, engine::onSighting, System::currentTimeMillis);
            phones.add(this);
        }

        private byte[] nextNonce() {
            final byte[] n = new byte[Hello.NONCE_LEN];
            final int v = nonce.incrementAndGet();
            n[0] = (byte) v;
            n[1] = (byte) (v >> 8);
            return n;
        }

        /** What the app's timer does on each tick: repeat Wi-Fi sightings, then tick the engine. */
        void tick() throws Exception {
            links.submit(() -> {
                        lan.resight();
                        engine.tick(System.currentTimeMillis());
                    })
                    .get();
        }

        int cards() throws Exception {
            return links.submit(() -> engine.cards().size()).get();
        }
    }

    @AfterEach
    void stopPhones() throws Exception {
        for (final Phone p : phones) {
            p.lan.stop();
            p.links.submit(p.radio::shutdown).get();
            p.links.shutdownNow();
        }
    }

    @Test
    void twoPhonesFindEachOtherThroughTheDirectoryAndEachShowsOneCard() throws Exception {
        final SharedNetwork network = new SharedNetwork();
        final Phone a = new Phone(0, network);
        final Phone b = new Phone(1, network);
        assertTrue(a.lan.start());
        assertTrue(b.lan.start());
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!(a.cards() == 1 && b.cards() == 1)) {
            if (System.nanoTime() > until) {
                throw new AssertionError("the two phones did not meet over Wi-Fi");
            }
            a.tick();
            b.tick();
            Thread.sleep(100);
        }
        for (int i = 0; i < 5; i++) {
            a.tick();
            b.tick();
        }
        assertEquals(1, a.cards(), "A shows B once, however often B is re-sighted");
        assertEquals(1, b.cards(), "B shows A once");
    }
}

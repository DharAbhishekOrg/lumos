/*
 * Lumos - android-app/app / Live discovery end to end: two phones, real threads, real stores.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-003, SRS-NBY-005, SRS-NBY-013, SRS-NBY-017, SRS-SAF-002, TRS-ENV-001
 * ADRs: ADR-002, ADR-013
 * Threading: test-only
 * Notes: NearbyDiscovery as AppHost composes it, with only the radio and the
 * scanner replaced by an in-memory air: each phone has its own link
 * executor, its own store and its own store executor, exactly as on a
 * device, and frames hop between phones' executors as the radio would. The
 * owner's rule is checked both ways: a phone that is not visible is neither
 * found nor finding.
 */

package com.lumos.app.nearby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.ble.BleScanner;
import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.DiscoveryIdentity;
import com.lumos.app.ble.LinkRadio;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.lan.LanDiscovery;
import com.lumos.app.lan.LanLinks;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.match.InterestLedger;
import com.lumos.app.match.PersistedBudget;
import com.lumos.app.profile.FieldValue;
import com.lumos.app.profile.LocalProfile;
import com.lumos.app.profile.PreviewBlob;
import com.lumos.app.profile.ProfileField;
import com.lumos.app.profile.ProfileFieldPolicy;
import com.lumos.app.store.RecordKind;
import com.lumos.protocol.hello.Hello;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** NearbyDiscovery over an in-memory air. */
final class NearbyDiscoveryTest {

    private static final long WAIT_MILLIS = 20_000L;

    private final PeerFixtures fixtures = new PeerFixtures();
    private final Map<String, Phone> air = new ConcurrentHashMap<>();
    private final List<AutoCloseable> closing = new ArrayList<>();
    /** False: the phones are out of Bluetooth range of each other (scan rounds report nobody). */
    private volatile boolean bluetoothInRange = true;

    NearbyDiscoveryTest() throws Exception {}

    /** One in-memory Wi-Fi network: every advert is reported to every browser (WP-06 S9b). */
    private static final class WifiNetwork {
        final Map<String, Integer> adverts = new ConcurrentHashMap<>();
        final List<LanDiscovery.Browser> browsers = new java.util.concurrent.CopyOnWriteArrayList<>();

        LanDiscovery.Directory member() {
            return new LanDiscovery.Directory() {
                private String mine;
                private LanDiscovery.Browser browsing;

                @Override
                public void advertise(final String instanceName, final int port) {
                    mine = instanceName;
                    adverts.put(instanceName, port);
                    for (final LanDiscovery.Browser b : browsers) {
                        b.found(instanceName, LOOPBACK_HOST, port);
                    }
                }

                @Override
                public void stopAdvertising() {
                    if (mine != null) {
                        adverts.remove(mine);
                    }
                }

                @Override
                public void browse(final LanDiscovery.Browser browser) {
                    browsing = browser;
                    browsers.add(browser);
                    adverts.forEach((name, port) -> browser.found(name, LOOPBACK_HOST, port));
                }

                @Override
                public void stopBrowsing() {
                    browsers.remove(browsing);
                }
            };
        }
    }

    private static final String LOOPBACK_HOST = InetAddress.getLoopbackAddress().getHostAddress();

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

    /** One phone: its radio, scanner, executors, store and discovery. */
    private final class Phone implements LinkRadio, BleScanner {
        final String token;
        final PeerFixtures.Party party;
        final ScheduledExecutorService links = Executors.newSingleThreadScheduledExecutor();
        final ExecutorService storage = Executors.newSingleThreadExecutor();
        final Fixtures.Stack stack;
        final NearbyDiscovery discovery;
        final Map<String, String[]> routes = new ConcurrentHashMap<>();
        volatile DiscoveryEngine engine;
        volatile boolean serving;
        volatile BleScanner.Listener scanning;
        volatile int connects;
        int serverHandles;

        Phone(final String token, final int index) throws Exception {
            this(token, index, null, false);
        }

        Phone(final String token, final int index, final WifiNetwork wifi) throws Exception {
            this(token, index, wifi, false);
        }

        final LanLinks lanLinks;

        /** @param keyed whether links are keyed (HELLO v2), as the app's are; consent needs it */
        Phone(final String token, final int index, final WifiNetwork wifi, final boolean keyed) throws Exception {
            this.token = token;
            this.party = fixtures.peer(index, 1);
            this.stack = Fixtures.openInMemory();
            closing.add(stack);
            closing.add(links::shutdownNow);
            closing.add(storage::shutdownNow);
            this.lanLinks = wifi == null ? null : new LanLinks(LOOPBACK, links, System::currentTimeMillis);
            if (lanLinks != null) {
                closing.add(lanLinks::shutdown);
            }
            final DiscoveryIdentity identity = new DiscoveryIdentity() {
                @Override
                public com.lumos.protocol.hello.HelloExchange freshExchange() {
                    return party.freshExchange();
                }

                @Override
                public DiscoveryIdentity.Handshake freshHandshake() {
                    try {
                        return keyed ? party.freshHandshake() : new DiscoveryIdentity.Handshake(freshExchange(), null);
                    } catch (final java.security.GeneralSecurityException unkeyable) {
                        throw new IllegalStateException(unkeyable);
                    }
                }
            };
            this.discovery = new NearbyDiscovery(
                    this,
                    this,
                    identity,
                    stack.store(),
                    links,
                    storage,
                    System::currentTimeMillis,
                    () -> {},
                    wifi == null ? null : new NearbyDiscovery.WifiSide(lanLinks, wifi.member()));
            air.put(token, this);
        }

        String key() throws Exception {
            return PresenceTable.keyFor(Hello.peerId(party.ed25519Public()));
        }

        void block(final String peerKey) throws Exception {
            storage.submit(() -> {
                        stack.store()
                                .put(
                                        RecordKind.BLOCK_ENTRY,
                                        null,
                                        "blocked".getBytes(StandardCharsets.UTF_8),
                                        HiddenPeers.naturalKey(peerKey));
                        return null;
                    })
                    .get();
        }

        // ---- LinkRadio, on this phone's link executor ----

        @Override
        public void bind(final DiscoveryEngine discovery) {
            this.engine = discovery;
        }

        @Override
        public boolean openServer() {
            serving = true;
            return true;
        }

        @Override
        public void close() {
            serving = false;
            for (final String handle : new ArrayList<>(routes.keySet())) {
                disconnect(handle);
            }
        }

        @Override
        public void connect(final String handle, final String linkToken) {
            connects++;
            final Phone target = air.get(linkToken);
            if (target == null || !target.serving) {
                links.execute(() -> engine.onLinkClosed(handle));
                return;
            }
            final String server = "s" + token + (++serverHandles);
            routes.put(handle, new String[] {linkToken, server});
            target.routes.put(server, new String[] {token, handle});
            target.links.execute(() -> target.engine.onCentralSubscribed(server, System.currentTimeMillis()));
            links.execute(() -> engine.onLinkReady(handle, System.currentTimeMillis()));
        }

        @Override
        public void send(final String handle, final byte[] frame) {
            final String[] route = routes.get(handle);
            final Phone other = route == null ? null : air.get(route[0]);
            if (other != null) {
                other.links.execute(() -> other.engine.onFrame(route[1], frame, System.currentTimeMillis()));
            }
        }

        @Override
        public void disconnect(final String handle) {
            final String[] route = routes.remove(handle);
            final Phone other = route == null ? null : air.get(route[0]);
            if (other != null && other.routes.remove(route[1]) != null) {
                other.links.execute(() -> other.engine.onLinkClosed(route[1]));
            }
        }

        // ---- BleScanner ----

        @Override
        public void start(final BleScanner.Listener listener) {
            scanning = listener;
        }

        @Override
        public void stop() {
            scanning = null;
        }
    }

    /** Every scanning phone sees every advertising (serving) phone, then waits a little. */
    private void scanRound() throws InterruptedException {
        if (!bluetoothInRange) {
            Thread.sleep(100);
            return;
        }
        for (final Phone scanner : air.values()) {
            final BleScanner.Listener listener = scanner.scanning;
            for (final Phone advertiser : air.values()) {
                if (listener != null && advertiser != scanner && advertiser.serving) {
                    listener.onSighting(
                            new ScanSighting(advertiser.token, null, null, -50, System.currentTimeMillis()));
                }
            }
        }
        Thread.sleep(100);
    }

    private void until(final BooleanSupplier done, final String what) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + WAIT_MILLIS;
        while (!done.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "timed out waiting: " + what);
            scanRound();
        }
    }

    private void onMain(final Runnable action) throws Exception {
        action.run(); // start and stop are main-thread calls; the test thread plays main
    }

    private static boolean showsOne(final Phone phone) {
        final FeedState state = phone.discovery.state();
        return state.kind() == FeedState.Kind.CARDS && state.cards().size() == 1;
    }

    @AfterEach
    void closeAll() throws Exception {
        for (final Phone phone : air.values()) {
            phone.discovery.stop();
        }
        for (final AutoCloseable c : closing) {
            c.close();
        }
    }

    @Test
    void twoVisiblePhonesSeeEachOtherAndStopForgetsAtOnce() throws Exception {
        final Phone a = new Phone("a", 1);
        final Phone b = new Phone("b", 2);
        assertEquals(FeedState.Kind.NOT_VISIBLE, a.discovery.state().kind(), "not started: not visible");
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        until(() -> showsOne(a) && showsOne(b), "both phones show one card");
        assertEquals(b.key(), a.discovery.state().cards().get(0).peerKey(), "a sees b's real identity");
        assertEquals(a.key(), b.discovery.state().cards().get(0).peerKey(), "b sees a's");

        onMain(a.discovery::stop);
        assertEquals(FeedState.Kind.NOT_VISIBLE, a.discovery.state().kind(), "stop empties the screen at once");
        a.links.submit(() -> null).get(5, TimeUnit.SECONDS);
        assertTrue(a.routes.isEmpty(), "and every link is closed");
        assertTrue(!a.serving && a.scanning == null, "and nothing serves or scans");
    }

    @Test
    void aPhoneThatIsNotVisibleIsNeitherFoundNorFinding() throws Exception {
        final Phone a = new Phone("a", 1);
        final Phone hidden = new Phone("h", 2);
        onMain(a.discovery::start);
        for (int i = 0; i < 30; i++) {
            scanRound();
        }
        assertTrue(a.discovery.state().cards().isEmpty(), "a hidden phone is not found");
        assertEquals(0, hidden.connects, "and it looks for no one");
        assertEquals(FeedState.Kind.NOT_VISIBLE, hidden.discovery.state().kind());
    }

    @Test
    void aBlockedPersonIsNotShownAndGetsNoCardBack() throws Exception {
        final Phone a = new Phone("a", 1);
        final Phone b = new Phone("b", 2);
        a.block(b.key());
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        for (int i = 0; i < 40; i++) {
            scanRound();
        }
        assertTrue(a.discovery.state().cards().isEmpty(), "a never shows the person they blocked");
        assertTrue(
                b.discovery.state().cards().isEmpty(), "and the blocked person never gets a card of a (SRS-SAF-002)");
    }

    @Test
    void twoPhonesOnlyOnTheSameWifiShowOneCardEachSayingSo() throws Exception {
        final WifiNetwork wifi = new WifiNetwork();
        final Phone a = new Phone("a", 1, wifi);
        final Phone b = new Phone("b", 2, wifi);
        bluetoothInRange = false;
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        until(() -> showsOne(a) && showsOne(b), "both phones show one card over Wi-Fi");
        assertEquals(b.key(), a.discovery.state().cards().get(0).peerKey(), "a sees b's real identity");
        assertTrue(a.discovery.state().cards().get(0).onlyOnWifi(), "a's card for b says 'On the same Wi-Fi'");
        assertTrue(b.discovery.state().cards().get(0).onlyOnWifi(), "and b's for a");

        onMain(a.discovery::stop);
        a.links.submit(() -> null).get(5, TimeUnit.SECONDS);
        assertEquals(FeedState.Kind.NOT_VISIBLE, a.discovery.state().kind(), "stop empties the screen at once");
        assertEquals(-1, a.lanLinks.port(), "and the Wi-Fi server is closed");
        assertTrue(wifi.adverts.size() <= 1, "and a's advert is withdrawn");
    }

    @Test
    void aPersonMetOverBluetoothAndWifiIsOneCardThatSaysHereRightNow() throws Exception {
        final WifiNetwork wifi = new WifiNetwork();
        final Phone a = new Phone("a", 1, wifi);
        final Phone b = new Phone("b", 2, wifi);
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        until(
                () -> showsOne(a)
                        && showsOne(b)
                        && !a.discovery.state().cards().get(0).onlyOnWifi()
                        && !b.discovery.state().cards().get(0).onlyOnWifi(),
                "both phones show one card, vouched for by Bluetooth");
        for (int i = 0; i < 10; i++) {
            scanRound();
        }
        assertEquals(1, a.discovery.state().cards().size(), "one person, one card, whatever the path");
        assertEquals(1, b.discovery.state().cards().size());
    }

    @Test
    void aBlockedPersonIsNotShownOverWifiEither() throws Exception {
        final WifiNetwork wifi = new WifiNetwork();
        final Phone a = new Phone("a", 1, wifi);
        final Phone b = new Phone("b", 2, wifi);
        a.block(b.key());
        bluetoothInRange = false;
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        for (int i = 0; i < 40; i++) {
            scanRound();
        }
        assertTrue(a.discovery.state().cards().isEmpty(), "a never shows the person they blocked");
        assertTrue(b.discovery.state().cards().isEmpty(), "and the blocked person gets no card of a (SRS-SAF-002)");
    }

    @Test
    void anInterestedTapReachesSomeoneKnownOnlyOverWifi() throws Exception {
        final WifiNetwork wifi = new WifiNetwork();
        final Phone a = new Phone("a", 1, wifi, true);
        final Phone b = new Phone("b", 2, wifi, true);
        final ConsentDesk aDesk = deskFor(a);
        final ConsentDesk bDesk = deskFor(b);
        final java.util.concurrent.atomic.AtomicInteger met = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger carried = new java.util.concurrent.atomic.AtomicInteger();
        a.discovery.countWifiInto(new NearbyDiscovery.WifiCounts() {
            @Override
            public void met() {
                met.incrementAndGet();
            }

            @Override
            public void carried() {
                carried.incrementAndGet();
            }
        });
        bluetoothInRange = false;
        onMain(a.discovery::start);
        onMain(b.discovery::start);
        until(() -> showsOne(a) && showsOne(b), "both phones show one card over Wi-Fi");
        final String bKey = b.key();
        a.storage
                .submit(() -> aDesk.interested(bKey, System.currentTimeMillis()))
                .get();
        until(
                () -> aDesk.snapshot().sent().get(bKey) == ConsentDesk.Sent.DELIVERED,
                "a's request is delivered over Wi-Fi, not reported unreachable");
        until(() -> bDesk.snapshot().incoming().size() == 1, "b sees a's request");
        assertTrue(met.get() >= 1, "meeting b over Wi-Fi is counted");
        assertEquals(1, carried.get(), "the one request the Wi-Fi link carried is counted once");
    }

    /** A real consent desk over this phone's store and discovery, as the app builds it. */
    private static ConsentDesk deskFor(final Phone phone) throws Exception {
        final byte[] me = Hello.peerId(phone.party.ed25519Public());
        final ConsentDesk desk = new ConsentDesk(
                new InterestLedger(phone.stack.store(), new PersistedBudget(phone.stack.store()), me),
                () -> PreviewBlob.encode(
                                LocalProfile.empty().with(ProfileField.ALIAS, FieldValue.stated("P" + phone.token)),
                                ProfileFieldPolicy.privateByDefault()
                                        .with(ProfileField.ALIAS, ProfileFieldPolicy.Audience.REQUESTER))
                        .blob(),
                phone.discovery::sendConsent,
                () -> {});
        phone.discovery.attachConsent(desk);
        return desk;
    }
}

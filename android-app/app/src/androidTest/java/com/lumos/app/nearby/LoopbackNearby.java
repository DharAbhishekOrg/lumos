/*
 * Lumos - android-app/app / A second person in the same room, for the real app: loopback radios and a real discovery engine.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-NBY-001, SRS-NBY-004
 * ADRs: ADR-002, ADR-003
 * Threading: the app's engine is called on the links executor the host hands
 *            the link radio, as AndroidGattLink does; the second person's
 *            engine runs on its own single thread. Frames cross by posting.
 * Notes: G1 step 2a (docs/plans/g1-two-person-journey.md). Set with
 * AppHost.setRadiosForTest before onboarding. The advertiser always starts.
 * The scanner sights one phone, "aanya", every second. Connecting to it opens
 * an in-memory link to that person's own DiscoveryEngine, with an
 * authenticated libsodium identity from DevicePeers speaking keyed HELLO v2
 * through the app's own NearbyIdentity, so the app's card exists
 * only after a real HELLO and ACK, exactly as with a phone in the room.
 * Everything above the radio - discovery, the presence table, the feed, the
 * screens - is the production code. Step 2b: the room is two-way. While
 * the app advertises, Aanya sights it as "me" and may dial it (the app's
 * link radio is a server too), her engine ticks once a second as the app's
 * does, and she holds a consent desk (AanyasDesk) on her consent link, so
 * interest, acceptance and the match cross the same sealed links a phone's
 * would.
 */

package com.lumos.app.nearby;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import com.lumos.app.ble.BleAdvertiser;
import com.lumos.app.ble.BleScanner;
import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.DiscoveryRadio;
import com.lumos.app.ble.LinkRadio;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.ble.Radios;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.ble.TaskScheduler;
import com.lumos.protocol.hello.Hello;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/** Loopback radios with one other person in range. */
public final class LoopbackNearby implements Radios, AutoCloseable {

    /** The other phone's transport token, as a scan would report it. */
    public static final String AANYA = "aanya";

    /** This phone's transport token, as her scan reports it. */
    private static final String ME = "me";

    private static final long HANDSHAKE_MS = 10_000; // lumoslint:allow-literal - a test handshake bound
    private static final long SIGHTING_EVERY_MS = 1_000; // lumoslint:allow-literal - a test scan pace
    private static final int SIGNAL_DBM = -50; // lumoslint:allow-literal - a near, strong signal

    private final ExecutorService theirs = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService air = Executors.newSingleThreadScheduledExecutor();
    private final DiscoveryEngine aanya;
    private final AtomicInteger nonces = new AtomicInteger();
    private final AtomicInteger serverHandles = new AtomicInteger();
    private final Map<String, String> theirHandleOf = new ConcurrentHashMap<>();
    private final Map<String, String> ourHandleOf = new ConcurrentHashMap<>();
    private volatile DiscoveryEngine ours;
    private volatile Executor ourExecutor = Runnable::run;
    private final AtomicInteger hellosAnswered = new AtomicInteger();
    private final AanyasDesk desk;
    private volatile boolean appVisible;
    private final java.util.concurrent.atomic.AtomicInteger appStops = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * @param context the app's context, for her in-memory store
     * @throws Exception when her identity or store cannot be made
     */
    public LoopbackNearby(final Context context) throws Exception {
        this(context, null);
    }

    /**
     * The room, with Aanya's phone given a chat on a test relay (G5).
     *
     * @param context the test context
     * @param relayBase the test relay inside the CI runner, or null for no chat
     * @throws Exception when her phone cannot be built
     */
    public LoopbackNearby(final Context context, final String relayBase) throws Exception {
        final DevicePeers peers = new DevicePeers();
        final DevicePeers.Party person = peers.new Party(7); // lumoslint:allow-literal - a distinct test identity
        aanya = new DiscoveryEngine(
                new TheirRadio(),
                person.keyed(),
                () -> {
                    final byte[] nonce = new byte[Hello.NONCE_LEN];
                    final int n = nonces.incrementAndGet();
                    nonce[0] = (byte) n;
                    nonce[1] = (byte) (n >> 8);
                    return nonce;
                },
                HANDSHAKE_MS);
        theirs.execute(aanya::start);
        desk = new AanyasDesk(context, person.peerId(), aanya, theirs, LoopbackNearby::now);
        if (relayBase != null) {
            desk.withChat(person, relayBase, LoopbackNearby::now);
        }
        air.scheduleWithFixedDelay(
                () -> theirs.execute(() -> {
                    final long now = now();
                    if (appVisible) {
                        aanya.onSighting(new ScanSighting(ME, null, null, SIGNAL_DBM, now));
                    }
                    aanya.tick(now);
                    // As the app's discovery does on every tick: her desk hears who is on
                    // a card, so a matched person's route and waiting texts go nearby.
                    for (final PresenceTable.Card card : aanya.cards()) {
                        desk.seen(card.peerKey());
                    }
                }),
                SIGHTING_EVERY_MS,
                SIGHTING_EVERY_MS,
                TimeUnit.MILLISECONDS);
    }

    /** @return the card keys Aanya's phone shows now: the app's, once her phone met it */
    public List<String> aanyaSees() {
        return AanyasDesk.ask(
                theirs,
                () -> aanya.cards().stream().map(PresenceTable.Card::peerKey).collect(Collectors.toList()));
    }

    /** @return Aanya's consent desk: what reached her, and her answers */
    public AanyasDesk aanya() {
        return desk;
    }

    /** @return true while the app's radio is on air */
    public boolean appOnAir() {
        return appVisible;
    }

    /** @return how many times the app's radio stopped */
    public int appRadioStops() {
        return appStops.get();
    }

    /** @return how many links opened between the two phones, whichever dialled (one HELLO each) */
    public int linksOpened() {
        return hellosAnswered.get();
    }

    @Override
    public void close() {
        air.shutdownNow();
        theirs.shutdownNow();
        desk.close();
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    @Override
    public BleAdvertiser advertiser(final BluetoothAdapter adapter) {
        return new BleAdvertiser() {
            @Override
            public void startHint(final byte[] serviceData, final byte[] scanResponse, final Listener listener) {
                // Always on air: no failure to report.
                appVisible = true;
            }

            @Override
            public void startDegraded(final Listener listener) {
                appVisible = true;
            }

            @Override
            public void stop() {
                appVisible = false;
                appStops.incrementAndGet();
            }
        };
    }

    @Override
    public BleScanner scanner(final BluetoothAdapter adapter, final LongSupplier clock) {
        return new BleScanner() {
            private ScheduledFuture<?> sighting;

            @Override
            public synchronized void start(final Listener listener) {
                stop();
                sighting = air.scheduleWithFixedDelay(
                        () -> listener.onSighting(new ScanSighting(AANYA, null, null, SIGNAL_DBM, clock.getAsLong())),
                        0,
                        SIGHTING_EVERY_MS,
                        TimeUnit.MILLISECONDS);
            }

            @Override
            public synchronized void stop() {
                if (sighting != null) {
                    sighting.cancel(false);
                    sighting = null;
                }
            }
        };
    }

    @Override
    public LinkRadio link(
            final Context context,
            final BluetoothManager bluetooth,
            final Executor executor,
            final TaskScheduler retries,
            final LongSupplier clock) {
        ourExecutor = executor;
        return new OurRadio();
    }

    /** The app's side: connects out to the other person. */
    private final class OurRadio implements LinkRadio {

        @Override
        public void bind(final DiscoveryEngine discovery) {
            ours = discovery;
        }

        @Override
        public boolean openServer() {
            return true;
        }

        @Override
        public void close() {
            // Links close one by one.
        }

        @Override
        public void connect(final String handle, final String linkToken) {
            if (!AANYA.equals(linkToken)) {
                return;
            }
            final String theirHandle = "loop-s" + serverHandles.incrementAndGet();
            theirHandleOf.put(handle, theirHandle);
            ourHandleOf.put(theirHandle, handle);
            hellosAnswered.incrementAndGet();
            theirs.execute(() -> aanya.onCentralSubscribed(theirHandle, now()));
            ourExecutor.execute(() -> ours.onLinkReady(handle, now()));
        }

        @Override
        public void send(final String handle, final byte[] frame) {
            final String theirHandle = theirHandleOf.get(handle);
            if (theirHandle != null) {
                final byte[] copy = frame.clone();
                theirs.execute(() -> aanya.onFrame(theirHandle, copy, now()));
            }
        }

        @Override
        public void disconnect(final String handle) {
            final String theirHandle = theirHandleOf.remove(handle);
            if (theirHandle != null) {
                ourHandleOf.remove(theirHandle);
                theirs.execute(() -> aanya.onLinkClosed(theirHandle));
            }
        }
    }

    /** The other person's side: answers on the links the app opens, and dials the app while it is visible. */
    private final class TheirRadio implements DiscoveryRadio {

        @Override
        public void connect(final String handle, final String linkToken) {
            final DiscoveryEngine engine = ours;
            if (!ME.equals(linkToken) || engine == null || !appVisible) {
                // A connect that never completes is reported closed, as the adapters do.
                theirs.execute(() -> aanya.onLinkClosed(handle));
                return;
            }
            final String ourHandle = "loop-c" + serverHandles.incrementAndGet();
            ourHandleOf.put(handle, ourHandle);
            theirHandleOf.put(ourHandle, handle);
            hellosAnswered.incrementAndGet();
            ourExecutor.execute(() -> engine.onCentralSubscribed(ourHandle, now()));
            theirs.execute(() -> aanya.onLinkReady(handle, now()));
        }

        @Override
        public void send(final String handle, final byte[] frame) {
            final String ourHandle = ourHandleOf.get(handle);
            final DiscoveryEngine engine = ours;
            if (ourHandle != null && engine != null) {
                final byte[] copy = frame.clone();
                ourExecutor.execute(() -> engine.onFrame(ourHandle, copy, now()));
            }
        }

        @Override
        public void disconnect(final String handle) {
            final String ourHandle = ourHandleOf.remove(handle);
            final DiscoveryEngine engine = ours;
            if (ourHandle != null && engine != null) {
                theirHandleOf.remove(ourHandle);
                ourExecutor.execute(() -> engine.onLinkClosed(ourHandle));
            }
        }
    }
}

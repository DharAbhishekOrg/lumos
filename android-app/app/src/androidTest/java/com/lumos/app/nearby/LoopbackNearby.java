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
 * screens - is the production code. Interest and matching (step 2b) need
 * that person to hold a consent desk too; that comes next.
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
import com.lumos.app.ble.Radios;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.ble.TaskScheduler;
import com.lumos.protocol.hello.Hello;
import java.security.GeneralSecurityException;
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

/** Loopback radios with one other person in range. */
public final class LoopbackNearby implements Radios, AutoCloseable {

    /** The other phone's transport token, as a scan would report it. */
    public static final String AANYA = "aanya";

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

    /** @throws GeneralSecurityException when the second identity cannot be made */
    public LoopbackNearby() throws GeneralSecurityException {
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
    }

    /** @return how many links the other person has answered (one per HELLO) */
    public int linksAnswered() {
        return hellosAnswered.get();
    }

    @Override
    public void close() {
        air.shutdownNow();
        theirs.shutdownNow();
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
            }

            @Override
            public void startDegraded(final Listener listener) {
                // Always on air: no failure to report.
            }

            @Override
            public void stop() {
                // Nothing to stop.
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
            final String theirHandle = "s" + serverHandles.incrementAndGet();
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

    /** The other person's side: answers on the link the app opened. */
    private final class TheirRadio implements DiscoveryRadio {

        @Override
        public void connect(final String handle, final String linkToken) {
            // This person only answers; the app does the connecting.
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

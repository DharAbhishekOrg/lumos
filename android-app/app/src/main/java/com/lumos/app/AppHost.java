/*
 * Lumos - android-app/app / The running app as the Nearby and home surfaces see it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-NBY-003, SRS-NBY-005, SRS-NBY-010, SRS-NBY-017, SRS-MAT-001
 * ADRs: ADR-012
 * Threading: main-safe (the entry answer is cached; the disk is read off the main thread)
 * Notes: The composition root's NearbyHost, installed at process start. Entry
 * is allowed only once this install has finished onboarding (SRS-ONB-001,
 * AT-001): before that the home and Nearby activities finish without
 * inflating anything, exactly as they do with no host.
 *
 * Visible Nearby (NB-1 step 1) is attached once the store is open: its
 * controller drives the advertiser (UUID only), and a radio failure arriving
 * on a binder thread is hopped to the main thread before the controller sees
 * it. The one-action stop (SRS-NBY-017) turns Visible Nearby off.
 *
 * Live discovery (NB-1 step 3c) rides on Visible Nearby's radio: the
 * advertiser handed to the controller is a DiscoveringAdvertiser, so
 * scanning, connecting and answering run exactly while the person is visible
 * and the app is open (owner ruling, 2026-11-28). The HELLO identity is
 * unlocked on the storage executor after the controller loads; until then,
 * or on an install whose identity cannot be unlocked, the feed says NOT_YET
 * while visible rather than claiming to look. Feed changes arrive on the
 * storage executor and are hopped to the main thread.
 *
 * Interest requests (ADR-016) run through a ConsentDesk on the storage
 * executor, over the discovery engine's consent link; the screen reads its
 * snapshot and calls interested / notNow / momentShown here.
 */

package com.lumos.app;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.nsd.NsdManager;
import android.net.wifi.aware.WifiAwareManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.lumos.app.ble.NearbyIdentity;
import com.lumos.app.ble.Radios;
import com.lumos.app.ble.ScanDutyCycle;
import com.lumos.app.ble.TaskScheduler;
import com.lumos.app.identity.IdentityKeyRecord;
import com.lumos.app.identity.IdentityRepository;
import com.lumos.app.killswitch.KillSwitches;
import com.lumos.app.lan.AwareDirectory;
import com.lumos.app.lan.AwarePermission;
import com.lumos.app.lan.AwareSockets;
import com.lumos.app.lan.LanLinks;
import com.lumos.app.lan.NsdDirectory;
import com.lumos.app.lan.WifiSockets;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.match.InterestLedger;
import com.lumos.app.match.PersistedBudget;
import com.lumos.app.media.BitmapReencoder;
import com.lumos.app.media.MediaObjectStore;
import com.lumos.app.mesh.MeshLoadSignals;
import com.lumos.app.nearby.DiscoveringAdvertiser;
import com.lumos.app.nearby.FeedState;
import com.lumos.app.nearby.NearbyDiscovery;
import com.lumos.app.nearby.NearbyHost;
import com.lumos.app.nearby.VisibleNearbyController;
import com.lumos.app.onboarding.DiscoveryVisibility;
import com.lumos.app.profile.PreviewBlob;
import com.lumos.app.profile.ProfilePhotos;
import com.lumos.app.profile.ProfileRepository;
import com.lumos.app.profile.ProfileSource;
import com.lumos.app.relay.ChatRuntime;
import com.lumos.app.relay.NearbyChat;
import com.lumos.app.relay.NearbyRoutes;
import com.lumos.app.relay.TransportMetrics;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.transport.MeshLimiter;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The app as a NearbyHost. */
public final class AppHost implements NearbyHost {

    /** The radios the next attach builds: the phone's own, unless a test set others (G1). */
    private static volatile Radios radios = Radios.DEVICE;

    private volatile boolean onboarded;
    private volatile VisibleNearbyController visibleNearby;
    private volatile NearbyDiscovery discovery;
    private volatile ConsentDesk consent;
    private volatile ProfileSource profiles;
    private volatile ProfilePhotos photos;
    private volatile Executor storage;
    private boolean attached;
    private volatile Runnable visibilityChanged;
    private volatile boolean scanSaving;
    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * For instrumented tests only (G1, docs/plans/g1-two-person-journey.md):
     * the radios the next {@link #attach} builds. Null puts the phone's own back.
     *
     * @param testRadios loopback radios, or null
     */
    public static void setRadiosForTest(final Radios testRadios) {
        radios = testRadios == null ? Radios.DEVICE : testRadios;
    }

    /**
     * Records whether this install has finished onboarding.
     *
     * @param done true once onboarding completed (read from disk at launch, or just now)
     */
    public void setOnboarded(final boolean done) {
        onboarded = done;
    }

    /**
     * Attaches Visible Nearby to the onboarded install's store: the stored
     * state is read on the storage executor, then the controller is published
     * on the main thread. Idempotent.
     *
     * @param context any context of the app
     * @param store the install's open store
     * @param storage runs the store's reads and writes off the main thread, in order
     */
    public synchronized void attach(final Context context, final LocalStore store, final Executor storage) {
        if (attached) {
            return;
        }
        attached = true;
        final BluetoothManager bluetooth = context.getSystemService(BluetoothManager.class);
        final BluetoothAdapter adapter = bluetooth == null ? null : bluetooth.getAdapter();
        final Radios own = radios;
        final DiscoveringAdvertiser radio = new DiscoveringAdvertiser(own.advertiser(adapter));
        final VisibleNearbyController controller = new VisibleNearbyController(
                new DiscoveryVisibility(store),
                radio,
                System::currentTimeMillis,
                failure -> main.post(() -> {
                    final VisibleNearbyController current = visibleNearby;
                    if (current != null) {
                        current.radioFailed(failure);
                        changed();
                    }
                }),
                storage);
        // ADR-016: waiting requests go when Visible Nearby goes off, not when it only pauses.
        controller.whenOff(() -> {
            final ConsentDesk desk = consent;
            if (desk != null) {
                storage.execute(desk::clear);
            }
        });
        // The owner's Nearby-discovery kill switch (SRS-OPS-004).
        if (context.getApplicationContext() instanceof LumosApplication app) {
            controller.pauseWhen(() -> !app.killSwitches().current().allows(KillSwitches.Feature.NEARBY_DISCOVERY));
        }
        profiles = new ProfileSource.Stored(new ProfileRepository(store));
        this.storage = storage;
        storage.execute(() -> {
            controller.load();
            main.post(() -> {
                visibleNearby = controller;
                changed();
            });
            openPhotos(context);
            final Optional<NearbyIdentity> identity = unlock(context, store);
            if (identity.isPresent()) {
                final ScheduledExecutorService links = Executors.newSingleThreadScheduledExecutor();
                final TaskScheduler retries = (task, delayMillis) -> {
                    final ScheduledFuture<?> pending = links.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
                    return () -> pending.cancel(false);
                };
                final ScanDutyCycle scan = scanCycle(context, retries, own);
                final NearbyDiscovery live = new NearbyDiscovery(
                        own.link(context, bluetooth, links, retries, System::currentTimeMillis),
                        scan,
                        identity.get(),
                        store,
                        links,
                        storage,
                        System::currentTimeMillis,
                        () -> main.post(this::changed),
                        wifiSide(context, links),
                        awareSide(context, links));
                // S7j: the scan cycle reports to, and takes its window from, the rescan ladder.
                scan.attachLadder(live.ladder());
                if (context.getApplicationContext() instanceof LumosApplication app) {
                    // S9b: the Wi-Fi link's counts join the debug-only transport counts (S12a).
                    live.countWifiInto(new WifiCountsInto(app.routeBook().metrics()));
                }
                final ConsentDesk desk = consentDesk(store, live);
                if (desk != null) {
                    live.attachConsent(desk);
                    attachRoutes(context, desk, storage);
                    consent = desk;
                }
                main.post(() -> {
                    discovery = live;
                    radio.attach(live);
                    changed();
                });
            }
        });
    }

    /** The Wi-Fi link's counts, into the route book's debug-only transport counts (S12a). */
    private static final class WifiCountsInto implements NearbyDiscovery.WifiCounts {
        private final TransportMetrics metrics;

        WifiCountsInto(final TransportMetrics metrics) {
            this.metrics = metrics;
        }

        @Override
        public void met() {
            metrics.wifiMet();
        }

        @Override
        public void carried() {
            metrics.wifiCarried();
        }
    }

    /**
     * WP-06 S9b (ADR-018): the Wi-Fi local link - TCP on the Wi-Fi network only
     * and NSD for finding Lumos phones on it - run beside Bluetooth under the
     * same Visible Nearby switch (and its kill switch). Without NSD, Bluetooth
     * runs alone.
     *
     * @param context any context
     * @param links the link executor both engines run on
     * @return the Wi-Fi side, or null
     */
    private static NearbyDiscovery.WifiSide wifiSide(final Context context, final ScheduledExecutorService links) {
        final Context app = context.getApplicationContext();
        final NsdManager nsd = app.getSystemService(NsdManager.class);
        final ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
        if (nsd == null || connectivity == null) {
            return null;
        }
        return new NearbyDiscovery.WifiSide(
                new LanLinks(new WifiSockets(connectivity), links, System::currentTimeMillis),
                new NsdDirectory(nsd, links));
    }

    /**
     * WP-06 S10 (owner ruling 2026-12-29, point 1): the Wi-Fi Aware lane, only
     * on Android 13 and newer, on hardware that has it. It runs only while
     * "Nearby devices" is allowed (checked at each start); otherwise it does
     * nothing, silently, and Bluetooth and the same-Wi-Fi path carry on.
     *
     * @param context any context
     * @param links the link executor every engine runs on
     * @return the Wi-Fi Aware side, or null
     */
    private static NearbyDiscovery.WifiSide awareSide(final Context context, final ScheduledExecutorService links) {
        final Context app = context.getApplicationContext();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !AwarePermission.capable(app)) {
            return null;
        }
        final WifiAwareManager aware = app.getSystemService(WifiAwareManager.class);
        final ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
        if (aware == null || connectivity == null) {
            return null;
        }
        final AwareSockets sockets = new AwareSockets();
        return new NearbyDiscovery.WifiSide(
                new LanLinks(sockets, links, System::currentTimeMillis),
                new AwareDirectory(app, aware, connectivity, sockets));
    }

    /**
     * WP-06 S7i: the Bluetooth scan runs the register's windows, at the saving
     * pace while the phone is hot or saving battery - the same staged rule as
     * the mesh (MeshLoadPolicy), read from the OS at every scan window - and
     * the Nearby screen is told when the pace changes (SRS-NFR-ENV-007).
     */
    private ScanDutyCycle scanCycle(final Context context, final TaskScheduler scheduler, final Radios own) {
        final BluetoothManager bluetooth = context.getSystemService(BluetoothManager.class);
        final BluetoothAdapter adapter = bluetooth == null ? null : bluetooth.getAdapter();
        final MeshLoadSignals signals = new MeshLoadSignals(context);
        return new ScanDutyCycle(
                own.scanner(adapter, System::currentTimeMillis),
                scheduler,
                () -> signals.current(true) == MeshLimiter.Load.NORMAL
                        ? ScanDutyCycle.Mode.FOREGROUND
                        : ScanDutyCycle.Mode.SAVING,
                mode -> {
                    scanSaving = mode == ScanDutyCycle.Mode.SAVING;
                    main.post(this::changed);
                });
    }

    @Override
    public boolean scanSaving() {
        return scanSaving;
    }

    /**
     * The consent desk over this install's interest ledger (ADR-016): its own
     * peer identifier comes from the stored identity, its preview from the
     * profile at the moment a request goes. Store executor.
     */
    private ConsentDesk consentDesk(final LocalStore store, final NearbyDiscovery live) {
        final Optional<IdentityKeyRecord> own;
        try {
            own = new IdentityRepository(store).load();
        } catch (final StoreException unreadable) {
            return null;
        }
        if (!own.isPresent()) {
            return null;
        }
        final ProfileSource source = profiles;
        return new ConsentDesk(
                new InterestLedger(
                        store,
                        new PersistedBudget(store),
                        Hello.peerId(own.get().ed25519Public())),
                () -> source.load()
                        .map(e -> PreviewBlob.encode(e.profile(), e.policy()).blob())
                        .orElse(new byte[0]),
                live::sendConsent,
                () -> main.post(this::changed));
    }

    /** Uniform 16-bit draws for the nearby retry jitter (S1). */
    private static final int JITTER_DRAWS = 1 << 16;

    /**
     * The RELAY_ROUTE swap (CR-005) and nearby text between matched phones
     * on the consent link: the desk keeps the consent gate; the chat
     * runtime's route exchange and chat store (on the relay executor) say
     * what a route and a message are. Desk executor.
     */
    private static void attachRoutes(final Context context, final ConsentDesk desk, final Executor storage) {
        if (!(context.getApplicationContext() instanceof LumosApplication)) {
            return;
        }
        final LumosApplication app = (LumosApplication) context.getApplicationContext();
        desk.attachRoutes(new NearbyRoutes(
                app.relayExecutor(),
                storage,
                () -> {
                    try {
                        final ChatRuntime runtime = app.runtime();
                        return runtime == null ? null : runtime.exchange();
                    } catch (final IOException | GeneralSecurityException | StoreException notBooted) {
                        // No relay this run (or not yet): nothing to swap.
                        return null;
                    }
                },
                desk::sendRoute));
        final SecureRandom draws = new SecureRandom();
        desk.attachChat(new NearbyChat(
                app.relayExecutor(),
                storage,
                () -> {
                    try {
                        final ChatRuntime runtime = app.runtime();
                        return runtime == null ? null : runtime.chat();
                    } catch (final IOException | GeneralSecurityException | StoreException notBooted) {
                        return null;
                    }
                },
                System::currentTimeMillis,
                () -> draws.nextInt(JITTER_DRAWS),
                desk::sendChat,
                app.routeBook()));
    }

    private void changed() {
        final Runnable listener = visibilityChanged;
        if (listener != null) {
            listener.run();
        }
    }

    @Override
    public VisibleNearbyController visibleNearby() {
        return visibleNearby;
    }

    @Override
    public void setOnVisibilityChanged(final Runnable listener) {
        visibilityChanged = listener;
    }

    @Override
    public boolean entryAllowed() {
        return onboarded;
    }

    /**
     * The person's profile, through the install's store; use it on the
     * storage executor only.
     *
     * @return the source, or null before the store is attached
     */
    public ProfileSource profiles() {
        return profiles;
    }

    /**
     * The person's profile photos; use them on the storage executor only.
     *
     * @return the photos, or null until the media store is open (or when it cannot open)
     */
    public ProfilePhotos photos() {
        return photos;
    }

    private void openPhotos(final Context context) {
        try {
            final Optional<MediaObjectStore> media = AppBoot.openMediaStore(context);
            if (media.isPresent()) {
                final ProfilePhotos opened =
                        new ProfilePhotos(new BitmapReencoder(), ProfilePhotos.vaultOf(media.get()), profiles);
                // A crash between a photo's two steps can leave an encrypted
                // object nobody references; clear it before the tab shows.
                opened.sweep();
                photos = opened;
            }
        } catch (final IOException | GeneralSecurityException closed) {
            // No photos this run; the Profile tab says so.
            photos = null;
        }
    }

    @Override
    public void checkProfileShowable(final Consumer<Boolean> answer) {
        final ProfileSource source = profiles;
        final Executor store = storage;
        if (source == null || store == null) {
            answer.accept(Boolean.FALSE);
            return;
        }
        store.execute(() -> {
            // Unreadable reads as not showable: fail closed (SRS-PRO-010).
            final boolean showable =
                    source.load().map(e -> e.profile().isShowable()).orElse(false);
            main.post(() -> answer.accept(showable));
        });
    }

    private static Optional<NearbyIdentity> unlock(final Context context, final LocalStore store) {
        try {
            return AppBoot.nearbyIdentity(context, store);
        } catch (final IOException | StoreException | GeneralSecurityException locked) {
            return Optional.empty();
        }
    }

    @Override
    public FeedState currentState() {
        final NearbyDiscovery live = discovery;
        if (live != null) {
            return live.state();
        }
        return advertisingActive() ? FeedState.notYet() : FeedState.notVisible();
    }

    @Override
    public boolean advertisingActive() {
        final VisibleNearbyController controller = visibleNearby;
        return controller != null && controller.advertising();
    }

    @Override
    public void hideCard(final String peerKey) {
        final NearbyDiscovery live = discovery;
        if (live != null) {
            live.hideCard(peerKey);
        }
    }

    @Override
    public com.lumos.app.ble.MeetByCode meetByCode() {
        final NearbyDiscovery live = discovery;
        return live == null ? null : live.meetByCode();
    }

    @Override
    public ConsentDesk.Snapshot consent() {
        final ConsentDesk desk = consent;
        return desk == null ? ConsentDesk.Snapshot.EMPTY : desk.snapshot();
    }

    @Override
    public void interested(final String peerKey) {
        final ConsentDesk desk = consent;
        final Executor store = storage;
        if (desk != null && store != null) {
            store.execute(() -> desk.interested(peerKey, System.currentTimeMillis()));
        }
    }

    @Override
    public void notNow(final String peerKey) {
        final ConsentDesk desk = consent;
        final Executor store = storage;
        if (desk != null && store != null) {
            store.execute(() -> desk.notNow(peerKey, System.currentTimeMillis()));
        }
    }

    @Override
    public void momentShown() {
        final ConsentDesk desk = consent;
        final Executor store = storage;
        if (desk != null && store != null) {
            store.execute(desk::momentShown);
        }
    }

    @Override
    public void stopNearby() {
        final VisibleNearbyController controller = visibleNearby;
        if (controller != null) {
            controller.turnOff();
        }
        final NearbyDiscovery live = discovery;
        if (live != null) {
            live.stop();
        }
    }
}

/*
 * Lumos - android-app/app / Live discovery for the app: scanner, links, engine and feed, on their threads.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-003, SRS-NBY-005, SRS-NBY-010, SRS-NBY-012, SRS-NBY-013, SRS-NBY-017,
 *             SRS-SAF-002, TRS-ENV-001, TRS-ENV-002
 * ADRs: ADR-002, ADR-013
 * Threading: main for start, stop, state and hideCard; the engine side runs on the
 *            serial link executor and the feed side on the store's serial executor
 * Notes: NB-1 step 3c. Discovery runs exactly while Visible Nearby's radio
 * runs: started and stopped with the advertiser, so the person looks for and
 * connects to others only while they can be seen themselves and the app is
 * open (owner ruling, 2026-11-28). Connecting sends this person's HELLO, and a
 * HELLO is what puts a card on someone else's screen, so looking while hidden
 * would break "Nobody can see you nearby until you turn on Visible Nearby".
 *
 * Two threads, each owning its own state, never sharing a table:
 * - the link executor runs the scanner callbacks, the radio and the
 *   DiscoveryEngine (with its own presence table for "already found");
 * - the store's executor runs the feed: every peer a link verifies is copied
 *   into the feed's presence table there, and NearbyFeedController applies
 *   the hidden and blocked vetoes against the store and decides the state.
 * The block list is the engine's refusals (SRS-SAF-002): each HELLO's key is
 * checked on the store's executor with a bounded wait, and anything but a
 * clear "not blocked" refuses (fails closed). A new feed controller is made
 * at every start, so a block placed elsewhere in the meantime always applies.
 * Stopping forgets every card at once and closes every link; nothing about
 * anyone met is kept past the presence age-out.
 *
 * WP-06 S9b (ADR-018): with a Wi-Fi side, a second DiscoveryEngine runs over
 * the Wi-Fi local link (LanLinks), fed by LanDiscovery instead of the
 * Bluetooth scan, on the same link executor, under the same Visible Nearby
 * switch, block list and handshake budget. Both engines' verified peers go
 * into the one feed presence table, keyed on identity, so someone met over
 * both is one card; the card remembers whether Bluetooth vouched for them
 * recently, and one known only over Wi-Fi says "On the same Wi-Fi". A consent
 * item goes over whichever local link has the person, Bluetooth first; both
 * are the same local session to the route book, which alone decides routes.
 */

package com.lumos.app.nearby;

import com.lumos.app.ble.BlePermissions;
import com.lumos.app.ble.BleScanner;
import com.lumos.app.ble.ConsentListener;
import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.DiscoveryIdentity;
import com.lumos.app.ble.DiscoverySuccessMetric;
import com.lumos.app.ble.LinkRadio;
import com.lumos.app.ble.MeetByCode;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.ble.RescanLadder;
import com.lumos.app.ble.ScanDutyCycle;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.lan.LanDiscovery;
import com.lumos.app.lan.LanLinks;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/** The app's live discovery. */
public final class NearbyDiscovery implements DiscoveringAdvertiser.Discovery {

    /** How often links are ticked (timeouts, triage) and the feed is refreshed. */
    static final long TICK_MILLIS = 1_000L;

    /**
     * How long a HELLO waits for the block-list answer before it is refused.
     * Well inside the handshake timeout, so a busy store refuses rather than
     * stalls the link budget.
     */
    static final long REFUSAL_WAIT_MILLIS = 2_000L;

    /** A frame header's message id length. */
    private static final int MESSAGE_ID_BYTES = 16;

    private final LinkRadio link;
    private final BleScanner scanner;
    private final LocalStore store;
    private final ScheduledExecutorService linkExecutor;
    private final Executor storage;
    private final LongSupplier clock;
    private final Runnable changed;
    private final DiscoveryEngine engine;
    private final DiscoveryEngine wifiEngine;
    private final LanDiscovery lan;
    private volatile WifiCounts counts;
    private final BlockedPeers blocked;
    private final DiscoveryIdentity identity;
    private final MeetByCode meetByCode;
    private final SecureRandom random = new SecureRandom();

    // Store-executor state.
    private final PresenceTable feedPresence = new PresenceTable();
    private NearbyFeedController feed;

    private volatile ConsentDesk desk;
    // S7j: the ladder step this session's feed last published, read by the scan cycle.
    private volatile int ladderStep;

    // Main-thread state.
    private volatile boolean running;
    private volatile FeedState latest = FeedState.notVisible();
    private ScheduledFuture<?> ticker;

    /**
     * @param link the radio (AndroidGattLink on a device)
     * @param scanner the advertisement scanner
     * @param identity this install's HELLO identity
     * @param store the open store (hidden and blocked lists, the metric)
     * @param linkExecutor the serial executor the radio and engine run on
     * @param storage the store's serial executor
     * @param clock the millisecond clock
     * @param changed called after the feed state changes, on the store's executor
     */
    public NearbyDiscovery(
            final LinkRadio link,
            final BleScanner scanner,
            final DiscoveryIdentity identity,
            final LocalStore store,
            final ScheduledExecutorService linkExecutor,
            final Executor storage,
            final LongSupplier clock,
            final Runnable changed) {
        this(link, scanner, identity, store, linkExecutor, storage, clock, changed, null);
    }

    /**
     * @param link the radio (AndroidGattLink on a device)
     * @param scanner the advertisement scanner
     * @param identity this install's HELLO identity
     * @param store the open store (hidden and blocked lists, the metric)
     * @param linkExecutor the serial executor the radio and engine run on
     * @param storage the store's serial executor
     * @param clock the millisecond clock
     * @param changed called after the feed state changes, on the store's executor
     * @param wifi the Wi-Fi local link, or null for Bluetooth alone
     */
    public NearbyDiscovery(
            final LinkRadio link,
            final BleScanner scanner,
            final DiscoveryIdentity identity,
            final LocalStore store,
            final ScheduledExecutorService linkExecutor,
            final Executor storage,
            final LongSupplier clock,
            final Runnable changed,
            final WifiSide wifi) {
        this.link = link;
        this.scanner = scanner;
        this.identity = identity;
        this.store = store;
        this.linkExecutor = linkExecutor;
        this.storage = storage;
        this.clock = clock;
        this.changed = changed;
        this.blocked = new BlockedPeers(store);
        this.engine = new DiscoveryEngine(
                link,
                identity,
                this::nonce,
                (long) LumosConstants.HELLO_HANDSHAKE_TIMEOUT_SEC_DEFAULT * 1000,
                new PresenceTable(),
                this::refuses);
        engine.setOnFound((peer, now) -> storage.execute(() -> {
            feedPresence.record(peer, now, PresenceTable.Transport.BLUETOOTH);
            publish();
        }));
        linkExecutor.execute(() -> link.bind(engine));
        if (wifi == null) {
            this.wifiEngine = null;
            this.lan = null;
            this.meetByCode = new MeetByCode(identity, List.of(engine.rendezvous()), linkExecutor, clock, random);
            return;
        }
        this.wifiEngine = new DiscoveryEngine(
                wifi.links,
                identity,
                this::nonce,
                (long) LumosConstants.HELLO_HANDSHAKE_TIMEOUT_SEC_DEFAULT * 1000,
                new PresenceTable(),
                this::refuses);
        wifiEngine.setOnFound((peer, now) -> {
            final WifiCounts c = counts;
            if (c != null) {
                c.met();
            }
            storage.execute(() -> {
                feedPresence.record(peer, now, PresenceTable.Transport.WIFI);
                publish();
            });
        });
        this.lan = new LanDiscovery(wifi.directory, wifi.links, linkExecutor, wifiEngine::onSighting, clock);
        this.meetByCode = new MeetByCode(
                identity, List.of(engine.rendezvous(), wifiEngine.rendezvous()), linkExecutor, clock, random);
        linkExecutor.execute(() -> wifi.links.bind(wifiEngine));
    }

    /** Where the Wi-Fi local link's counts go (the route book's TransportMetrics; S12a). */
    public interface WifiCounts {
        /** Someone was verified over the Wi-Fi link. */
        void met();

        /** A consent item was handed to the Wi-Fi link. */
        void carried();
    }

    /**
     * Counts the Wi-Fi link's work into the debug-only transport counts. Any thread.
     *
     * @param into where the counts go
     */
    public void countWifiInto(final WifiCounts into) {
        this.counts = into;
    }

    /** The Wi-Fi local link's parts (WP-06 S9b): its connections and its service directory. */
    public static final class WifiSide {
        private final LanLinks links;
        private final LanDiscovery.Directory directory;

        /**
         * @param links the Wi-Fi link connections, reporting on the link executor
         * @param directory NSD on a phone
         */
        public WifiSide(final LanLinks links, final LanDiscovery.Directory directory) {
            this.links = links;
            this.directory = directory;
        }
    }

    /** @return meet by code over this phone's engines, Bluetooth first (ADR-019) */
    public MeetByCode meetByCode() {
        return meetByCode;
    }

    /** Starts looking, connecting and answering. Main thread; idempotent. */
    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        latest = FeedState.scanningEmpty();
        storage.execute(() -> {
            feedPresence.clear();
            feed = new NearbyFeedController(
                    feedPresence,
                    new HiddenPeers(store),
                    blocked,
                    new RescanLadder(),
                    new DiscoverySuccessMetric(store));
            feed.viewStarted();
            feed.visibilityChanged(true);
            ladderStep = 0;
            publish();
        });
        linkExecutor.execute(() -> {
            // ADR-020: a fresh EID secret for this session, before the first HELLO.
            identity.sessionStarted();
            link.openServer();
            engine.start();
            scanner.start(new BleScanner.Listener() {
                @Override
                public void onSighting(final ScanSighting sighting) {
                    linkExecutor.execute(() -> engine.onSighting(sighting));
                }

                @Override
                public void onScanFailed(final BlePermissions.ScanFailure state) {
                    storage.execute(() -> {
                        if (feed != null) {
                            feed.scanFailed(state);
                        }
                        publish();
                    });
                }
            });
            if (lan != null) {
                // Without Wi-Fi, or if the network refuses, Bluetooth carries on alone.
                wifiEngine.start();
                lan.start();
            }
        });
        ticker = linkExecutor.scheduleWithFixedDelay(
                () -> {
                    final long now = clock.getAsLong();
                    engine.tick(now);
                    if (lan != null) {
                        lan.resight();
                        wifiEngine.tick(now);
                    }
                    // Who is on a card now, read here where the engines live: a
                    // request from someone still here does not age out.
                    final Set<String> onCards = new HashSet<>();
                    engine.cards().forEach(card -> onCards.add(card.peerKey()));
                    if (wifiEngine != null) {
                        wifiEngine.cards().forEach(card -> onCards.add(card.peerKey()));
                    }
                    storage.execute(() -> {
                        final ConsentDesk consent = desk;
                        if (consent != null) {
                            consent.ageOut(now, onCards);
                        }
                        publish();
                    });
                },
                TICK_MILLIS,
                TICK_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    /** Stops everything at once: scanning, every link, every card. Main thread; idempotent. */
    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        latest = FeedState.notVisible();
        if (ticker != null) {
            ticker.cancel(false);
            ticker = null;
        }
        linkExecutor.execute(() -> {
            scanner.stop();
            engine.stop();
            link.close();
            if (lan != null) {
                lan.stop();
                wifiEngine.stop();
            }
            identity.sessionEnded();
        });
        storage.execute(() -> {
            if (feed != null) {
                try {
                    feed.viewEnded(clock.getAsLong());
                } catch (final StoreException metricNotWritten) {
                    // The session metric is best-effort; stopping is not.
                }
                feed = null;
            }
            ladderStep = 0;
            feedPresence.clear();
            final ConsentDesk consent = desk;
            if (consent != null) {
                // The links go with the radio. Requests live in memory only and go
                // with Visible Nearby itself (ADR-016), not when the app leaves the
                // screen for a moment or the screen changes size.
                consent.radioStopped();
            }
            changed.run();
        });
    }

    /**
     * The rescan ladder as the scan cycle sees it (WP-06 S7j, TRS-ENV-003):
     * each finished cycle goes to this session's feed on the store's executor,
     * and the next on-window comes from the step the feed last published.
     *
     * @return the bridge to attach to the scan cycle
     */
    public ScanDutyCycle.Ladder ladder() {
        return new ScanDutyCycle.Ladder() {
            @Override
            public int onMillis(final ScanDutyCycle.Mode mode) {
                return RescanLadder.onMillisAt(ladderStep, mode);
            }

            @Override
            public void cycleCompleted(final int sightings) {
                storage.execute(() -> {
                    final NearbyFeedController current = feed;
                    if (current != null) {
                        current.scanCycleCompleted(sightings);
                        ladderStep = current.ladderStep();
                    }
                });
            }
        };
    }

    /**
     * Connects the consent desk to the engine's consent link (ADR-016). Any
     * thread; its callbacks run on the store's executor, where the desk lives.
     *
     * @param consent the desk
     */
    public void attachConsent(final ConsentDesk consent) {
        this.desk = consent;
        final ConsentListener listener = consentListener(consent);
        linkExecutor.execute(() -> {
            engine.setOnConsent(listener);
            if (wifiEngine != null) {
                wifiEngine.setOnConsent(listener);
            }
        });
    }

    private ConsentListener consentListener(final ConsentDesk consent) {
        return new ConsentListener() {
            @Override
            public void delivered(final String peerKey, final int messageClass) {
                storage.execute(() -> consent.delivered(peerKey, messageClass));
            }

            @Override
            public void unreachable(final String peerKey, final int messageClass) {
                storage.execute(() -> consent.unreachable(peerKey, messageClass));
            }

            @Override
            public void received(final HelloExchange.Peer peer, final int messageClass, final byte[] plaintext) {
                received(peer, messageClass, new byte[MESSAGE_ID_BYTES], plaintext);
            }

            @Override
            public void received(
                    final HelloExchange.Peer peer,
                    final int messageClass,
                    final byte[] messageId,
                    final byte[] plaintext) {
                final String peerKey = PresenceTable.keyFor(peer.id());
                final long now = clock.getAsLong();
                final byte[] id = messageId.clone();
                final byte[] identity = peer.fields().ed25519Public();
                storage.execute(() -> {
                    consent.identified(peerKey, identity);
                    consent.received(peerKey, messageClass, id, plaintext, now);
                });
            }
        };
    }

    /**
     * The desk's courier: queues one consent item on a fresh keyed link.
     * Store executor; the engine runs it on its own. A person who is not on a
     * card now is reported unreachable at once (SRS-MAT-001).
     *
     * @param peerKey the card key
     * @param messageClass a class the consent link carries
     * @param messageId the 16-byte id the sealed header carries
     * @param payload the encoded item
     * @return true: the outcome arrives through the desk's callbacks
     */
    public boolean sendConsent(
            final String peerKey, final int messageClass, final byte[] messageId, final byte[] payload) {
        final byte[] id = messageId.clone();
        linkExecutor.execute(() -> {
            // WP-06 S9b: the local link that has them carries it - Bluetooth if
            // it does, else the Wi-Fi link. Both are the same local session to
            // the route book; this only picks the radio, never the route.
            final long now = clock.getAsLong();
            if (!engine.sendConsent(peerKey, messageClass, id, payload, now)
                    && !carriedOverWifi(peerKey, messageClass, id, payload, now)) {
                final ConsentDesk consent = desk;
                if (consent != null) {
                    storage.execute(() -> consent.unreachable(peerKey, messageClass));
                }
            }
        });
        return true;
    }

    /** Link executor: the Wi-Fi link takes the item, counted when it does. */
    private boolean carriedOverWifi(
            final String peerKey, final int messageClass, final byte[] id, final byte[] payload, final long now) {
        if (wifiEngine == null || !wifiEngine.sendConsent(peerKey, messageClass, id, payload, now)) {
            return false;
        }
        final WifiCounts c = counts;
        if (c != null) {
            c.carried();
        }
        return true;
    }

    /** @return what the Nearby screen shows now; main-safe */
    public FeedState state() {
        return running ? latest : FeedState.notVisible();
    }

    /** @return true while discovery runs */
    public boolean running() {
        return running;
    }

    /**
     * Hides one card, silently (SRS-NBY-012). Main thread.
     *
     * @param peerKey the card's identifier
     */
    public void hideCard(final String peerKey) {
        storage.execute(() -> {
            if (feed == null) {
                return;
            }
            try {
                feed.hideCard(peerKey, clock.getAsLong());
            } catch (final StoreException notStored) {
                // Nothing was hidden; the card stays, which is the truth.
            }
            publish();
        });
    }

    /** Store executor: recompute and hand the state to the screen. */
    private void publish() {
        if (!running || feed == null) {
            return;
        }
        try {
            latest = feed.state(clock.getAsLong());
        } catch (final StoreException vetoUnreadable) {
            // A veto that cannot be read shows nobody rather than someone hidden.
            latest = FeedState.scanningEmpty();
        }
        final ConsentDesk consent = desk;
        if (consent != null) {
            // A matched person on a card is reachable: a route swap not yet
            // delivered (CR-005) is offered again.
            final Set<String> onCards = new HashSet<>();
            for (final PresenceTable.Card card : latest.cards()) {
                onCards.add(card.peerKey());
                consent.seen(card.peerKey());
            }
            // A matched person whose card left: their link is gone (S7f).
            consent.present(onCards);
        }
        changed.run();
    }

    /** Link executor: the block list, read where the store lives, failing closed. */
    private boolean refuses(final String peerKey) {
        try {
            return CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return blocked.isBlocked(peerKey);
                                } catch (final StoreException unreadable) {
                                    return Boolean.TRUE;
                                }
                            },
                            storage)
                    .get(REFUSAL_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return true;
        } catch (final ExecutionException | TimeoutException noAnswer) {
            return true;
        }
    }

    private byte[] nonce() {
        final byte[] nonce = new byte[Hello.NONCE_LEN];
        random.nextBytes(nonce);
        return nonce;
    }
}

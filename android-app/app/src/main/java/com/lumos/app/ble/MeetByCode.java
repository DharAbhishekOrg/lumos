/*
 * Lumos - android-app/app / Meet by code across the Bluetooth and Wi-Fi engines: one code, one outcome.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-020
 * Threading: any for the public methods; every desk is touched on the link executor, and
 *            every outcome reaches the listener on the executor it was given with
 * Notes: WP-06 S11c2. Each discovery engine has its own Rendezvous (MeetDesk);
 * a phone runs one for Bluetooth and, with Wi-Fi, one more. The person sees
 * one code and one result, so this combines them:
 * - Showing: one fresh token goes to every desk. The first desk to accept it
 *   reports "shown to" and the code is taken off the others, so it still
 *   works exactly once (ADR-019 decision 3.4).
 * - Scanning: the scan goes to every desk that will take it. The first "met"
 *   wins and the others forget the scan silently; "not confirmed" is reported
 *   only when every desk that took the scan has given up.
 * A code carries the phone's current rotating EID (ADR-020), so it is only
 * made while Visible Nearby runs, and it is replaced at its own expiry or
 * when the EID's epoch ends, whichever comes first, so the EID it shows is
 * always the one this phone's HELLO carries. The token never leaves this
 * class except inside the payload and the desks; its copy here is wiped.
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.qr.QrBootstrap;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One meet-by-code for the person, over every engine's desk. */
public final class MeetByCode {

    private static final long MILLIS_PER_SECOND = 1000L;

    /** How a meet-by-code went, delivered on the listener's executor. */
    public interface Listener {
        /**
         * The scanning phone: the shown phone confirmed the code.
         *
         * @param peerKey the person's presence key
         */
        void met(String peerKey);

        /** The scanning phone: the code was refused, or ran out before its phone was reached. */
        void notConfirmed();

        /**
         * The shown phone: someone scanned this phone's code and it was accepted.
         *
         * @param peerKey the scanner's presence key
         */
        void shownTo(String peerKey);
    }

    /** A code to show: the QR payload, and when to replace it. */
    public static final class Shown {
        private final byte[] payload;
        private final long replaceAtMillis;

        /**
         * @param payload the QR payload
         * @param replaceAtMillis when to make a fresh code
         */
        public Shown(final byte[] payload, final long replaceAtMillis) {
            this.payload = payload.clone();
            this.replaceAtMillis = replaceAtMillis;
        }

        /** @return the 38-byte QR payload (CR-018) */
        public byte[] payload() {
            return payload.clone();
        }

        /** @return when to make a fresh code: its expiry or the EID's epoch end, whichever is first */
        public long replaceAtMillis() {
            return replaceAtMillis;
        }
    }

    private final DiscoveryIdentity identity;
    private final List<MeetDesk> desks;
    private final Executor linkExecutor;
    private final LongSupplier clock;
    private final SecureRandom random;
    private volatile Listener listener;
    private volatile Executor deliver;

    // Link-executor state.
    private final Set<Integer> scanning = new HashSet<>();

    /**
     * @param identity this phone's identity, for the current EID
     * @param desks one desk per running engine, Bluetooth first
     * @param linkExecutor the serial executor the engines run on
     * @param clock the millisecond clock
     * @param random the source of every code's token
     */
    public MeetByCode(
            final DiscoveryIdentity identity,
            final List<MeetDesk> desks,
            final Executor linkExecutor,
            final LongSupplier clock,
            final SecureRandom random) {
        this.identity = identity;
        this.desks = new ArrayList<>(desks);
        this.linkExecutor = linkExecutor;
        this.clock = clock;
        this.random = random;
        for (int i = 0; i < this.desks.size(); i++) {
            this.desks.get(i).setListener(new DeskListener(i));
        }
    }

    /**
     * Sets who hears the outcomes, and where.
     *
     * @param listener the listener, or null for none
     * @param on the executor outcomes are delivered on (the main thread for a screen)
     */
    public void setListener(final Listener listener, final Executor on) {
        this.deliver = on;
        this.listener = listener;
    }

    /**
     * Makes a fresh code and starts accepting it on every engine.
     *
     * @param on the executor the result is delivered on
     * @param shown the code, or empty while Visible Nearby is off (no EID to show)
     */
    public void show(final Executor on, final Consumer<Optional<Shown>> shown) {
        linkExecutor.execute(() -> {
            final long now = clock.getAsLong();
            final byte[] eid = identity.currentEid(now);
            if (allZero(eid)) {
                on.execute(() -> shown.accept(Optional.empty()));
                return;
            }
            final byte[] token = new byte[QrBootstrap.TOKEN_LEN];
            random.nextBytes(token);
            long expiresAt = 0;
            for (final MeetDesk desk : desks) {
                expiresAt = desk.show(token, now);
            }
            final byte[] payload = QrBootstrap.encode(new QrBootstrap.Meet(eid, token, expiresAt));
            Arrays.fill(token, (byte) 0);
            final long replaceAt = Math.min(expiresAt * MILLIS_PER_SECOND, NearbyEid.epochEndsAt(now));
            final Shown code = new Shown(payload, replaceAt);
            on.execute(() -> shown.accept(Optional.of(code)));
        });
    }

    /** Stops showing the code on every engine. */
    public void stopShowing() {
        linkExecutor.execute(() -> desks.forEach(MeetDesk::clearShown));
    }

    /**
     * Meets the person whose code was scanned; the outcome reaches the listener.
     *
     * @param meet the decoded code
     * @param on the executor the answer is delivered on
     * @param accepted false when no engine took it (Visible Nearby off, or the code ran out)
     */
    public void scan(final QrBootstrap.Meet meet, final Executor on, final Consumer<Boolean> accepted) {
        linkExecutor.execute(() -> {
            final long now = clock.getAsLong();
            desks.forEach(MeetDesk::cancelScan);
            scanning.clear();
            for (int i = 0; i < desks.size(); i++) {
                if (desks.get(i).scan(meet, now)) {
                    scanning.add(i);
                }
            }
            final boolean taken = !scanning.isEmpty();
            on.execute(() -> accepted.accept(taken));
        });
    }

    /** Stops trying to meet a scanned code, reporting nothing. */
    public void cancelScan() {
        linkExecutor.execute(() -> {
            scanning.clear();
            desks.forEach(MeetDesk::cancelScan);
        });
    }

    private void tell(final Consumer<Listener> outcome) {
        final Listener to = listener;
        final Executor on = deliver;
        if (to != null && on != null) {
            on.execute(() -> outcome.accept(to));
        }
    }

    private static boolean allZero(final byte[] bytes) {
        for (final byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    /** One desk's outcomes, combined on the link executor. */
    private final class DeskListener implements RendezvousListener {
        private final int index;

        DeskListener(final int index) {
            this.index = index;
        }

        @Override
        public void met(final HelloExchange.Peer peer) {
            if (!scanning.remove(index)) {
                return;
            }
            for (final int other : scanning) {
                desks.get(other).cancelScan();
            }
            scanning.clear();
            final String key = PresenceTable.keyFor(peer.id());
            tell(to -> to.met(key));
        }

        @Override
        public void notConfirmed() {
            if (scanning.remove(index) && scanning.isEmpty()) {
                tell(Listener::notConfirmed);
            }
        }

        @Override
        public void shownTo(final HelloExchange.Peer peer) {
            for (int other = 0; other < desks.size(); other++) {
                if (other != index) {
                    desks.get(other).clearShown();
                }
            }
            final String key = PresenceTable.keyFor(peer.id());
            tell(to -> to.shownTo(key));
        }
    }
}

/*
 * Lumos - android-app/app / Wi-Fi discovery: advertise and browse while Visible Nearby is on.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: start/stop on the caller's thread; found/lost on the directory's
 * callback thread; resight on the links executor. Sightings are always handed
 * to the engine on the links executor.
 * Notes: WP-06 S9b. The Wi-Fi twin of the Bluetooth scan. While Visible
 * Nearby is on: open the link server, advertise it under a fresh random
 * instance name (LanInstanceName, never the device name, no TXT record: the
 * Directory seam has no way to carry one), and browse for other Lumos phones.
 * Each phone found becomes a sighting whose link token is "host:port"; it
 * carries no signal strength and no hint. A network browser reports a phone
 * once, while a Bluetooth scan reports it over and over, so resight() repeats
 * the sightings of every phone still listed on each engine tick; otherwise
 * presence would age out. Our own advert is ignored, and so is any name not
 * shaped like ours. stop() withdraws the advert, stops browsing and closes
 * the server. The iPhone twin is LanDiscovery.swift.
 */

package com.lumos.app.lan;

import com.lumos.app.ble.ScanSighting;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Advertises and browses Lumos phones on the same Wi-Fi while Visible Nearby is on. */
public final class LanDiscovery {

    /** A Wi-Fi sighting has no signal strength; every one ranks the same. */
    public static final int NO_SIGNAL_DBM = Integer.MIN_VALUE;

    /** The network service directory (NSD on a phone, a fake in tests). */
    public interface Directory {
        /**
         * Advertises this phone. There is deliberately no TXT record.
         *
         * @param instanceName the random instance name
         * @param port the link server's port
         */
        void advertise(String instanceName, int port);

        /** Withdraws the advert. */
        void stopAdvertising();

        /**
         * Starts browsing for LAN_SERVICE_TYPE.
         *
         * @param browser told about each phone found and lost
         */
        void browse(Browser browser);

        /** Stops browsing. */
        void stopBrowsing();
    }

    /** What the directory reports while browsing. */
    public interface Browser {
        /**
         * A phone was found and resolved.
         *
         * @param instanceName its advertised instance name
         * @param host its resolved address
         * @param port its link server's port
         */
        void found(String instanceName, String host, int port);

        /**
         * A phone's advert went away.
         *
         * @param instanceName its advertised instance name
         */
        void lost(String instanceName);
    }

    /** The link server the advert points at (LanLinks on a phone). */
    public interface Server {
        /**
         * Opens the server.
         *
         * @return false when it cannot listen; Bluetooth carries on alone
         */
        boolean openServer();

        /** @return the port it listens on */
        int port();

        /** Closes the server and every link. */
        void close();
    }

    private final Directory directory;
    private final Server server;
    private final Executor links;
    private final Consumer<ScanSighting> sightings;
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clock;
    private final Map<String, String> listed = new ConcurrentHashMap<>();
    private volatile String name;

    /**
     * @param directory the network service directory
     * @param server the link server
     * @param links the engine's serial executor
     * @param sightings the engine's sighting input, called on the links executor
     * @param clock milliseconds, for the sighting times
     */
    public LanDiscovery(
            final Directory directory,
            final Server server,
            final Executor links,
            final Consumer<ScanSighting> sightings,
            final LongSupplier clock) {
        this.directory = directory;
        this.server = server;
        this.links = links;
        this.sightings = sightings;
        this.clock = clock;
    }

    /**
     * Visible Nearby turned on: open, advertise under a fresh name, browse.
     *
     * @return false when the server cannot listen (nothing is advertised)
     */
    public synchronized boolean start() {
        if (name != null) {
            return true;
        }
        if (!server.openServer()) {
            return false;
        }
        final String fresh = LanInstanceName.fresh(random);
        name = fresh;
        directory.advertise(fresh, server.port());
        directory.browse(new Browser() {
            @Override
            public void found(final String instanceName, final String host, final int port) {
                onFound(instanceName, host, port);
            }

            @Override
            public void lost(final String instanceName) {
                listed.remove(instanceName);
            }
        });
        return true;
    }

    /** Visible Nearby turned off: withdraw the advert, stop browsing, close. */
    public synchronized void stop() {
        if (name == null) {
            return;
        }
        name = null;
        directory.stopBrowsing();
        directory.stopAdvertising();
        listed.clear();
        server.close();
    }

    /** @return this session's instance name, or null while off */
    public String instanceName() {
        return name;
    }

    /** Repeats the sighting of every phone still listed; call on each engine tick, on the links executor. */
    public void resight() {
        if (name == null) {
            return;
        }
        final long now = clock.getAsLong();
        final List<String> tokens = new ArrayList<>(listed.values());
        for (final String token : tokens) {
            sightings.accept(new ScanSighting(token, null, null, NO_SIGNAL_DBM, now));
        }
    }

    private void onFound(final String instanceName, final String host, final int port) {
        final String own = name;
        if (own == null
                || own.equals(instanceName)
                || !LanInstanceName.isWellFormed(instanceName)
                || host == null
                || host.isEmpty()
                || port <= 0) {
            return;
        }
        final String token = host + ":" + port;
        listed.put(instanceName, token);
        links.execute(() -> sightings.accept(new ScanSighting(token, null, null, NO_SIGNAL_DBM, clock.getAsLong())));
    }
}

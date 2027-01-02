/*
 * Lumos - android-app/app / Finding Lumos phones over Wi-Fi Aware and setting up the data path to each (Android 13+).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, SRS-TRN-003, SRS-NFR-REL-012
 * ADRs: ADR-018
 * Threading: every Wi-Fi Aware callback and all state on one handler thread; the browser is called from it
 * Notes: WP-06 S10, owner ruling 2026-12-29 point 1: Android 13 (API 33)
 * and newer only, under NEARBY_WIFI_DEVICES declared neverForLocation, and
 * only after the capability and permission checks (AppHost). It is the
 * Wi-Fi Aware lane's LanDiscovery.Directory, so the lane runs the same
 * DiscoveryEngine, HELLO and sealed link as the same-Wi-Fi path. Both phones
 * publish and subscribe under the register's service name, with the
 * session's random instance name as the only service-specific info (never a
 * person's name, a new one each session). AwareRendezvous decides who dials
 * and when a phone is ready: the dialler sends CONNECT and requests its half
 * of an open data path; the other phone requests its half and answers PORT.
 * When the dialler's path is up with the peer's address and the PORT answer
 * is in, the phone is reported found, and the path's Network is handed to
 * AwareSockets so the link's connection goes through it. A lost path or a
 * lost service forgets the phone. Stopping closes both sessions, releases
 * every path and detaches. Real-hardware proof is the owner's phone run.
 */

package com.lumos.app.lan;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.aware.AttachCallback;
import android.net.wifi.aware.DiscoverySession;
import android.net.wifi.aware.DiscoverySessionCallback;
import android.net.wifi.aware.PeerHandle;
import android.net.wifi.aware.PublishConfig;
import android.net.wifi.aware.PublishDiscoverySession;
import android.net.wifi.aware.SubscribeConfig;
import android.net.wifi.aware.SubscribeDiscoverySession;
import android.net.wifi.aware.WifiAwareManager;
import android.net.wifi.aware.WifiAwareNetworkInfo;
import android.net.wifi.aware.WifiAwareNetworkSpecifier;
import android.net.wifi.aware.WifiAwareSession;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.lumos.protocol.LumosConstants;
import java.net.Inet6Address;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Wi-Fi Aware publish, subscribe and data paths, as a LanDiscovery.Directory.
 * "Nearby devices" is checked before every attach (attached()), and a
 * permission withdrawn mid-session is caught as the SecurityException it
 * raises; Android lint cannot see a check in another method, hence the
 * suppression on this class only.
 */
@SuppressLint("MissingPermission")
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
public final class AwareDirectory implements LanDiscovery.Directory {

    private final Context context;
    private final WifiAwareManager aware;
    private final ConnectivityManager connectivity;
    private final AwareSockets sockets;
    private final Handler handler;
    private final AwareRendezvous rendezvous = new AwareRendezvous();
    private final Map<String, PeerHandle> handles = new HashMap<>();
    private final Map<PeerHandle, String> names = new HashMap<>();
    private final Map<String, ConnectivityManager.NetworkCallback> paths = new HashMap<>();
    private final List<ConnectivityManager.NetworkCallback> answering = new ArrayList<>();
    private WifiAwareSession session;
    private PublishDiscoverySession publishing;
    private SubscribeDiscoverySession subscribing;
    private LanDiscovery.Browser browser;
    private String own;
    private int ownPort = -1;
    private int messageIds;

    /**
     * @param context any context, for the permission check each session
     * @param aware the system's WifiAwareManager
     * @param connectivity the system's ConnectivityManager
     * @param sockets the lane's sockets, told about each data path
     */
    public AwareDirectory(
            final Context context,
            final WifiAwareManager aware,
            final ConnectivityManager connectivity,
            final AwareSockets sockets) {
        this.context = context.getApplicationContext();
        this.aware = aware;
        this.connectivity = connectivity;
        this.sockets = sockets;
        final HandlerThread thread = new HandlerThread("lumos-aware");
        thread.start();
        this.handler = new Handler(thread.getLooper());
    }

    @Override
    public void advertise(final String instanceName, final int port) {
        handler.post(() -> {
            own = instanceName;
            ownPort = port;
            attached(s -> s.publish(
                    new PublishConfig.Builder()
                            .setServiceName(LumosConstants.LAN_SERVICE_TYPE_VALUE)
                            .setServiceSpecificInfo(instanceName.getBytes(StandardCharsets.US_ASCII))
                            .build(),
                    new Publishing(),
                    handler));
        });
    }

    @Override
    public void stopAdvertising() {
        handler.post(() -> {
            if (publishing != null) {
                publishing.close();
                publishing = null;
            }
            for (final ConnectivityManager.NetworkCallback half : answering) {
                release(half);
            }
            answering.clear();
            own = null;
            ownPort = -1;
            detachWhenIdle();
        });
    }

    @Override
    public void browse(final LanDiscovery.Browser found) {
        handler.post(() -> {
            browser = found;
            attached(s -> s.subscribe(
                    new SubscribeConfig.Builder()
                            .setServiceName(LumosConstants.LAN_SERVICE_TYPE_VALUE)
                            .build(),
                    new Subscribing(),
                    handler));
        });
    }

    @Override
    public void stopBrowsing() {
        handler.post(() -> {
            if (subscribing != null) {
                subscribing.close();
                subscribing = null;
            }
            browser = null;
            for (final ConnectivityManager.NetworkCallback path : paths.values()) {
                release(path);
            }
            paths.clear();
            handles.clear();
            names.clear();
            rendezvous.clear();
            detachWhenIdle();
        });
    }

    /** Runs work on the attached session, attaching first if needed. Handler thread. */
    private void attached(final Consumer<WifiAwareSession> work) {
        if (!AwarePermission.usable(context)) {
            return; // not allowed: Bluetooth and the same-Wi-Fi path carry on
        }
        try {
            if (session != null) {
                work.accept(session);
                return;
            }
            if (!aware.isAvailable()) {
                return; // Wi-Fi off or Aware busy
            }
            attach(work);
        } catch (final SecurityException withdrawn) {
            // "Nearby devices" was withdrawn: this lane finds nobody; the others carry on.
        }
    }

    private void attach(final Consumer<WifiAwareSession> work) {
        aware.attach(
                new AttachCallback() {
                    @Override
                    public void onAttached(final WifiAwareSession attachedSession) {
                        session = attachedSession;
                        try {
                            work.accept(attachedSession);
                        } catch (final SecurityException withdrawn) {
                            // Withdrawn between the check and the attach: nobody is found this session.
                        }
                    }

                    @Override
                    public void onAttachFailed() {
                        // Nothing to do: the other paths carry on, and the next session tries again.
                    }
                },
                handler);
    }

    private void detachWhenIdle() {
        if (publishing == null && subscribing == null && session != null) {
            session.close();
            session = null;
        }
    }

    /** This phone's advert: answers a dialler's CONNECT with its half of the path and its port. */
    private final class Publishing extends DiscoverySessionCallback {
        @Override
        public void onPublishStarted(@NonNull final PublishDiscoverySession started) {
            publishing = started;
        }

        @Override
        public void onMessageReceived(final PeerHandle peer, final byte[] message) {
            if (publishing == null || ownPort <= 0 || !AwareRendezvous.isConnect(message)) {
                return;
            }
            request(new WifiAwareNetworkSpecifier.Builder(publishing, peer).build(), null, null);
            publishing.sendMessage(peer, nextId(), AwareRendezvous.port(ownPort));
        }
    }

    /** Looking for other phones: dials the ones this phone should, and reports each when ready. */
    private final class Subscribing extends DiscoverySessionCallback {
        @Override
        public void onSubscribeStarted(@NonNull final SubscribeDiscoverySession started) {
            subscribing = started;
        }

        @Override
        public void onServiceDiscovered(
                final PeerHandle peer, final byte[] serviceSpecificInfo, final List<byte[]> matchFilter) {
            final String name = new String(serviceSpecificInfo, StandardCharsets.US_ASCII);
            if (subscribing == null
                    || own == null
                    || own.equals(name)
                    || !LanInstanceName.isWellFormed(name)
                    || !AwareRendezvous.dials(own, name)
                    || paths.containsKey(name)) {
                return;
            }
            handles.put(name, peer);
            names.put(peer, name);
            subscribing.sendMessage(peer, nextId(), AwareRendezvous.connect());
            request(new WifiAwareNetworkSpecifier.Builder(subscribing, peer).build(), name, subscribing);
        }

        @Override
        public void onMessageReceived(final PeerHandle peer, final byte[] message) {
            final String name = names.get(peer);
            final int port = AwareRendezvous.portOf(message);
            if (name != null && port > 0 && rendezvous.portArrived(name, port)) {
                report(name);
            }
        }

        @Override
        public void onServiceLost(final PeerHandle peer, final int reason) {
            final String name = names.remove(peer);
            if (name == null) {
                return;
            }
            handles.remove(name);
            final String host = rendezvous.address(name);
            if (host != null) {
                sockets.forget(host);
            }
            rendezvous.gone(name);
            final ConnectivityManager.NetworkCallback path = paths.remove(name);
            if (path != null) {
                release(path);
            }
            if (browser != null) {
                browser.lost(name);
            }
        }
    }

    /**
     * Requests one half of an open data path. On the dialler's side (name set)
     * the path's address is kept, and the phone reported once its port is in.
     */
    private void request(
            final WifiAwareNetworkSpecifier specifier, final String name, final DiscoverySession dialling) {
        final NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(specifier)
                .build();
        final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onCapabilitiesChanged(
                    @NonNull final Network network, @NonNull final NetworkCapabilities capabilities) {
                if (name == null
                        || dialling == null
                        || !(capabilities.getTransportInfo() instanceof WifiAwareNetworkInfo info)) {
                    return;
                }
                final Inet6Address peer = info.getPeerIpv6Addr();
                if (peer == null) {
                    return;
                }
                handler.post(() -> {
                    final String host = peer.getHostAddress();
                    sockets.remember(host, network);
                    if (rendezvous.pathUp(name, host)) {
                        report(name);
                    }
                });
            }

            @Override
            public void onLost(@NonNull final Network network) {
                if (name == null) {
                    return;
                }
                handler.post(() -> {
                    final String host = rendezvous.address(name);
                    if (host != null) {
                        sockets.forget(host);
                    }
                    rendezvous.gone(name);
                    paths.remove(name);
                });
            }
        };
        if (name != null) {
            paths.put(name, callback);
        } else {
            answering.add(callback);
        }
        try {
            connectivity.requestNetwork(request, callback, handler);
        } catch (final SecurityException withdrawn) {
            paths.remove(name);
            answering.remove(callback);
        }
    }

    private void report(final String name) {
        final String host = rendezvous.address(name);
        final int port = rendezvous.portFor(name);
        if (browser != null && host != null && port > 0) {
            browser.found(name, host, port);
        }
    }

    private void release(final ConnectivityManager.NetworkCallback path) {
        try {
            connectivity.unregisterNetworkCallback(path);
        } catch (final IllegalArgumentException alreadyGone) {
            // Already released.
        }
    }

    private int nextId() {
        messageIds++;
        return messageIds;
    }
}

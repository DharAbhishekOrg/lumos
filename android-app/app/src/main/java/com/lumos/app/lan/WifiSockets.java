/*
 * Lumos - android-app/app / Sockets on the Wi-Fi network only, never cellular.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: any-thread
 * Notes: WP-06 S9b, LanLinks' Sockets on a phone (ADR-018 decision 3.4: the
 * Wi-Fi local link never uses cellular). The server listens only on the
 * Wi-Fi network's own address; outgoing connections are made through that
 * network's socket factory, so they cannot leave over cellular. With no
 * Wi-Fi network both fail, and Bluetooth carries on alone.
 */

package com.lumos.app.lan;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** LanLinks' sockets, bound to the current Wi-Fi network. */
public final class WifiSockets implements LanLinks.Sockets {

    private static final int BACKLOG = 8;

    private final ConnectivityManager connectivity;

    /** @param connectivity the system's ConnectivityManager */
    public WifiSockets(final ConnectivityManager connectivity) {
        this.connectivity = connectivity;
    }

    @Override
    public ServerSocket listen() throws IOException {
        final InetAddress address = wifiAddress(wifi());
        return new ServerSocket(0, BACKLOG, address);
    }

    @Override
    public Socket connect(final String host, final int port) throws IOException {
        final Network network = wifi();
        return network.getSocketFactory().createSocket(host, port);
    }

    private Network wifi() throws IOException {
        final Network active = connectivity.getActiveNetwork();
        final NetworkCapabilities caps = active == null ? null : connectivity.getNetworkCapabilities(active);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            throw new IOException("not on Wi-Fi");
        }
        return active;
    }

    private InetAddress wifiAddress(final Network network) throws IOException {
        final LinkProperties link = connectivity.getLinkProperties(network);
        if (link != null) {
            for (final LinkAddress candidate : link.getLinkAddresses()) {
                if (candidate.getAddress() instanceof Inet4Address) {
                    return candidate.getAddress();
                }
            }
        }
        throw new IOException("the Wi-Fi network has no IPv4 address");
    }
}

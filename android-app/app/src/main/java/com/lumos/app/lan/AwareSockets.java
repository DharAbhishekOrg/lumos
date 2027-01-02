/*
 * Lumos - android-app/app / Sockets on Wi-Fi Aware data paths only, never cellular or any other network.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: any-thread
 * Notes: WP-06 S10, LanLinks' Sockets for the Wi-Fi Aware lane. A data path
 * is its own Android Network, one per peer, with a link-local IPv6 address
 * on an "aware_data" interface. Outgoing connections go through the peer's
 * data-path Network's socket factory, so they cannot leave by any other
 * network. The server has to exist before any data path does (its port
 * travels in the PORT answer), so it binds the wildcard address, and its
 * accept() hands over only connections that arrived on an Aware data-path
 * interface; anything else is closed at once, so the port is never a way
 * in from cellular or Wi-Fi.
 */

package com.lumos.app.lan;

import android.net.Network;
import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** LanLinks' sockets over Wi-Fi Aware data paths. */
public final class AwareSockets implements LanLinks.Sockets {

    /** The prefix of the interface Android gives each Wi-Fi Aware data path. */
    static final String AWARE_INTERFACE = "aware_data";

    private static final int BACKLOG = 8;

    private final Map<String, Network> paths = new ConcurrentHashMap<>();

    /**
     * A data path to a peer came up: connections to its address go through it.
     *
     * @param host the peer's address on the path
     * @param network the data path
     */
    void remember(final String host, final Network network) {
        paths.put(host, network);
    }

    /**
     * The data path went.
     *
     * @param host the peer's address on the path
     */
    void forget(final String host) {
        paths.remove(host);
    }

    @Override
    public ServerSocket listen() throws IOException {
        return new AwareOnly();
    }

    @Override
    public Socket connect(final String host, final int port) throws IOException {
        final Network path = paths.get(host);
        if (path == null) {
            throw new IOException("no Wi-Fi Aware data path to that address");
        }
        return path.getSocketFactory().createSocket(host, port);
    }

    /**
     * @param local the local address a connection arrived on
     * @return true when it is a Wi-Fi Aware data-path interface
     */
    static boolean onAwarePath(final InetAddress local) {
        try {
            final NetworkInterface where = NetworkInterface.getByInetAddress(local);
            return where != null && where.getName().startsWith(AWARE_INTERFACE);
        } catch (final SocketException unknown) {
            return false;
        }
    }

    /** A server that keeps only the connections that came over a Wi-Fi Aware data path. */
    private static final class AwareOnly extends ServerSocket {

        AwareOnly() throws IOException {
            super(0, BACKLOG);
        }

        @Override
        public Socket accept() throws IOException {
            while (true) {
                final Socket arrived = super.accept();
                if (onAwarePath(arrived.getLocalAddress())) {
                    return arrived;
                }
                arrived.close();
            }
        }
    }
}

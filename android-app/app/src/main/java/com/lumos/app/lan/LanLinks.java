/*
 * Lumos - android-app/app / The Wi-Fi local link's connections: frames back to back on TCP.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003, SRS-NFR-REL-012, TRS-PROTO-007
 * ADRs: ADR-018
 * Threading: serial-executor (engine calls and engine callbacks on the link executor; blocking reads, accepts and writes on the radio's own threads)
 * Notes: WP-06 S9b, the connection half of the Wi-Fi radio (design:
 * docs/plans/wp06-s9b-design.md). It is a LinkRadio, so a second
 * DiscoveryEngine drives it exactly as the Bluetooth engine drives GATT:
 * connect(handle, "host:port") opens a socket and reports onLinkReady; a peer
 * connecting in is reported as onCentralSubscribed under a fresh handle, and
 * the engine's own link cap refuses it when full; every inbound byte goes
 * through the S9a StreamReader and each whole frame to onFrame; a closed
 * socket or a bad header ends the link with onLinkClosed. Writes are the
 * encoded frames back to back, one writer thread so a link's frames keep
 * their order. How sockets are made is a seam: on a phone they are bound to
 * the Wi-Fi Network and listen on its address only (ADR-018 decision 3.4);
 * in tests they are loopback. Network discovery (NSD) is a separate layer
 * that turns browse results into sightings. Nothing here logs, stores or
 * shows an address or a byte of payload.
 */

package com.lumos.app.lan;

import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.LinkRadio;
import com.lumos.protocol.wire.StreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/** DiscoveryEngine.Radio over TCP connections on the local Wi-Fi network. */
public final class LanLinks implements LinkRadio, LanDiscovery.Server {

    /** How sockets are made: bound to Wi-Fi on a phone, loopback in tests. */
    public interface Sockets {
        /**
         * @return a listening socket on the Wi-Fi address only
         * @throws IOException when it cannot listen
         */
        ServerSocket listen() throws IOException;

        /**
         * @param host a host the network browser resolved
         * @param port its port
         * @return a connected socket over Wi-Fi only
         * @throws IOException when it cannot connect
         */
        Socket connect(String host, int port) throws IOException;
    }

    private static final int READ_CHUNK = 8192;

    private final Sockets sockets;
    private final Executor links;
    private final LongSupplier clock;
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Map<String, Socket> open = new ConcurrentHashMap<>();
    private final AtomicInteger inbound = new AtomicInteger();
    private volatile DiscoveryEngine engine;
    private volatile ServerSocket server;

    /**
     * @param sockets how sockets are made
     * @param links the engine's serial link executor
     * @param clock milliseconds, for the engine's timings
     */
    public LanLinks(final Sockets sockets, final Executor links, final LongSupplier clock) {
        this.sockets = sockets;
        this.links = links;
        this.clock = clock;
    }

    @Override
    public void bind(final DiscoveryEngine discovery) {
        engine = discovery;
    }

    @Override
    public boolean openServer() {
        if (server != null) {
            return true;
        }
        try {
            final ServerSocket listening = sockets.listen();
            server = listening;
            io.execute(() -> acceptLoop(listening));
            return true;
        } catch (final IOException cannotListen) {
            return false;
        }
    }

    /** @return the port the server listens on, for the network advertisement; -1 when closed */
    @Override
    public int port() {
        final ServerSocket listening = server;
        return listening == null ? -1 : listening.getLocalPort();
    }

    @Override
    public void close() {
        final ServerSocket listening = server;
        server = null;
        closeQuietly(listening);
        for (final String handle : open.keySet().toArray(new String[0])) {
            disconnect(handle);
        }
    }

    /** Closes everything and stops the radio's threads; the radio cannot be used again. */
    public void shutdown() {
        final ServerSocket listening = server;
        server = null;
        closeQuietly(listening);
        for (final String handle : open.keySet().toArray(new String[0])) {
            closeQuietly(open.remove(handle));
        }
        io.shutdownNow();
        writer.shutdownNow();
    }

    @Override
    public void connect(final String handle, final String linkToken) {
        final int colon = linkToken.lastIndexOf(':');
        if (colon <= 0) {
            ended(handle);
            return;
        }
        final String host = linkToken.substring(0, colon);
        final int port;
        try {
            port = Integer.parseInt(linkToken.substring(colon + 1));
        } catch (final NumberFormatException notAPort) {
            ended(handle);
            return;
        }
        io.execute(() -> {
            final Socket socket;
            try {
                socket = sockets.connect(host, port);
            } catch (final IOException unreachable) {
                ended(handle);
                return;
            }
            open.put(handle, socket);
            links.execute(() -> {
                final DiscoveryEngine bound = engine;
                if (bound != null && open.get(handle) == socket) {
                    bound.onLinkReady(handle, clock.getAsLong());
                }
            });
            read(handle, socket);
        });
    }

    @Override
    public void send(final String handle, final byte[] frame) {
        final Socket socket = open.get(handle);
        if (socket == null) {
            return;
        }
        final byte[] copy = frame.clone();
        writer.execute(() -> {
            try {
                final OutputStream out = socket.getOutputStream();
                out.write(copy);
                out.flush();
            } catch (final IOException broken) {
                if (open.remove(handle, socket)) {
                    closeQuietly(socket);
                    ended(handle);
                }
            }
        });
    }

    /**
     * Ends a link after every frame already queued for it is written: the
     * engine hangs up straight after sending its last HELLO frame, and closing
     * at once could drop that frame, leaving the other phone without a card.
     * The link is forgotten now (no more sends or frames), and the socket is
     * closed on the writer thread, behind the queued writes.
     */
    @Override
    public void disconnect(final String handle) {
        final Socket socket = open.remove(handle);
        if (socket != null) {
            try {
                writer.execute(() -> closeQuietly(socket));
            } catch (final RejectedExecutionException shutDown) {
                closeQuietly(socket);
            }
        }
    }

    private void acceptLoop(final ServerSocket listening) {
        while (server == listening) {
            final Socket socket;
            try {
                socket = listening.accept();
            } catch (final IOException closed) {
                return;
            }
            final String handle = "lan-in-" + inbound.incrementAndGet();
            open.put(handle, socket);
            links.execute(() -> {
                final DiscoveryEngine bound = engine;
                if (bound != null && open.get(handle) == socket) {
                    bound.onCentralSubscribed(handle, clock.getAsLong());
                }
            });
            io.execute(() -> read(handle, socket));
        }
    }

    /** Reads one connection until it ends; each whole frame goes to the engine in order. */
    private void read(final String handle, final Socket socket) {
        final StreamReader reader = new StreamReader();
        final byte[] buffer = new byte[READ_CHUNK];
        try {
            final InputStream in = socket.getInputStream();
            for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                final StreamReader.Result result = reader.feed(Arrays.copyOf(buffer, n));
                for (final byte[] frame : result.frames()) {
                    links.execute(() -> {
                        final DiscoveryEngine bound = engine;
                        if (bound != null && open.get(handle) == socket) {
                            bound.onFrame(handle, frame, clock.getAsLong());
                        }
                    });
                }
                if (result.errorCode() != null) {
                    break;
                }
            }
        } catch (final IOException broken) {
            // A reset or a closed socket ends the link below, the same as an orderly close.
        }
        // The end goes through the links executor too, behind the frames read
        // before it, so a last frame is never dropped because the link already
        // looked closed when the engine got to it.
        try {
            links.execute(() -> {
                if (open.remove(handle, socket)) {
                    closeQuietly(socket);
                    final DiscoveryEngine bound = engine;
                    if (bound != null) {
                        bound.onLinkClosed(handle);
                    }
                }
            });
        } catch (final RejectedExecutionException shutDown) {
            closeQuietly(socket);
        }
    }

    private void ended(final String handle) {
        links.execute(() -> {
            final DiscoveryEngine bound = engine;
            if (bound != null) {
                bound.onLinkClosed(handle);
            }
        });
    }

    private static void closeQuietly(final java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (final IOException alreadyClosed) {
            // Closing what is already closed is success.
        }
    }
}

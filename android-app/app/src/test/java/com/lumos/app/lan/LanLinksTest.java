/*
 * Lumos - android-app/app / Two real discovery engines meeting over Wi-Fi-style TCP on loopback.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003, TRS-PROTO-017, TRS-TST-001
 * ADRs: ADR-018
 * Threading: test-only (each engine on its own serial executor, sockets on the radio's threads)
 * Notes: WP-06 S9b. The design's loopback test in the JVM: two DiscoveryEngines,
 * each driving a LanLinks over real loopback sockets, run both HELLOs and
 * each shows exactly one card, for the other. A connection that sends a
 * header that does not parse is closed, and nothing is granted to it.
 */

package com.lumos.app.lan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.ScanSighting;
import com.lumos.app.nearby.PeerFixtures;
import com.lumos.protocol.hello.Hello;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class LanLinksTest {

    private static final long TIMEOUT_MILLIS = 10_000;

    private final PeerFixtures fixtures = new PeerFixtures();
    private final AtomicInteger nonce = new AtomicInteger();
    private final LanLinks.Sockets loopback = new LanLinks.Sockets() {
        @Override
        public ServerSocket listen() throws java.io.IOException {
            return new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        }

        @Override
        public Socket connect(final String host, final int port) throws java.io.IOException {
            return new Socket(host, port);
        }
    };

    private Phone a;
    private Phone b;

    LanLinksTest() throws Exception {}

    /** One phone: an engine on its own serial executor, over its own LanLinks. */
    private final class Phone {
        final ExecutorService links = Executors.newSingleThreadExecutor();
        final LanLinks radio = new LanLinks(loopback, links, System::currentTimeMillis);
        final DiscoveryEngine engine;

        Phone(final int index) throws Exception {
            final PeerFixtures.Party party = fixtures.peer(index, 1);
            engine = links.submit(() -> {
                        final DiscoveryEngine e =
                                new DiscoveryEngine(radio, party::freshExchange, this::nextNonce, TIMEOUT_MILLIS);
                        radio.bind(e);
                        e.start();
                        return e;
                    })
                    .get();
            assertTrue(radio.openServer(), "the loopback server opens");
        }

        private byte[] nextNonce() {
            final byte[] n = new byte[Hello.NONCE_LEN];
            final int v = nonce.incrementAndGet();
            n[0] = (byte) v;
            n[1] = (byte) (v >> 8);
            return n;
        }

        int cards() throws Exception {
            return links.submit(() -> engine.cards().size()).get();
        }

        void sees(final Phone other) throws Exception {
            final String token = InetAddress.getLoopbackAddress().getHostAddress() + ":" + other.radio.port();
            links.submit(() -> engine.onSighting(new ScanSighting(token, null, null, -50, System.currentTimeMillis())))
                    .get();
        }

        /** The engine connects to sighted peers on its periodic tick, as the app's timer drives it. */
        void tick() throws Exception {
            links.submit(() -> engine.tick(System.currentTimeMillis())).get();
        }

        void stop() throws Exception {
            links.submit(radio::shutdown).get();
            links.shutdownNow();
        }
    }

    @AfterEach
    void stop() throws Exception {
        if (a != null) {
            a.stop();
        }
        if (b != null) {
            b.stop();
        }
    }

    private static boolean has(final Phone phone, final int count) throws Exception {
        return phone.cards() == count;
    }

    @Test
    void twoEnginesMeetOverTcpAndEachShowsOneCard() throws Exception {
        a = new Phone(0);
        b = new Phone(1);
        a.sees(b);
        // The app ticks the engine on a timer; so does the test, until both show a card.
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!(has(a, 1) && has(b, 1))) {
            if (System.nanoTime() > until) {
                throw new AssertionError("the two phones did not meet");
            }
            a.tick();
            b.tick();
            Thread.sleep(100);
        }
        assertEquals(1, a.cards(), "A shows B once");
        assertEquals(1, b.cards(), "B shows A once");
    }

    @Test
    void aConnectionThatSendsNoFrameHeaderIsClosedWithNothingGranted() throws Exception {
        b = new Phone(1);
        try (Socket stranger = new Socket(InetAddress.getLoopbackAddress(), b.radio.port())) {
            stranger.getOutputStream().write(new byte[] {0x00, 0x00, 0x01, 0x02, 0x03, 0x04});
            stranger.getOutputStream().flush();
            stranger.setSoTimeout((int) TIMEOUT_MILLIS);
            final InputStream in = stranger.getInputStream();
            assertEquals(-1, readUntilClosed(in), "the bad magic ends the connection");
        }
        assertEquals(0, b.cards(), "nothing is granted to a connection that never said HELLO");
    }

    /** Reads (discarding any HELLO the phone sends first) until the phone closes; -1 then. */
    private static int readUntilClosed(final InputStream in) throws java.io.IOException {
        final byte[] buf = new byte[1024];
        int n;
        do {
            n = in.read(buf);
        } while (n > 0);
        return n;
    }

    @Test
    void hangingUpRightAfterASendStillDeliversEveryQueuedByte() throws Exception {
        // The engine hangs up straight after its last HELLO frame; that frame
        // must still arrive, or the other phone never shows a card.
        final byte[] frame = new byte[4 * 1024 * 1024];
        for (int i = 0; i < frame.length; i++) {
            frame[i] = (byte) (i * 31);
        }
        final ExecutorService links = Executors.newSingleThreadExecutor();
        final java.util.concurrent.CountDownLatch dialled = new java.util.concurrent.CountDownLatch(1);
        final LanLinks radio = new LanLinks(
                new LanLinks.Sockets() {
                    @Override
                    public ServerSocket listen() throws java.io.IOException {
                        return new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
                    }

                    @Override
                    public Socket connect(final String host, final int port) throws java.io.IOException {
                        final Socket socket = new Socket(host, port);
                        dialled.countDown();
                        return socket;
                    }
                },
                links,
                System::currentTimeMillis);
        try (ServerSocket peer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            links.submit(() -> radio.connect("c1", "127.0.0.1:" + peer.getLocalPort()))
                    .get();
            try (Socket in = peer.accept()) {
                assertTrue(dialled.await(10, TimeUnit.SECONDS));
                Thread.sleep(200); // the link is registered just after the dial returns
                links.submit(() -> {
                            radio.send("c1", frame);
                            radio.disconnect("c1");
                        })
                        .get();
                final byte[] got = in.getInputStream().readAllBytes();
                assertEquals(frame.length, got.length, "every queued byte arrives before the close");
                assertTrue(java.util.Arrays.equals(frame, got));
            }
        } finally {
            links.submit(radio::shutdown).get();
            links.shutdownNow();
        }
    }
}

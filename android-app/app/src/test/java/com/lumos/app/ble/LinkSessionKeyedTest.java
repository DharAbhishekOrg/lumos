/*
 * Lumos - android-app/app / A HELLO v2 link: keyed when both sides speak v2, a card and nothing more for an old phone.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-003, TRS-PROTO-017, TRS-CRY-011, TRS-CRY-013, SRS-NFR-PRI-002, TRS-TST-001
 * ADRs: ADR-015
 * Threading: test-only
 * Notes: Two real LinkSessions with real keyrings over the JCA, frames carried
 * between them directly. The protocol-java vectors prove the bytes; this
 * proves the session uses them: both ends key, a sealed frame crosses each
 * way and only once, a v1 peer gets a card but nothing can be sealed to it,
 * and the ephemeral secret is gone once the link is keyed or has failed.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.nearby.PeerFixtures;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.wire.Frame;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import org.junit.jupiter.api.Test;

/** LinkSession over HELLO v2. */
final class LinkSessionKeyedTest {

    private static final long TIMEOUT = 10_000;
    private static final long T0 = 1_000_000;

    private final PeerFixtures fixtures = new PeerFixtures();
    private final PeerFixtures.Party alice = fixtures.peer(1, 1);
    private final PeerFixtures.Party bob = fixtures.peer(2, 3);
    private final Deque<byte[]> toPeripheral = new ArrayDeque<>();
    private final Deque<byte[]> toCentral = new ArrayDeque<>();
    private int nonce;

    LinkSessionKeyedTest() throws Exception {}

    private LinkSession.Nonces nonces() {
        return () -> {
            final byte[] n = new byte[Hello.NONCE_LEN];
            n[0] = (byte) ++nonce;
            return n;
        };
    }

    private LinkSession keyed(
            final LinkSession.Role role, final PeerFixtures.Party who, final LinkSession.Outbox outbox)
            throws Exception {
        final DiscoveryIdentity.Handshake handshake = who.freshHandshake();
        return new LinkSession(
                role, handshake.exchange(), outbox, nonces(), TIMEOUT, LinkSession.Refusals.NONE, handshake.keyring());
    }

    private void pump(final LinkSession central, final LinkSession peripheral) {
        while (!toPeripheral.isEmpty() || !toCentral.isEmpty()) {
            if (!toPeripheral.isEmpty()) {
                peripheral.onFrame(toPeripheral.poll(), T0);
            }
            if (!toCentral.isEmpty()) {
                central.onFrame(toCentral.poll(), T0);
            }
        }
    }

    private static Frame.Header header() {
        final Frame.Header h = new Frame.Header();
        h.type = MessageClass.INTEREST_REQUEST.code();
        h.flags = LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT;
        h.expirySeconds = LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT;
        return h;
    }

    @Test
    void twoV2PhonesKeyTheLinkAndASealedFrameCrossesEachWayOnce() throws Exception {
        final LinkSession c = keyed(LinkSession.Role.CENTRAL, alice, toPeripheral::add);
        final LinkSession p = keyed(LinkSession.Role.PERIPHERAL, bob, toCentral::add);
        c.open(T0);
        pump(c, p);

        assertEquals(LinkSession.State.DONE, c.state());
        assertEquals(LinkSession.State.DONE, p.state());
        assertTrue(c.encrypted() && p.encrypted());
        final byte[] preview = "lumos-profile/1\nfield\tALIAS\tSTATED\tAsha\n".getBytes(StandardCharsets.UTF_8);
        final byte[] sealed = c.seal(header(), preview);
        assertFalse(new String(sealed, StandardCharsets.ISO_8859_1).contains("Asha"), "nothing readable on the radio");
        assertArrayEquals(preview, p.open(sealed).payload());
        final Frame.WireException replay = assertThrows(Frame.WireException.class, () -> p.open(sealed));
        assertEquals(LumosErrors.ERR_CRYPTO_REPLAY, replay.code());
        final byte[] back = p.seal(header(), "hi".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("hi".getBytes(StandardCharsets.UTF_8), c.open(back).payload());
        final byte[] second = p.seal(header(), "again".getBytes(StandardCharsets.UTF_8));
        final Frame.WireException reflected = assertThrows(Frame.WireException.class, () -> p.open(second));
        assertEquals(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, reflected.code(), "the other direction's key");
    }

    @Test
    void anOldV1PhoneIsACardButNothingCanBeSealedToIt() throws Exception {
        final LinkSession c = keyed(LinkSession.Role.CENTRAL, alice, toPeripheral::add);
        final HelloExchange old = bob.freshExchange();
        c.open(T0);
        toPeripheral.clear(); // the old phone cannot read our v2 HELLO; it says its own v1 HELLO
        final Frame.Header h = new Frame.Header();
        h.type = MessageClass.HELLO.code();
        c.onFrame(Frame.encode(h, old.start(new byte[Hello.NONCE_LEN])), T0);

        final byte[] ack = Frame.decode(toPeripheral.poll()).payload();
        assertEquals(Hello.ACK_LEN, ack.length, "answered in v1");
        final byte[] ourV1Hello = Frame.decode(toPeripheral.poll()).payload();
        assertEquals(Hello.HELLO_LEN, ourV1Hello.length, "and our HELLO said again in v1");
        final Frame.Header ackHeader = new Frame.Header();
        ackHeader.type = MessageClass.HELLO_ACK.code();
        c.onFrame(Frame.encode(ackHeader, old.onHello(ourV1Hello)), T0);

        assertEquals(LinkSession.State.DONE, c.state(), "a card");
        assertFalse(c.encrypted());
        final Frame.WireException refused =
                assertThrows(Frame.WireException.class, () -> c.seal(header(), new byte[] {1}));
        assertEquals(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, refused.code());
    }

    @Test
    void theEphemeralSecretIsGoneOnceKeyedAndWhenALinkFails() throws Exception {
        final DiscoveryIdentity.Handshake a = alice.freshHandshake();
        final DiscoveryIdentity.Handshake b = bob.freshHandshake();
        final LinkSession c = new LinkSession(
                LinkSession.Role.CENTRAL,
                a.exchange(),
                toPeripheral::add,
                nonces(),
                TIMEOUT,
                LinkSession.Refusals.NONE,
                a.keyring());
        final LinkSession p = new LinkSession(
                LinkSession.Role.PERIPHERAL,
                b.exchange(),
                toCentral::add,
                nonces(),
                TIMEOUT,
                LinkSession.Refusals.NONE,
                b.keyring());
        c.open(T0);
        pump(c, p);
        assertTrue(c.encrypted());
        assertThrows(
                Frame.WireException.class,
                () -> a.keyring().derive(a.exchange(), c.peer()),
                "the keyring is spent: its scalar was wiped");

        final DiscoveryIdentity.Handshake lonely = alice.freshHandshake();
        final LinkSession timedOut = new LinkSession(
                LinkSession.Role.CENTRAL,
                lonely.exchange(),
                frame -> {},
                nonces(),
                TIMEOUT,
                LinkSession.Refusals.NONE,
                lonely.keyring());
        timedOut.open(T0);
        timedOut.tick(T0 + TIMEOUT);
        assertEquals(LinkSession.State.FAILED, timedOut.state());
        assertThrows(Frame.WireException.class, () -> lonely.keyring().derive(lonely.exchange(), c.peer()));
    }
}

/*
 * Lumos - android-app/app / ADR-016's consent link: a sealed request reaches exactly the person it was for.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005, SRS-NFR-PRI-002, TRS-TST-001
 * ADRs: ADR-016, ADR-015
 * Threading: test-only
 * Notes: Two or three real engines with keyed identities over a scripted
 * radio (the DiscoveryEngineTest shape). Discovery first, then a consent
 * item: delivered and received when both phones are there and keyed;
 * unreachable, with nothing received, when the person left or when their
 * phone cannot key a link; a person who dialled this phone first is sent
 * the item once this phone's own link reaches them, or is unreachable at the
 * deadline if it never does; one item per person at a time; stop forgets
 * everything.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.nearby.PeerFixtures;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.adv.Adv;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.qr.QrBootstrap;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Consent items between engines. */
final class ConsentLinkTest {

    private static final long TIMEOUT = 10_000;
    private static final int REQUEST = MessageClass.INTEREST_REQUEST.code();

    private final PeerFixtures fixtures = new PeerFixtures();
    private final Map<String, Phone> byToken = new HashMap<>();
    private final Map<String, String> peerHandle = new HashMap<>();
    private final Map<String, Phone> owner = new HashMap<>();
    private final Deque<Runnable> pending = new ArrayDeque<>();
    private final List<byte[]> onAir = new ArrayList<>();
    private long now = 1_000_000;
    private int nonce;
    private int serverHandles;

    ConsentLinkTest() throws Exception {}

    /** One phone, with a log of what its consent listener heard. */
    private final class Phone implements DiscoveryRadio, ConsentListener, RendezvousListener {
        final String token;
        final DiscoveryEngine engine;
        final byte[] peerId;
        final List<String> heard = new ArrayList<>();
        final List<byte[]> received = new ArrayList<>();
        final List<byte[]> receivedIds = new ArrayList<>();
        final byte[] kAdv = new byte[32];
        final byte[] eid;
        boolean silent;
        /** A phone that cannot see this one's advertisement, though this one sees it. */
        Phone unseenBy;

        Phone(final String token, final int index, final boolean keyed) throws Exception {
            this.token = token;
            java.util.Arrays.fill(kAdv, (byte) (index * 17));
            final PeerFixtures.Party party = fixtures.peer(index, 1);
            this.peerId = Hello.peerId(party.ed25519Public());
            final DiscoveryIdentity identity = new DiscoveryIdentity() {
                @Override
                public HelloExchange freshExchange() {
                    return party.freshExchange();
                }

                @Override
                public DiscoveryIdentity.Handshake freshHandshake() {
                    try {
                        return keyed ? party.freshHandshake() : new DiscoveryIdentity.Handshake(freshExchange(), null);
                    } catch (final java.security.GeneralSecurityException e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
            this.engine = new DiscoveryEngine(
                    this,
                    identity,
                    () -> {
                        final byte[] n = new byte[Hello.NONCE_LEN];
                        n[0] = (byte) ++nonce;
                        n[1] = (byte) (nonce >> 8);
                        return n;
                    },
                    TIMEOUT);
            engine.setOnConsent(this);
            engine.rendezvous().setListener(this);
            this.eid = new byte[Hello.EID_LEN];
            eid[0] = (byte) index;
            eid[1] = (byte) (index >> 8);
            byToken.put(token, this);
            engine.start();
        }

        String key() {
            return PresenceTable.keyFor(peerId);
        }

        @Override
        public void connect(final String handle, final String linkToken) {
            final Phone target = byToken.get(linkToken);
            final String server = "s" + (++serverHandles);
            peerHandle.put(token + "/" + handle, linkToken + "/" + server);
            peerHandle.put(linkToken + "/" + server, token + "/" + handle);
            owner.put(token + "/" + handle, this);
            owner.put(linkToken + "/" + server, target);
            pending.add(() -> {
                if (target.silent) {
                    // The adapter reports a connect that never completes as closed.
                    engine.onLinkClosed(handle);
                } else {
                    target.engine.onCentralSubscribed(server, now);
                    engine.onLinkReady(handle, now);
                }
            });
        }

        @Override
        public void send(final String handle, final byte[] frame) {
            final String to = peerHandle.get(token + "/" + handle);
            if (to == null) {
                return;
            }
            final Phone receiver = owner.get(to);
            onAir.add(frame.clone());
            final String theirs = to.substring(to.indexOf('/') + 1);
            pending.add(() -> {
                if (!receiver.silent) {
                    receiver.engine.onFrame(theirs, frame, now);
                }
            });
        }

        @Override
        public void disconnect(final String handle) {
            final String to = peerHandle.remove(token + "/" + handle);
            if (to != null) {
                peerHandle.remove(to);
                final Phone other = owner.get(to);
                final String theirs = to.substring(to.indexOf('/') + 1);
                pending.add(() -> other.engine.onLinkClosed(theirs));
            }
        }

        @Override
        public void met(final HelloExchange.Peer peer) {
            heard.add("met " + PresenceTable.keyFor(peer.id()));
        }

        @Override
        public void notConfirmed() {
            heard.add("not confirmed");
        }

        @Override
        public void shownTo(final HelloExchange.Peer peer) {
            heard.add("shown to " + PresenceTable.keyFor(peer.id()));
        }

        /** This phone's code: a fresh token, shown now. */
        QrBootstrap.Meet showCode(final byte fill) {
            final byte[] token = new byte[QrBootstrap.TOKEN_LEN];
            Arrays.fill(token, fill);
            return new QrBootstrap.Meet(eid, token, engine.rendezvous().show(token, now));
        }

        @Override
        public void delivered(final String peerKey, final int messageClass) {
            heard.add("delivered " + peerKey);
        }

        @Override
        public void unreachable(final String peerKey, final int messageClass) {
            heard.add("unreachable " + peerKey);
        }

        @Override
        public void received(final HelloExchange.Peer peer, final int messageClass, final byte[] plaintext) {
            heard.add("received " + PresenceTable.keyFor(peer.id()) + " " + messageClass);
            received.add(plaintext);
        }

        @Override
        public void received(
                final HelloExchange.Peer peer, final int messageClass, final byte[] messageId, final byte[] plaintext) {
            receivedIds.add(messageId.clone());
            received(peer, messageClass, plaintext);
        }
    }

    /** A consent item: the sealed header carries no message id of its own. */
    private static boolean consent(
            final DiscoveryEngine engine,
            final String peerKey,
            final int messageClass,
            final byte[] plaintext,
            final long nowMillis) {
        return engine.sendConsent(peerKey, messageClass, new byte[16], plaintext, nowMillis);
    }

    private boolean hinted;

    private void rounds(final int n) throws Exception {
        for (int i = 0; i < n; i++) {
            for (final Phone scanner : byToken.values()) {
                for (final Phone other : byToken.values()) {
                    if (scanner != other && !other.silent && other.unseenBy != scanner) {
                        // Android phones broadcast a rotating EID hint, so their triage key is
                        // the EID, not the radio address: the consent dial must use the address.
                        final byte[] hint = hinted ? Adv.build(other.kAdv, 0, 1) : null;
                        scanner.engine.onSighting(new ScanSighting(other.token, hint, null, -50, now));
                    }
                }
            }
            for (final Phone p : byToken.values()) {
                p.engine.tick(now);
            }
            while (!pending.isEmpty()) {
                pending.poll().run();
            }
            now += 1000;
        }
    }

    private static final byte[] PREVIEW =
            "lumos-profile/1\nfield\tALIAS\tSTATED\tAsha\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void aSealedRequestReachesExactlyThePersonItWasFor() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        final Phone meera = new Phone("M", 3, true);
        rounds(4);

        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        assertFalse(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now), "one item per person at a time");
        rounds(3);

        assertEquals(List.of("delivered " + ravi.key()), asha.heard);
        assertEquals(List.of("received " + asha.key() + " " + REQUEST), ravi.heard);
        assertArrayEquals(PREVIEW, ravi.received.get(0));
        assertTrue(meera.heard.isEmpty(), "nobody else hears anything");
        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now), "the next one may go");
    }

    @Test
    void aRelayRouteCrossesTheSealedLinkAndOnlyTheCarriedClassesDo() throws Exception { // CR-005
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final byte[] route = "route".getBytes(StandardCharsets.UTF_8);

        assertTrue(consent(asha.engine, ravi.key(), MessageClass.RELAY_ROUTE.code(), route, now));
        rounds(3);
        assertEquals(List.of("delivered " + ravi.key()), asha.heard);
        assertEquals(List.of("received " + asha.key() + " " + MessageClass.RELAY_ROUTE.code()), ravi.heard);
        assertArrayEquals(route, ravi.received.get(0));

        for (final MessageClass other : MessageClass.values()) {
            final boolean carried = other == MessageClass.INTEREST_REQUEST
                    || other == MessageClass.INTEREST_RESPONSE
                    || other == MessageClass.RELAY_ROUTE
                    || other == MessageClass.TEXT_MESSAGE
                    || other == MessageClass.DELIVERY_RECEIPT
                    || other == MessageClass.READ_RECEIPT;
            assertEquals(carried, LinkSession.carries(other), other.name());
            if (!carried) {
                assertFalse(
                        consent(asha.engine, ravi.key(), other.code(), route, now),
                        other.name() + " must not ride the consent link");
            }
        }
    }

    @Test
    void aTextCarriesItsOwnMessageIdInTheSealedHeader() throws Exception { // TRS-TRN-010
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final byte[] id = new byte[16];
        Arrays.fill(id, (byte) 0x5A);
        assertTrue(asha.engine.sendConsent(
                ravi.key(), MessageClass.TEXT_MESSAGE.code(), id, "envelope".getBytes(StandardCharsets.UTF_8), now));
        rounds(3);
        assertEquals(List.of("delivered " + ravi.key()), asha.heard);
        assertArrayEquals(id, ravi.receivedIds.get(0), "the receiver sees the sender's message id");
        assertFalse(
                asha.engine.sendConsent(ravi.key(), MessageClass.TEXT_MESSAGE.code(), new byte[15], id, now),
                "a message id must be 16 bytes");
    }

    @Test
    void phonesThatBroadcastAnEidAreDialledAtTheirRadioAddress() throws Exception {
        hinted = true;
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        rounds(3);
        assertEquals(List.of("delivered " + ravi.key()), asha.heard);
        assertEquals(List.of("received " + asha.key() + " " + REQUEST), ravi.heard);
    }

    @Test
    void onlySomeoneOnACardNowCanBeSentARequest() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        ravi.silent = true;
        rounds(LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT + 2);

        assertTrue(asha.engine.cards().isEmpty(), "Ravi's card aged out");
        assertFalse(
                consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now),
                "SRS-MAT-001: only a currently or recently discovered peer");
        assertTrue(asha.heard.isEmpty());
    }

    @Test
    void someoneWhoLeftIsUnreachableAndHearsNothing() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        ravi.silent = true;

        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        rounds(2);

        assertEquals(List.of("unreachable " + ravi.key()), asha.heard, "the dial failed: nothing was sent");
        assertTrue(ravi.heard.isEmpty());
    }

    @Test
    void someoneWhoDialledFirstIsSentTheRequestOnceThisPhoneReachesThem() throws Exception {
        // The two-person journey's finding (2026-12-31): Ravi's phone dialled
        // first, so Asha has his card but no address. Her Interested must not
        // say "couldn't reach them" while he is right there.
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        ravi.unseenBy = asha;
        rounds(4);
        assertTrue(
                asha.engine.cards().stream().anyMatch(c -> c.peerKey().equals(ravi.key())),
                "his phone dialled hers, so she has his card");

        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now), "queued, not refused");
        rounds(3);
        assertTrue(asha.heard.isEmpty(), "it waits for his address: neither delivered nor unreachable");
        assertTrue(ravi.heard.isEmpty(), "and nothing was sent anywhere");

        ravi.unseenBy = null;
        rounds(4);
        assertEquals(List.of("delivered " + ravi.key()), asha.heard);
        assertEquals(List.of("received " + asha.key() + " " + REQUEST), ravi.heard);
    }

    @Test
    void someoneWhoDialledFirstAndIsNeverReachedIsUnreachableAtTheDeadline() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        ravi.unseenBy = asha;
        rounds(4);

        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        rounds(LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT + 2);
        assertEquals(List.of("unreachable " + ravi.key()), asha.heard, "once, at the deadline");
        assertTrue(ravi.heard.isEmpty(), "nothing was ever sent");
    }

    @Test
    void anOldPhoneThatCannotKeyALinkIsNeverSentAPreview() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone old = new Phone("O", 2, false);
        rounds(4);

        // An old phone cannot read a v2 HELLO, so the two never complete a link:
        // no card, no address learnt, and so nothing can be queued for it.
        assertTrue(asha.engine.cards().isEmpty());
        assertFalse(consent(asha.engine, old.key(), REQUEST, PREVIEW, now));
        rounds(3);
        assertTrue(asha.heard.isEmpty());
        assertTrue(old.heard.isEmpty());
    }

    @Test
    void stopForgetsAWaitingItemWithoutReportingIt() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        assertTrue(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        asha.engine.stop();
        asha.engine.start();
        asha.engine.tick(now + 1000L * LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT);
        assertTrue(asha.heard.isEmpty(), "stop forgot the item rather than reporting it");
    }

    @Test
    void unknownPeopleWrongClassesAndAStoppedEngineQueueNothing() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);

        assertFalse(consent(asha.engine, "not-a-card", REQUEST, PREVIEW, now));
        assertFalse(
                consent(asha.engine, ravi.key(), MessageClass.PROFILE_FULL.code(), PREVIEW, now),
                "only the classes a consent link carries travel this way");
        asha.engine.stop();
        assertFalse(consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now));
        asha.engine.start();
        assertFalse(
                consent(asha.engine, ravi.key(), REQUEST, PREVIEW, now),
                "stop forgot where Ravi was; he must be found again first");
    }

    // --- WP-06 S11b: meet by code (ADR-019 decision 3) ---

    @Test
    void aScannedCodeMeetsItsPersonOnceEvenWhenAlreadyOnACard() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        final Phone meera = new Phone("M", 3, true);
        rounds(4);
        assertEquals(2, ravi.engine.cards().size(), "Asha is already on Ravi's screen");

        final QrBootstrap.Meet code = asha.showCode((byte) 0x42);
        assertTrue(ravi.engine.rendezvous().scan(code, now));
        rounds(3);
        assertEquals(List.of("met " + asha.key()), ravi.heard, "Asha's phone confirmed her own code");
        assertEquals(List.of("shown to " + ravi.key()), asha.heard);

        assertTrue(meera.engine.rendezvous().scan(code, now), "the same code, photographed by someone else");
        rounds(3);
        assertEquals(List.of("not confirmed"), meera.heard, "a token is used once");
        assertEquals(List.of("shown to " + ravi.key()), asha.heard, "and Asha hears nothing new");
    }

    @Test
    void aWrongTokenIsRefusedAndTheRealCodeStillWorks() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final QrBootstrap.Meet real = asha.showCode((byte) 0x42);
        final byte[] wrong = new byte[QrBootstrap.TOKEN_LEN];
        Arrays.fill(wrong, (byte) 0x24);

        assertTrue(ravi.engine.rendezvous().scan(new QrBootstrap.Meet(asha.eid, wrong, real.expiresAt()), now));
        rounds(3);
        assertEquals(List.of("not confirmed"), ravi.heard);
        assertTrue(asha.heard.isEmpty(), "a wrong token is refused with nothing kept");

        assertTrue(ravi.engine.rendezvous().scan(real, now));
        rounds(3);
        assertEquals(List.of("not confirmed", "met " + asha.key()), ravi.heard, "a wrong try does not use the code up");
    }

    @Test
    void anExpiredCodeIsRefusedBeforeAnythingConnects() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final QrBootstrap.Meet code = asha.showCode((byte) 0x42);
        final long later = (code.expiresAt() + LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT + 1) * 1000;
        final int linksBefore = onAir.size();

        assertFalse(ravi.engine.rendezvous().scan(code, later), "past expiry plus the clock skew");
        assertEquals(linksBefore, onAir.size(), "nothing was sent");
        assertTrue(ravi.heard.isEmpty());
    }

    @Test
    void aPhoneShowingNoCodeAcceptsNoToken() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final QrBootstrap.Meet code = asha.showCode((byte) 0x42);
        asha.engine.rendezvous().clearShown();

        assertTrue(ravi.engine.rendezvous().scan(code, now));
        rounds(3);
        assertEquals(List.of("not confirmed"), ravi.heard);
        assertTrue(asha.heard.isEmpty());
    }

    @Test
    void theTokenNeverCrossesTheRadioInClear() throws Exception {
        final Phone asha = new Phone("A", 1, true);
        final Phone ravi = new Phone("R", 2, true);
        rounds(4);
        final QrBootstrap.Meet code = asha.showCode((byte) 0x42);
        onAir.clear();

        assertTrue(ravi.engine.rendezvous().scan(code, now));
        rounds(3);
        assertEquals(List.of("met " + asha.key()), ravi.heard);
        final byte[] token = code.token();
        for (final byte[] frame : onAir) {
            for (int i = 0; i + token.length <= frame.length; i++) {
                assertFalse(
                        Arrays.equals(Arrays.copyOfRange(frame, i, i + token.length), token),
                        "ADR-019 decision 3.3: only sealed, never in clear");
            }
        }
    }
}

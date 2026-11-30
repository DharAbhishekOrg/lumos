/*
 * Lumos - android-app/app / Tests: two matches are two separate cryptographic contexts.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-007
 * ADRs: ADR-001, ADR-003
 * Threading: test-only
 * Notes: SRS-IDN-007 is verified by "unit test and key-state inspection".
 * The unit half: Bob is matched with Alice and with Carol; an envelope from
 * one conversation, delivered under the other (a misrouting relay, or a
 * copied ciphertext), opens nothing and changes nothing there. The inspection
 * half reads Bob's two stored ratchet states and checks that no secret of one
 * (ratchet private key, root key, chain keys) appears anywhere in the other.
 * Each party is a real ChatStore over an in-memory sealed store, with real
 * Ed25519 identities, so every signature X3DH checks is real.
 */

package com.lumos.app.chat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.store.RecordKind;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.TextEventKind;
import com.lumos.protocol.chat.RemoteSession;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.wire.LumosCrypto;
import com.lumos.protocol.x3dh.X3dh;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MatchIsolationTest {

    private static final SecureRandom RNG = new SecureRandom();
    private static final int SPKI_PREFIX = 12;
    private static final int KEY_LEN = 32;
    private static final long SPK_ID = 7;
    private static final long OPK_ID = 42;
    private static final byte[] MATCH_ALICE = random(16);
    private static final byte[] MATCH_CAROL = random(16);

    private final Fixtures.TestClock clock = new Fixtures.TestClock(1_700_000_000_000L);
    private final List<Fixtures.Stack> open = new ArrayList<>();

    private static byte[] random(final int n) {
        final byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    private static byte[] utf8(final String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** One person: a real identity, published prekeys and a chat store. */
    private final class Party {
        private final KeyPair ed;
        private final byte[] edPub;
        private final byte[] dhPriv = random(KEY_LEN);
        private final byte[] spkPriv = random(KEY_LEN);
        private final byte[] opkPriv = random(KEY_LEN);
        private final Fixtures.Stack stack;
        private final ChatStore chat;

        Party() throws Exception {
            ed = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            final byte[] spki = ed.getPublic().getEncoded();
            edPub = Arrays.copyOfRange(spki, SPKI_PREFIX, spki.length);
            stack = Fixtures.openInMemory(clock);
            open.add(stack);
            chat = ChatStore.over(stack.store(), identity(), clock, () -> random(KEY_LEN));
            chat.putPrekeySecret(new PrekeySecret(false, SPK_ID, spkPriv));
            chat.putPrekeySecret(new PrekeySecret(true, OPK_ID, opkPriv));
        }

        private byte[] sign(final byte[] message) throws Exception {
            final Signature s = Signature.getInstance("Ed25519");
            s.initSign(ed.getPrivate());
            s.update(message);
            return s.sign();
        }

        private byte[] bindingSig() throws Exception {
            return sign(LumosCrypto.concat(
                    utf8(LumosConstants.X3DH_IDENTITY_BINDING_INFO_VALUE),
                    LumosCrypto.x25519PublicFromPrivate(dhPriv)));
        }

        private RemoteSession.Identity identity() throws Exception {
            return new RemoteSession.Identity(edPub, dhPriv, bindingSig());
        }

        X3dh.Bundle bundle() throws Exception {
            final byte[] spkPub = LumosCrypto.x25519PublicFromPrivate(spkPriv);
            final byte[] spkSig = sign(LumosCrypto.concat(
                    utf8(LumosConstants.X3DH_PREKEY_SIGNING_INFO_VALUE),
                    ByteBuffer.allocate(4).putInt((int) SPK_ID).array(),
                    spkPub));
            return new X3dh.Bundle(
                    edPub,
                    LumosCrypto.x25519PublicFromPrivate(dhPriv),
                    bindingSig(),
                    SPK_ID,
                    spkPub,
                    spkSig,
                    OPK_ID,
                    LumosCrypto.x25519PublicFromPrivate(opkPriv));
        }

        byte[] storedState(final byte[] match) throws Exception {
            return ChatSessions.over(stack.store(), identity(), clock, () -> random(KEY_LEN))
                    .session(match)
                    .orElseThrow()
                    .ratchetState();
        }

        long prekeysLeft() throws Exception {
            return stack.store().count(RecordKind.PREKEY_SECRET);
        }
    }

    @AfterEach
    void closeAll() throws Exception {
        for (final Fixtures.Stack s : open) {
            s.close();
        }
    }

    private static RemoteText.TextEvent text(final String s) {
        return new RemoteText.TextEvent(TextEventKind.TEXT, null, utf8(s));
    }

    private static ChatRecords.OutboxItem only(final Party p) throws Exception {
        final List<ChatRecords.OutboxItem> items = p.chat.pendingOutbox();
        assertEquals(1, items.size());
        p.chat.markAccepted(items.get(0).messageId());
        return items.get(0);
    }

    /** Bob is matched with Alice and with Carol and has written to each. */
    private Party[] bobWithTwoMatches() throws Exception {
        final Party bob = new Party();
        final Party alice = new Party();
        final Party carol = new Party();
        alice.chat.acceptConversation(MATCH_ALICE, bob.edPub);
        carol.chat.acceptConversation(MATCH_CAROL, bob.edPub);
        bob.chat.startSession(MATCH_ALICE, alice.edPub, alice.bundle(), random(KEY_LEN), random(KEY_LEN));
        bob.chat.startSession(MATCH_CAROL, carol.edPub, carol.bundle(), random(KEY_LEN), random(KEY_LEN));
        return new Party[] {bob, alice, carol};
    }

    @Test
    void oneMatchsEnvelopeOpensNothingAndChangesNothingInAnother() throws Exception {
        final Party[] p = bobWithTwoMatches();
        final Party bob = p[0];
        final Party alice = p[1];
        final Party carol = p[2];
        bob.chat.send(MATCH_ALICE, text("for Alice only"));
        final ChatRecords.OutboxItem toAlice = only(bob);
        bob.chat.send(MATCH_CAROL, text("for Carol only"));
        final ChatRecords.OutboxItem toCarol = only(bob);

        // Alice's envelope handed to Carol, under Carol's conversation with Bob.
        final long carolPrekeys = carol.prekeysLeft();
        assertEquals(
                ChatStore.Outcome.REJECTED,
                carol.chat
                        .receive(MATCH_CAROL, toAlice.messageId(), toAlice.envelope())
                        .outcome());
        assertTrue(carol.chat.messages(MATCH_CAROL).isEmpty(), "nothing of Alice's conversation shows to Carol");
        assertEquals(carolPrekeys, carol.prekeysLeft(), "Carol's one-time prekey is not spent on it");
        assertEquals(
                ChatStore.Outcome.DISPLAYED,
                carol.chat
                        .receive(MATCH_CAROL, toCarol.messageId(), toCarol.envelope())
                        .outcome(),
                "and Carol's own conversation still opens");
        assertEquals(
                ChatStore.Outcome.DISPLAYED,
                alice.chat
                        .receive(MATCH_ALICE, toAlice.messageId(), toAlice.envelope())
                        .outcome());

        // Alice's reply delivered to Bob under his conversation with Carol.
        alice.chat.send(MATCH_ALICE, text("hi Bob"));
        final ChatRecords.OutboxItem reply = alice.chat.pendingOutbox().stream()
                .filter(i -> i.messageClass() == com.lumos.protocol.MessageClass.TEXT_MESSAGE)
                .findFirst()
                .orElseThrow();
        final byte[] carolStateBefore = bob.storedState(MATCH_CAROL);
        assertEquals(
                ChatStore.Outcome.REJECTED,
                bob.chat
                        .receive(MATCH_CAROL, reply.messageId(), reply.envelope())
                        .outcome());
        assertArrayEquals(carolStateBefore, bob.storedState(MATCH_CAROL), "Bob's session with Carol is untouched");
        assertTrue(bob.chat.messages(MATCH_CAROL).stream().noneMatch(m -> Arrays.equals(m.body(), utf8("hi Bob"))));
        assertEquals(
                ChatStore.Outcome.DISPLAYED,
                bob.chat
                        .receive(MATCH_ALICE, reply.messageId(), reply.envelope())
                        .outcome(),
                "under its own conversation it opens");
    }

    /** The secret keys a stored ratchet state holds: own ratchet private key, root key, chain keys. */
    private static List<byte[]> secretsOf(final byte[] state) {
        final ByteBuffer in = ByteBuffer.wrap(state);
        in.get(); // format
        final List<byte[]> secrets = new ArrayList<>();
        secrets.add(key(in)); // own ratchet private key
        optional(in); // the peer's ratchet public key: public
        secrets.add(key(in)); // root key
        final byte[] cks = optional(in);
        final byte[] ckr = optional(in);
        if (cks != null) {
            secrets.add(cks);
        }
        if (ckr != null) {
            secrets.add(ckr);
        }
        return secrets;
    }

    private static byte[] key(final ByteBuffer in) {
        final byte[] k = new byte[KEY_LEN];
        in.get(k);
        return k;
    }

    private static byte[] optional(final ByteBuffer in) {
        return in.get() == 0 ? null : key(in);
    }

    private static boolean contains(final byte[] haystack, final byte[] needle) {
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void twoMatchesShareNoKeyMaterialAtRest() throws Exception {
        final Party[] p = bobWithTwoMatches();
        final Party bob = p[0];
        bob.chat.send(MATCH_ALICE, text("one"));
        bob.chat.send(MATCH_CAROL, text("two"));
        final byte[] withAlice = bob.storedState(MATCH_ALICE);
        final byte[] withCarol = bob.storedState(MATCH_CAROL);
        final List<byte[]> alices = secretsOf(withAlice);
        final List<byte[]> carols = secretsOf(withCarol);
        assertEquals(3, alices.size(), "an initiator holds its ratchet key, a root key and a sending chain");
        for (final byte[] secret : alices) {
            assertFalse(Arrays.equals(secret, new byte[KEY_LEN]), "no empty key");
            assertFalse(contains(withCarol, secret), "a secret of Bob's match with Alice is in his match with Carol");
        }
        for (final byte[] secret : carols) {
            assertFalse(contains(withAlice, secret), "a secret of Bob's match with Carol is in his match with Alice");
        }
    }
}

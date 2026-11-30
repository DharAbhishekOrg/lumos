/*
 * Lumos - android-app/app / One test device for the chat tests: real keys, a real SQLite file, a real ChatStore.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, TRS-CODE-004
 * ADRs: ADR-001, ADR-003
 * Threading: test-only
 * Notes: Moved verbatim out of ChatStoreTest when the Java format gate
 * (TRS-CICD-001, 2026-11-30) re-wrapped that class past the TRS-CODE-004
 * 500-line budget. The only change is that the clock and the list of open
 * databases, which the inner class used to borrow from the test, are now
 * passed in. Identities are real Ed25519 keys from the JDK, so the bundle and
 * binding signatures the protocol verifies are real; "process death" closes
 * the database and boot() reopens the same file under the same data key.
 */

package com.lumos.app.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.lumos.app.Fixtures;
import com.lumos.app.data.DataKeyHierarchy;
import com.lumos.app.keystore.SoftwareKekStore;
import com.lumos.app.store.JdbcSqlDatabase;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.TextEventKind;
import com.lumos.protocol.chat.RemoteSession;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.wire.LumosCrypto;
import com.lumos.protocol.x3dh.X3dh;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** A device: its keys, its database file and its chat store. */
final class ChatTestDevice {

    private static final SecureRandom RNG = new SecureRandom();
    /** The one match every test pair shares. */
    static final byte[] MATCH = random(16);

    static final long SPK_ID = 7;
    static final long OPK_ID = 42;
    private static final int SPKI_PREFIX = 12;

    static byte[] random(final int n) {
        final byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    static byte[] utf8(final String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** One device's identity and published prekeys, with real Ed25519 signatures. */
    static final class Keys {
        final KeyPair ed;
        final byte[] edPub;
        final byte[] dhPriv = random(32);
        final byte[] spkPriv = random(32);
        final byte[] opkPriv = random(32);

        Keys() throws Exception {
            ed = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            final byte[] spki = ed.getPublic().getEncoded();
            edPub = Arrays.copyOfRange(spki, SPKI_PREFIX, spki.length);
        }

        byte[] sign(final byte[] message) throws Exception {
            final Signature s = Signature.getInstance("Ed25519");
            s.initSign(ed.getPrivate());
            s.update(message);
            return s.sign();
        }

        byte[] bindingSig() throws Exception {
            return sign(LumosCrypto.concat(
                    utf8(LumosConstants.X3DH_IDENTITY_BINDING_INFO_VALUE),
                    LumosCrypto.x25519PublicFromPrivate(dhPriv)));
        }

        RemoteSession.Identity identity() throws Exception {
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
    }

    static RemoteText.TextEvent text(final String s) {
        return new RemoteText.TextEvent(TextEventKind.TEXT, null, utf8(s));
    }

    /**
     * Moves every queued envelope from one device to the other, in the given
     * order, and marks it accepted. Like the relay, it carries each under its
     * class: texts are returned in order; receipts must apply.
     */
    static List<ChatStore.Received> deliver(final ChatTestDevice from, final ChatTestDevice to, final int... order)
            throws Exception {
        final List<ChatRecords.OutboxItem> items = from.chat.pendingOutbox();
        final java.util.List<ChatStore.Received> out = new java.util.ArrayList<>();
        final int[] sequence = order.length > 0
                ? order
                : java.util.stream.IntStream.range(0, items.size()).toArray();
        for (final int i : sequence) {
            final ChatRecords.OutboxItem item = items.get(i);
            if (item.messageClass() == com.lumos.protocol.MessageClass.TEXT_MESSAGE) {
                out.add(to.chat.receive(MATCH, item.messageId(), item.envelope()));
            } else {
                assertEquals(
                        ChatStore.Outcome.APPLIED,
                        to.chat
                                .receiveReceipt(MATCH, item.messageId(), item.messageClass(), item.envelope())
                                .outcome(),
                        "a receipt applies");
            }
        }
        for (final ChatRecords.OutboxItem item : items) {
            from.chat.markAccepted(item.messageId());
        }
        return out;
    }

    final Keys keys;
    private final Fixtures.TestClock clock;
    private final List<AutoCloseable> open;
    private final Path file;
    private final SoftwareKekStore kek = SoftwareKekStore.create();
    /** Created once: a restart reopens the same keys, as a real device does. */
    private final DataKeyHierarchy hierarchy = DataKeyHierarchy.create(kek);

    final AtomicLong capacity = new AtomicLong(Long.MAX_VALUE);
    LocalStore store;
    ChatStore chat;

    ChatTestDevice(final Keys keys, final Fixtures.TestClock clock, final List<AutoCloseable> open) throws Exception {
        this.keys = keys;
        this.clock = clock;
        this.open = open;
        this.file = Files.createTempFile("lumos-chat", ".db");
        this.file.toFile().deleteOnExit();
        boot();
    }

    /** (Re)starts the "process": a fresh connection, store and chat store on the same file. */
    void boot() throws Exception {
        final JdbcSqlDatabase db = JdbcSqlDatabase.atPath(file.toString());
        open.add(db);
        store = LocalStore.open(db, hierarchy.deriveKey(DataKeyHierarchy.DataDomain.DATABASE), capacity::get, clock);
        chat = ChatStore.over(store, keys.identity(), clock, () -> random(32));
    }

    void publishPrekeys() throws StoreException {
        chat.putPrekeySecret(new PrekeySecret(false, SPK_ID, keys.spkPriv));
        chat.putPrekeySecret(new PrekeySecret(true, OPK_ID, keys.opkPriv));
    }
}

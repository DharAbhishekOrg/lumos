/*
 * Lumos - android-app/app / On-device synthetic peers: real identities, real HELLO handshakes, real cards.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-NBY-015, SRS-NFR-PERF-009
 * ADRs: ADR-002, ADR-008
 * Threading: test-only
 * Notes: The device twin of the JVM PeerFixtures. A card only exists for a
 * peer that finished an authenticated HELLO (PresenceTable has no other
 * door), so the screen tests make real ones: each synthetic peer has a fresh
 * libsodium Ed25519 identity (the emulator's Android 11 has no JCA Ed25519),
 * a binding signature over its X25519 key, and answers the local identity's
 * HELLO exactly as a phone would. Nothing here touches the radio.
 */

package com.lumos.app.nearby;

import com.lumos.app.ble.DiscoveryIdentity;
import com.lumos.app.ble.NearbyIdentity;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.identity.IdentityCrypto;
import com.lumos.app.identity.IdentityKeyRecord;
import com.lumos.app.identity.LibsodiumIdentityCrypto;
import com.lumos.app.keystore.KeyProtection;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.chat.RemoteSession;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/** Synthetic, fully authenticated peers for screen tests. */
final class DevicePeers {

    private final LibsodiumIdentityCrypto crypto = LibsodiumIdentityCrypto.load();
    private final Party me;
    private int nonceCounter;

    /** One identity. */
    final class Party {
        private final Hello.Fields fields;
        private final byte[] pkcs8;
        private final byte[] xPrivate;

        Party(final int index) throws GeneralSecurityException {
            final IdentityCrypto.KeyMaterial ed = crypto.generateEd25519();
            pkcs8 = ed.pkcs8();
            final byte[] scalar = new byte[32];
            Arrays.fill(scalar, (byte) (1 + (index % 250)));
            xPrivate = scalar.clone();
            final byte[] xPublic = LumosCrypto.x25519PublicFromPrivate(scalar);
            final byte[] binding = sign(LumosCrypto.concat(
                    LumosConstants.X3DH_IDENTITY_BINDING_INFO_VALUE.getBytes(StandardCharsets.UTF_8), xPublic));
            final byte[] eid = new byte[Hello.EID_LEN];
            eid[0] = (byte) index;
            eid[1] = (byte) (index >> 8);
            fields = new Hello.Fields(
                    LumosConstants.PROTOCOL_VERSION_ENCODED,
                    1,
                    0L,
                    eid,
                    ed.rawPublic(),
                    xPublic,
                    binding,
                    new byte[Hello.NONCE_LEN]);
        }

        HelloExchange freshExchange() {
            return new HelloExchange(this::sign, fields);
        }

        /** @return the peer identifier every phone derives from this identity's Ed25519 key */
        byte[] peerId() {
            return Hello.peerId(fields.ed25519Public());
        }

        /** @return this identity as the app's own NearbyIdentity: keyed links, HELLO v2, as a phone speaks */
        DiscoveryIdentity keyed() {
            final IdentityKeyRecord record = new IdentityKeyRecord(
                    fields.ed25519Public(),
                    fields.x25519Public(),
                    fields.bindingSignature(),
                    new byte[0],
                    KeyProtection.SOFTWARE_FALLBACK);
            return new NearbyIdentity(
                    record, this::sign, peer -> LumosCrypto.x25519(xPrivate, peer), new SecureRandom());
        }

        /** @return this identity for the chat stack: the same keys the HELLO carries */
        RemoteSession.Identity chatIdentity() {
            return new RemoteSession.Identity(fields.ed25519Public(), xPrivate.clone(), fields.bindingSignature());
        }

        /** Signs with this identity's Ed25519 key, as the chat stack's signer. */
        byte[] sign(final byte[] message) throws GeneralSecurityException {
            return crypto.signBinding(pkcs8, message);
        }
    }

    DevicePeers() throws GeneralSecurityException {
        me = new Party(9999);
    }

    /**
     * Mints a peer and authenticates it into the table, as discovery does.
     *
     * @param table the presence table
     * @param index a distinct small number
     * @param nowMillis the clock
     * @return the card's key
     * @throws Exception when the handshake fails, which is a test failure
     */
    String authenticate(final PresenceTable table, final int index, final long nowMillis) throws Exception {
        final Party peer = new Party(index);
        final byte[] nonce = new byte[Hello.NONCE_LEN];
        nonceCounter++;
        nonce[0] = (byte) nonceCounter;
        nonce[1] = (byte) (nonceCounter >> 8);
        final HelloExchange mine = me.freshExchange();
        final byte[] hello = mine.start(nonce);
        final byte[] ack = peer.freshExchange().onHello(hello);
        return table.record(mine.onAck(ack), nowMillis).peerKey();
    }
}

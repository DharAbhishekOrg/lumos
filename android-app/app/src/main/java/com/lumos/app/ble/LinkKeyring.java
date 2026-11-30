/*
 * Lumos - android-app/app / One link's secrets for HELLO v2: the ephemeral key, and the keys it becomes.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CRY-001, TRS-CRY-011, TRS-CRY-014, SRS-NFR-PRI-002
 * ADRs: ADR-015
 * Threading: serial-executor (the link's)
 * Notes: Made fresh for every link (CR-011): a random X25519 ephemeral key
 * whose public half goes into this side's HELLO and ACK, the identity DH
 * agreement (the long-term private key stays inside the caller's seam), and
 * this side's peer identifier. When the link's two exchanges are done,
 * derive() turns the four handshake payloads into a sealer for what this
 * side sends and an opener for what it receives (protocol-java LinkKeys and
 * LinkCipher, held to the Go vectors), then wipes the ephemeral scalar. A
 * failed link wipes it too. The scalar is never stored or logged.
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.link.LinkCipher;
import com.lumos.protocol.link.LinkKeys;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** One link's ephemeral secret and, once derived, its ciphers. */
public final class LinkKeyring {

    /**
     * A link's two ciphers.
     *
     * @param sealer seals what this side sends
     * @param opener opens what this side receives
     */
    public record Ciphers(LinkCipher.Sealer sealer, LinkCipher.Opener opener) {}

    private final LinkKeys.Agreement identityDh;
    private final byte[] ownPeerId;
    private final byte[] ephScalar;
    private final byte[] ephPublic;
    private boolean wiped;

    /**
     * @param identityDh the identity DH agreement
     * @param ownPeerId this side's peer identifier
     * @param ephScalar a fresh random 32-byte scalar (copied; the caller's copy may be wiped)
     * @throws GeneralSecurityException when the public half cannot be computed
     */
    public LinkKeyring(final LinkKeys.Agreement identityDh, final byte[] ownPeerId, final byte[] ephScalar)
            throws GeneralSecurityException {
        this.identityDh = identityDh;
        this.ownPeerId = ownPeerId.clone();
        this.ephScalar = ephScalar.clone();
        this.ephPublic = LumosCrypto.x25519PublicFromPrivate(this.ephScalar);
    }

    /** @return a copy of the ephemeral public key for this side's HELLO */
    public byte[] ephemeralPublic() {
        return ephPublic.clone();
    }

    /**
     * Derives the link's ciphers and wipes the ephemeral scalar.
     *
     * @param exchange this side's finished exchange
     * @param peer the verified peer
     * @return the sealer and opener
     * @throws Frame.WireException with the exact stable code when the link must not be keyed
     */
    public Ciphers derive(final HelloExchange exchange, final HelloExchange.Peer peer) throws Frame.WireException {
        if (wiped) {
            throw new Frame.WireException(com.lumos.protocol.LumosErrors.ERR_HELLO_MALFORMED, "keyring spent");
        }
        try {
            final byte[] answered = exchange.answeredHello();
            final LinkKeys keys = LinkKeys.derive(
                    new LinkKeys.Side(peer.helloBytes(), exchange.sentAck(), ownPeerId),
                    new LinkKeys.Side(answered, peer.ackBytes(), peer.id()),
                    answered,
                    identityDh,
                    theirs -> LumosCrypto.x25519(ephScalar, theirs),
                    ephPublic);
            final Ciphers ciphers = new Ciphers(new LinkCipher.Sealer(keys.send()), new LinkCipher.Opener(keys.recv()));
            keys.wipe();
            return ciphers;
        } finally {
            wipe();
        }
    }

    /** Zeroes the ephemeral scalar; a failed or finished link calls this. */
    public void wipe() {
        Arrays.fill(ephScalar, (byte) 0);
        wiped = true;
    }
}

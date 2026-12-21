/*
 * Lumos - android-app/app / This install's own HELLO, from its stored identity.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-017, SRS-IDN-002, SRS-NBY-005
 * ADRs: ADR-002, ADR-008, ADR-013
 * Threading: any
 * Notes: The DiscoveryEngine's Identity on a device: every link gets a fresh
 * HelloExchange over the install's real keys - the Ed25519 identity public
 * key, the X25519 identity-DH public key and its ADR-008 binding signature,
 * all from the stored IdentityKeyRecord, signed through the unlocked
 * identity's signer (libsodium on Android). Nothing private is held here.
 *
 * Three fields carry nothing yet, on purpose: the EID is all zeros (this
 * phone advertises UUID-only, "zeros when hintless" in the HELLO layout),
 * the venue hint is 0 (no venue context before the venue slices), and the
 * capability bits are 0 (no profile capabilities are composed yet; the
 * feed's interest filter is opt-in and accepts every peer by default). The
 * nonce is set per link by HelloExchange.start.
 *
 * HELLO v2 (CR-011): given the identity DH agreement, every link also gets
 * a fresh LinkKeyring - 32 random bytes from SecureRandom as its ephemeral
 * X25519 scalar - and a v2 exchange carrying its public half. The identity
 * DH private key stays inside the agreement seam; the ephemeral scalar lives
 * only in the keyring and is wiped when the link is keyed or fails.
 */

package com.lumos.app.ble;

import com.lumos.app.identity.IdentityKeyRecord;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.link.LinkKeys;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/** This install as discovery's identity. */
public final class NearbyIdentity implements DiscoveryIdentity {

    /** No capability claims until the profile composes them. */
    static final int NO_CAPABILITIES = 0;

    /** No venue context before the venue slices. */
    static final long NO_VENUE = 0L;

    private final Hello.Fields own;
    private final Hello.Signer signer;
    private final LinkKeys.Agreement identityDh;
    private final SecureRandom random;

    /**
     * @param record the stored identity (public halves and the binding signature)
     * @param signer signs with the identity's Ed25519 key
     */
    public NearbyIdentity(final IdentityKeyRecord record, final Hello.Signer signer) {
        this.own = new Hello.Fields(
                LumosConstants.PROTOCOL_VERSION_ENCODED,
                NO_CAPABILITIES,
                NO_VENUE,
                new byte[Hello.EID_LEN],
                record.ed25519Public(),
                record.x25519Public(),
                record.bindingSignature(),
                new byte[Hello.NONCE_LEN]);
        this.signer = signer;
        this.identityDh = null;
        this.random = null;
    }

    /**
     * An identity that keys every link (HELLO v2, CR-011).
     *
     * @param record the stored identity (public halves and the binding signature)
     * @param signer signs with the identity's Ed25519 key
     * @param identityDh one X25519 agreement with the identity DH private key
     * @param random the source of every link's ephemeral scalar
     */
    public NearbyIdentity(
            final IdentityKeyRecord record,
            final Hello.Signer signer,
            final LinkKeys.Agreement identityDh,
            final SecureRandom random) {
        this.own = new Hello.Fields(
                LumosConstants.PROTOCOL_VERSION_ENCODED,
                NO_CAPABILITIES,
                NO_VENUE,
                new byte[Hello.EID_LEN],
                record.ed25519Public(),
                record.x25519Public(),
                record.bindingSignature(),
                new byte[Hello.NONCE_LEN]);
        this.signer = signer;
        this.identityDh = identityDh;
        this.random = random;
    }

    @Override
    public HelloExchange freshExchange() {
        return new HelloExchange(signer, own);
    }

    @Override
    public DiscoveryIdentity.Handshake freshHandshake() {
        if (identityDh == null) {
            return new DiscoveryIdentity.Handshake(freshExchange(), null);
        }
        final byte[] scalar = new byte[LinkKeys.KEY_LEN];
        random.nextBytes(scalar);
        try {
            final LinkKeyring keyring = new LinkKeyring(identityDh, Hello.peerId(own.ed25519Public()), scalar);
            return new DiscoveryIdentity.Handshake(
                    new HelloExchange(signer, own.asV2(keyring.ephemeralPublic())), keyring);
        } catch (final GeneralSecurityException unavailable) {
            // No X25519 backend: this link stays v1, a card and nothing else.
            return new DiscoveryIdentity.Handshake(freshExchange(), null);
        } finally {
            Arrays.fill(scalar, (byte) 0);
        }
    }
}

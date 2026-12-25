/*
 * Lumos - android-app/app / This install's own HELLO, from its stored identity.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-017, SRS-IDN-002, SRS-IDN-004, SRS-NBY-005
 * ADRs: ADR-002, ADR-008, ADR-013, ADR-020
 * Threading: any
 * Notes: The DiscoveryEngine's Identity on a device: every link gets a fresh
 * HelloExchange over the install's real keys - the Ed25519 identity public
 * key, the X25519 identity-DH public key and its ADR-008 binding signature,
 * all from the stored IdentityKeyRecord, signed through the unlocked
 * identity's signer (libsodium on Android). Nothing private is held here.
 *
 * The EID is this phone's current rotating EID (ADR-020, WP-06 S11c2) when
 * the identity is given a NearbyEid: every exchange is built at link time
 * with the EID of that moment's epoch, so a HELLO always carries the EID the
 * meet-by-code QR shows (TRS-PROTO-017). Without one (tests, the v1-only
 * constructor) it is all zeros, "zeros when hintless" in the HELLO layout.
 *
 * Two fields carry nothing yet, on purpose: the venue hint is 0 (no venue context before the venue slices), and the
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
import java.util.function.LongSupplier;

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
    private final NearbyEid eid;
    private final LongSupplier clock;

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
        this.eid = null;
        this.clock = null;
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
        this(record, signer, identityDh, random, null, null);
    }

    /**
     * An identity that keys every link and carries this phone's rotating EID (ADR-020).
     *
     * @param record the stored identity (public halves and the binding signature)
     * @param signer signs with the identity's Ed25519 key
     * @param identityDh one X25519 agreement with the identity DH private key
     * @param random the source of every link's ephemeral scalar
     * @param eid the session EID, or null for zeros
     * @param clock the millisecond clock the EID's epoch is read from, or null with no EID
     */
    public NearbyIdentity(
            final IdentityKeyRecord record,
            final Hello.Signer signer,
            final LinkKeys.Agreement identityDh,
            final SecureRandom random,
            final NearbyEid eid,
            final LongSupplier clock) {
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
        this.eid = eid;
        this.clock = clock;
    }

    @Override
    public void sessionStarted() {
        if (eid != null) {
            eid.start();
        }
    }

    @Override
    public void sessionEnded() {
        if (eid != null) {
            eid.stop();
        }
    }

    @Override
    public byte[] currentEid(final long nowMillis) {
        return eid == null ? new byte[Hello.EID_LEN] : eid.current(nowMillis);
    }

    /** This link's fields: the identity, with the EID of this moment's epoch. */
    private Hello.Fields fields() {
        return eid == null ? own : own.withEid(eid.current(clock.getAsLong()));
    }

    @Override
    public HelloExchange freshExchange() {
        return new HelloExchange(signer, fields());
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
                    new HelloExchange(signer, fields().asV2(keyring.ephemeralPublic())), keyring);
        } catch (final GeneralSecurityException unavailable) {
            // No X25519 backend: this link stays v1, a card and nothing else.
            return new DiscoveryIdentity.Handshake(freshExchange(), null);
        } finally {
            Arrays.fill(scalar, (byte) 0);
        }
    }
}

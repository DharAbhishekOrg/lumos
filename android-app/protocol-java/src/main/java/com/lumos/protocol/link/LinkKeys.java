/*
 * Lumos - protocol-java / The local link key (HELLO v2, CR-011): two direction keys from the handshake.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CRY-001, TRS-CRY-014, SRS-NFR-PRI-002
 * ADRs: ADR-015
 * Threading: serial-per-link
 * Notes: The Java port of protocol/link Derive, rule for rule, checked
 * against test-vectors/session/link_v2.json. Lower and higher are the two
 * phones ordered by peer identifier; DH1 = eph_lower x eph_higher, DH2 =
 * id_lower x eph_higher, DH3 = eph_lower x id_higher; salt = SHA-256(
 * LINK_TRANSCRIPT_INFO | hello_lower | ack_lower | hello_higher | ack_higher);
 * HKDF-SHA-256 to 64 bytes, lower-to-higher first. The identity DH private
 * key never enters this class: the caller's Agreement seam does that one
 * operation. The peer's ephemeral key in its ACK must equal the one in the
 * HELLO this side answered; a v1 payload anywhere, a link to oneself or an
 * all-zero DH result derives nothing. DH results, ikm and okm are wiped.
 */

package com.lumos.protocol.link;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

/** The two direction keys of one HELLO v2 link, from this side's point of view. */
public final class LinkKeys {

    /** One direction's key width. */
    public static final int KEY_LEN = LumosCrypto.AEAD_KEY_SIZE;

    /** One X25519 agreement with a private key the caller holds. */
    public interface Agreement {
        /**
         * @param peerPublic the peer's raw X25519 public key
         * @return the 32-byte shared secret
         * @throws GeneralSecurityException on a malformed key or an all-zero result
         */
        byte[] agree(byte[] peerPublic) throws GeneralSecurityException;
    }

    /** One side's sent payloads and identifier. */
    public static final class Side {
        private final byte[] hello;
        private final byte[] ack;
        private final byte[] peerId;

        /**
         * @param hello this side's HELLO exactly as sent (the one the peer's ACK answered)
         * @param ack this side's ACK exactly as sent
         * @param peerId this side's peer identifier
         */
        public Side(final byte[] hello, final byte[] ack, final byte[] peerId) {
            this.hello = hello.clone();
            this.ack = ack.clone();
            this.peerId = peerId.clone();
        }

        /** @return a copy of the HELLO */
        public byte[] hello() {
            return hello.clone();
        }

        /** @return a copy of the ACK */
        public byte[] ack() {
            return ack.clone();
        }

        /** @return a copy of the peer identifier */
        public byte[] peerId() {
            return peerId.clone();
        }
    }

    private final byte[] send;
    private final byte[] recv;

    private LinkKeys(final byte[] send, final byte[] recv) {
        this.send = send;
        this.recv = recv;
    }

    /** @return a copy of the key for frames this side sends */
    public byte[] send() {
        return send.clone();
    }

    /** @return a copy of the key for frames this side receives */
    public byte[] recv() {
        return recv.clone();
    }

    /** Zeroes both keys. */
    public void wipe() {
        Arrays.fill(send, (byte) 0);
        Arrays.fill(recv, (byte) 0);
    }

    /**
     * The HKDF salt.
     *
     * @param lower the side with the smaller peer identifier
     * @param higher the other side
     * @return SHA-256(LINK_TRANSCRIPT_INFO | hello_lower | ack_lower | hello_higher | ack_higher)
     */
    public static byte[] transcript(final Side lower, final Side higher) {
        return LumosCrypto.sha256(LumosCrypto.concat(
                LumosConstants.LINK_TRANSCRIPT_INFO_VALUE.getBytes(StandardCharsets.UTF_8),
                lower.hello(),
                lower.ack(),
                higher.hello(),
                higher.ack()));
    }

    /**
     * Unsigned lexicographic order of two byte strings, as
     * {@code Arrays.compareUnsigned} - which is API 33 on Android, and D8 does
     * not backport it: at minSdk 26 it threw NoSuchMethodError on every keyed
     * link (found by the two-person journey on API 30, 2026-12-31).
     *
     * @param a one string
     * @param b the other
     * @return negative, zero or positive as a sorts before, with or after b
     */
    static int compareUnsigned(final byte[] a, final byte[] b) {
        final int common = Math.min(a.length, b.length);
        for (int i = 0; i < common; i++) {
            final int diff = (a[i] & 0xff) - (b[i] & 0xff); // lumoslint:allow-literal - an unsigned byte mask
            if (diff != 0) {
                return diff;
            }
        }
        return a.length - b.length;
    }

    /**
     * Derives this side's keys for a finished v2 link.
     *
     * @param own this side's payloads and identifier
     * @param peer the peer's payloads and identifier
     * @param peerHelloAnswered the peer's HELLO this side answered
     * @param ownIdentityDh this side's identity DH agreement
     * @param ownEphemeral this side's ephemeral agreement
     * @param ownEphemeralPublic this side's ephemeral public key
     * @return the keys
     * @throws Frame.WireException with the exact stable code
     */
    public static LinkKeys derive(
            final Side own,
            final Side peer,
            final byte[] peerHelloAnswered,
            final Agreement ownIdentityDh,
            final Agreement ownEphemeral,
            final byte[] ownEphemeralPublic)
            throws Frame.WireException {
        checkPayloads(own, peer, peerHelloAnswered, ownEphemeralPublic);
        final byte[] peerEph = eph(peer.ack());
        final byte[] peerIdDh = Arrays.copyOfRange(peer.ack(), 52, 84);
        final int cmp = compareUnsigned(own.peerId(), peer.peerId());
        if (cmp == 0) {
            throw new Frame.WireException(LumosErrors.ERR_HELLO_SIGNATURE_INVALID, "a link to oneself");
        }
        final boolean ownIsLower = cmp < 0;
        final byte[] dh1 = dh(ownEphemeral, peerEph);
        final byte[] dh2 = ownIsLower ? dh(ownIdentityDh, peerEph) : dh(ownEphemeral, peerIdDh);
        final byte[] dh3 = ownIsLower ? dh(ownEphemeral, peerIdDh) : dh(ownIdentityDh, peerEph);
        final byte[] prefix = new byte[LumosConstants.X3DH_F_PREFIX_LEN];
        Arrays.fill(prefix, (byte) LumosConstants.X3DH_F_PREFIX_FILL_BYTE);
        final byte[] ikm = LumosCrypto.concat(prefix, dh1, dh2, dh3);
        Arrays.fill(dh1, (byte) 0);
        Arrays.fill(dh2, (byte) 0);
        Arrays.fill(dh3, (byte) 0);
        final byte[] salt = ownIsLower ? transcript(own, peer) : transcript(peer, own);
        final byte[] okm = LumosCrypto.hkdf(
                ikm, salt, LumosConstants.LINK_KEY_KDF_INFO_VALUE.getBytes(StandardCharsets.UTF_8), 2 * KEY_LEN);
        Arrays.fill(ikm, (byte) 0);
        final byte[] lowToHigh = Arrays.copyOfRange(okm, 0, KEY_LEN);
        final byte[] highToLow = Arrays.copyOfRange(okm, KEY_LEN, 2 * KEY_LEN);
        Arrays.fill(okm, (byte) 0);
        return ownIsLower ? new LinkKeys(lowToHigh, highToLow) : new LinkKeys(highToLow, lowToHigh);
    }

    /** Demands a v2 link whose ephemeral keys are consistent. */
    private static void checkPayloads(
            final Side own, final Side peer, final byte[] peerHelloAnswered, final byte[] ownEphemeralPublic)
            throws Frame.WireException {
        for (final byte[] payload :
                new byte[][] {own.hello(), own.ack(), peer.hello(), peer.ack(), peerHelloAnswered}) {
            if (payload.length < 2 || (payload[1] & 0xFF) != Hello.V2) {
                throw new Frame.WireException(LumosErrors.ERR_HELLO_MALFORMED, "not a hello v2 link");
            }
        }
        if (own.hello().length != Hello.HELLO_V2_LEN
                || peer.hello().length != Hello.HELLO_V2_LEN
                || peerHelloAnswered.length != Hello.HELLO_V2_LEN
                || own.ack().length != Hello.ACK_V2_LEN
                || peer.ack().length != Hello.ACK_V2_LEN) {
            throw new Frame.WireException(LumosErrors.ERR_HELLO_MALFORMED, "hello v2 lengths");
        }
        if (!MessageDigest.isEqual(eph(peer.ack()), eph(peerHelloAnswered))) {
            throw new Frame.WireException(
                    LumosErrors.ERR_HELLO_SIGNATURE_INVALID, "ephemeral differs between hello and ack");
        }
        if (!MessageDigest.isEqual(peer.hello(), peerHelloAnswered)) {
            throw new Frame.WireException(
                    LumosErrors.ERR_HELLO_SIGNATURE_INVALID, "transcript hello differs from the answered one");
        }
        if (!MessageDigest.isEqual(eph(own.ack()), ownEphemeralPublic)
                || !MessageDigest.isEqual(eph(own.hello()), ownEphemeralPublic)) {
            throw new Frame.WireException(LumosErrors.ERR_HELLO_MALFORMED, "own ephemeral not in own payloads");
        }
    }

    private static byte[] eph(final byte[] v2Payload) {
        return Arrays.copyOfRange(v2Payload, Hello.EPH_OFFSET, Hello.EPH_OFFSET + Hello.EPH_LEN);
    }

    private static byte[] dh(final Agreement key, final byte[] peerPublic) throws Frame.WireException {
        final byte[] out;
        try {
            out = key.agree(peerPublic);
        } catch (final GeneralSecurityException lowOrder) {
            throw new Frame.WireException(LumosErrors.ERR_HELLO_MALFORMED, "low-order point");
        }
        int any = 0;
        for (final byte b : out) {
            any |= b;
        }
        if (any == 0) {
            throw new Frame.WireException(LumosErrors.ERR_HELLO_MALFORMED, "low-order point");
        }
        return out;
    }
}

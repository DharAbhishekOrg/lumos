/*
 * Lumos - protocol-java / Sealed link frames (CR-011): one direction's sealer and the other's opener.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-003, TRS-CRY-011, TRS-CRY-013
 * ADRs: ADR-015
 * Threading: serial-per-link
 * Notes: The Java port of protocol/link Sealer and Opener. ChaCha20-Poly1305
 * under the direction's key; the full encoded header is the AAD
 * (TRS-PROTO-003); nonce = 8 zero bytes | header sequence (u32 big-endian,
 * LINK_AEAD_NONCE_LAYOUT). The sealer sets the sequence itself from a
 * counter that starts at 0 and closes the link rather than wrap; the opener
 * accepts only a sequence above the last it accepted (ERR_CRYPTO_REPLAY) and
 * closes for good on the first AEAD failure (ERR_CRYPTO_AEAD_AUTH_FAILED, no
 * detail). The class payload bound covers the ciphertext, so a plaintext may
 * be at most the bound minus TAG_LEN.
 */

package com.lumos.protocol.link;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** Seals and opens one link's frames. */
public final class LinkCipher {

    /** What sealing adds to a payload. */
    public static final int TAG_LEN = 16;

    /** The largest sequence; reaching it closes the link. */
    static final long LAST_SEQUENCE = 0xFFFFFFFFL;

    private LinkCipher() {
        throw new AssertionError("no instances");
    }

    /**
     * @param sequence a header sequence
     * @return the 12-byte nonce: 8 zero bytes then the sequence
     */
    public static byte[] nonce(final long sequence) {
        final byte[] out = new byte[LumosConstants.LINK_AEAD_NONCE_LAYOUT_TOTAL_LEN];
        final int at = LumosConstants.LINK_AEAD_NONCE_LAYOUT_ZERO_PREFIX_LEN;
        out[at] = (byte) (sequence >>> 24);
        out[at + 1] = (byte) (sequence >>> 16);
        out[at + 2] = (byte) (sequence >>> 8);
        out[at + 3] = (byte) sequence;
        return out;
    }

    /** Seals the frames this side sends. */
    public static final class Sealer {
        private final byte[] key;
        private long next;
        private boolean closed;

        /** @param key this direction's key (copied) */
        public Sealer(final byte[] key) {
            this.key = key.clone();
        }

        /**
         * Seals one frame; the header's sequence is set here.
         *
         * @param header the frame header (its sequence is overwritten)
         * @param plaintext the payload to seal
         * @return the encoded frame
         * @throws Frame.WireException on a bound breach or a closed link
         */
        public byte[] seal(final Frame.Header header, final byte[] plaintext) throws Frame.WireException {
            if (closed || next >= LAST_SEQUENCE) {
                closed = true;
                throw new Frame.WireException(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, "link sequence exhausted");
            }
            header.sequence = next;
            final byte[] encoded = Frame.encode(header, new byte[plaintext.length + TAG_LEN]);
            final byte[] aad = Arrays.copyOfRange(encoded, 0, Frame.HEADER_LEN);
            final byte[] sealed;
            try {
                sealed = LumosCrypto.aeadSeal(key, nonce(next), plaintext, aad);
            } catch (final GeneralSecurityException cipher) {
                throw new Frame.WireException(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, "aead rejected");
            }
            System.arraycopy(sealed, 0, encoded, Frame.HEADER_LEN, sealed.length);
            next++;
            return encoded;
        }

        /** Zeroes the key; the sealer is closed afterwards. */
        public void wipe() {
            Arrays.fill(key, (byte) 0);
            closed = true;
        }

        /** For tests: jump the counter. */
        void skipTo(final long sequence) {
            next = sequence;
        }
    }

    /** Opens the frames this side receives. */
    public static final class Opener {
        private final byte[] key;
        private boolean accepted;
        private long last;
        private boolean closed;

        /** @param key the other direction's key (copied) */
        public Opener(final byte[] key) {
            this.key = key.clone();
        }

        /**
         * Decodes and authenticates one frame.
         *
         * @param encoded the frame bytes
         * @return the frame with its plaintext payload
         * @throws Frame.WireException ERR_CRYPTO_REPLAY, ERR_CRYPTO_AEAD_AUTH_FAILED or a framing code
         */
        public Frame open(final byte[] encoded) throws Frame.WireException {
            if (closed) {
                throw new Frame.WireException(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, "aead rejected");
            }
            final Frame frame = Frame.decode(encoded);
            final long sequence = frame.header().sequence;
            if (accepted && sequence <= last) {
                throw new Frame.WireException(LumosErrors.ERR_CRYPTO_REPLAY, "sequence not above the last accepted");
            }
            final byte[] plaintext;
            try {
                plaintext = LumosCrypto.aeadOpen(
                        key, nonce(sequence), frame.payload(), Arrays.copyOfRange(encoded, 0, Frame.HEADER_LEN));
            } catch (final GeneralSecurityException rejected) {
                closed = true;
                throw new Frame.WireException(LumosErrors.ERR_CRYPTO_AEAD_AUTH_FAILED, "aead rejected");
            }
            accepted = true;
            last = sequence;
            return new Frame(frame.header(), plaintext);
        }

        /** Zeroes the key; the opener is closed afterwards. */
        public void wipe() {
            Arrays.fill(key, (byte) 0);
            closed = true;
        }
    }
}

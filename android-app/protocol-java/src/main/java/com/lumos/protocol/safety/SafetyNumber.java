/*
 * Lumos - android-app/protocol-java / The safety number two matched people compare: 60 digits + 6 emoji.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-MAT-008
 * ADRs: ADR-005, ADR-009
 * Threading: any (stateless)
 * Notes: WP-06 S11d1, the Java twin of the Go safety package, moved out of
 * the conformance test so the app shows the very number the vectors pin.
 * Symmetric by construction: both phones sort the two Ed25519 identity keys,
 * so either side derives the same value. It binds identities only, not the
 * match, so a re-match keeps it stable and a change means an identity key
 * changed (TRS-CRY-004). Each side's 30 digits come from SHA-256 iterated
 * SAFETY_NUMBER_ITERATIONS times over the register's KDF info and the key,
 * then six 5-byte chunks each reduced mod 100000; the six emoji come from the
 * combined digest and the frozen ADR-009 alphabet. Replayed against
 * test-vectors/crypto/safety_number.json.
 */

package com.lumos.protocol.safety;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.wire.LumosCrypto;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** A derived safety number. */
public final class SafetyNumber {

    /** An Ed25519 public key's length. */
    public static final int KEY_LEN = LumosConstants.HELLO_V2_LAYOUT_ED_PUBLIC_LEN;
    /** Digits shown together as one group, as people read them aloud. */
    public static final int GROUP_DIGITS = 5;

    private static final int CHUNKS_PER_SIDE = 6;
    private static final int CHUNK_BYTES = 5;
    /** 10^GROUP_DIGITS: each 5-byte chunk becomes five decimal digits. */
    private static final long CHUNK_MODULUS = 100_000L;

    private static final int BYTE_MASK = 0xFF;
    private static final int BITS_PER_BYTE = 8;

    private final String digits;
    private final List<String> emoji;

    private SafetyNumber(final String digits, final List<String> emoji) {
        this.digits = digits;
        this.emoji = Collections.unmodifiableList(emoji);
    }

    /**
     * Derives the number for a pair of identity keys; the order does not matter.
     *
     * @param a one person's Ed25519 identity public key
     * @param b the other's
     * @return the safety number
     * @throws IllegalArgumentException when a key is not KEY_LEN bytes
     */
    public static SafetyNumber derive(final byte[] a, final byte[] b) {
        if (a.length != KEY_LEN || b.length != KEY_LEN) {
            throw new IllegalArgumentException("identity keys must be " + KEY_LEN + " bytes");
        }
        final boolean ordered = compare(a, b) <= 0;
        final byte[] lo = ordered ? a : b;
        final byte[] hi = ordered ? b : a;
        final byte[] combined = combined(a, b);
        final List<String> glyphs = new ArrayList<>(LumosConstants.SAFETY_NUMBER_FORMAT_EMOJI_COUNT);
        for (int i = 0; i < LumosConstants.SAFETY_NUMBER_FORMAT_EMOJI_COUNT; i++) {
            final int index = (combined[i] & BYTE_MASK) % LumosConstants.SAFETY_NUMBER_EMOJI_ALPHABET_GLYPHS.size();
            glyphs.add(LumosConstants.SAFETY_NUMBER_EMOJI_ALPHABET_GLYPHS.get(index));
        }
        return new SafetyNumber(half(lo) + half(hi), glyphs);
    }

    /**
     * The pair's combined safety digest: SHA-256 over SAFETY_NUMBER_KDF_INFO and
     * the two keys in sorted order. The six emoji are read from it, and it keys
     * the safety code's tag (CR-020). The order of the arguments does not matter.
     *
     * @param a one person's Ed25519 identity public key
     * @param b the other's
     * @return the 32-byte digest
     * @throws IllegalArgumentException when a key is not KEY_LEN bytes
     */
    public static byte[] combined(final byte[] a, final byte[] b) {
        if (a.length != KEY_LEN || b.length != KEY_LEN) {
            throw new IllegalArgumentException("identity keys must be " + KEY_LEN + " bytes");
        }
        final boolean ordered = compare(a, b) <= 0;
        return LumosCrypto.sha256(LumosCrypto.concat(info(), ordered ? a : b, ordered ? b : a));
    }

    /** @return the 60 digits: the smaller key's 30, then the larger's */
    public String digits() {
        return digits;
    }

    /** @return the digits in groups of GROUP_DIGITS, as shown and read aloud (12 groups) */
    public List<String> groups() {
        final List<String> out = new ArrayList<>(digits.length() / GROUP_DIGITS);
        for (int i = 0; i < digits.length(); i += GROUP_DIGITS) {
            out.add(digits.substring(i, i + GROUP_DIGITS));
        }
        return Collections.unmodifiableList(out);
    }

    /** @return the six emoji, from the frozen ADR-009 alphabet */
    public List<String> emoji() {
        return emoji;
    }

    @Override
    public boolean equals(final Object other) {
        return other instanceof SafetyNumber that && digits.equals(that.digits) && emoji.equals(that.emoji);
    }

    @Override
    public int hashCode() {
        return digits.hashCode();
    }

    private static byte[] info() {
        return LumosConstants.SAFETY_NUMBER_KDF_INFO_VALUE.getBytes(StandardCharsets.UTF_8);
    }

    /** One identity's 30 digits. */
    private static String half(final byte[] key) {
        byte[] digest = LumosCrypto.sha256(LumosCrypto.concat(info(), key));
        for (int i = 1; i < LumosConstants.SAFETY_NUMBER_ITERATIONS_DEFAULT; i++) {
            digest = LumosCrypto.sha256(LumosCrypto.concat(digest, key));
        }
        final StringBuilder out = new StringBuilder(CHUNKS_PER_SIDE * GROUP_DIGITS);
        for (int chunk = 0; chunk < CHUNKS_PER_SIDE; chunk++) {
            long value = 0;
            for (int k = 0; k < CHUNK_BYTES; k++) {
                value = (value << BITS_PER_BYTE) | (digest[chunk * CHUNK_BYTES + k] & BYTE_MASK);
            }
            out.append(String.format(Locale.ROOT, "%05d", value % CHUNK_MODULUS));
        }
        return out.toString();
    }

    /** Unsigned lexicographic order, as Go's bytes.Compare. */
    private static int compare(final byte[] a, final byte[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            final int d = (a[i] & BYTE_MASK) - (b[i] & BYTE_MASK);
            if (d != 0) {
                return d;
            }
        }
        return a.length - b.length;
    }
}

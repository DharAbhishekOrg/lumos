/*
 * Lumos - android-app/protocol-java / Byte helpers for the Double Ratchet state codec.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CRY-002, TRS-CODE-004
 * ADRs: ADR-001, ADR-008
 * Threading: any
 * Notes: Moved verbatim out of DoubleRatchet when the Java format gate
 * (TRS-CICD-001, 2026-11-30) re-wrapped that class past the TRS-CODE-004
 * 500-line budget. These are plain byte and hex helpers used by
 * exportState/restoreState and the skipped-key map; no key derivation,
 * sealing or opening lives here, and nothing about them changed in the move.
 * test-vectors/crypto/ratchet_sequences.json and the persistence tests still
 * pin the state bytes they produce.
 */

package com.lumos.protocol.ratchet;

import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.wire.Frame;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** Byte and hex helpers for the ratchet's state codec. */
final class RatchetBytes {

    private static final int KEY_LEN = 32;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private RatchetBytes() {}

    /**
     * Appends bytes. ByteArrayOutputStream.writeBytes is API 33 and this code
     * runs on Android from minSdk 26; write(b, 0, n) is the same on every level.
     */
    static void append(final ByteArrayOutputStream out, final byte[] b) {
        out.write(b, 0, b.length);
    }

    /** Writes a presence flag, then the key when there is one. */
    static void writeOptional(final ByteArrayOutputStream out, final byte[] key) {
        out.write(key == null ? 0 : 1);
        if (key != null) {
            append(out, key);
        }
    }

    /** Reads one 32-byte key. */
    static byte[] readKey(final ByteBuffer in) {
        final byte[] k = new byte[KEY_LEN];
        in.get(k);
        return k;
    }

    /** Reads the presence flag of an optional key: true when the key follows. */
    static boolean present(final ByteBuffer in) throws Frame.WireException {
        final int flag = in.get();
        if (flag != 0 && flag != 1) {
            throw new Frame.WireException(LumosErrors.ERR_PAYLOAD_MALFORMED, "bad ratchet state flag");
        }
        return flag == 1;
    }

    /** Lower-case hex, by hand: java.util.HexFormat is API 34 on Android. */
    static String hex(final byte[] b) {
        final char[] out = new char[2 * b.length];
        for (int i = 0; i < b.length; i++) {
            out[2 * i] = HEX[(b[i] >> 4) & 0xF];
            out[2 * i + 1] = HEX[b[i] & 0xF];
        }
        return new String(out);
    }

    /** The inverse of {@link #hex(byte[])}. */
    static byte[] unhex(final String s) {
        final byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}

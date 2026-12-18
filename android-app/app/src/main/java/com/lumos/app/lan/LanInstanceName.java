/*
 * Lumos - android-app/app / The Wi-Fi advert's instance name: random, fresh, never the device name.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: any-thread (stateless; the random source is the caller's)
 * Notes: WP-06 S9b. ADR-018 decision 3: the name another phone on the same
 * Wi-Fi sees is LAN_INSTANCE_NAME_BYTES random bytes, hex-encoded in lower
 * case, made fresh each time Visible Nearby turns on, so it identifies
 * nobody and cannot be linked from one session to the next. The OS default
 * (often the device name, "Abhi's Pixel") is never used. The iPhone twin is
 * LanInstanceName.swift; both are held to the same rule by twin tests.
 */

package com.lumos.app.lan;

import com.lumos.protocol.LumosConstants;
import java.security.SecureRandom;

/** Makes the random instance name a Wi-Fi advert carries. */
public final class LanInstanceName {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private LanInstanceName() {}

    /**
     * Characters in every name.
     *
     * @return two per random byte
     */
    public static int length() {
        return LumosConstants.LAN_INSTANCE_NAME_BYTES_DEFAULT * 2;
    }

    /**
     * A fresh name; call once each time Visible Nearby turns on.
     *
     * @param random the platform CSPRNG
     * @return LAN_INSTANCE_NAME_BYTES random bytes in lower-case hex
     */
    public static String fresh(SecureRandom random) {
        final byte[] bytes = new byte[LumosConstants.LAN_INSTANCE_NAME_BYTES_DEFAULT];
        random.nextBytes(bytes);
        final char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[2 * i] = HEX[(bytes[i] >> 4) & 0x0F];
            out[2 * i + 1] = HEX[bytes[i] & 0x0F];
        }
        return new String(out);
    }

    /**
     * Whether a name has the shape this class makes (our own advert is recognised by equality).
     *
     * @param name a browsed instance name, possibly null
     * @return true only for lower-case hex of the right length
     */
    public static boolean isWellFormed(String name) {
        if (name == null || name.length() != length()) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }
}

/*
 * Lumos - android-app/app / This phone's rotating Nearby ID (EID), from a secret that lives one session.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-004, TRS-PROTO-017, SRS-NFR-PRI-002
 * ADRs: ADR-020, ADR-002, ADR-019
 * Threading: any (every method is synchronized; the engines call it on the link executor)
 * Notes: ADR-020 (owner ruling 2026-12-25): the advertisement secret behind
 * K_adv is made fresh each time Visible Nearby turns on, held only in memory,
 * and wiped when it turns off. The EID itself is the shared derivation, pinned
 * by adv/ble_advertisement.json: K_adv = HKDF(secret), and each
 * EID_ROTATION_SEC epoch's EID = HKDF(K_adv, epoch). So it rotates on the
 * register's schedule within a session (SRS-IDN-004) and a new session's IDs
 * share nothing with the last one's, even for this phone itself. Nothing is
 * stored, backed up, or left to wipe. Until a session starts, and after it
 * ends, the EID is all zeros, as before: this phone is not visible then and
 * sends no HELLO. The HELLO carries the current EID (TRS-PROTO-017: EID is
 * re-established inside the authenticated handshake), and the meet-by-code
 * QR carries the same one (ADR-019 decision 2), which is how a scanner knows
 * it has reached the phone it scanned.
 */

package com.lumos.app.ble;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.adv.Adv;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.link.LinkKeys;
import java.security.SecureRandom;
import java.util.Arrays;

/** The current rotating EID, from a per-session secret (ADR-020). */
public final class NearbyEid {

    private static final long MILLIS_PER_SECOND = 1000L;

    private final SecureRandom random;
    private byte[] kAdv;

    /**
     * @param random the source of each session's secret
     */
    public NearbyEid(final SecureRandom random) {
        this.random = random;
    }

    /** Visible Nearby turned on: a fresh secret, so this session's EIDs share nothing with the last. */
    public synchronized void start() {
        stop();
        final byte[] secret = new byte[LinkKeys.KEY_LEN];
        random.nextBytes(secret);
        try {
            kAdv = Adv.deriveKAdv(secret);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    /** Visible Nearby turned off: the key is wiped and the EID is zeros again. */
    public synchronized void stop() {
        if (kAdv != null) {
            Arrays.fill(kAdv, (byte) 0);
            kAdv = null;
        }
    }

    /** @return whether a session is running */
    public synchronized boolean running() {
        return kAdv != null;
    }

    /**
     * @param nowMillis now
     * @return the EID for now's epoch, or all zeros outside a session
     */
    public synchronized byte[] current(final long nowMillis) {
        if (kAdv == null) {
            return new byte[Hello.EID_LEN];
        }
        return Adv.deriveEid(kAdv, epoch(nowMillis));
    }

    /**
     * @param nowMillis now
     * @return when now's epoch ends and the EID changes, epoch milliseconds
     */
    public static long epochEndsAt(final long nowMillis) {
        return (epoch(nowMillis) + 1) * LumosConstants.EID_ROTATION_SEC_DEFAULT * MILLIS_PER_SECOND;
    }

    private static long epoch(final long nowMillis) {
        return Adv.epoch(Math.floorDiv(nowMillis, MILLIS_PER_SECOND), LumosConstants.EID_ROTATION_SEC_DEFAULT);
    }
}

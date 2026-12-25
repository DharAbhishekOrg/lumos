/*
 * Lumos - android-app/app / The session EID: zeros outside a session, the shared derivation inside, never linkable.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-004, TRS-PROTO-017, SRS-NFR-PRI-002
 * ADRs: ADR-020
 * Threading: test
 * Notes: WP-06 S11c2. The derivation itself (K_adv from the secret, each
 * epoch's EID from K_adv) is the Adv code the conformance suite pins byte for
 * byte against adv/ble_advertisement.json; these tests pin what ADR-020 adds:
 * where the secret comes from, when it exists, and that two sessions share
 * nothing. The iPhone's NearbyEidTests are the twin.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.adv.Adv;
import com.lumos.protocol.hello.Hello;
import java.security.SecureRandom;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

final class NearbyEidTest {

    /** An epoch boundary, milliseconds: the start of epoch 2_943_333. */
    private static final long BOUNDARY = 2_943_333L * LumosConstants.EID_ROTATION_SEC_DEFAULT * 1000L;

    /** Hands out 0x01-filled, then 0x02-filled, ... secrets, so each session's secret is known. */
    private static final class CountingRandom extends SecureRandom {
        private static final long serialVersionUID = 1L;
        private byte next = 1;

        @Override
        public void nextBytes(final byte[] bytes) {
            Arrays.fill(bytes, next++);
        }
    }

    private static byte[] expected(final int fill, final long nowMillis) {
        final byte[] secret = new byte[32];
        Arrays.fill(secret, (byte) fill);
        final long epoch = Adv.epoch(nowMillis / 1000, LumosConstants.EID_ROTATION_SEC_DEFAULT);
        return Adv.deriveEid(Adv.deriveKAdv(secret), epoch);
    }

    @Test
    void outsideASessionTheEidIsZeros() {
        final NearbyEid eid = new NearbyEid(new CountingRandom());
        assertFalse(eid.running());
        assertArrayEquals(new byte[Hello.EID_LEN], eid.current(BOUNDARY));
    }

    @Test
    void aSessionsEidIsTheSharedDerivationOfItsSecretForNowsEpoch() {
        final NearbyEid eid = new NearbyEid(new CountingRandom());
        eid.start();
        assertTrue(eid.running());
        assertArrayEquals(expected(1, BOUNDARY + 5_000), eid.current(BOUNDARY + 5_000));
        assertEquals(Hello.EID_LEN, eid.current(BOUNDARY).length);
    }

    @Test
    void theEidHoldsForItsEpochAndChangesAtTheBoundary() {
        final NearbyEid eid = new NearbyEid(new CountingRandom());
        eid.start();
        final long period = LumosConstants.EID_ROTATION_SEC_DEFAULT * 1000L;
        assertArrayEquals(eid.current(BOUNDARY), eid.current(BOUNDARY + period - 1), "one EID all epoch");
        assertFalse(Arrays.equals(eid.current(BOUNDARY - 1), eid.current(BOUNDARY)), "a new EID at the boundary");
        assertEquals(BOUNDARY + period, NearbyEid.epochEndsAt(BOUNDARY));
        assertEquals(BOUNDARY, NearbyEid.epochEndsAt(BOUNDARY - 1));
    }

    @Test
    void aNewSessionSharesNothingWithTheLastAndStoppingWipesTheKey() {
        final NearbyEid eid = new NearbyEid(new CountingRandom());
        eid.start();
        final byte[] first = eid.current(BOUNDARY);
        eid.stop();
        assertFalse(eid.running());
        assertArrayEquals(new byte[Hello.EID_LEN], eid.current(BOUNDARY), "zeros once stopped");
        eid.start();
        assertFalse(Arrays.equals(first, eid.current(BOUNDARY)), "same moment, new session, unrelated EID");
        assertArrayEquals(expected(2, BOUNDARY), eid.current(BOUNDARY));
    }
}

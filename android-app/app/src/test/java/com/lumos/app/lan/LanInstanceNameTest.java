/*
 * Lumos - android-app/app / The Wi-Fi advert's instance name is random, fresh and never the device name.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003, TRS-TST-001
 * ADRs: ADR-018
 * Threading: test-only
 * Notes: WP-06 S9b, the design's "the random instance name is fresh each
 * time and never the device name" unit test. Twin of the iPhone's
 * LanInstanceNameTests; both hold the same rules.
 */

package com.lumos.app.lan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LanInstanceNameTest {

    @Test
    void aNameIsSixteenRandomBytesInLowerCaseHex() {
        final String name = LanInstanceName.fresh(new SecureRandom());
        assertEquals(32, name.length());
        assertEquals(32, LanInstanceName.length());
        assertTrue(LanInstanceName.isWellFormed(name));
        assertTrue(name.matches("[0-9a-f]{32}"));
    }

    @Test
    void everyTurnOnGetsAFreshName() {
        final SecureRandom random = new SecureRandom();
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            assertTrue(seen.add(LanInstanceName.fresh(random)), "a name repeated");
        }
    }

    @Test
    void theNameIsNeverTheDeviceName() {
        final String name = LanInstanceName.fresh(new SecureRandom());
        // Only hex digits come out, so no phone or person name can: the name
        // carries none of the letters g-z, spaces or apostrophes a device name has.
        assertTrue(name.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')));
        assertFalse(LanInstanceName.isWellFormed("Abhi's Pixel"));
        assertFalse(LanInstanceName.isWellFormed("Pixel 9 Pro                     "));
    }

    @Test
    void malformedNamesAreRecognised() {
        assertFalse(LanInstanceName.isWellFormed(null));
        assertFalse(LanInstanceName.isWellFormed(""));
        assertFalse(LanInstanceName.isWellFormed("0123456789ABCDEF0123456789ABCDEF"));
        assertFalse(LanInstanceName.isWellFormed("0123456789abcdef0123456789abcde"));
    }
}

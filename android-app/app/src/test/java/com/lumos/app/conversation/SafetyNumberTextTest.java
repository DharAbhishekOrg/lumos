/*
 * Lumos - android-app/app / The safety number's layout rules.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, SRS-NFR-A11Y-003
 * ADRs: ADR-005
 * Threading: test
 * Notes: WP-06 S11d1. The iPhone's SafetyNumberTextTests are the twin.
 */

package com.lumos.app.conversation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.safety.SafetyNumber;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

final class SafetyNumberTextTest {

    private static SafetyNumber number() {
        final byte[] a = new byte[SafetyNumber.KEY_LEN];
        final byte[] b = new byte[SafetyNumber.KEY_LEN];
        Arrays.fill(a, (byte) 0x11);
        Arrays.fill(b, (byte) 0xEE);
        return SafetyNumber.derive(a, b);
    }

    @Test
    void twelveGroupsSitInFourRowsOfThreeInReadingOrder() {
        final SafetyNumber n = number();
        final List<List<String>> rows = SafetyNumberText.rows(n);
        assertEquals(4, rows.size());
        for (final List<String> row : rows) {
            assertEquals(3, row.size());
            row.forEach(g -> assertEquals(5, g.length()));
        }
        assertEquals(
                n.digits(), String.join("", rows.stream().flatMap(List::stream).toList()));
    }

    @Test
    void aScreenReaderHearsTheGroupsInOrderThenTheEmoji() {
        final SafetyNumber n = number();
        final String spoken = SafetyNumberText.spoken(n, "Safety number");
        assertTrue(spoken.startsWith(
                "Safety number. " + n.groups().get(0) + ", " + n.groups().get(1)));
        assertTrue(spoken.endsWith(String.join(" ", n.emoji())));
    }

    @Test
    void theDigitsShrinkOnlyWhenAGroupWouldNotFitItsColumn() {
        assertEquals(60f, SafetyNumberText.fit(60f, 200f, 300f));
        assertEquals(60f, SafetyNumberText.fit(60f, 300f, 300f));
        assertEquals(45f, SafetyNumberText.fit(60f, 400f, 300f), 0.001f);
        assertEquals(60f, SafetyNumberText.fit(60f, 400f, 0f));
    }

    @Test
    void bothPhonesSeeTheSameNumberWhicheverWayRoundTheKeysAre() {
        final byte[] a = new byte[SafetyNumber.KEY_LEN];
        final byte[] b = new byte[SafetyNumber.KEY_LEN];
        Arrays.fill(a, (byte) 0x11);
        Arrays.fill(b, (byte) 0xEE);
        assertEquals(SafetyNumber.derive(a, b), SafetyNumber.derive(b, a));
        assertEquals(
                SafetyNumberText.rows(SafetyNumber.derive(a, b)), SafetyNumberText.rows(SafetyNumber.derive(b, a)));
    }
}

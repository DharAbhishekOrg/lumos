/*
 * Lumos - android-app/app / How the safety number is laid out and spoken.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, SRS-NFR-A11Y-003, TRS-UX-005
 * ADRs: ADR-005, ADR-009
 * Threading: any (stateless)
 * Notes: WP-06 S11d1. Plain Java, so the rules are tested on every run; the
 * iPhone's SafetyNumberText is the twin. Twelve groups of five digits in
 * four rows of three, the way both phones show them, so two people reading
 * aloud keep their place row by row. The digits are sized to the column, not
 * only to the text-size setting: the preferred size is kept unless a group
 * would not fit its column, so a small phone at the largest text size still
 * shows every row whole. A screen reader hears one sentence: the groups in
 * order, then the emoji (which it names itself).
 */

package com.lumos.app.conversation;

import com.lumos.protocol.safety.SafetyNumber;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The safety number's on-screen rules. */
public final class SafetyNumberText {

    /** Groups in one row: 4 rows of 3 hold the 12 groups. */
    public static final int GROUPS_PER_ROW = 3;

    private SafetyNumberText() {}

    /**
     * @param number the safety number
     * @return its groups, GROUPS_PER_ROW to a row, in reading order
     */
    public static List<List<String>> rows(final SafetyNumber number) {
        final List<String> groups = number.groups();
        final List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < groups.size(); i += GROUPS_PER_ROW) {
            out.add(List.copyOf(groups.subList(i, Math.min(i + GROUPS_PER_ROW, groups.size()))));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * @param number the safety number
     * @param label the words before it ("Safety number")
     * @return what a screen reader says: the groups in order, then the emoji
     */
    public static String spoken(final SafetyNumber number, final String label) {
        return label + ". " + String.join(", ", number.groups()) + ". " + String.join(" ", number.emoji());
    }

    /**
     * The text size for one group: the preferred size, or smaller when a
     * group at that size would be wider than its column.
     *
     * @param preferred the preferred size, in pixels (the person's text size)
     * @param groupWidth how wide one group draws at the preferred size, in pixels
     * @param column the column's width, in pixels
     * @return the size to draw at, in pixels, never above preferred
     */
    public static float fit(final float preferred, final float groupWidth, final float column) {
        if (groupWidth <= 0 || column <= 0 || groupWidth <= column) {
            return preferred;
        }
        return preferred * column / groupWidth;
    }
}

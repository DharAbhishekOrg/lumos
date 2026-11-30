/*
 * Lumos - android-app/app / Which profile fields are words, and how long each may be.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-PRO-001, SRS-PRO-006
 * ADRs: -
 * Threading: any
 * Notes: Shared by the Profile tab (what it edits) and the preview reader
 * (what it will accept from someone else), so the two can never disagree.
 * Kept free of Android classes so the JVM tests load it.
 */

package com.lumos.app.profile;

import java.util.List;

/** The edited word fields and their length limits. */
public final class ProfileFields {

    /** The fields edited as words, in SRS-PRO-001 order (photos have their own strip). */
    public static final List<ProfileField> EDITED = List.of(
            ProfileField.ALIAS,
            ProfileField.AGE_BAND,
            ProfileField.PRONOUNS,
            ProfileField.GENDER_IDENTITY,
            ProfileField.ORIENTATION,
            ProfileField.RELATIONSHIP_INTENT,
            ProfileField.INTERESTS,
            ProfileField.BIO);

    /** Longest answer for a one-line field. */
    public static final int SHORT_MAX_CHARS = 60;
    /** Longest answer for interests and the bio. */
    public static final int LONG_MAX_CHARS = 500;

    private ProfileFields() {
        throw new AssertionError("no instances");
    }

    /**
     * @param field a field
     * @return the most characters its answer may hold
     */
    public static int limitOf(final ProfileField field) {
        return field == ProfileField.INTERESTS || field == ProfileField.BIO ? LONG_MAX_CHARS : SHORT_MAX_CHARS;
    }
}

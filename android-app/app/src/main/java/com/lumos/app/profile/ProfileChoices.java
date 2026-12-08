/*
 * Lumos - android-app/app / The answers Lumos offers for each profile question, so a person taps instead of typing.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-PRO-001, SRS-PRO-002, SRS-PRO-012, SRS-NFR-A11Y-008
 * ADRs: -
 * Threading: any (pure)
 * Notes: SRS-PRO-002 asks for inclusive values, self-description and
 * prefer-not-to-say, never assuming binary gender or heterosexual matching.
 * Each list is in a neutral order (no answer first by default), and every
 * question that has a list also takes "Self-describe", typed in the person's
 * own words. Prefer-not-to-say stays the existing FieldValue choice. The
 * chosen answers are stored as the same text value the field always held,
 * joined with ", " when several are allowed, so the store, the previews and
 * what a peer receives do not change. The iOS twin is ProfileChoices.swift,
 * word for word; ProfileChoicesTest holds both lists against one fixture.
 */

package com.lumos.app.profile;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The tappable answers for a profile question. */
public final class ProfileChoices {

    /**
     * How a stored answer reads back into choices.
     *
     * @param chosen the offered answers that are picked
     * @param selfDescribed the person's own words, or empty
     */
    public record Selection(Set<String> chosen, String selfDescribed) {

        /**
         * Holds an unmodifiable copy of the picks.
         *
         * @param chosen the offered answers that are picked
         * @param selfDescribed the person's own words, or empty
         */
        public Selection {
            chosen = Set.copyOf(chosen);
        }
    }

    /** What separates several answers in the stored text. */
    public static final String JOIN = ", ";

    private static final List<String> PRONOUNS =
            List.of("she/her", "he/him", "they/them", "she/they", "he/they", "any pronouns", "ask me");

    private static final List<String> GENDER = List.of(
            "Woman",
            "Man",
            "Non-binary",
            "Trans woman",
            "Trans man",
            "Genderqueer",
            "Genderfluid",
            "Agender",
            "Two-Spirit",
            "Questioning");

    private static final List<String> ORIENTATION = List.of(
            "Straight", "Gay", "Lesbian", "Bisexual", "Pansexual", "Queer", "Asexual", "Demisexual", "Questioning");

    private static final List<String> INTENT = List.of(
            "A long-term relationship", "Something casual", "New friends", "Still figuring it out", "Open to anything");

    private static final List<String> INTERESTS = List.of(
            "Live music",
            "Dancing",
            "Coffee",
            "Food",
            "Cooking",
            "Travel",
            "Art",
            "Books",
            "Film",
            "Gaming",
            "Fitness",
            "Running",
            "Yoga",
            "Hiking",
            "Sport",
            "Tech",
            "Photography",
            "Fashion",
            "Nightlife",
            "Animals",
            "Volunteering",
            "Theatre");

    private ProfileChoices() {}

    /**
     * @param field a profile question
     * @return its offered answers, or empty when it is typed (alias, bio) or has its own editor
     */
    public static Optional<List<String>> of(final ProfileField field) {
        return switch (field) {
            case PRONOUNS -> Optional.of(PRONOUNS);
            case GENDER_IDENTITY -> Optional.of(GENDER);
            case ORIENTATION -> Optional.of(ORIENTATION);
            case RELATIONSHIP_INTENT -> Optional.of(INTENT);
            case INTERESTS -> Optional.of(INTERESTS);
            default -> Optional.empty();
        };
    }

    /**
     * @param field a profile question with a list
     * @return how many answers may be picked together
     */
    public static int maxPicks(final ProfileField field) {
        return switch (field) {
            case ORIENTATION -> 3;
            case INTERESTS -> 5;
            default -> 1;
        };
    }

    /**
     * Reads a stored answer back into the list: offered answers are picked,
     * anything else is the person's own words.
     *
     * @param field the question
     * @param stored the stored text
     * @return what to show as picked
     */
    public static Selection read(final ProfileField field, final String stored) {
        final List<String> offered = of(field).orElse(List.of());
        final Set<String> chosen = new LinkedHashSet<>();
        final List<String> own = new ArrayList<>();
        final String[] parts = maxPicks(field) > 1 ? stored.split(JOIN, -1) : new String[] {stored};
        for (final String raw : parts) {
            final String part = raw.strip();
            if (part.isEmpty()) {
                continue;
            }
            if (offered.contains(part)) {
                chosen.add(part);
            } else {
                own.add(part);
            }
        }
        return new Selection(chosen, String.join(JOIN, own));
    }

    /**
     * Writes picks and own words as the stored text, offered answers in list order first.
     *
     * @param field the question
     * @param chosen the picked answers
     * @param selfDescribed the person's own words, or blank
     * @return the text to store, or blank when nothing was given
     */
    public static String write(final ProfileField field, final Set<String> chosen, final String selfDescribed) {
        final List<String> out = new ArrayList<>();
        for (final String option : of(field).orElse(List.of())) {
            if (chosen.contains(option)) {
                out.add(option);
            }
        }
        final String own = selfDescribed == null ? "" : selfDescribed.strip();
        if (!own.isEmpty()) {
            out.add(own);
        }
        return String.join(JOIN, out);
    }
}

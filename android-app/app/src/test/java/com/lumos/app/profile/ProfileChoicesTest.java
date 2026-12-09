/*
 * Lumos - android-app/app / Tests: the offered profile answers.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-PRO-002, SRS-PRO-012, TRS-TST-001
 * ADRs: -
 * Threading: test-only
 * Notes: The lists are inclusive (no binary-only gender, no straight-only
 * orientation), every listed question also takes self-description, and a
 * stored answer reads back the way it was written.
 */

package com.lumos.app.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class ProfileChoicesTest {

    @Test
    void theIdentityQuestionsOfferMoreThanABinaryAndTypedQuestionsOfferNoList() {
        final List<String> gender =
                ProfileChoices.of(ProfileField.GENDER_IDENTITY).orElseThrow();
        assertTrue(gender.contains("Non-binary") && gender.size() > 2);
        final List<String> orientation =
                ProfileChoices.of(ProfileField.ORIENTATION).orElseThrow();
        assertTrue(orientation.contains("Gay") && orientation.contains("Bisexual") && orientation.contains("Queer"));
        assertTrue(ProfileChoices.of(ProfileField.PRONOUNS).orElseThrow().contains("they/them"));
        assertTrue(ProfileChoices.of(ProfileField.ALIAS).isEmpty());
        assertTrue(ProfileChoices.of(ProfileField.BIO).isEmpty());
        assertTrue(ProfileChoices.of(ProfileField.AGE_BAND).isEmpty(), "age has its own editor");
    }

    @Test
    void picksAndOwnWordsRoundTripThroughTheStoredText() {
        final String stored = ProfileChoices.write(ProfileField.ORIENTATION, Set.of("Queer", "Bisexual"), "sapphic");
        assertEquals("Bisexual, Queer, sapphic", stored, "offered answers in list order, own words last");
        final ProfileChoices.Selection back = ProfileChoices.read(ProfileField.ORIENTATION, stored);
        assertEquals(Set.of("Bisexual", "Queer"), back.chosen());
        assertEquals("sapphic", back.selfDescribed());
    }

    @Test
    void aSingleAnswerQuestionKeepsCommasInOwnWordsAndOldTypedAnswersReadAsOwnWords() {
        final ProfileChoices.Selection typed = ProfileChoices.read(ProfileField.GENDER_IDENTITY, "woman, mostly");
        assertEquals(Set.of(), typed.chosen());
        assertEquals("woman, mostly", typed.selfDescribed(), "an answer typed before the lists keeps its words");
        assertEquals(
                Set.of("Woman"),
                ProfileChoices.read(ProfileField.GENDER_IDENTITY, "Woman").chosen());
        assertEquals("", ProfileChoices.write(ProfileField.PRONOUNS, Set.of(), "  "));
    }

    @Test
    void multiplePicksAreCappedPerQuestion() {
        assertEquals(1, ProfileChoices.maxPicks(ProfileField.GENDER_IDENTITY));
        assertEquals(3, ProfileChoices.maxPicks(ProfileField.ORIENTATION));
        assertEquals(5, ProfileChoices.maxPicks(ProfileField.INTERESTS));
    }
}

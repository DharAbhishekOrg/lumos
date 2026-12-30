/*
 * Lumos - android-app/app / The age gate's remembered refusal: what it keeps and when it holds.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-NFR-LEG-007
 * ADRs: ADR-004
 * Threading: any
 * Notes: Owner ruling Q1 (2026-12-30). The marker must hold nothing about the
 * person (it is empty), must survive being written twice, and must shut the
 * machine only from the age gate: a remembered refusal never pulls someone
 * already past the gate back, and never moves anyone forward.
 */

package com.lumos.app.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AgeRefusalTest {

    @TempDir
    Path folder;

    @Test
    void aFreshPhoneHasNoRefusalAndRememberingOneKeepsAnEmptyFile() throws IOException {
        final AgeRefusal refusal = new AgeRefusal(folder.toFile());
        assertFalse(refusal.remembered(), "a fresh phone has no refusal");
        refusal.remember();
        assertTrue(refusal.remembered());
        final File marker = folder.resolve(AgeRefusal.NAME).toFile();
        assertEquals(0L, marker.length(), "the marker holds nothing: no date, no age, no time");
        refusal.remember();
        assertTrue(new AgeRefusal(folder.toFile()).remembered(), "written twice, read by a new instance");
        assertEquals(0L, marker.length());
    }

    @Test
    void aMissingFolderIsMadeRatherThanLosingTheRefusal() throws IOException {
        final AgeRefusal refusal = new AgeRefusal(folder.resolve("not-yet").toFile());
        refusal.remember();
        assertTrue(refusal.remembered());
    }

    @Test
    void aRememberedRefusalShutsTheGateOnlyFromTheGate() {
        assertEquals(
                OnboardingState.BLOCKED_UNDER_AGE,
                new OnboardingMachine().on(new OnboardingEvent.RefusalRemembered()),
                "from the age gate: shut");
        for (final OnboardingState past : new OnboardingState[] {
            OnboardingState.LEGAL_CONSENT, OnboardingState.IDENTITY_CREATION, OnboardingState.COMPLETE
        }) {
            assertEquals(
                    past,
                    new OnboardingMachine(past).on(new OnboardingEvent.RefusalRemembered()),
                    "a remembered refusal never moves " + past);
        }
    }

    @Test
    void anAdultDateAfterARememberedRefusalDoesNotOpenTheGate() {
        final OnboardingMachine machine = new OnboardingMachine();
        machine.on(new OnboardingEvent.RefusalRemembered());
        final LocalDate today = LocalDate.of(2026, 12, 30); // lumoslint:allow-literal - a fixed test day
        final LocalDate adult = today.minusYears(30); // lumoslint:allow-literal - a test birth date
        assertEquals(
                OnboardingState.BLOCKED_UNDER_AGE,
                machine.on(new OnboardingEvent.AgeDeclared(AgeGate.evaluate(adult, today))),
                "a second, older date is not a way round");
    }
}

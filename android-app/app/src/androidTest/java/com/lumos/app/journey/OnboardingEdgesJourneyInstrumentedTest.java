/*
 * Lumos - android-app/app / The onboarding edges, end to end on a device: under 18, and a set-up that fails.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-ONB-006, SRS-NFR-LEG-007, TRS-TST-001
 * ADRs: ADR-004, ADR-012
 * Threading: test-only
 * Notes: Journeys J1b and J1d of docs/acceptance/user-journeys.md, split from
 * FirstDayJourneyInstrumentedTest (TRS-CODE-004's budget). J1b: the gate
 * refuses a minor, keeps only an empty marker (owner ruling Q1), and after
 * the in-process onboarding is forgotten - as a restart would - reopening
 * still shows the refusal. J1d: the phone's key folder is made read-only
 * before set-up, so the real set-up fails; the screen says so, nothing
 * half-made is left, and Try again works once the folder does.
 */

package com.lumos.app.journey;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.widget.DatePicker;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.lumos.app.AppBoot;
import com.lumos.app.LumosApplication;
import com.lumos.app.R;
import com.lumos.app.onboarding.AgeRefusal;
import com.lumos.app.store.room.LumosRoomDatabase;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Someone under 18, and a set-up the phone refuses. */
@RunWith(AndroidJUnit4.class)
public final class OnboardingEdgesJourneyInstrumentedTest extends JourneyBase {

    /** J1b: someone under 18 is stopped, and stays stopped after closing and reopening (owner ruling Q1). */
    @Test
    public void aPersonUnderEighteenIsStoppedAndStaysStopped() throws Exception {
        steps.given(
                "a phone that has never had Lumos",
                () -> assertFalse("no refusal yet", AgeRefusal.of(context).remembered()));
        steps.when("they give a date of birth that is under 18 and continue", () -> {
            openLumos();
            steps.sees(steps.words(R.string.age_gate_title), "How old are you?");
            final java.time.LocalDate sixteen =
                    java.time.LocalDate.now().minusYears(16); // lumoslint:allow-literal - a minor
            instrumentation.runOnMainSync(() -> ((DatePicker) resumedOnMain().findViewById(R.id.age_picker))
                    .updateDate(sixteen.getYear(), sixteen.getMonthValue() - 1, sixteen.getDayOfMonth()));
            JourneySteps.eventually(
                    () -> steps.device()
                            .findObject(steps.id("onboarding_action"))
                            .isEnabled(),
                    "Continue to turn on");
            steps.taps(steps.id("onboarding_action"), "Continue");
        });
        steps.then("they are told they must be 18, with no way forward", () -> {
            steps.sees(steps.words(R.string.age_gate_blocked_title), "You need to be 18");
            steps.doesNotSee(steps.id("onboarding_action"), "a button forward");
            steps.doesNotSee(steps.id("doc_terms"), "the documents");
            steps.everyTappableThingIsNamedAndBigEnough("the under-18 screen");
        });
        steps.then("the phone remembers only that the gate said no", () -> {
            JourneySteps.eventually(() -> AgeRefusal.of(context).remembered(), "the refusal to be kept");
            assertTrue("the marker is empty", AgeRefusal.of(context).file().length() == 0L);
            assertFalse("no key root was made", AppBoot.keyRootFile(context).exists());
            assertFalse(
                    "no store was made",
                    context.getDatabasePath(LumosRoomDatabase.DATABASE_FILE).exists());
        });
        steps.when("they close Lumos and open it again", () -> {
            steps.device().pressHome();
            // As after a restart: nothing of this run's onboarding is left in memory.
            ((LumosApplication) context).forgetOnboardingInProgress();
            openLumos();
        });
        steps.then("it opens on the same refusal, not on the age gate", () -> {
            steps.sees(steps.words(R.string.age_gate_blocked_title), "You need to be 18");
            steps.doesNotSee(steps.id("age_picker"), "the date picker");
            steps.doesNotSee(steps.id("onboarding_action"), "a button forward");
        });
    }

    /** J1d: set-up fails on the phone, says so plainly, leaves nothing half-made, and Try again works. */
    @Test
    public void aSetUpThatFailsSaysSoAndTryAgainWorks() throws Exception {
        final java.io.File keyFolder = context.getNoBackupFilesDir();
        try {
            steps.given(
                    "a phone whose storage refuses to save Lumos's keys",
                    () -> assertTrue("the folder can be made read-only", keyFolder.setWritable(false, false)));
            steps.when("they reach the set-up step and set up", () -> {
                openLumos();
                steps.sees(steps.words(R.string.age_gate_title), "How old are you?");
                instrumentation.runOnMainSync(
                        () -> ((DatePicker) resumedOnMain().findViewById(R.id.age_picker))
                                .updateDate(BIRTH_YEAR, 0, 15)); // lumoslint:allow-literal - 15 January
                JourneySteps.eventually(
                        () -> steps.device()
                                .findObject(steps.id("onboarding_action"))
                                .isEnabled(),
                        "Continue");
                steps.taps(steps.id("onboarding_action"), "Continue");
                steps.sees(steps.id("doc_terms"), "the documents step");
                steps.taps(steps.id("onboarding_action"), "accept");
                steps.taps(steps.words(R.string.identity_start), "Set up Lumos on this phone");
            });
            steps.then("it says it could not finish, that nothing was sent, and offers Try again", () -> {
                steps.sees(steps.words(R.string.identity_failed), "the could-not-finish sentence");
                steps.sees(steps.words(R.string.identity_retry), "Try again");
                steps.doesNotSee(tab("home_tabs"), "home");
            });
            steps.then("nothing half-made is left on the phone", () -> {
                assertFalse("no key root", AppBoot.keyRootFile(context).exists());
                assertFalse(
                        "no store",
                        context.getDatabasePath(LumosRoomDatabase.DATABASE_FILE).exists());
            });
            steps.when("the storage works again and they tap Try again", () -> {
                assertTrue(keyFolder.setWritable(true, true));
                steps.taps(steps.words(R.string.identity_retry), "Try again");
            });
            steps.then("Lumos sets up and home opens, not visible to anyone", () -> {
                steps.sees(tab("home_tabs"), "the tab bar");
                steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
                assertTrue(
                        "the key root now exists", AppBoot.keyRootFile(context).exists());
            });
        } finally {
            keyFolder.setWritable(true, true);
        }
    }
}

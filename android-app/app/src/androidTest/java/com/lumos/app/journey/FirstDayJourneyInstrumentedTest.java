/*
 * Lumos - android-app/app / One person's first day, end to end on a device: install to home, profile, Nearby, wipe screen, reopen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-ONB-002, SRS-ONB-004, SRS-ONB-005, SRS-ONB-006, SRS-ONB-008, SRS-PRO-001,
 *             SRS-PRO-003, SRS-PRO-008, SRS-PRO-010, SRS-SAF-009, SRS-SAF-010,
 *             SRS-NFR-A11Y-001, TRS-TST-001
 * ADRs: ADR-003, ADR-012
 * Threading: test-only
 * Notes: Journeys J1 to J6, J1b, J1d and J9 of docs/acceptance/user-journeys.md, on the
 * real app: the production launcher, DeviceInstallation, Keystore, Room store,
 * AppHost and screens, with no scripted source anywhere. Each step is a
 * person's action found by its words on screen (UI Automator), including
 * Android's own permission prompt, answered "Deny" as a cautious person
 * would. The one shortcut is the date of birth, set on the picker itself,
 * because a spinner date picker cannot be turned reliably by gestures.
 * The wipe itself is not run here: a finished wipe ends the app's process
 * (and with it this test), so its erasing half stays in WipeInstrumentedTest
 * and EmergencyWipeInstrumentedTest; this journey proves the screen's guard.
 * "Reopen" relaunches the launcher in the same process, so it proves the
 * store, not a cold boot. The second journey repeats the first day at the
 * largest standard text size (font scale 2.0) and checks each step's action
 * is whole on screen (AT-023). The third resizes the emulator's screen to a
 * small phone, then a tablet, then turns the small phone on its side, and
 * checks the same (J11d); every size is put back afterwards.
 * The journeys run in name order, the first day first: the app's host
 * attaches the first install's store once per process (a real wipe ends the
 * process, so a person never meets this), so the journeys after it start from
 * a fresh onboarding over that same profile, and assume nothing about it.
 */

package com.lumos.app.journey;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.widget.DatePicker;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import com.lumos.app.AppBoot;
import com.lumos.app.LumosApplication;
import com.lumos.app.R;
import com.lumos.app.conversation.ConversationActivity;
import com.lumos.app.home.HomeActivity;
import com.lumos.app.nearby.NearbyActivity;
import com.lumos.app.onboarding.AgeRefusal;
import com.lumos.app.onboarding.OnboardingActivity;
import com.lumos.app.store.room.LumosRoomDatabase;
import java.security.KeyStore;
import org.junit.After;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

/** A person's first day with Lumos, on a device. */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public final class FirstDayJourneyInstrumentedTest {

    private static final String PERMISSION_UI = "com.android.permissioncontroller";
    private static final String NAME = "Asha";
    private static final int BIRTH_YEAR = 1990; // lumoslint:allow-literal - an adult's date of birth
    private static final float LARGEST_TEXT = 2.0f; // lumoslint:allow-literal - Android's largest font scale
    private static final String SMALL_PHONE = "720x1280 320"; // lumoslint:allow-literal - 360 by 640 dp
    private static final String TABLET = "1600x2560 320"; // lumoslint:allow-literal - 800 by 1280 dp

    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = ApplicationProvider.getApplicationContext();
    private final JourneySteps steps = new JourneySteps(context);

    private void wipeInstall() throws Exception {
        AppBoot.keyRootFile(context).delete();
        AgeRefusal.of(context).file().delete();
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        final KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(AppBoot.KEK_ALIAS)) {
            keyStore.deleteEntry(AppBoot.KEK_ALIAS);
        }
    }

    @Before
    public void freshInstall() throws Exception {
        wipeInstall();
        ((LumosApplication) context).forgetOnboardingInProgress();
        // The real wiring: no scripted source left behind by another test.
        HomeActivity.setSource(null);
        HomeActivity.setProfileSource(null);
        HomeActivity.setProfilePhotos(null);
        ConversationActivity.setSource(null);
        NearbyActivity.setHost(((LumosApplication) context).host());
        textSize(1.0f);
    }

    @After
    public void leave() throws Exception {
        ((LumosApplication) context).host().stopNearby();
        steps.device().setOrientationNatural();
        steps.device().unfreezeRotation();
        screen(null);
        steps.device().pressHome();
        textSize(1.0f);
        NearbyActivity.setHost(null);
        wipeInstall();
        // A journey that stopped part-way must not leave the next test on its step.
        ((LumosApplication) context).forgetOnboardingInProgress();
    }

    private void textSize(final float scale) throws Exception {
        steps.device().executeShellCommand("settings put system font_scale " + scale);
    }

    private void openLumos() {
        context.startActivity(new Intent(context, OnboardingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    /** The resumed activity; call on the main thread. */
    private static Activity resumedOnMain() {
        final java.util.Collection<Activity> all =
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED);
        if (all.isEmpty()) {
            throw new AssertionError("no screen is showing");
        }
        return all.iterator().next();
    }

    private BySelector tab(final String name) {
        return steps.id(name);
    }

    /** J1 to J6, J9: install, onboard, look around, fill the profile, Nearby, the wipe guard, reopen. */
    @Test
    public void aPersonsFirstDay() throws Exception {
        steps.given(
                "a phone that has never had Lumos",
                () -> assertFalse("no key root", AppBoot.keyRootFile(context).exists()));
        onboards(false);
        looksAroundAnEmptyHome();
        fillsTheProfileAndChoosesWhoSeesIt();
        triesToBeVisibleAndSaysNoToThePermission();
        opensTheWipeScreenButKeepsEverything();
        reopensAndFindsEverythingKept();
    }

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

    /** J4b, J6d, J8 preview: learning how Nearby works, a time chooser left alone, and a fuller profile. */
    @Test
    public void anotherDayAPersonLearnsHowNearbyWorksAndShapesTheirProfile() throws Exception {
        onboards(false);
        steps.when(
                "they open How this works",
                () -> steps.scrollsTo(steps.words(R.string.visible_nearby_how), "How this works")
                        .click());
        steps.then("it says Lumos never turns visible by itself, and that seeing others needs being seen", () -> {
            steps.sees(steps.id("how_never_automatic"), "that it never turns on by itself");
            steps.sees(steps.words(R.string.visible_nearby_how_mutual), "that seeing needs being seen");
            steps.taps(steps.id("how_done"), "Got it");
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
        });
        steps.when("they open Choose how long and change their mind", () -> {
            steps.scrollsTo(steps.words(R.string.visible_nearby_action_custom), "Choose how long")
                    .click();
            steps.sees(By.text(context.getString(R.string.visible_nearby_duration_custom)), "the time chooser");
            steps.taps(By.text(context.getString(android.R.string.cancel)), "Cancel");
        });
        steps.then("nothing changed: they are still not visible", () -> {
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("home_visible_bar"), "the visible bar");
        });
        steps.given("a name and an age", () -> {
            steps.taps(tab("tab_profile"), "the Profile tab");
            answerInOwnWords(R.string.profile_field_alias, NAME);
            chooseAge();
        });
        steps.when("they keep their name for matches only", () -> nameFor(R.string.profile_audience_match));
        steps.when("they pick their pronouns and what they are looking for", () -> {
            pick(R.string.profile_field_pronouns, "she/her");
            pick(R.string.profile_field_relationship_intent, "New friends");
        });
        steps.when("they would rather not say their sexuality", () -> {
            steps.scrollsTo(By.text(context.getString(R.string.profile_field_orientation)), "the Sexuality line")
                    .click();
            steps.taps(steps.id("answer_decline"), "Prefer not to say");
            // The sheet closes and the answer is saved off the main thread: wait for both.
            JourneySteps.eventually(() -> !steps.device().hasObject(steps.id("answer_decline")), "the sheet to close");
            steps.device().waitForIdle();
        });
        steps.then(
                "the line says Prefer not to say, kept as itself",
                () -> steps.scrollsTo(
                        By.text(context.getString(R.string.profile_value_declined)), "Prefer not to say on the page"));
        steps.then(
                "a match sees each answer, and never the one they declined",
                () -> previewAs(
                        R.string.profile_preview_as_match,
                        new String[] {NAME, band(), "she/her", "New friends"},
                        new String[] {
                            context.getString(R.string.profile_value_declined),
                            context.getString(R.string.profile_field_orientation)
                        }));
        steps.then("someone nearby still sees nothing", () -> previewAsNearby(null, NAME));
    }

    /** J10: the same first day at the largest standard text size; every step's action stays whole. */
    @Test
    public void theFirstDayAtTheLargestTextSize() throws Exception {
        steps.given("a phone set to the largest text size", () -> textSize(LARGEST_TEXT));
        onboards(true);
        steps.then("each tab and its main words are whole on screen", this::homeIsWhole);
    }

    /** J11d: a small phone, a tablet and landscape; nothing the person needs is cut off. */
    @Test
    public void theFirstDayOnASmallPhoneATabletAndInLandscape() throws Exception {
        steps.given("a small phone (360 by 640 dp)", () -> screen(SMALL_PHONE));
        onboards(true);
        steps.then("home is whole on the small phone", this::homeIsWhole);
        steps.when("the same screens are on a tablet (800 by 1280 dp)", () -> screen(TABLET));
        steps.then("home is whole on the tablet", this::homeIsWhole);
        steps.when("the small phone is turned on its side", () -> {
            screen(SMALL_PHONE);
            steps.device().setOrientationLeft();
        });
        steps.then("home is whole in landscape", this::homeIsWhole);
    }

    /** Every tab, Nearby's main action and the profile's card and wipe are whole on screen. */
    private void homeIsWhole() throws Exception {
        steps.taps(tab("tab_nearby"), "the Nearby tab");
        for (final String name : new String[] {"tab_nearby", "tab_matches", "tab_chats", "tab_profile"}) {
            steps.isWholeOnScreen(steps.sees(tab(name), name), name);
        }
        steps.isWholeOnScreen(
                steps.scrollsTo(steps.words(R.string.visible_nearby_action_hour), "Be visible for an hour"),
                "Be visible for an hour");
        steps.taps(tab("tab_profile"), "the Profile tab");
        steps.isWholeOnScreen(steps.scrollsTo(steps.id("profile_card_name"), "the profile card's name"), "the card");
        steps.isWholeOnScreen(steps.scrollsTo(steps.id("profile_wipe"), "Emergency wipe"), "Emergency wipe");
    }

    /** Resizes the emulator's screen: "WIDTHxHEIGHT DENSITY", or null for its own. */
    private void screen(final String size) throws Exception {
        if (size == null) {
            steps.device().executeShellCommand("wm size reset");
            steps.device().executeShellCommand("wm density reset");
        } else {
            final String[] parts = size.split(" ");
            steps.device().executeShellCommand("wm size " + parts[0]);
            steps.device().executeShellCommand("wm density " + parts[1]);
        }
        steps.device().waitForIdle();
    }

    private void onboards(final boolean checkWhole) throws Exception {
        steps.when("they open Lumos", this::openLumos);
        steps.then("it asks their age first, and Continue waits for a date", () -> {
            steps.sees(steps.words(R.string.age_gate_title), "How old are you?");
            final UiObject2 next = steps.sees(steps.id("onboarding_action"), "Continue");
            steps.everyTappableThingIsNamedAndBigEnough("the age gate");
            assertFalse("Continue is off before a date is chosen", next.isEnabled());
            if (checkWhole) {
                steps.isWholeOnScreen(next, "Continue");
            }
        });
        steps.when("they give an adult date of birth and continue", () -> {
            instrumentation.runOnMainSync(() -> ((DatePicker) resumedOnMain().findViewById(R.id.age_picker))
                    .updateDate(BIRTH_YEAR, 0, 15)); // lumoslint:allow-literal - 15 January
            JourneySteps.eventually(
                    () -> steps.device()
                            .findObject(steps.id("onboarding_action"))
                            .isEnabled(),
                    "Continue to turn on");
            steps.taps(steps.id("onboarding_action"), "Continue");
        });
        steps.then("the four documents are offered, and one opens to read in full", () -> {
            steps.sees(steps.words(R.string.consent_title), "the documents step");
            steps.everyTappableThingIsNamedAndBigEnough("the documents step");
            for (final int doc : new int[] {
                R.string.consent_doc_terms, R.string.consent_doc_privacy,
                R.string.consent_doc_community, R.string.consent_doc_radio
            }) {
                steps.scrollsTo(steps.words(doc), context.getString(doc));
            }
            steps.taps(steps.words(R.string.consent_doc_terms), "Terms of Use");
            steps.sees(By.desc(context.getString(R.string.legal_close)), "the document's Close");
            steps.device().pressBack();
            steps.sees(steps.id("doc_terms"), "the documents step again");
            assertFalse(
                    "nothing is written before the last step",
                    AppBoot.keyRootFile(context).exists());
        });
        steps.when("they accept the documents and set Lumos up on the phone", () -> {
            final UiObject2 accept = steps.sees(steps.id("onboarding_action"), "accept");
            if (checkWhole) {
                steps.isWholeOnScreen(accept, "accept");
            }
            accept.click();
            steps.sees(steps.words(R.string.identity_title), "the set-up step");
            steps.everyTappableThingIsNamedAndBigEnough("the set-up step");
            final UiObject2 start = steps.sees(steps.words(R.string.identity_start), "Set up Lumos on this phone");
            if (checkWhole) {
                steps.isWholeOnScreen(start, "Set up Lumos on this phone");
            }
            start.click();
        });
        steps.then("home opens on Nearby, and they are not visible to anyone", () -> {
            steps.sees(tab("home_tabs"), "the tab bar");
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("stop_nearby"), "a Stop button with nothing to stop");
            steps.doesNotSee(steps.id("home_visible_bar"), "the visible bar");
            assertTrue("the key root now exists", AppBoot.keyRootFile(context).exists());
        });
    }

    private void looksAroundAnEmptyHome() throws Exception {
        steps.then(
                "everything they can tap on Nearby has a name and room for a finger",
                () -> steps.everyTappableThingIsNamedAndBigEnough("Nearby"));
        steps.when("they look at Matches and Chats", () -> {
            steps.taps(tab("tab_matches"), "the Matches tab");
            steps.sees(steps.words(R.string.matches_empty), "the empty matches sentence");
            steps.everyTappableThingIsNamedAndBigEnough("Matches");
            steps.taps(tab("tab_chats"), "the Chats tab");
            steps.sees(steps.words(R.string.chats_empty), "the empty chats sentence");
            steps.everyTappableThingIsNamedAndBigEnough("Chats");
        });
        steps.then("each empty list is a sentence saying what will appear there", () -> {
            steps.doesNotSee(By.clazz("android.widget.ProgressBar"), "a spinner on an empty list");
        });
    }

    private void fillsTheProfileAndChoosesWhoSeesIt() throws Exception {
        steps.given("an empty profile", () -> {
            steps.taps(tab("tab_profile"), "the Profile tab");
            steps.sees(steps.words(R.string.profile_card_name_unset), "Your name");
            steps.sees(steps.id("profile_status"), "the note that the profile cannot be seen yet");
            steps.everyTappableThingIsNamedAndBigEnough("Profile");
        });
        steps.then("someone nearby sees nothing of it", () -> previewAsNearby(null, null));
        steps.when("they type their name and save it", () -> {
            steps.scrollsTo(By.text(context.getString(R.string.profile_field_alias)), "the Name line")
                    .click();
            steps.sees(steps.id("answer_own"), "the name field").setText(NAME);
            steps.taps(steps.id("answer_save"), "Save");
            steps.sees(By.text(NAME), "their name on the page");
        });
        steps.when("they choose their age band", () -> {
            steps.scrollsTo(By.text(context.getString(R.string.profile_field_age_band)), "the Age line")
                    .click();
            steps.taps(By.text(band()), "the 25 to 34 band");
        });
        steps.then("the card shows name and age, and the cannot-be-seen note is gone", () -> {
            steps.scrollsTo(By.text(context.getString(R.string.profile_card_name_age, NAME, band())), "Asha, 25–34");
            JourneySteps.eventually(() -> !steps.device().hasObject(steps.id("profile_status")), "the note to go");
        });
        steps.then(
                "by default someone nearby still sees nothing: every answer is for matches only",
                () -> previewAsNearby(null, NAME));
        steps.when("they let anyone nearby see their name", () -> nameFor(R.string.profile_audience_nearby));
        steps.then("someone nearby sees the name and nothing else", () -> previewAsNearby(NAME, band()));
    }

    private String band() {
        return context.getResources().getStringArray(R.array.profile_age_bands)[1];
    }

    /** Opens the who-can-see line right under the name (not the photos') and chooses an audience. */
    private void nameFor(final int audience) {
        final UiObject2 nameLabel =
                steps.scrollsTo(By.text(context.getString(R.string.profile_field_alias)), "the Name line");
        final int below = nameLabel.getVisibleBounds().bottom;
        final String opening = JourneySteps.opening(context.getString(R.string.profile_audience_label, ""));
        UiObject2 line = null;
        for (final UiObject2 candidate : steps.device().findObjects(By.textStartsWith(opening))) {
            final int top = candidate.getVisibleBounds().top;
            if (top >= below - 1 && (line == null || top < line.getVisibleBounds().top)) {
                line = candidate;
            }
        }
        if (line == null) {
            throw new AssertionError("the name has no who-can-see line under it");
        }
        line.click();
        steps.taps(By.text(context.getString(audience)), context.getString(audience));
    }

    /** Types an answer for a typed question and saves it. */
    private void answerInOwnWords(final int label, final String words) {
        steps.scrollsTo(By.text(context.getString(label)), context.getString(label) + " line")
                .click();
        steps.sees(steps.id("answer_own"), "the answer field").setText(words);
        steps.taps(steps.id("answer_save"), "Save");
        steps.scrollsTo(By.text(words), "'" + words + "' on the page");
    }

    /** Chooses the 25 to 34 age band. */
    private void chooseAge() {
        steps.scrollsTo(By.text(context.getString(R.string.profile_field_age_band)), "the Age line")
                .click();
        steps.taps(By.text(band()), "the 25 to 34 band");
    }

    /** Picks one choice for a question with a list, and saves it. */
    private void pick(final int label, final String choice) throws InterruptedException {
        steps.scrollsTo(By.text(context.getString(label)), context.getString(label) + " line")
                .click();
        // A tap while the sheet is still sliding up can be lost: tap until the
        // choice shows as selected, as a person taps again when nothing happened.
        steps.taps(By.text(choice), "the '" + choice + "' choice");
        if (!steps.device().wait(Until.hasObject(By.text(choice).checked(true)), JourneySteps.CHANGE_MS / 5)) {
            steps.taps(By.text(choice), "the '" + choice + "' choice, again");
        }
        steps.sees(By.text(choice).checked(true), "'" + choice + "' selected", JourneySteps.CHANGE_MS);
        steps.taps(steps.id("answer_save"), "Save");
        JourneySteps.eventually(() -> !steps.device().hasObject(steps.id("answer_save")), "the sheet to close");
        steps.device().waitForIdle();
        steps.scrollsTo(By.text(choice), "'" + choice + "' on the page");
    }

    /** Opens one audience's preview: it shows every one of {@code shows} and none of {@code hides}. */
    private void previewAs(final int title, final String[] shows, final String[] hides) {
        steps.scrollsTo(steps.words(title), context.getString(title)).click();
        final UiObject2 message = steps.sees(By.res("android", "message"), "the preview");
        final String said = message.getText();
        for (final String one : shows) {
            assertTrue("the preview shows " + one + ": " + said, said.contains(one));
        }
        for (final String one : hides) {
            assertFalse("the preview never shows " + one + ": " + said, said.contains(one));
        }
        steps.taps(By.text(context.getString(R.string.profile_preview_close)), "Close");
    }

    /** Opens "As someone nearby": shows exactly {@code shown} (or nothing), never {@code hidden}. */
    private void previewAsNearby(final String shown, final String hidden) {
        steps.scrollsTo(steps.words(R.string.profile_preview_as_nearby), "As someone nearby")
                .click();
        if (shown == null) {
            steps.sees(steps.words(R.string.profile_preview_nothing), "They see nothing from your profile yet.");
        } else {
            steps.sees(By.textContains(shown), "'" + shown + "' in the preview", JourneySteps.CHANGE_MS);
        }
        if (hidden != null) {
            final UiObject2 message = steps.device().findObject(By.res("android", "message"));
            if (message != null) {
                assertFalse(
                        "the preview never shows " + hidden, message.getText().contains(hidden));
            }
        }
        steps.taps(By.text(context.getString(R.string.profile_preview_close)), "Close");
    }

    private void triesToBeVisibleAndSaysNoToThePermission() throws Exception {
        steps.when("they ask to be visible for an hour, and Android asks for the permission it needs", () -> {
            steps.taps(tab("tab_nearby"), "the Nearby tab");
            steps.scrollsTo(steps.words(R.string.visible_nearby_action_hour), "Be visible for an hour")
                    .click();
        });
        steps.then("Lumos never goes visible without the permission, and says exactly what is missing", () -> {
            final BySelector deny = By.res(PERMISSION_UI, "permission_deny_button");
            final BySelector problem = steps.id("vn_problem");
            final UiObject2 first = steps.device()
                    .wait(
                            androidx.test.uiautomator.Until.findObject(By.res(java.util.regex.Pattern.compile(
                                    "(" + PERMISSION_UI + ":id/permission_deny_button)|(" + context.getPackageName()
                                            + ":id/vn_problem)"))),
                            JourneySteps.SCREEN_MS);
            if (first == null) {
                throw new AssertionError(
                        "tapping 'Be visible for an hour' did nothing: no permission prompt and no explanation");
            }
            if (steps.device().hasObject(deny)) {
                steps.taps(deny, "Deny");
                steps.sees(steps.words(R.string.visible_nearby_problem_not_allowed), "the not-allowed sentence");
            } else {
                // The permission was already held on this device: whatever the
                // radio then did, the screen must say it in words.
                steps.sees(problem, "an explanation of what Nearby cannot do");
            }
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("home_visible_bar"), "the visible bar");
        });
    }

    private void opensTheWipeScreenButKeepsEverything() throws Exception {
        steps.when("they open the emergency wipe and type the wrong words", () -> {
            steps.taps(tab("tab_profile"), "the Profile tab");
            steps.scrollsTo(steps.id("profile_wipe"), "Emergency wipe").click();
            steps.sees(steps.words(R.string.wipe_body), "what the wipe erases");
            steps.sees(steps.words(R.string.wipe_irreversible), "that it cannot be undone");
            steps.everyTappableThingIsNamedAndBigEnough("the wipe screen");
            steps.sees(steps.id("wipe_phrase"), "the words field").setText("erase every thing");
            steps.taps(steps.id("wipe_button"), "Erase everything now");
        });
        steps.then("nothing is erased and the screen says the words did not match", () -> {
            steps.sees(steps.words(R.string.wipe_not_confirmed), "the not-confirmed sentence");
            assertTrue("the install is untouched", AppBoot.keyRootFile(context).exists());
        });
        steps.when("they choose Keep everything", () -> steps.taps(steps.id("wipe_cancel"), "Keep everything"));
        steps.then(
                "they are back on their profile, unchanged",
                () -> steps.scrollsTo(
                        By.text(context.getString(R.string.profile_card_name_age, NAME, band())), "Asha, 25–34"));
    }

    private void reopensAndFindsEverythingKept() throws Exception {
        steps.when("they leave Lumos and open it again", () -> {
            steps.device().pressHome();
            openLumos();
        });
        steps.then("it goes straight home, not back to the age gate, with the profile kept", () -> {
            steps.sees(tab("home_tabs"), "the tab bar");
            steps.doesNotSee(steps.words(R.string.age_gate_title), "the age gate");
            steps.taps(tab("tab_profile"), "the Profile tab");
            steps.scrollsTo(By.text(context.getString(R.string.profile_card_name_age, NAME, band())), "Asha, 25–34");
            steps.taps(tab("tab_nearby"), "the Nearby tab");
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("home_visible_bar"), "the visible bar");
        });
    }
}

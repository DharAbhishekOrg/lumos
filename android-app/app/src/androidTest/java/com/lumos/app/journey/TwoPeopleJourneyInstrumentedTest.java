/*
 * Lumos - android-app/app / Two people in one room, end to end on a device: going visible finds the other person after a real handshake.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-NBY-001, SRS-NBY-004
 * ADRs: ADR-002, ADR-003, ADR-012
 * Threading: test-only
 * Notes: G1 step 2a (docs/plans/g1-two-person-journey.md). CI's emulator has
 * no Bluetooth, so the app's three radios are LoopbackNearby's: one other
 * person, Aanya, is in range, and her own DiscoveryEngine answers the app's
 * HELLO with a signed identity. Everything above the radio is the app's.
 * The host builds its radios once per process, at the end of the first
 * onboarding, so this journey must run in a process of its own: it runs only
 * when the instrumentation argument lumosLoopback is true, which CI passes in
 * a separate `am instrument` run after the full suite. Granting the location
 * permission is the person tapping Allow; the refusal path is J5, in
 * FirstDayJourneyInstrumentedTest. Interest, the match moment and "Not now"
 * (step 2b) need Aanya to hold a consent desk and are not here yet.
 */

package com.lumos.app.journey;

import static org.junit.Assert.assertTrue;

import android.os.Build;
import android.widget.DatePicker;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.lumos.app.AppHost;
import com.lumos.app.R;
import com.lumos.app.ble.BlePermissions;
import com.lumos.app.nearby.LoopbackNearby;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Two people near each other, on a device. */
@RunWith(AndroidJUnit4.class)
public final class TwoPeopleJourneyInstrumentedTest extends JourneyBase {

    private static final String LOOPBACK_ARGUMENT = "lumosLoopback";

    /** A sighting a second, then a handshake: well inside this. */
    private static final long FOUND_MS = 30_000; // lumoslint:allow-literal - a generous bound for the first card

    private LoopbackNearby room;

    @Before
    public void aanyaIsInTheRoom() throws Exception {
        Assume.assumeTrue(
                "runs in its own process: pass -e " + LOOPBACK_ARGUMENT + " true",
                "true".equals(InstrumentationRegistry.getArguments().getString(LOOPBACK_ARGUMENT)));
        room = new LoopbackNearby();
        AppHost.setRadiosForTest(room);
    }

    @After
    public void aanyaLeaves() {
        AppHost.setRadiosForTest(null);
        if (room != null) {
            room.close();
        }
    }

    /** G1 4.1: going visible, the person meets the one other person nearby, after a real HELLO. */
    @Test
    public void twoPeopleInOneRoomFindEachOther() throws Exception {
        steps.given("a person has just set Lumos up, and Aanya is nearby with Lumos open", this::setsUp);
        steps.then("before they go visible, nobody is shown and nothing was sent", () -> {
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.words(R.string.nearby_card_title), "a card");
            assertTrue("no link before going visible", room.linksAnswered() == 0);
        });
        steps.when("they allow Lumos to look nearby and choose to be visible for an hour", () -> {
            for (final String permission : BlePermissions.requiredRuntimePermissions(Build.VERSION.SDK_INT)) {
                steps.device().executeShellCommand("pm grant " + context.getPackageName() + " " + permission);
            }
            steps.scrollsTo(steps.words(R.string.visible_nearby_action_hour), "Be visible for an hour")
                    .click();
        });
        steps.then("they are visible, with a way to stop", () -> {
            steps.scrollsTo(steps.id("stop_nearby"), "Stop");
        });
        steps.then("Aanya appears as someone nearby, after her phone answered the handshake", () -> {
            steps.sees(steps.words(R.string.nearby_card_title), "Someone nearby", FOUND_MS);
            assertTrue("her phone answered a link", room.linksAnswered() >= 1);
            steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested");
            steps.scrollsTo(steps.words(R.string.nearby_card_hide), "Hide");
            steps.everyTappableThingIsNamedAndBigEnough("Nearby with someone on it");
        });
        steps.when(
                "they stop being visible",
                () -> steps.scrollsTo(steps.id("stop_nearby"), "Stop").click());
        steps.then("Lumos says they are not visible, and the Stop button goes", () -> {
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("stop_nearby"), "a Stop button with nothing to stop");
        });
    }

    /** The quickest adult onboarding; its every check is in FirstDayJourneyInstrumentedTest. */
    private void setsUp() throws Exception {
        openLumos();
        steps.sees(steps.words(R.string.age_gate_title), "How old are you?");
        instrumentation.runOnMainSync(() -> ((DatePicker) resumedOnMain().findViewById(R.id.age_picker))
                .updateDate(BIRTH_YEAR, 0, 15)); // lumoslint:allow-literal - 15 January
        JourneySteps.eventually(
                () -> steps.device().findObject(steps.id("onboarding_action")).isEnabled(), "Continue to turn on");
        steps.taps(steps.id("onboarding_action"), "Continue");
        steps.sees(steps.words(R.string.consent_title), "the documents step");
        steps.taps(steps.id("onboarding_action"), "accept");
        steps.taps(steps.words(R.string.identity_start), "Set up Lumos on this phone");
        steps.sees(tab("home_tabs"), "the tab bar");
        steps.taps(tab("tab_nearby"), "the Nearby tab");
    }
}

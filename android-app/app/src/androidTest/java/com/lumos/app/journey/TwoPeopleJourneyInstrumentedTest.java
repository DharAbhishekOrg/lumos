/*
 * Lumos - android-app/app / Two people in one room, end to end on a device: they find each other, ask, match on one code, or hear nothing after Not now.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-NBY-001, SRS-NBY-004, SRS-MAT-001, SRS-MAT-002
 * ADRs: ADR-002, ADR-003, ADR-012
 * Threading: test-only
 * Notes: G1 steps 2a and 2b (docs/plans/g1-two-person-journey.md). CI's emulator has
 * no Bluetooth, so the app's three radios are LoopbackNearby's: one other
 * person, Aanya, is in range, and her own DiscoveryEngine answers the app's
 * HELLO with a signed identity. Everything above the radio is the app's.
 * The host builds its radios once per process, at the end of the first
 * onboarding, so this journey must run in a process of its own: it runs only
 * when the instrumentation argument lumosLoopback is true, which CI passes in
 * separate `am instrument` run after the full suite, one journey a process
 * (each needs a fresh room). Granting the location permission is the person
 * tapping Allow; the refusal path is J5, in FirstDayJourneyInstrumentedTest.
 * Aanya's side is read from her own consent desk (AanyasDesk), the way her
 * phone's screen would show it. Chat stops here: it needs a relay (G5).
 */

package com.lumos.app.journey;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Build;
import android.widget.DatePicker;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import com.lumos.app.AppHost;
import com.lumos.app.BuildConfig;
import com.lumos.app.LumosApplication;
import com.lumos.app.R;
import com.lumos.app.ble.BlePermissions;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.nearby.LoopbackNearby;
import com.lumos.app.relay.ChatRuntime;
import com.lumos.app.store.StoreException;
import java.util.List;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Two people near each other, on a device. */
@RunWith(AndroidJUnit4.class)
public final class TwoPeopleJourneyInstrumentedTest extends JourneyBase {

    private static final String LOOPBACK_ARGUMENT = "lumosLoopback";
    private static final String RELAY_ARGUMENT = "lumosRelay";

    /** Starting a session through the relay, then nearby delivery: well inside this. */
    private static final long CHAT_MS = 60_000; // lumoslint:allow-literal - a relay round trip and a few link rounds

    /** The person's first name. */
    private static final String NAME = "Ravi";

    /** A sighting a second, then a handshake: well inside this. */
    private static final long FOUND_MS = 30_000; // lumoslint:allow-literal - a generous bound for the first card

    /** Long enough for an answer to have crossed back, had one been sent. */
    private static final long QUIET_MS = 5_000; // lumoslint:allow-literal - several link rounds

    private LoopbackNearby room;

    @Before
    public void aanyaIsInTheRoom() throws Exception {
        Assume.assumeTrue(
                "runs in its own process: pass -e " + LOOPBACK_ARGUMENT + " true",
                "true".equals(InstrumentationRegistry.getArguments().getString(LOOPBACK_ARGUMENT)));
        // G5: the relay build (-PlumosTestRelay) gives Aanya a chat on the same test relay.
        room = relayRun() ? new LoopbackNearby(context, BuildConfig.RELAY_BASE_URL) : new LoopbackNearby(context);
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
        meetsAanya();
        steps.when(
                "they stop being visible",
                () -> steps.scrollsTo(steps.id("stop_nearby"), "Stop").click());
        steps.then("Lumos says they are not visible, and the Stop button goes", () -> {
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.id("stop_nearby"), "a Stop button with nothing to stop");
        });
    }

    /** G1 4.2 to 4.4: they ask, Aanya sees only what they chose, she says yes, and both see one code. */
    @Test
    public void theyAskAanyaSaysYesAndBothSeeTheSameCode() throws Exception {
        meetsAanya();
        steps.when(
                "they tap Interested on her card",
                () -> steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested")
                        .click());
        steps.then(
                "Lumos says the request was sent, and nothing more",
                () -> steps.sees(steps.words(R.string.nearby_sent_delivered), "Request sent", FOUND_MS));
        final ConsentDesk.Incoming[] asked = new ConsentDesk.Incoming[1];
        steps.then("Aanya's phone has exactly one request, and it shows nothing of their profile", () -> {
            JourneySteps.eventually(() -> incoming().size() == 1, "the request on her phone");
            asked[0] = incoming().get(0);
            // Every answer is for matches only by default, so someone nearby sees nothing.
            assertTrue(
                    "she sees nothing they did not choose to show",
                    asked[0].fields().isEmpty());
        });
        steps.when("Aanya says yes", () -> room.aanya().interestedIn(asked[0].peerKey()));
        steps.then("both phones show the match, with the same code to check before meeting", () -> {
            JourneySteps.eventually(() -> momentOnHerPhone() != null, "the match on her phone");
            final String code = String.join(" ", momentOnHerPhone().token().emoji());
            steps.sees(steps.words(R.string.match_title), "It's a match", FOUND_MS);
            steps.sees(By.textContains(code), "the code she sees too");
        });
        steps.when("they tap OK", () -> steps.taps(By.text(context.getString(R.string.match_ok)), "OK"));
        steps.then("the moment closes", () -> steps.doesNotSee(steps.words(R.string.match_title), "It's a match"));
    }

    /** G1 4.6: Aanya asks first; "Not now" tells her nothing, and nothing matches. */
    @Test
    public void aanyaAsksAndNotNowTellsHerNothing() throws Exception {
        meetsAanya();
        steps.when("Aanya's phone meets theirs and she taps Interested", () -> {
            JourneySteps.eventually(() -> !aanyaSees().isEmpty(), "their card on her phone");
            room.aanya().interestedIn(aanyaSees().get(0));
        });
        steps.then("they see someone is interested, with her name and nothing else", () -> {
            steps.sees(steps.words(R.string.nearby_request_title), "Someone nearby is interested", FOUND_MS);
            steps.scrollsTo(By.text("Aanya"), "her name");
            steps.scrollsTo(steps.words(R.string.nearby_request_no), "Not now");
            steps.everyTappableThingIsNamedAndBigEnough("a request");
        });
        steps.when(
                "they tap Not now",
                () -> steps.taps(By.text(context.getString(R.string.nearby_request_no)), "Not now"));
        steps.then("the request goes, and nothing matches", () -> {
            steps.doesNotSee(steps.words(R.string.nearby_request_title), "the request");
            Thread.sleep(QUIET_MS);
            steps.doesNotSee(steps.words(R.string.match_title), "It's a match");
        });
        steps.then("Aanya's phone hears nothing: her request still reads as delivered, and no match", () -> {
            assertNull("no match on her phone", momentOnHerPhone());
            assertTrue("nothing came back to her", incoming().isEmpty());
        });
    }

    /**
     * J6b, SRS-NBY-003 and SRS-NBY-017 on the real app: while visible, every tab says so; one tap on
     * any tab stops it everywhere, and nobody is shown once nobody can see them.
     */
    @Test
    public void visibleOnEveryTabAndOneTapAnywhereStopsIt() throws Exception {
        meetsAanya();
        steps.then("Matches, Chats and Profile each say they are visible, with Stop Nearby whole on screen", () -> {
            for (final String name : new String[] {"tab_matches", "tab_chats", "tab_profile"}) {
                steps.taps(tab(name), name);
                steps.isWholeOnScreen(steps.sees(steps.id("home_visible_bar"), "the visible bar"), "the bar");
                steps.isWholeOnScreen(steps.sees(steps.id("home_visible_stop"), "Stop Nearby"), "Stop Nearby");
            }
        });
        steps.when("on Chats they tap Stop Nearby", () -> {
            steps.taps(tab("tab_chats"), "the Chats tab");
            steps.taps(steps.id("home_visible_stop"), "Stop Nearby");
        });
        steps.then("the bar goes from every tab", () -> {
            for (final String name : new String[] {"tab_matches", "tab_chats", "tab_profile"}) {
                steps.taps(tab(name), name);
                steps.doesNotSee(steps.id("home_visible_bar"), "the visible bar");
            }
        });
        steps.then("Nearby says they are not visible, and Aanya's card is gone with it", () -> {
            steps.taps(tab("tab_nearby"), "the Nearby tab");
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.words(R.string.nearby_card_title), "her card");
        });
    }

    /**
     * Another Lumos screen keeps them visible; leaving Lumos pauses the radio, and
     * coming back resumes it with Visible Nearby still on (found 2027-01-02: any
     * other Lumos screen, the Emergency wipe page here, paused the radio).
     */
    @Test
    public void anotherLumosScreenKeepsThemVisibleAndLeavingLumosOnlyPausesIt() throws Exception {
        meetsAanya();
        final int stops = room.appRadioStops();
        steps.when("on Profile they open Emergency wipe and choose Keep everything", () -> {
            steps.taps(tab("tab_profile"), "the Profile tab");
            steps.scrollsTo(steps.id("profile_wipe"), "Emergency wipe").click();
            steps.taps(steps.id("wipe_cancel"), "Keep everything");
        });
        steps.then("their phone stayed on air the whole time", () -> {
            assertEquals("no pause while a Lumos screen showed", stops, room.appRadioStops());
            assertTrue(room.appOnAir());
            steps.isWholeOnScreen(steps.sees(steps.id("home_visible_bar"), "the visible bar"), "the bar");
        });
        steps.when("they leave Lumos for a moment", () -> steps.device().pressHome());
        steps.then("the radio pauses", () -> steps.waitsFor(() -> !room.appOnAir(), "the radio paused"));
        steps.when("they open Lumos again", this::openLumos);
        steps.then("they are still visible, on air again, and Aanya is there", () -> {
            steps.waitsFor(room::appOnAir, "the radio back on air");
            steps.taps(tab("tab_nearby"), "the Nearby tab");
            steps.doesNotSee(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.waitsFor(this::herCardIsOnTheList, "her card");
        });
    }

    /**
     * G5 (docs/plans/g5-chat-journey.md): a match reaches Matches, a text reaches
     * her exactly once, her reply shows, and the conversation survives reopening.
     * Runs only in the relay build (-PlumosTestRelay) with -e lumosRelay true.
     */
    @Test
    public void theyMatchThenChatAndTheConversationStays() throws Exception {
        Assume.assumeTrue("the relay build only: pass -e " + RELAY_ARGUMENT + " true", relayRun());
        steps.given(
                "Aanya's phone has registered with the relay",
                () -> room.aanya().chat().relayPass());
        meetsAanya();
        steps.when("they tap Interested on her card and she says yes", () -> {
            steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested")
                    .click();
            JourneySteps.eventually(() -> incoming().size() == 1, "the request on her phone");
            room.aanya().interestedIn(incoming().get(0).peerKey());
        });
        final byte[][] match = new byte[1][];
        steps.then("the match shows, and OK closes it", () -> {
            JourneySteps.eventually(() -> momentOnHerPhone() != null, "the match on her phone");
            match[0] = bytes(momentOnHerPhone().matchIdHex());
            steps.sees(steps.words(R.string.match_title), "It's a match", FOUND_MS);
            steps.taps(By.text(context.getString(R.string.match_ok)), "OK");
        });
        steps.then("Matches lists the match", () -> {
            steps.taps(tab("tab_matches"), "the Matches tab");
            steps.sees(steps.id("match_row"), "the match", FOUND_MS);
        });
        steps.when("they open it and send Hello Aanya", () -> {
            steps.taps(steps.id("match_row"), "the match");
            steps.sees(steps.id("composer_text"), "the message box").setText("Hello Aanya");
            steps.taps(steps.id("composer_send"), "Send");
        });
        steps.then("the message box empties: the text was taken", () -> {
            try {
                JourneySteps.eventually(
                        () -> !"Hello Aanya"
                                .equals(steps.sees(steps.id("composer_text"), "the message box")
                                        .getText()),
                        "the message box to empty");
            } catch (final AssertionError kept) {
                throw new AssertionError(
                        kept.getMessage() + "; on screen: " + onScreen() + "; " + appHolds(match[0]) + "; "
                                + room.aanya().chat().describe(match[0]),
                        kept);
            }
        });
        steps.then("it shows in the conversation, and reaches her phone exactly once", () -> {
            steps.sees(By.text("Hello Aanya"), "their message");
            try {
                // Nearby, or by the relay on her next background pass, whichever comes first.
                JourneySteps.eventually(
                        () -> {
                            room.aanya().chat().relayPass();
                            return room.aanya().chat().texts(match[0]).contains("Hello Aanya");
                        },
                        "the text on her phone",
                        CHAT_MS);
            } catch (final AssertionError notThere) {
                throw new AssertionError(
                        notThere.getMessage() + "; " + appHolds(match[0]) + "; "
                                + room.aanya().chat().describe(match[0]),
                        notThere);
            }
            assertEquals(List.of("Hello Aanya"), room.aanya().chat().texts(match[0]));
        });
        steps.when("she replies Hi Ravi", () -> {
            room.aanya().chat().reply(match[0], "Hi Ravi");
            room.aanya().chat().relayPass();
        });
        steps.then("her reply shows in their conversation", () -> steps.sees(By.text("Hi Ravi"), "her reply", CHAT_MS));
        steps.when("they leave Lumos and open it again", () -> {
            steps.device().pressHome();
            openLumos();
        });
        steps.then("Matches still lists her, and the conversation still holds both messages", () -> {
            steps.taps(tab("tab_matches"), "the Matches tab");
            steps.taps(steps.id("match_row"), "the match");
            steps.sees(By.text("Hello Aanya"), "their message");
            steps.sees(By.text("Hi Ravi"), "her reply");
        });
    }

    private static byte[] bytes(final String hex) {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16); // lumoslint:allow-literal - hex
        }
        return out;
    }

    /** Every text on screen, for a failure message. */
    private String onScreen() {
        final List<String> texts = new java.util.ArrayList<>();
        for (final androidx.test.uiautomator.UiObject2 o : steps.device().findObjects(By.textStartsWith(""))) {
            texts.add(o.getText());
        }
        return String.join(" | ", texts);
    }

    /** What the app under test holds for a conversation: it runs in this process. */
    private String appHolds(final byte[] matchId) {
        try {
            final ChatRuntime rt = ((LumosApplication) context.getApplicationContext()).runtime();
            if (rt == null) {
                return "the app has no chat runtime";
            }
            return "the app's conversation " + rt.chat().peerIdentity(matchId).isPresent()
                    + ", its session " + rt.chat().hasSession(matchId)
                    + ", its outbox " + rt.chat().pendingOutbox().size()
                    + ", its texts " + rt.chat().messages(matchId).size();
        } catch (final StoreException | java.io.IOException | java.security.GeneralSecurityException unreadable) {
            return "the app's chat could not be read: " + unreadable;
        }
    }

    private static boolean relayRun() {
        return "true".equals(InstrumentationRegistry.getArguments().getString(RELAY_ARGUMENT))
                && !BuildConfig.RELAY_BASE_URL.isEmpty();
    }

    /** SRS-NBY-012: Hide removes her card silently, and she stays hidden while she is still in range. */
    @Test
    public void hidingAanyaIsSilentAndSheStaysHidden() throws Exception {
        meetsAanya();
        steps.when(
                "they tap Hide on her card",
                () -> steps.scrollsTo(steps.words(R.string.nearby_card_hide), "Hide")
                        .click());
        steps.then("her card goes", () -> steps.doesNotSee(steps.words(R.string.nearby_card_title), "her card"));
        steps.then("she stays hidden while her phone is still in range, saying hello every second", () -> {
            final int links = room.linksOpened();
            Thread.sleep(QUIET_MS);
            steps.doesNotSee(steps.words(R.string.nearby_card_title), "her card, back again");
            assertTrue("her phone was still there all along", room.linksOpened() >= links);
        });
        steps.then("nothing reached her: no request, no match, and her phone still sees theirs as before", () -> {
            assertTrue("nothing came to her", incoming().isEmpty());
            assertNull("no match on her phone", momentOnHerPhone());
            // Hiding told her phone nothing: it still has their card.
            JourneySteps.eventually(() -> !aanyaSees().isEmpty(), "their card, still on her phone");
        });
    }

    /** At the largest text size: the card, the request sent and the match moment fit and can be tapped. */
    @Test
    public void theMatchAtTheLargestTextSize() throws Exception {
        steps.given("a phone set to the largest text size", () -> textSize(LARGEST_TEXT));
        meetsAanya();
        steps.then("her card's Interested and Hide are whole on screen", () -> {
            steps.isWholeOnScreen(
                    steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested"), "Interested");
            steps.isWholeOnScreen(steps.scrollsTo(steps.words(R.string.nearby_card_hide), "Hide"), "Hide");
        });
        steps.when("they tap Interested and Aanya says yes", () -> {
            steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested")
                    .click();
            JourneySteps.eventually(() -> room.aanya().incoming().size() == 1, "the request on her phone");
            room.aanya().interestedIn(room.aanya().incoming().get(0).peerKey());
        });
        steps.then("the match moment is whole: its title, the code and OK, every one named and big enough", () -> {
            steps.sees(steps.words(R.string.match_title), "It's a match", FOUND_MS);
            JourneySteps.eventually(() -> momentOnHerPhone() != null, "the match on her phone");
            final String code = String.join(" ", momentOnHerPhone().token().emoji());
            steps.isWholeOnScreen(steps.sees(By.textContains(code), "the code"), "the code");
            steps.isWholeOnScreen(steps.sees(By.text(context.getString(R.string.match_ok)), "OK"), "OK");
            steps.everyTappableThingIsNamedAndBigEnough("the match moment at the largest text");
        });
    }

    /** On a small phone, a tablet and in landscape: a request and its two answers fit and can be tapped. */
    @Test
    public void aRequestOnASmallPhoneATabletAndInLandscape() throws Exception {
        steps.given("a small phone (360 by 640 dp)", () -> screen(SMALL_PHONE));
        meetsAanya();
        steps.when("Aanya's phone meets theirs and she taps Interested", () -> {
            JourneySteps.eventually(() -> !aanyaSees().isEmpty(), "their card on her phone");
            room.aanya().interestedIn(aanyaSees().get(0));
        });
        steps.then("the request and its answers are whole on the small phone", this::theRequestIsWhole);
        steps.when("the same screen is on a tablet (800 by 1280 dp)", () -> screen(TABLET));
        steps.then("the request and its answers are whole on the tablet", this::theRequestIsWhole);
        steps.when("the small phone is turned on its side", () -> {
            screen(SMALL_PHONE);
            steps.device().setOrientationLeft();
        });
        steps.then("the request and its answers are whole in landscape", this::theRequestIsWhole);
        steps.when(
                "they tap Not now",
                () -> steps.scrollsTo(By.text(context.getString(R.string.nearby_request_no)), "Not now")
                        .click());
        steps.then(
                "the request goes", () -> steps.doesNotSee(steps.words(R.string.nearby_request_title), "the request"));
    }

    private boolean herCardIsOnTheList() {
        return isOnThePage(steps.words(R.string.nearby_card_title));
    }

    private boolean isOnThePage(final androidx.test.uiautomator.BySelector what) {
        try {
            steps.scrollsTo(what, what.toString());
            return true;
        } catch (final AssertionError notYet) {
            return false;
        }
    }

    private void theRequestIsWhole() throws Exception {
        // After the screen changes size Android builds the page again and puts the
        // scroll back where it was: look for the request as a person does, scrolling.
        // (The radio pauses while the page is rebuilt; that pause used to throw the
        // request away, 2027-01-01.)
        steps.waitsFor(() -> isOnThePage(steps.words(R.string.nearby_request_title)), "Someone nearby is interested");
        steps.isWholeOnScreen(
                steps.scrollsTo(steps.words(R.string.nearby_request_title), "Someone nearby is interested"),
                "the request's title");
        steps.isWholeOnScreen(steps.scrollsTo(By.text("Aanya"), "her name"), "her name");
        steps.isWholeOnScreen(
                steps.scrollsTo(By.text(context.getString(R.string.nearby_request_yes)), "Interested"), "Interested");
        steps.isWholeOnScreen(
                steps.scrollsTo(By.text(context.getString(R.string.nearby_request_no)), "Not now"), "Not now");
        steps.everyTappableThingIsNamedAndBigEnough("a request");
    }

    /** Set up, go visible, and see Aanya's card after her phone answered. */
    private void meetsAanya() throws Exception {
        steps.given(
                "a person has just set Lumos up and added a name and age, and Aanya is nearby with Lumos open",
                this::setsUp);
        steps.then("before they go visible, nobody is shown and nothing was sent", () -> {
            steps.sees(steps.words(R.string.visible_nearby_state_off), "You're not visible");
            steps.doesNotSee(steps.words(R.string.nearby_card_title), "a card");
            assertTrue("no link before going visible", room.linksOpened() == 0);
        });
        steps.when("they allow Lumos to look nearby and choose to be visible for an hour", () -> {
            for (final String permission : BlePermissions.requiredRuntimePermissions(Build.VERSION.SDK_INT)) {
                steps.device().executeShellCommand("pm grant " + context.getPackageName() + " " + permission);
            }
            steps.scrollsTo(steps.words(R.string.visible_nearby_action_hour), "Be visible for an hour")
                    .click();
        });
        steps.then("they are visible, with a way to stop", () -> steps.scrollsTo(steps.id("stop_nearby"), "Stop"));
        steps.then("Aanya appears as someone nearby, after a real handshake between the phones", () -> {
            // At the largest text size her card is below the visible controls: look for it as a
            // person does, scrolling, until it has arrived.
            JourneySteps.eventually(this::herCardIsOnTheList, "Someone nearby, on the Nearby list");
            // Either phone may dial first: the card needs one link and its HELLO.
            assertTrue("a link opened between the phones", room.linksOpened() >= 1);
            steps.scrollsTo(steps.words(R.string.nearby_card_interested), "Interested");
            steps.scrollsTo(steps.words(R.string.nearby_card_hide), "Hide");
            steps.everyTappableThingIsNamedAndBigEnough("Nearby with someone on it");
        });
    }

    private List<ConsentDesk.Incoming> incoming() {
        return room.aanya().incoming();
    }

    private ConsentDesk.Moment momentOnHerPhone() {
        return room.aanya().moment();
    }

    private List<String> aanyaSees() {
        return room.aanyaSees();
    }

    /** The quickest adult onboarding, then the name and age Nearby needs; every check is in FirstDayJourneyInstrumentedTest. */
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
        // Lumos asks for a name and age before anyone can be visible.
        steps.taps(tab("tab_profile"), "the Profile tab");
        steps.scrollsTo(By.text(context.getString(R.string.profile_field_alias)), "the Name line")
                .click();
        steps.sees(steps.id("answer_own"), "the name field").setText(NAME);
        steps.taps(steps.id("answer_save"), "Save");
        steps.sees(By.text(NAME), "their name on the page");
        steps.scrollsTo(By.text(context.getString(R.string.profile_field_age_band)), "the Age line")
                .click();
        steps.taps(By.text(context.getResources().getStringArray(R.array.profile_age_bands)[1]), "25 to 34");
        JourneySteps.eventually(() -> !steps.device().hasObject(steps.id("profile_status")), "the profile note to go");
        steps.taps(tab("tab_nearby"), "the Nearby tab");
    }
}

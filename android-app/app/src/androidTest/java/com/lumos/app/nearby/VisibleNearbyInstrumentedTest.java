/*
 * Lumos - android-app/app / Visible Nearby's buttons, tapped on a real screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-001, SRS-NBY-002, SRS-NBY-003, SRS-NBY-017, SRS-PRO-010
 * ADRs: ADR-002
 * Threading: any
 * Notes: The Nearby panel over a real VisibleNearbyController and a real
 * sealed store (Room, software KEK), with the radio scripted so the test
 * judges the screen and the controller's orders to it: "For an hour" starts
 * it and shows the end time and the indicator; "Turn off" and the one-action
 * stop both end it at once. The CI emulator is API 30, where advertising
 * needs no runtime permission, so no prompt interrupts the taps.
 */

package com.lumos.app.nearby;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;
import com.lumos.app.R;
import com.lumos.app.ble.BleAdvertiser;
import com.lumos.app.data.DataKeyHierarchy;
import com.lumos.app.keystore.SoftwareKekStore;
import com.lumos.app.onboarding.DiscoveryVisibility;
import com.lumos.app.onboarding.LegalDocument;
import com.lumos.app.onboarding.LegalDocumentActivity;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.room.LumosRoomDatabase;
import com.lumos.app.store.room.RoomSqlDatabase;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Visible Nearby on the Nearby screen. */
@RunWith(AndroidJUnit4.class)
public final class VisibleNearbyInstrumentedTest {

    /** A radio that records what it was told. */
    private static final class ScriptedAdvertiser implements BleAdvertiser {
        volatile boolean running;

        @Override
        public void startHint(final byte[] serviceData, final byte[] scanResponse, final Listener listener) {
            running = true;
        }

        @Override
        public void startDegraded(final Listener listener) {
            running = true;
        }

        @Override
        public void stop() {
            running = false;
        }
    }

    /** A host with a real Visible Nearby controller. */
    private static final class Host implements NearbyHost {
        private final VisibleNearbyController controller;
        private final boolean profileShowable;

        Host(final VisibleNearbyController controller, final boolean profileShowable) {
            this.controller = controller;
            this.profileShowable = profileShowable;
        }

        @Override
        public void checkProfileShowable(final java.util.function.Consumer<Boolean> answer) {
            answer.accept(profileShowable);
        }

        @Override
        public boolean entryAllowed() {
            return true;
        }

        @Override
        public FeedState currentState() {
            return FeedState.notYet();
        }

        @Override
        public boolean advertisingActive() {
            return controller.advertising();
        }

        @Override
        public void hideCard(final String peerKey) {
            // No cards in this test.
        }

        @Override
        public void stopNearby() {
            controller.turnOff();
        }

        @Override
        public VisibleNearbyController visibleNearby() {
            return controller;
        }
    }

    private final Context context = ApplicationProvider.getApplicationContext();
    private final ScriptedAdvertiser radio = new ScriptedAdvertiser();
    private final ExecutorService storage = Executors.newSingleThreadExecutor();
    private LumosRoomDatabase room;
    private VisibleNearbyController controller;

    @Before
    public void open() throws Exception {
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        room = LumosRoomDatabase.open(context);
        final LocalStore store = LocalStore.open(
                RoomSqlDatabase.wrapping(room),
                DataKeyHierarchy.create(SoftwareKekStore.create()).deriveKey(DataKeyHierarchy.DataDomain.DATABASE),
                () -> Long.MAX_VALUE,
                System::currentTimeMillis);
        // The store is touched only on this single-thread executor, as in the
        // app: Room refuses the main thread, which is where the taps land.
        controller = new VisibleNearbyController(
                new DiscoveryVisibility(store), radio, System::currentTimeMillis, failure -> {}, storage);
        controller.load();
        NearbyActivity.setHost(new Host(controller, true));
    }

    @After
    public void close() throws InterruptedException {
        NearbyActivity.setHost(null);
        storage.shutdown();
        storage.awaitTermination(5, TimeUnit.SECONDS);
        room.close();
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
    }

    private static String text(final ActivityScenario<NearbyActivity> scenario, final int id) {
        final AtomicReference<String> out = new AtomicReference<>();
        scenario.onActivity(
                a -> out.set(((TextView) a.findViewById(id)).getText().toString()));
        return out.get();
    }

    private static boolean shown(final ActivityScenario<NearbyActivity> scenario, final int id) {
        final AtomicReference<Boolean> out = new AtomicReference<>();
        scenario.onActivity(a -> out.set(a.findViewById(id).getVisibility() == View.VISIBLE));
        return out.get();
    }

    @Test
    public void forAnHourTurnsItOnWithItsEndAndTheOneStopTurnsItOffAtOnce() {
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            assertTrue("the section shows", shown(scenario, R.id.visible_nearby_section));
            assertEquals(context.getString(R.string.visibility_off_body), text(scenario, R.id.vn_status));
            assertFalse("off until chosen", radio.running);
            assertFalse(shown(scenario, R.id.visibility_indicator));

            scenario.onActivity(a -> a.findViewById(R.id.vn_hour).performClick());
            assertTrue("the tap starts the radio", radio.running);
            final String until = context.getString(R.string.visible_nearby_indicator_until, "");
            assertTrue("the end time shows", text(scenario, R.id.vn_status).startsWith(until.trim()));
            assertTrue("the indicator shows while advertising", shown(scenario, R.id.visibility_indicator));
            assertTrue("one way to stop, beside the indicator", shown(scenario, R.id.stop_nearby));
            assertFalse("no second way on while on", shown(scenario, R.id.vn_hour));

            scenario.onActivity(a -> a.findViewById(R.id.stop_nearby).performClick());
            assertFalse("the one-action stop ends it at once (SRS-NBY-017)", radio.running);
            assertEquals(context.getString(R.string.visibility_off_body), text(scenario, R.id.vn_status));
            assertFalse(shown(scenario, R.id.visibility_indicator));
            assertFalse("nothing to stop: no dead button", shown(scenario, R.id.stop_nearby));
        }
    }

    @Test
    public void anotherLumosScreenKeepsThePersonVisibleAndLeavingLumosPausesIt() throws Exception {
        // Found 2027-01-02: opening any other Lumos screen (a chat, a document)
        // paused the radio, so the person went invisible while still in the app.
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            scenario.onActivity(a -> a.findViewById(R.id.vn_hour).performClick());
            assertTrue(radio.running);
            try (ActivityScenario<LegalDocumentActivity> reading =
                    ActivityScenario.launch(LegalDocumentActivity.intent(context, LegalDocument.PRIVACY_NOTICE))) {
                Thread.sleep(AppOnScreen.GRACE.toMillis() * 3);
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                assertTrue("reading the privacy notice in Lumos: still visible", radio.running);
            }
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressHome();
            final long until = System.currentTimeMillis() + AppOnScreen.GRACE.toMillis() * 10;
            while (radio.running && System.currentTimeMillis() < until) {
                Thread.sleep(AppOnScreen.GRACE.toMillis() / 4);
            }
            assertFalse("Lumos left the screen: the radio pauses", radio.running);
            assertTrue("a pause, not an end: Visible Nearby stays on", controller.visible());
        }
    }

    @Test
    public void anIncompleteProfileCannotBecomeVisibleAndTheScreenSaysWhy() {
        NearbyActivity.setHost(new Host(controller, false));
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            scenario.onActivity(a -> a.findViewById(R.id.vn_hour).performClick());
            assertFalse("no radio for a profile nobody could be shown (SRS-PRO-010)", radio.running);
            assertFalse(shown(scenario, R.id.visibility_indicator));
            assertTrue("and the screen says what to do", shown(scenario, R.id.vn_problem));
            assertEquals(context.getString(R.string.visible_nearby_profile_needed), text(scenario, R.id.vn_problem));
        }
    }
}

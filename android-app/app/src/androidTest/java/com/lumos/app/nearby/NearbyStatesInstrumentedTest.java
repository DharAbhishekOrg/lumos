/*
 * Lumos - android-app/app / The state matrix, demonstrated on a real screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-NBY-009, SRS-NBY-003, SRS-NBY-010, SRS-NBY-012, SRS-NBY-014, SRS-NBY-015, SRS-NFR-PERF-009, SRS-ONB-001
 * ADRs: ADR-002, ADR-011
 * Threading: test-only
 * Notes: The WP-03 closeout Sec. 6.3 exit-evidence item, closed where it
 * said it would be: "UI states for permission/adapter-off matrix
 * demonstrated". A scripted host drives the real activity on the emulator
 * through every FeedState kind and the test reads what a person would see -
 * the right message for each radio situation, skeleton copy instead of a
 * spinner for empty, the list only for cards, and the SRS-NBY-003 indicator
 * only while advertising is actually active. The AT-001 half is the
 * entry-gate test: a host whose onboarding gate answers no (or no host at
 * all, the fresh-install shape) means the activity finishes before
 * inflating anything.
 */

package com.lumos.app.nearby;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.TextView;
// Lifecycle.State is ActivityScenario.getState()'s return type - it arrives
// as part of the declared androidx.test:core API surface, not as a
// dependency of its own.
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.lumos.app.R;
import com.lumos.app.ble.BlePermissions;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.profile.ProfileField;
import com.lumos.protocol.LumosConstants;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Drives NearbyActivity through the SRS-NBY-010 matrix. */
@RunWith(AndroidJUnit4.class)
public final class NearbyStatesInstrumentedTest {

    /** A host the test scripts; every answer is a field. */
    private static final class ScriptedHost implements NearbyHost {
        private boolean allowed = true;
        private boolean advertising;
        private FeedState state = FeedState.scanningEmpty();
        private int stops;
        private final java.util.List<String> hidden = new java.util.ArrayList<>();
        private ConsentDesk.Snapshot consent = ConsentDesk.Snapshot.EMPTY;
        private final java.util.List<String> interested = new java.util.ArrayList<>();
        private final java.util.List<String> declined = new java.util.ArrayList<>();

        @Override
        public ConsentDesk.Snapshot consent() {
            return consent;
        }

        @Override
        public void interested(final String peerKey) {
            interested.add(peerKey);
        }

        @Override
        public void notNow(final String peerKey) {
            declined.add(peerKey);
        }

        @Override
        public boolean entryAllowed() {
            return allowed;
        }

        @Override
        public FeedState currentState() {
            return state;
        }

        @Override
        public boolean advertisingActive() {
            return advertising;
        }

        @Override
        public void hideCard(final String peerKey) {
            // Recorded, and the card leaves the feed: nothing is sent anywhere.
            hidden.add(peerKey);
            if (state.kind() == FeedState.Kind.CARDS) {
                final java.util.List<PresenceTable.Card> left = new java.util.ArrayList<>(state.cards());
                left.removeIf(card -> card.peerKey().equals(peerKey));
                state = FeedState.cards(left);
            }
        }

        @Override
        public void stopNearby() {
            stops++;
            advertising = false;
        }
    }

    @After
    public void clearHost() {
        NearbyActivity.setHost(null);
    }

    @Test
    public void everyRadioSituationShowsItsOwnSentenceAndEmptyIsASentenceNotASpinner() {
        final ScriptedHost script = new ScriptedHost();
        NearbyActivity.setHost(script);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            final int[][] expectations = {
                {FeedState.Kind.RADIO_OFF.ordinal(), R.string.nearby_state_radio_off},
                {FeedState.Kind.PERMISSION_NEEDED.ordinal(), R.string.nearby_state_permission_needed},
                {FeedState.Kind.RADIO_UNAVAILABLE.ordinal(), R.string.nearby_state_radio_unavailable},
                {FeedState.Kind.RADIO_BUSY.ordinal(), R.string.nearby_state_radio_busy},
                {FeedState.Kind.SCANNING_EMPTY.ordinal(), R.string.nearby_state_empty},
            };
            for (final int[] expectation : expectations) {
                scenario.onActivity(activity -> {
                    script.state = stateOf(expectation[0]);
                    activity.render();
                    final TextView message = activity.findViewById(R.id.state_message);
                    assertEquals(View.VISIBLE, message.getVisibility());
                    assertEquals(
                            activity.getString(expectation[1]),
                            message.getText().toString());
                    assertEquals(
                            "the list never shows beside a state message",
                            View.GONE,
                            activity.findViewById(R.id.nearby_list).getVisibility());
                });
            }
        }
    }

    @Test
    public void theIndicatorShowsOnlyWhileAdvertisingAndStopIsOneAction() {
        final ScriptedHost script = new ScriptedHost();
        script.advertising = true;
        NearbyActivity.setHost(script);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            scenario.onActivity(activity -> {
                assertEquals(
                        "advertising on means the indicator is shown (SRS-NBY-003)",
                        View.VISIBLE,
                        activity.findViewById(R.id.visibility_indicator).getVisibility());
                assertEquals(
                        "while advertising the one-action stop is there (SRS-NBY-017)",
                        View.VISIBLE,
                        activity.findViewById(R.id.stop_nearby).getVisibility());
                activity.findViewById(R.id.stop_nearby).performClick();
                assertEquals("one tap, one stop (SRS-NBY-017)", 1, script.stops);
                assertEquals(
                        "stopped means the indicator is gone",
                        View.GONE,
                        activity.findViewById(R.id.visibility_indicator).getVisibility());
                assertEquals(
                        "with nothing running there is nothing to stop: no dead button",
                        View.GONE,
                        activity.findViewById(R.id.stop_nearby).getVisibility());
            });
        }
    }

    private static final long NOW = 1_755_561_600_000L;

    /** Cards for real, authenticated synthetic peers. */
    private static java.util.List<PresenceTable.Card> cards(final int count) throws Exception {
        final DevicePeers peers = new DevicePeers();
        final PresenceTable table = new PresenceTable();
        for (int i = 0; i < count; i++) {
            peers.authenticate(table, i, NOW + i);
        }
        return table.cards();
    }

    /** Lays the list out now, on the main thread, as the next frame would. */
    private static void layOut(final RecyclerView list) {
        list.measure(
                View.MeasureSpec.makeMeasureSpec(Math.max(list.getWidth(), 1080), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.max(list.getHeight(), 1600), View.MeasureSpec.EXACTLY));
        list.layout(
                list.getLeft(),
                list.getTop(),
                list.getLeft() + list.getMeasuredWidth(),
                list.getTop() + list.getMeasuredHeight());
    }

    @Test
    public void hidingACardTakesItAwayAndTellsNobody() throws Exception {
        // SRS-NBY-012, black-box: the person taps Hide on a card and it is
        // gone; the host records the key locally and nothing is sent.
        final ScriptedHost script = new ScriptedHost();
        script.state = FeedState.cards(cards(3));
        NearbyActivity.setHost(script);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            scenario.onActivity(activity -> {
                activity.render();
                final RecyclerView list = activity.findViewById(R.id.nearby_list);
                layOut(list);
                assertEquals(3, list.getAdapter().getItemCount());
                final String first = script.state.cards().get(0).peerKey();
                list.getChildAt(0).findViewById(R.id.card_hide).performClick();
                assertEquals(java.util.List.of(first), script.hidden);
                activity.render();
                assertEquals("the hidden card is gone", 2, list.getAdapter().getItemCount());
                for (final PresenceTable.Card left : script.state.cards()) {
                    assertTrue(!left.peerKey().equals(first));
                }
            });
        }
    }

    @Test
    public void interestedGoesFromTheCardAndARequestShowsOnlyWhatTheAskerChose() throws Exception {
        // SRS-MAT-001: a request is sent from a card that is on screen now,
        // and the card then says how it is doing. SRS-NBY-009 / SRS-MAT-002:
        // a waiting request shows the asker's own preview and nothing else;
        // Not now (SRS-MAT-004) is a local act.
        final ScriptedHost script = new ScriptedHost();
        final java.util.List<PresenceTable.Card> two = cards(2);
        script.state = FeedState.cards(two);
        NearbyActivity.setHost(script);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            scenario.onActivity(activity -> {
                activity.render();
                final RecyclerView list = activity.findViewById(R.id.nearby_list);
                layOut(list);
                final View first = list.getChildAt(0);
                assertEquals(
                        View.VISIBLE, first.findViewById(R.id.card_interested).getVisibility());
                assertEquals(View.GONE, first.findViewById(R.id.card_status).getVisibility());
                first.findViewById(R.id.card_interested).performClick();
                assertEquals(java.util.List.of(two.get(0).peerKey()), script.interested);

                script.consent = new ConsentDesk.Snapshot(
                        java.util.Map.of(two.get(0).peerKey(), ConsentDesk.Sent.DELIVERED), java.util.List.of(), null);
                activity.render();
                layOut(list);
                final View sent = list.getChildAt(0);
                assertEquals(
                        activity.getString(R.string.nearby_sent_delivered),
                        ((TextView) sent.findViewById(R.id.card_status))
                                .getText()
                                .toString());
                assertEquals(
                        "one request per person",
                        View.GONE,
                        sent.findViewById(R.id.card_interested).getVisibility());

                final java.util.Map<ProfileField, String> preview = new java.util.LinkedHashMap<>();
                preview.put(ProfileField.ALIAS, "Asha");
                preview.put(ProfileField.AGE_BAND, "25–34");
                preview.put(ProfileField.PRONOUNS, "she/her");
                script.consent = new ConsentDesk.Snapshot(
                        java.util.Map.of(),
                        java.util.List.of(new ConsentDesk.Incoming(two.get(1).peerKey(), preview, NOW)),
                        null);
                activity.render();
                final android.widget.LinearLayout requests = activity.findViewById(R.id.nearby_requests);
                assertEquals(View.VISIBLE, requests.getVisibility());
                assertEquals(1, requests.getChildCount());
                assertEquals(
                        "Asha, 25–34\n" + activity.getString(R.string.profile_field_pronouns) + ": she/her",
                        ((TextView) requests.getChildAt(0).findViewById(R.id.request_lines))
                                .getText()
                                .toString());
                requests.getChildAt(0).findViewById(R.id.request_no).performClick();
                assertEquals(java.util.List.of(two.get(1).peerKey()), script.declined);
                requests.getChildAt(0).findViewById(R.id.request_yes).performClick();
                assertEquals(two.get(1).peerKey(), script.interested.get(script.interested.size() - 1));
            });
        }
    }

    @Test
    public void aHundredPlusPeersNeverStallTheScreen() throws Exception {
        // SRS-NBY-015 / SRS-NFR-PERF-009: 110 authenticated peers, 100 feed
        // updates in a changing order, each drawn and laid out on the main
        // thread inside the 100 ms stall budget.
        final java.util.List<PresenceTable.Card> all = cards(LumosConstants.NEARBY_SYNTHETIC_LOAD_TARGET_DEFAULT + 10);
        final ScriptedHost script = new ScriptedHost();
        NearbyActivity.setHost(script);
        final long[] worst = new long[1];
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            for (int update = 0; update < 100; update++) {
                final java.util.List<PresenceTable.Card> shown = new java.util.ArrayList<>(all);
                java.util.Collections.rotate(shown, update);
                scenario.onActivity(activity -> {
                    script.state = FeedState.cards(shown);
                    final long start = android.os.SystemClock.uptimeMillis();
                    activity.render();
                    layOut(activity.findViewById(R.id.nearby_list));
                    worst[0] = Math.max(worst[0], android.os.SystemClock.uptimeMillis() - start);
                    assertEquals(
                            all.size(),
                            ((RecyclerView) activity.findViewById(R.id.nearby_list))
                                    .getAdapter()
                                    .getItemCount());
                });
            }
        }
        assertTrue("the slowest update took " + worst[0] + " ms; the budget is 100 ms", worst[0] < 100);
    }

    @Test
    public void aGateThatSaysNoMeansTheScreenNeverInflates() {
        final ScriptedHost script = new ScriptedHost();
        script.allowed = false;
        NearbyActivity.setHost(script);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            assertEquals(
                    "SRS-ONB-001: no product surface before consent", Lifecycle.State.DESTROYED, scenario.getState());
        }
    }

    @Test
    public void noHostAtAllIsTheFreshInstallShapeAndAlsoRefuses() {
        NearbyActivity.setHost(null);
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            assertEquals(Lifecycle.State.DESTROYED, scenario.getState());
        }
    }

    private static FeedState stateOf(final int ordinal) {
        final FeedState.Kind kind = FeedState.Kind.values()[ordinal];
        switch (kind) {
            case RADIO_OFF:
                return FeedState.of(BlePermissions.ScanFailure.ADAPTER_UNAVAILABLE);
            case PERMISSION_NEEDED:
                return FeedState.of(BlePermissions.ScanFailure.PERMISSION_MISSING);
            case RADIO_UNAVAILABLE:
                return FeedState.of(BlePermissions.ScanFailure.INTERNAL_ERROR);
            case RADIO_BUSY:
                return FeedState.of(BlePermissions.ScanFailure.SCANNING_TOO_FREQUENTLY);
            default:
                return FeedState.scanningEmpty();
        }
    }
}

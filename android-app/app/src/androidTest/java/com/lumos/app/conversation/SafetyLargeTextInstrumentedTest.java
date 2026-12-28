/*
 * Lumos - android-app/app / The safety sheets at the largest text size: nothing cut off.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-A11Y-003, SRS-IDN-005, TRS-UX-005
 * ADRs: ADR-005, ADR-019
 * Threading: test (sheet work on the main thread)
 * Notes: WP-06 S11d2b. The person's text-size setting at 200% (Android's
 * largest) is applied to the sheets' own context, so the whole sheet is
 * inflated and sized as it would be for that person. The safety number's
 * every group still fits its column and the six emoji fit their line; the
 * safety-number actions and the safety-code tabs show their whole words (no
 * ellipsis); the shown code stays a square within the screen's width.
 */

package com.lumos.app.conversation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.lumos.app.R;
import com.lumos.app.chat.SafetyCodes;
import com.lumos.app.nearby.NearbyActivity;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SafetyLargeTextInstrumentedTest {

    /** A host that lets the screen open; nothing nearby. */
    private static final class OpenHost implements com.lumos.app.nearby.NearbyHost {
        @Override
        public boolean entryAllowed() {
            return true;
        }

        @Override
        public com.lumos.app.nearby.FeedState currentState() {
            return com.lumos.app.nearby.FeedState.scanningEmpty();
        }

        @Override
        public boolean advertisingActive() {
            return false;
        }

        @Override
        public void hideCard(final String peerKey) {
            // Not used here.
        }

        @Override
        public void stopNearby() {
            // Not used here.
        }
    }

    @org.junit.Before
    public void host() {
        NearbyActivity.setHost(new OpenHost());
    }

    @org.junit.After
    public void clearHost() {
        NearbyActivity.setHost(null);
    }

    /** Android's largest text-size setting. */
    private static final float LARGEST = 2.0f;

    private static byte[] filled(final int b) {
        final byte[] key = new byte[SafetyNumber.KEY_LEN];
        Arrays.fill(key, (byte) b);
        return key;
    }

    /** The activity's context with the text size at its largest. */
    private static Context largest(final Context activity) {
        final Configuration big = new Configuration(activity.getResources().getConfiguration());
        big.fontScale = LARGEST;
        final ContextThemeWrapper themed = new ContextThemeWrapper(activity, activity.getTheme());
        themed.applyOverrideConfiguration(big);
        return themed;
    }

    private static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 50 && !condition.getAsBoolean(); i++) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            Thread.sleep(100);
        }
        assertTrue("condition not met in time", condition.getAsBoolean());
    }

    private static void assertWhole(final String what, final TextView t) {
        final Layout layout = t.getLayout();
        assertTrue(what + " is laid out", layout != null);
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals(what + " shows its whole words", 0, layout.getEllipsisCount(line));
        }
    }

    @Test
    public void theSafetyNumberAndItsActionsAreWholeAtTheLargestTextSize() throws Exception {
        final SafetyNumber number = SafetyNumber.derive(filled(0x11), filled(0xEE));
        try (ActivityScenario<NearbyActivity> sc = ActivityScenario.launch(NearbyActivity.class)) {
            final AtomicReference<SafetyNumberSheet> sheet = new AtomicReference<>();
            sc.onActivity(a -> sheet.set(SafetyNumberSheet.show(largest(a), "Aanya", number, true, tab -> {})));
            waitFor(() -> {
                final boolean[] laid = new boolean[1];
                sc.onActivity(a ->
                        laid[0] = sheet.get().sheet().findViewById(R.id.sn_rows).getWidth() > 0);
                return laid[0];
            });
            sc.onActivity(a -> {
                final android.app.Dialog d = sheet.get().sheet();
                assertEquals(LARGEST, d.getContext().getResources().getConfiguration().fontScale, 0.001f);
                final ViewGroup rows = d.findViewById(R.id.sn_rows);
                for (int r = 0; r < rows.getChildCount(); r++) {
                    final ViewGroup line = (ViewGroup) rows.getChildAt(r);
                    for (int g = 0; g < line.getChildCount(); g++) {
                        final TextView group = (TextView) line.getChildAt(g);
                        assertTrue(
                                "every group fits its column at the largest size",
                                group.getPaint().measureText(group.getText().toString()) <= group.getWidth());
                    }
                }
                final TextView emoji = d.findViewById(R.id.sn_emoji);
                assertTrue(
                        "the six emoji fit their line",
                        emoji.getPaint().measureText(emoji.getText().toString()) <= emoji.getWidth());
                assertEquals(View.VISIBLE, d.findViewById(R.id.sn_verified).getVisibility());
                assertWhole("Scan their code", d.findViewById(R.id.sn_scan_code));
                assertWhole("Show my code", d.findViewById(R.id.sn_show_code));
                d.dismiss();
            });
        }
    }

    @Test
    public void theSafetyCodeTabsAndCodeFitAtTheLargestTextSize() throws Exception {
        try (ActivityScenario<NearbyActivity> sc = ActivityScenario.launch(NearbyActivity.class)) {
            final AtomicReference<SafetyCodeSheet> sheet = new AtomicReference<>();
            final byte[] code = new byte[42];
            code[0] = 1;
            code[1] = 2;
            sc.onActivity(a -> {
                final SafetyCodeSheet s = new SafetyCodeSheet(
                        largest(a),
                        "Aanya",
                        new SafetyCodePresenter.Codes() {
                            @Override
                            public void make(final java.util.function.Consumer<Optional<SafetyCodes.Shown>> done) {
                                done.accept(Optional.of(
                                        new SafetyCodes.Shown(code, System.currentTimeMillis() + 180_000L)));
                            }

                            @Override
                            public void scan(
                                    final byte[] payload, final java.util.function.Consumer<SafetyCodes.Outcome> done) {
                                done.accept(SafetyCodes.Outcome.MISMATCH);
                            }
                        },
                        granted -> granted.accept(false),
                        () -> {});
                s.show(SafetyCodePresenter.Tab.SHOW, false);
                sheet.set(s);
            });
            waitFor(() -> {
                final boolean[] laid = new boolean[1];
                sc.onActivity(a -> laid[0] = sheet.get().view(R.id.sc_code).getWidth() > 0);
                return laid[0];
            });
            sc.onActivity(a -> {
                final SafetyCodeSheet s = sheet.get();
                assertWhole("the Show tab", s.view(R.id.sc_tab_show));
                assertWhole("the Scan tab", s.view(R.id.sc_tab_scan));
                final View image = s.view(R.id.sc_code);
                final int screen = a.getResources().getDisplayMetrics().widthPixels;
                assertTrue("the code is within the screen's width", image.getWidth() <= screen);
                assertEquals("the code is square", image.getWidth(), image.getHeight());
                s.dismiss();
            });
        }
    }
}

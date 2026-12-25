/*
 * Lumos - android-app/app / The "Scan their code" sheet on a real screen: the camera question, and saying no.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-ONB-004, SRS-ONB-005
 * ADRs: ADR-019
 * Threading: test (sheet work on the main thread)
 * Notes: WP-06 S11c2c. The emulator has no camera to point at a code, so the
 * reading itself is covered by QrImageTest (a padded camera frame read back
 * byte for byte) and ScanCodePresenterTest (every rule after the read). This
 * test opens the real sheet without the camera permission and checks what a
 * person sees: the camera is not opened and not asked for until the tap on
 * "Allow camera"; the tap asks for exactly the camera; a no turns the sheet
 * to "The camera is off for Lumos" with "Open Settings"; and the words and
 * the button lie wholly on screen. With Visible Nearby off, the camera is
 * not asked for at all.
 */

package com.lumos.app.nearby;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Instrumentation;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.view.View;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.lumos.app.R;
import com.lumos.app.ble.DiscoveryIdentity;
import com.lumos.app.ble.MeetByCode;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class ScanCodeSheetInstrumentedTest {

    private static final long WAIT_MILLIS = 10_000L;
    private static final long POLL_MILLIS = 100L;

    /** Visible Nearby is on. */
    private static final class OpenHost implements NearbyHost {
        @Override
        public boolean entryAllowed() {
            return true;
        }

        @Override
        public FeedState currentState() {
            return FeedState.scanningEmpty();
        }

        @Override
        public boolean advertisingActive() {
            return true;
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

    /** Remembers what it was asked for, and says no. */
    private static final class SaysNo implements NearbyPanel.PermissionAsker {
        volatile String[] asked;

        @Override
        public void ask(final String[] permissions, final Consumer<Boolean> granted) {
            asked = permissions.clone();
            granted.accept(false);
        }
    }

    @After
    public void clearHost() {
        NearbyActivity.setHost(null);
    }

    private static MeetByCode meetByCode() {
        final DiscoveryIdentity identity = new DiscoveryIdentity() {
            @Override
            public HelloExchange freshExchange() {
                throw new UnsupportedOperationException("no links here");
            }

            @Override
            public byte[] currentEid(final long nowMillis) {
                return new byte[Hello.EID_LEN];
            }
        };
        return new MeetByCode(identity, List.of(), Runnable::run, System::currentTimeMillis, new SecureRandom());
    }

    @Test
    public void theCameraIsAskedForOnlyOnTheTapAndANoPointsToSettings() throws Exception {
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Assume.assumeTrue(
                "the camera must not already be allowed",
                ContextCompat.checkSelfPermission(instrumentation.getTargetContext(), Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED);
        NearbyActivity.setHost(new OpenHost());
        final SaysNo asker = new SaysNo();
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            final AtomicReference<ScanCodeSheet> sheet = new AtomicReference<>();
            scenario.onActivity(activity -> {
                final ScanCodeSheet opened = new ScanCodeSheet(activity, meetByCode(), asker, true);
                opened.show();
                sheet.set(opened);
            });
            try {
                waitUntilStill(instrumentation, sheet.get(), R.id.scan_action);
                instrumentation.runOnMainSync(() -> {
                    assertNull("nothing is asked before the tap", asker.asked);
                    assertEquals(View.GONE, sheet.get().view(R.id.scan_frame).getVisibility());
                    assertEquals(
                            instrumentation.getTargetContext().getString(R.string.scan_code_camera_title),
                            text(sheet.get(), R.id.scan_state_title));
                    assertEquals(
                            instrumentation.getTargetContext().getString(R.string.scan_code_camera_allow),
                            text(sheet.get(), R.id.scan_action));
                    sheet.get().view(R.id.scan_action).performClick();
                });
                instrumentation.waitForIdleSync();
                instrumentation.runOnMainSync(() -> {
                    assertArrayEquals(
                            "the tap asks for exactly the camera",
                            new String[] {Manifest.permission.CAMERA},
                            asker.asked);
                    assertEquals(
                            instrumentation.getTargetContext().getString(R.string.scan_code_camera_off_title),
                            text(sheet.get(), R.id.scan_state_title));
                    assertEquals(
                            instrumentation.getTargetContext().getString(R.string.scan_code_open_settings),
                            text(sheet.get(), R.id.scan_action));
                    assertEquals(View.GONE, sheet.get().view(R.id.scan_frame).getVisibility());
                });
                final Rect onScreen = waitUntilStill(instrumentation, sheet.get(), R.id.scan_action);
                final Rect screen = new Rect(
                        0,
                        0,
                        instrumentation.getTargetContext().getResources().getDisplayMetrics().widthPixels,
                        instrumentation.getTargetContext().getResources().getDisplayMetrics().heightPixels);
                assertTrue("Open Settings lies wholly on screen", screen.contains(onScreen));
            } finally {
                instrumentation.runOnMainSync(() -> sheet.get().dismiss());
            }
        }
    }

    @Test
    public void withVisibleNearbyOffTheCameraIsNotAskedForAtAll() throws Exception {
        NearbyActivity.setHost(new OpenHost());
        final SaysNo asker = new SaysNo();
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            final AtomicReference<ScanCodeSheet> sheet = new AtomicReference<>();
            scenario.onActivity(activity -> {
                final ScanCodeSheet opened = new ScanCodeSheet(activity, meetByCode(), asker, false);
                opened.show();
                sheet.set(opened);
            });
            try {
                waitUntilStill(instrumentation, sheet.get(), R.id.scan_state_title);
                instrumentation.runOnMainSync(() -> {
                    assertEquals(
                            instrumentation.getTargetContext().getString(R.string.scan_code_not_visible_title),
                            text(sheet.get(), R.id.scan_state_title));
                    assertEquals(View.GONE, sheet.get().view(R.id.scan_action).getVisibility());
                    assertEquals(View.GONE, sheet.get().view(R.id.scan_frame).getVisibility());
                    assertNull(asker.asked);
                });
            } finally {
                instrumentation.runOnMainSync(() -> sheet.get().dismiss());
            }
        }
    }

    private static String text(final ScanCodeSheet sheet, final int id) {
        return ((TextView) sheet.view(id)).getText().toString();
    }

    /** Waits for a view to be shown and to stop moving (the sheet slides up); returns where it is on screen. */
    private static Rect waitUntilStill(final Instrumentation instrumentation, final ScanCodeSheet sheet, final int id)
            throws InterruptedException {
        final long until = System.currentTimeMillis() + WAIT_MILLIS;
        Rect last = null;
        while (System.currentTimeMillis() < until) {
            final AtomicReference<Rect> found = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> {
                final View view = sheet.view(id);
                if (view != null && view.isShown() && view.getWidth() > 0) {
                    final int[] at = new int[2];
                    view.getLocationOnScreen(at);
                    found.set(new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight()));
                }
            });
            if (found.get() != null && found.get().equals(last)) {
                return found.get();
            }
            last = found.get();
            Thread.sleep(POLL_MILLIS);
        }
        throw new AssertionError("the sheet never settled");
    }
}

/*
 * Lumos - android-app/app / A screenshot of every screen a person reaches, for design review.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-UX-003, SRS-UX-005, SRS-UX-007, TRS-TST-001
 * ADRs: -
 * Threading: test-only
 * Notes: Not an assertion of behaviour (the other instrumented tests do that):
 * this walks the real app the way a person does - the age gate, the
 * documents, one document open, the identity step, then the real setup into
 * the home tabs, each tab, a profile answer being edited, the bottom of the
 * profile - and saves a PNG of the whole screen at each stop, named in order,
 * under the app's own files folder (screens/). The "screens" workflow pulls
 * them off the emulator and uploads them, so every design change is judged
 * on a real rendering, not on code. It only runs when asked for by class
 * (the workflow passes -e class); the instrumented job skips it, because a
 * screenshot proves nothing by itself. The install's files and Keystore alias
 * are removed before, as in OnboardingActivityInstrumentedTest; nothing
 * personal is on any screen - the tour uses no names and no photos.
 */

package com.lumos.app.tour;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.lumos.app.AppBoot;
import com.lumos.app.LumosApplication;
import com.lumos.app.R;
import com.lumos.app.home.HomeActivity;
import com.lumos.app.nearby.NearbyActivity;
import com.lumos.app.onboarding.OnboardingActivity;
import com.lumos.app.store.room.LumosRoomDatabase;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.KeyStore;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Walks the app and saves a screenshot of each screen. */
@RunWith(AndroidJUnit4.class)
public final class ScreenTourInstrumentedTest {

    /** The runner argument that turns the tour on; the instrumented job leaves it off. */
    private static final String TOUR_ARGUMENT = "lumosTour";

    private final Context context = ApplicationProvider.getApplicationContext();
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private int shot;

    private void wipeInstall() throws Exception {
        AppBoot.keyRootFile(context).delete();
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        final KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(AppBoot.KEK_ALIAS)) {
            keyStore.deleteEntry(AppBoot.KEK_ALIAS);
        }
    }

    @Before
    public void onlyWhenAskedFor() throws Exception {
        Assume.assumeTrue(
                "the tour runs only from the screens workflow",
                "true".equals(InstrumentationRegistry.getArguments().getString(TOUR_ARGUMENT)));
        wipeInstall();
        // The workflow unlocks the emulator with key presses, which leaves it
        // in keyboard-navigation mode and draws focus highlights on every
        // screen; people use touch, so the tour does too.
        instrumentation.setInTouchMode(true);
        NearbyActivity.setHost(((LumosApplication) context).host());
        final File dir = screensDir();
        final File[] old = dir.listFiles();
        if (old != null) {
            for (final File f : old) {
                f.delete();
            }
        }
    }

    private File screensDir() {
        final File dir = new File(context.getExternalFilesDir(null), "screens");
        dir.mkdirs();
        return dir;
    }

    /** Lets the screen settle, then saves the whole display as the next numbered PNG. */
    private void snap(final String name) throws IOException {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(600);
        final Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
        if (screen == null) {
            return;
        }
        shot++;
        final File out =
                new File(screensDir(), String.format(java.util.Locale.ROOT, "android-%02d-%s.png", shot, name));
        try (OutputStream stream = new FileOutputStream(out)) {
            screen.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
    }

    private void back() {
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        instrumentation.waitForIdleSync();
    }

    /** True while the on-screen keyboard is up (so Back would close it, not the sheet). */
    private boolean keyboardShown() throws java.io.IOException {
        try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand("dumpsys input_method"))) {
            final java.io.ByteArrayOutputStream dump = new java.io.ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                dump.write(buffer, 0, read);
            }
            return dump.toString("UTF-8").contains("mInputShown=true");
        }
    }

    private static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + 20_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(100);
        }
    }

    private static String title(final ActivityScenario<OnboardingActivity> scenario) {
        final AtomicReference<String> text = new AtomicReference<>("");
        scenario.onActivity(a -> text.set(
                ((TextView) a.findViewById(R.id.onboarding_title)).getText().toString()));
        return text.get();
    }

    private void swipeUp() {
        instrumentation.getUiAutomation().executeShellCommand("input swipe 540 1800 540 500 300");
        SystemClock.sleep(800);
    }

    @Test
    public void tour() throws Exception {
        final Instrumentation.ActivityMonitor homeMonitor =
                instrumentation.addMonitor(HomeActivity.class.getName(), null, false);
        try (ActivityScenario<OnboardingActivity> scenario = ActivityScenario.launch(OnboardingActivity.class)) {
            final String ageTitle = context.getString(R.string.age_gate_title);
            waitFor(() -> ageTitle.equals(title(scenario)));
            snap("age-gate");
            scenario.onActivity(a -> ((DatePicker) a.findViewById(R.id.age_picker)).updateDate(1990, 0, 15));
            snap("age-chosen");
            scenario.onActivity(a -> a.findViewById(R.id.onboarding_action).performClick());
            snap("documents");
            for (final int doc : new int[] {R.id.doc_terms, R.id.doc_privacy}) {
                scenario.onActivity(a -> a.findViewById(doc).performClick());
                snap(doc == R.id.doc_terms ? "terms" : "privacy");
                swipeUp();
                snap(doc == R.id.doc_terms ? "terms-scrolled" : "privacy-scrolled");
                back();
            }
            // The longest document title (parity with the iPhone tour, 2026-12-18).
            scenario.onActivity(a -> a.findViewById(R.id.doc_radio).performClick());
            snap("radio-document");
            back();
            scenario.onActivity(a -> a.findViewById(R.id.onboarding_action).performClick());
            snap("identity");
            scenario.onActivity(a -> a.findViewById(R.id.onboarding_action).performClick());
            final Activity home = instrumentation.waitForMonitorWithTimeout(homeMonitor, 30_000);
            if (home == null) {
                throw new AssertionError("the home tabs did not open");
            }
            // Home opens behind the last onboarding step; wait until it is in
            // front with Nearby drawn, so shot 09 is never "Setting up your phone".
            waitFor(() -> {
                final boolean[] ready = new boolean[1];
                instrumentation.runOnMainSync(() -> {
                    final View title = home.findViewById(R.id.vn_title);
                    ready[0] = home.hasWindowFocus() && title != null && title.isShown();
                });
                return ready[0];
            });
            snap("nearby");
            for (final int tab : new int[] {R.id.tab_matches, R.id.tab_chats, R.id.tab_profile}) {
                instrumentation.runOnMainSync(
                        () -> ((BottomNavigationView) home.findViewById(R.id.home_tabs)).setSelectedItemId(tab));
                snap(tab == R.id.tab_matches ? "matches" : tab == R.id.tab_chats ? "chats" : "profile");
            }
            for (final int index : new int[] {0, 3, 4, 5}) {
                instrumentation.runOnMainSync(() -> {
                    final ViewGroup fields = home.findViewById(R.id.profile_fields);
                    if (index < fields.getChildCount()) {
                        fields.getChildAt(index)
                                .findViewById(R.id.profile_field_edit)
                                .performClick();
                    }
                });
                snap("profile-edit-" + index);
                // On a typed field the first Back only closes the keyboard.
                if (keyboardShown()) {
                    back();
                }
                back();
            }
            swipeUp();
            snap("profile-middle");
            swipeUp();
            snap("profile-bottom");
            home.finish();
            // Before the clean-up below: home opens only while the onboarding
            // host is set (SRS-ONB-001), so the large-text pass runs first.
            largeTextPass();
        } finally {
            instrumentation.removeMonitor(homeMonitor);
            NearbyActivity.setHost(null);
        }
    }

    /**
     * Owner report 2026-12-18 (text cut off): the tabs again at Android's
     * largest standard font scale, the twin of the iPhone tour's large-text
     * shots, so truncation shows in review. The scale is always put back.
     */
    private void largeTextPass() throws Exception {
        shell("settings put system font_scale 1.3");
        // A font change rebuilds activities asynchronously; let it settle, then
        // always act on whichever home screen is in front, never a stale handle.
        Thread.sleep(1500);
        context.startActivity(new android.content.Intent(context, HomeActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
        try {
            waitFor(() -> {
                final boolean[] ready = new boolean[1];
                instrumentation.runOnMainSync(() -> {
                    final Activity a = resumedHome();
                    final View title = a == null ? null : a.findViewById(R.id.vn_title);
                    ready[0] = a != null && a.hasWindowFocus() && title != null && title.isShown();
                });
                return ready[0];
            });
            snap("large-text-nearby");
            for (final int tab : new int[] {R.id.tab_matches, R.id.tab_chats, R.id.tab_profile}) {
                instrumentation.runOnMainSync(() -> {
                    final Activity a = resumedHome();
                    if (a != null) {
                        ((BottomNavigationView) a.findViewById(R.id.home_tabs)).setSelectedItemId(tab);
                    }
                });
                snap(
                        tab == R.id.tab_matches
                                ? "large-text-matches"
                                : tab == R.id.tab_chats ? "large-text-chats" : "large-text-profile");
            }
            swipeUp();
            snap("large-text-profile-middle");
        } finally {
            shell("settings put system font_scale 1.0");
            instrumentation.runOnMainSync(() -> {
                final Activity a = resumedHome();
                if (a != null) {
                    a.finish();
                }
            });
        }
    }

    /** The home screen currently in front, or null (main thread only). */
    private static Activity resumedHome() {
        for (final Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
            if (a instanceof HomeActivity) {
                return a;
            }
        }
        return null;
    }

    /** Runs a shell command as the test's UiAutomation and waits for it to finish. */
    private void shell(final String command) throws IOException {
        try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand(command))) {
            final byte[] drain = new byte[256];
            while (in.read(drain) > 0) {
                // drained, so the command has finished before the next step
            }
        }
    }
}

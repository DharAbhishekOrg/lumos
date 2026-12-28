/*
 * Lumos - android-app/app / The screens workflow's tour of a chat's safety screens, as PNGs for review.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-UX-005, SRS-IDN-005, SRS-NFR-A11Y-003
 * ADRs: ADR-005, ADR-019
 * Threading: test (activity work on the main thread)
 * Notes: WP-06 S11d2b. Runs only from the screens workflow (the lumosTour
 * argument), after ScreenTourInstrumentedTest, and adds its PNGs beside that
 * tour's. A scripted conversation with "Aanya" (no network, no real person)
 * walks the safety screens people will see: the chat header, the shield
 * menu, the safety number, "My code", the camera question, scanning, a
 * mismatch, Verified, and the header and safety number once Verified. The
 * camera permission is granted to the test app only for the scanning shot.
 */

package com.lumos.app.tour;

import android.Manifest;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.lumos.app.R;
import com.lumos.app.chat.ChatRecords;
import com.lumos.app.chat.SafetyCodes;
import com.lumos.app.conversation.ConversationActivity;
import com.lumos.app.conversation.ConversationSource;
import com.lumos.app.conversation.PeerSummary;
import com.lumos.app.conversation.TourHooks;
import com.lumos.app.relay.ConversationSafety;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.safety.SafetyNumber;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SafetyTourInstrumentedTest {

    private static final String TOUR_ARGUMENT = "lumosTour";
    private static final byte[] MATCH = new byte[16];

    private final Context context = ApplicationProvider.getApplicationContext();
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private int shot;

    /** Aanya's chat, scripted: a fixed safety number and code; the right code verifies. */
    private static final class Scripted implements ConversationSource {
        private static final byte[] CODE = code();
        private volatile boolean verified;

        private static byte[] code() {
            final byte[] c = new byte[42];
            for (int i = 0; i < c.length; i++) {
                c[i] = (byte) (i * 11 + 3);
            }
            c[0] = 1;
            c[1] = 2;
            return c;
        }

        private static byte[] key(final int b) {
            final byte[] k = new byte[SafetyNumber.KEY_LEN];
            Arrays.fill(k, (byte) b);
            return k;
        }

        @Override
        public boolean entryAllowed(final byte[] matchId) {
            return true;
        }

        @Override
        public PeerSummary peer(final byte[] matchId) {
            return new PeerSummary("Aanya", PeerSummary.Reach.REMOTE);
        }

        @Override
        public List<ChatRecords.Message> messages(final byte[] matchId) {
            return List.of();
        }

        @Override
        public boolean online() {
            return true;
        }

        @Override
        public ConversationSource.SendOutcome send(final byte[] matchId, final RemoteText.TextEvent event) {
            return ConversationSource.SendOutcome.QUEUED;
        }

        @Override
        public boolean deleteForMe(final byte[] messageId) {
            return true;
        }

        @Override
        public void markRead(final byte[] matchId) {
            // Nothing to record.
        }

        @Override
        public boolean end(final byte[] matchId, final ConversationSafety.Ending how) {
            return true;
        }

        @Override
        public Optional<SafetyNumber> safetyNumber(final byte[] matchId) {
            return Optional.of(SafetyNumber.derive(key(0x2A), key(0xC3)));
        }

        @Override
        public Optional<SafetyCodes.Shown> showSafetyCode(final byte[] matchId) {
            return Optional.of(new SafetyCodes.Shown(CODE, System.currentTimeMillis() + 161_000L));
        }

        @Override
        public SafetyCodes.Outcome scanSafetyCode(final byte[] matchId, final byte[] payload) {
            final boolean match = Arrays.equals(payload, CODE);
            verified = verified || match;
            return match ? SafetyCodes.Outcome.MATCH : SafetyCodes.Outcome.MISMATCH;
        }

        @Override
        public boolean verified(final byte[] matchId) {
            return verified;
        }
    }

    @Before
    public void onlyWhenAskedFor() {
        Assume.assumeTrue(
                "the tour runs only from the screens workflow",
                "true".equals(InstrumentationRegistry.getArguments().getString(TOUR_ARGUMENT)));
        instrumentation.setInTouchMode(true);
    }

    @After
    public void clear() {
        ConversationActivity.setSource(null);
    }

    private File screensDir() {
        final File dir = new File(context.getExternalFilesDir(null), "screens");
        dir.mkdirs();
        return dir;
    }

    /** Lets the screen settle, then saves the whole display as the next numbered PNG. */
    private void snap(final String name) throws IOException {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(700);
        final Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
        if (screen == null) {
            return;
        }
        shot++;
        final File out =
                new File(screensDir(), String.format(java.util.Locale.ROOT, "android-safety-%02d-%s.png", shot, name));
        try (OutputStream stream = new FileOutputStream(out)) {
            screen.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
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

    private static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + 20_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(100);
        }
    }

    @Test
    public void tourOfTheSafetyScreens() throws Exception {
        final Scripted source = new Scripted();
        ConversationActivity.setSource(source);
        try (ActivityScenario<ConversationActivity> sc =
                ActivityScenario.launch(ConversationActivity.intent(context, MATCH))) {
            waitFor(() -> {
                final boolean[] named = new boolean[1];
                sc.onActivity(a -> named[0] = "Aanya"
                        .contentEquals(((android.widget.TextView) a.findViewById(R.id.conversation_name)).getText()));
                return named[0];
            });
            snap("chat");
            sc.onActivity(a -> a.findViewById(R.id.conversation_safety).performClick());
            snap("shield-menu");
            sc.onActivity(a -> TourHooks.safetyMenuRow(a).performClick());
            waitFor(() -> {
                final boolean[] shown = new boolean[1];
                sc.onActivity(a -> shown[0] = TourHooks.numberSheetShown(a));
                return shown[0];
            });
            snap("safety-number");
            sc.onActivity(a -> TourHooks.numberSheetView(a, R.id.sn_show_code).performClick());
            waitFor(() -> {
                final boolean[] drawn = new boolean[1];
                sc.onActivity(a -> drawn[0] = TourHooks.codeDrawn(a));
                return drawn[0];
            });
            snap("my-code");
            sc.onActivity(a -> TourHooks.codeSheetView(a, R.id.sc_tab_scan).performClick());
            snap("camera-question");
            shell("pm grant " + context.getPackageName() + " " + Manifest.permission.CAMERA);
            sc.onActivity(a -> TourHooks.cameraAllowed(a));
            snap("scanning");
            sc.onActivity(a -> TourHooks.read(a, new byte[] {9, 9, 9}));
            waitFor(() -> {
                final boolean[] said = new boolean[1];
                sc.onActivity(a -> said[0] = TourHooks.mismatchShown(a));
                return said[0];
            });
            snap("mismatch");
            sc.onActivity(a -> {
                TourHooks.codeSheetView(a, R.id.sc_action).performClick();
                TourHooks.read(a, Scripted.CODE);
            });
            waitFor(() -> {
                final boolean[] verified = new boolean[1];
                sc.onActivity(a -> verified[0] = TourHooks.verifiedShown(a));
                return verified[0];
            });
            snap("verified");
            sc.onActivity(TourHooks::closeCodeSheet);
            snap("chat-verified");
            sc.onActivity(TourHooks::openSafetyNumber);
            waitFor(() -> {
                final boolean[] shown = new boolean[1];
                sc.onActivity(a -> shown[0] = TourHooks.numberSheetShown(a));
                return shown[0];
            });
            snap("safety-number-verified");
        }
        // The camera is not revoked here: revoking a permission kills the app's process, which
        // is this test's own ("Process crashed"). The tour's emulator is thrown away after the run.
    }
}

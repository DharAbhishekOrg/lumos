/*
 * Lumos - android-app/app / The safety code on a real screen: show yours, scan theirs, Verified in the header.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-A11Y-003, TRS-UX-005
 * ADRs: ADR-005, ADR-019
 * Threading: test (activity work on the main thread)
 * Notes: WP-06 S11d2b. A scripted conversation hands out a fixed 42-byte
 * code and answers a scan: that code matches, anything else does not. The
 * test opens the safety number, taps "Show my code" and reads the code card
 * as it draws itself (CI's ATD emulator gives black screenshots) with the
 * scanner's own QrImage; on the scan tab without the camera allowed it sees
 * the camera question and nothing asked yet. The emulator has no camera to
 * point at a code, so the read is handed to the sheet as the camera would:
 * the wrong code says "Safety numbers don't match" with Try again, the right
 * one says Verified and the header's name gains the Verified tick and words.
 */

package com.lumos.app.conversation;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.RGBLuminanceSource;
import com.lumos.app.R;
import com.lumos.app.chat.ChatRecords;
import com.lumos.app.chat.SafetyCodes;
import com.lumos.app.qr.QrImage;
import com.lumos.app.relay.ConversationSafety;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SafetyCodeInstrumentedTest {

    private static final byte[] MATCH = new byte[16];
    private static final long LIFE_MS = 180_000L;
    /** A 42-byte code, as the store would make. */
    private static final byte[] CODE = code();

    /** A fixed pair's safety number, as the store would derive it. */
    private static final SafetyNumber NUMBER = SafetyNumber.derive(filled(0x11), filled(0xEE));

    private static byte[] filled(final int b) {
        final byte[] key = new byte[SafetyNumber.KEY_LEN];
        Arrays.fill(key, (byte) b);
        return key;
    }

    private static byte[] code() {
        final byte[] c = new byte[42];
        for (int i = 0; i < c.length; i++) {
            c[i] = (byte) (i * 5 + 1);
        }
        c[0] = 1;
        c[1] = 2;
        return c;
    }

    /** A conversation with one match and its safety number. */
    private static final class Scripted implements ConversationSource {
        volatile boolean verified;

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
            return false;
        }

        @Override
        public SendOutcome send(final byte[] matchId, final RemoteText.TextEvent event) {
            return SendOutcome.QUEUED;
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
            return Optional.of(NUMBER);
        }

        @Override
        public Optional<SafetyCodes.Shown> showSafetyCode(final byte[] matchId) {
            return Optional.of(new SafetyCodes.Shown(CODE, System.currentTimeMillis() + LIFE_MS));
        }

        @Override
        public SafetyCodes.Outcome scanSafetyCode(final byte[] matchId, final byte[] payload) {
            final SafetyCodes.Outcome outcome =
                    java.util.Arrays.equals(payload, CODE) ? SafetyCodes.Outcome.MATCH : SafetyCodes.Outcome.MISMATCH;
            verified = verified || outcome == SafetyCodes.Outcome.MATCH;
            return outcome;
        }

        @Override
        public boolean verified(final byte[] matchId) {
            return verified;
        }
    }

    private static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 50 && !condition.getAsBoolean(); i++) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            Thread.sleep(100);
        }
        assertTrue("condition not met in time", condition.getAsBoolean());
    }

    @After
    public void clear() {
        ConversationActivity.setSource(null);
    }

    private static String text(final SafetyCodeSheet sheet, final int id) {
        return ((TextView) sheet.view(id)).getText().toString();
    }

    @Test
    public void showReadsBackScanAsksFirstAndAMatchMarksTheChatVerified() throws Exception {
        Assume.assumeTrue(
                "the camera must not already be allowed",
                ContextCompat.checkSelfPermission(
                                InstrumentationRegistry.getInstrumentation().getTargetContext(),
                                Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED);
        ConversationActivity.setSource(new Scripted());
        try (ActivityScenario<ConversationActivity> sc = ActivityScenario.launch(ConversationActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), MATCH))) {
            waitFor(() -> {
                final boolean[] named = new boolean[1];
                sc.onActivity(a -> named[0] =
                        "Aanya".contentEquals(((TextView) a.findViewById(R.id.conversation_name)).getText()));
                return named[0];
            });
            sc.onActivity(a -> {
                assertTrue("not Verified yet", !a.safety().verifiedShown());
                a.safety().showSafetyNumber();
            });
            waitFor(() -> {
                final boolean[] shown = new boolean[1];
                sc.onActivity(a -> shown[0] = a.safetyNumberSheet() != null);
                return shown[0];
            });
            sc.onActivity(a -> a.safetyNumberSheet()
                    .sheet()
                    .findViewById(R.id.sn_show_code)
                    .performClick());
            waitFor(() -> {
                final boolean[] drawn = new boolean[1];
                sc.onActivity(a -> {
                    final SafetyCodeSheet s = a.safety().codeSheet();
                    drawn[0] = s != null
                            && s.view(R.id.sc_card).getVisibility() == View.VISIBLE
                            && s.view(R.id.sc_card).getWidth() > 0
                            && ((android.widget.ImageView) s.view(R.id.sc_code)).getDrawable() != null;
                });
                return drawn[0];
            });
            sc.onActivity(a -> {
                final SafetyCodeSheet s = a.safety().codeSheet();
                final View card = s.view(R.id.sc_card);
                final Bitmap picture = Bitmap.createBitmap(card.getWidth(), card.getHeight(), Bitmap.Config.ARGB_8888);
                card.draw(new Canvas(picture));
                final int[] pixels = new int[picture.getWidth() * picture.getHeight()];
                picture.getPixels(pixels, 0, picture.getWidth(), 0, 0, picture.getWidth(), picture.getHeight());
                assertArrayEquals(
                        "a camera reads the code the store made",
                        CODE,
                        QrImage.read(new RGBLuminanceSource(picture.getWidth(), picture.getHeight(), pixels)));
                assertTrue(text(s, R.id.sc_status).startsWith("New code in "));
                assertTrue(text(s, R.id.sc_explainer).contains("Aanya"));

                s.view(R.id.sc_tab_scan).performClick();
                assertEquals(a.getString(R.string.scan_code_camera_title), text(s, R.id.sc_state_title));
                assertEquals(View.GONE, s.view(R.id.sc_frame).getVisibility());
                assertEquals(a.getString(R.string.scan_code_camera_allow), text(s, R.id.sc_action));
            });
            sc.onActivity(a -> {
                final SafetyCodeSheet s = a.safety().codeSheet();
                // As the camera would: the person allowed it, then a wrong code, then the right one.
                s.presenter().cameraAnswered(true);
                s.presenter().read(new byte[] {7, 7, 7});
            });
            waitFor(() -> {
                final boolean[] said = new boolean[1];
                sc.onActivity(a -> said[0] = a.getString(R.string.safety_code_mismatch_title)
                        .equals(text(a.safety().codeSheet(), R.id.sc_state_title)));
                return said[0];
            });
            sc.onActivity(a -> {
                final SafetyCodeSheet s = a.safety().codeSheet();
                assertEquals(a.getString(R.string.scan_code_try_again), text(s, R.id.sc_action));
                assertEquals(
                        "a mismatch keeps Close",
                        View.VISIBLE,
                        s.view(R.id.sc_close).getVisibility());
                assertTrue("never Verified by a mismatch", !a.safety().verifiedShown());
                s.view(R.id.sc_action).performClick();
                s.presenter().read(CODE);
            });
            waitFor(() -> {
                final boolean[] verified = new boolean[1];
                sc.onActivity(a -> verified[0] = a.safety().verifiedShown());
                return verified[0];
            });
            sc.onActivity(a -> {
                final SafetyCodeSheet s = a.safety().codeSheet();
                assertEquals(a.getString(R.string.safety_code_verified_title), text(s, R.id.sc_state_title));
                assertEquals(View.GONE, s.view(R.id.sc_frame).getVisibility());
                assertEquals(a.getString(R.string.show_code_done), text(s, R.id.sc_action));
                assertEquals(
                        "Verified has one way out",
                        View.GONE,
                        s.view(R.id.sc_close).getVisibility());
                final TextView name = a.findViewById(R.id.conversation_name);
                assertEquals("Aanya, Verified", String.valueOf(name.getContentDescription()));
                assertTrue("the tick is drawn", name.getCompoundDrawablesRelative()[2] != null);
                s.dismiss();
            });
        }
    }
}

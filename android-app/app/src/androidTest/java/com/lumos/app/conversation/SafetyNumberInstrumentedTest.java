/*
 * Lumos - android-app/app / The safety number on a real screen: opened from the chat's safety sheet.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, SRS-MAT-008, SRS-NFR-A11Y-003, TRS-UX-005
 * ADRs: ADR-005
 * Threading: test (activity work on the main thread)
 * Notes: WP-06 S11d1. A scripted conversation hands the screen a fixed
 * pair's safety number. The test opens the shield, checks "Safety number"
 * is offered first as a 64dp row, opens it, and checks what a person sees:
 * the six emoji, the explainer naming the match, four rows of three groups
 * that read back as the sixty digits, every group drawn within its column
 * and on screen, one spoken sentence for a screen reader, and Done closing
 * the sheet.
 */

package com.lumos.app.conversation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.lumos.app.R;
import com.lumos.app.chat.ChatRecords;
import com.lumos.app.relay.ConversationSafety;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SafetyNumberInstrumentedTest {

    private static final byte[] MATCH = new byte[16];

    /** A fixed pair's safety number, as the store would derive it. */
    private static final SafetyNumber NUMBER = SafetyNumber.derive(filled(0x11), filled(0xEE));

    private static byte[] filled(final int b) {
        final byte[] key = new byte[SafetyNumber.KEY_LEN];
        Arrays.fill(key, (byte) b);
        return key;
    }

    /** A conversation with one match and its safety number. */
    private static final class Scripted implements ConversationSource {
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

    @Test
    public void theSafetyNumberOpensFromTheSafetySheetWholeOnScreenAndReadAsOne() throws Exception {
        final Scripted s = new Scripted();
        ConversationActivity.setSource(s);
        try (ActivityScenario<ConversationActivity> sc = ActivityScenario.launch(ConversationActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), MATCH))) {
            waitFor(() -> {
                final boolean[] named = new boolean[1];
                sc.onActivity(a -> named[0] =
                        "Aanya".contentEquals(((TextView) a.findViewById(R.id.conversation_name)).getText()));
                return named[0];
            });
            sc.onActivity(a -> {
                a.findViewById(R.id.conversation_safety).performClick();
                final SafetySheet sheet = a.safetySheet();
                final View row = sheet.sheet().findViewById(R.id.safety_number);
                assertEquals("the safety number is offered first", View.VISIBLE, row.getVisibility());
                assertTrue(
                        "a 64dp row",
                        row.getMinimumHeight()
                                >= Math.round(64 * a.getResources().getDisplayMetrics().density));
                row.performClick();
                assertFalse("the sheet gives way to the number", sheet.sheet().isShowing());
            });
            waitFor(() -> {
                final boolean[] shown = new boolean[1];
                sc.onActivity(a -> shown[0] = a.safetyNumberSheet() != null
                        && a.safetyNumberSheet().sheet().isShowing());
                return shown[0];
            });
            waitFor(() -> {
                final boolean[] laidOut = new boolean[1];
                sc.onActivity(a -> laidOut[0] =
                        a.safetyNumberSheet().sheet().findViewById(R.id.sn_rows).getWidth() > 0);
                return laidOut[0];
            });
            sc.onActivity(a -> {
                final android.app.Dialog d = a.safetyNumberSheet().sheet();
                assertEquals(
                        String.join(" ", NUMBER.emoji()),
                        ((TextView) d.findViewById(R.id.sn_emoji)).getText().toString());
                assertTrue(((TextView) d.findViewById(R.id.sn_explainer))
                        .getText()
                        .toString()
                        .contains("Aanya"));
                final android.view.ViewGroup rows = d.findViewById(R.id.sn_rows);
                assertEquals("four rows", 4, rows.getChildCount());
                final StringBuilder read = new StringBuilder();
                final int screen = a.getResources().getDisplayMetrics().widthPixels;
                for (int r = 0; r < rows.getChildCount(); r++) {
                    final android.view.ViewGroup line = (android.view.ViewGroup) rows.getChildAt(r);
                    assertEquals("three groups a row", 3, line.getChildCount());
                    for (int g = 0; g < line.getChildCount(); g++) {
                        final TextView group = (TextView) line.getChildAt(g);
                        read.append(group.getText());
                        assertTrue(
                                "every group fits its column",
                                group.getPaint().measureText(group.getText().toString()) <= group.getWidth());
                        final int[] at = new int[2];
                        group.getLocationOnScreen(at);
                        assertTrue("every group is on screen", at[0] >= 0 && at[0] + group.getWidth() <= screen);
                    }
                }
                assertEquals("the rows read as the number", NUMBER.digits(), read.toString());
                final CharSequence spoken = d.findViewById(R.id.sn_card).getContentDescription();
                assertTrue(
                        "a screen reader hears the number in order",
                        spoken.toString()
                                .startsWith("Safety number. " + NUMBER.groups().get(0) + ", "));
                d.findViewById(R.id.sn_done).performClick();
                assertFalse("Done closes it", d.isShowing());
            });
        }
    }
}

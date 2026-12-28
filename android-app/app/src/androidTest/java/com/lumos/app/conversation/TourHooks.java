/*
 * Lumos - android-app/app / Test-only reach into the conversation's safety screens, for the screens tour.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-UX-005
 * ADRs: ADR-005
 * Threading: main (called from ActivityScenario.onActivity)
 * Notes: WP-06 S11d2b. Lives in the instrumented-test source set, in the
 * conversation package, so the tour can drive the sheets the way a person
 * does without the app exposing anything: it is never part of the app.
 */

package com.lumos.app.conversation;

import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import com.lumos.app.R;

/** Static helpers for SafetyTourInstrumentedTest. */
public final class TourHooks {

    private TourHooks() {}

    /**
     * @param a the conversation screen
     * @return the "Safety number" row of the open shield menu
     */
    public static View safetyMenuRow(final ConversationActivity a) {
        return a.safetySheet().sheet().findViewById(R.id.safety_number);
    }

    /**
     * @param a the conversation screen
     * @return whether a safety-number sheet is showing
     */
    public static boolean numberSheetShown(final ConversationActivity a) {
        return a.safetyNumberSheet() != null && a.safetyNumberSheet().sheet().isShowing();
    }

    /**
     * @param a the conversation screen
     * @param id a view id in the safety-number sheet
     * @return that view
     */
    public static View numberSheetView(final ConversationActivity a, final int id) {
        return a.safetyNumberSheet().sheet().findViewById(id);
    }

    /**
     * @param a the conversation screen
     * @return whether the safety-code sheet has drawn a code
     */
    public static boolean codeDrawn(final ConversationActivity a) {
        final SafetyCodeSheet s = a.safety().codeSheet();
        return s != null && ((ImageView) s.view(R.id.sc_code)).getDrawable() != null;
    }

    /**
     * @param a the conversation screen
     * @param id a view id in the safety-code sheet
     * @return that view
     */
    public static View codeSheetView(final ConversationActivity a, final int id) {
        return a.safety().codeSheet().view(id);
    }

    /** @param a the conversation screen, whose code sheet is told the camera was allowed */
    public static void cameraAllowed(final ConversationActivity a) {
        a.safety().codeSheet().presenter().cameraAnswered(true);
    }

    /**
     * Hands the code sheet a read code, as the camera would.
     *
     * @param a the conversation screen
     * @param payload the read bytes
     */
    public static void read(final ConversationActivity a, final byte[] payload) {
        a.safety().codeSheet().presenter().read(payload);
    }

    /**
     * @param a the conversation screen
     * @return whether the code sheet says the safety numbers don't match
     */
    public static boolean mismatchShown(final ConversationActivity a) {
        final SafetyCodeSheet s = a.safety().codeSheet();
        return s != null
                && a.getString(R.string.safety_code_mismatch_title)
                        .contentEquals(((TextView) s.view(R.id.sc_state_title)).getText());
    }

    /**
     * @param a the conversation screen
     * @return whether the header shows Verified
     */
    public static boolean verifiedShown(final ConversationActivity a) {
        return a.safety().verifiedShown();
    }

    /** @param a the conversation screen, whose code sheet closes */
    public static void closeCodeSheet(final ConversationActivity a) {
        a.safety().codeSheet().dismiss();
    }

    /** @param a the conversation screen, which opens its safety number */
    public static void openSafetyNumber(final ConversationActivity a) {
        a.safety().showSafetyNumber();
    }
}

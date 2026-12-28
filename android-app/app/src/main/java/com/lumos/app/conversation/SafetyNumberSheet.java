/*
 * Lumos - android-app/app / The safety-number sheet: the number two matched people compare.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, SRS-MAT-008, SRS-NFR-A11Y-003, TRS-UX-005
 * ADRs: ADR-005, ADR-009
 * Threading: main
 * Notes: WP-06 S11d1. Opened from the conversation's safety sheet. It draws a
 * SafetyNumber it is handed (derived on the worker) and holds no rules of its
 * own: SafetyNumberText lays the groups out in four rows of three and fits
 * the digits to the column on this screen, so every row is whole on a small
 * phone at the largest text size and never oversized on a tablet. The digits
 * are tabular figures, so the columns line up. The card is one accessibility
 * element that reads the whole number in order. WP-06 S11d2b adds "Verified"
 * once a scanned code matched, and "Scan their code" / "Show my code", which
 * open SafetyCodeSheet.
 */

package com.lumos.app.conversation;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.lumos.app.R;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.List;

/** The safety-number sheet for one conversation. */
final class SafetyNumberSheet {

    /** Material's largest bottom-sheet width; the sheet never grows past it. */
    private static final int SHEET_MAX_WIDTH_DP = 640;
    /** The digits' preferred size, scaled by the person's text-size setting. */
    private static final float DIGITS_SP = 22f;
    /** A little air between digits, so a group is easy to read aloud. */
    private static final float DIGIT_SPACING = 0.06f;

    private final BottomSheetDialog sheet;

    private SafetyNumberSheet(final BottomSheetDialog sheet) {
        this.sheet = sheet;
    }

    /**
     * Opens the sheet.
     *
     * @param context the conversation screen
     * @param name the match's shown name
     * @param number the safety number
     * @return the open sheet
     */
    static SafetyNumberSheet show(final Context context, final String name, final SafetyNumber number) {
        return show(context, name, number, false, null);
    }

    /**
     * Opens the sheet with the safety-code actions (WP-06 S11d2b).
     *
     * @param context the conversation screen
     * @param name the match's shown name
     * @param number the safety number
     * @param verified whether the chat is Verified
     * @param codes opens the safety-code sheet on a tab, or null to leave the actions out
     * @return the open sheet
     */
    static SafetyNumberSheet show(
            final Context context,
            final String name,
            final SafetyNumber number,
            final boolean verified,
            final java.util.function.Consumer<SafetyCodePresenter.Tab> codes) {
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(R.layout.sheet_safety_number);
        final SafetyNumberSheet s = new SafetyNumberSheet(dialog);
        s.<TextView>view(R.id.sn_explainer).setText(context.getString(R.string.safety_number_explainer, name));
        s.drawEmoji(String.join(" ", number.emoji()));
        s.drawCard(context);
        s.drawRows(context, number);
        final View card = s.view(R.id.sn_card);
        card.setContentDescription(SafetyNumberText.spoken(number, context.getString(R.string.safety_number_title)));
        s.view(R.id.sn_done).setOnClickListener(v -> dialog.dismiss());
        s.view(R.id.sn_verified).setVisibility(verified ? View.VISIBLE : View.GONE);
        final View scan = s.view(R.id.sn_scan_code);
        final View showCode = s.view(R.id.sn_show_code);
        if (codes == null) {
            scan.setVisibility(View.GONE);
            showCode.setVisibility(View.GONE);
        } else {
            scan.setOnClickListener(v -> {
                dialog.dismiss();
                codes.accept(SafetyCodePresenter.Tab.SCAN);
            });
            showCode.setOnClickListener(v -> {
                dialog.dismiss();
                codes.accept(SafetyCodePresenter.Tab.SHOW);
            });
        }
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.setOnShowListener(d -> dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED));
        dialog.show();
        return s;
    }

    /** @return the sheet's dialog, for the instrumented test */
    BottomSheetDialog sheet() {
        return sheet;
    }

    private <T extends View> T view(final int id) {
        final T v = sheet.findViewById(id);
        if (v == null) {
            throw new IllegalStateException("the safety-number layout lost a view");
        }
        return v;
    }

    /** The six emoji on one line, shrunk only if the line would be wider than the card. */
    private void drawEmoji(final String emoji) {
        final TextView line = view(R.id.sn_emoji);
        line.setText(emoji);
        final float preferred = line.getTextSize();
        final float width = line.getPaint().measureText(emoji);
        line.setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                SafetyNumberText.fit(preferred, width, column(line.getContext()) * SafetyNumberText.GROUPS_PER_ROW));
    }

    /** The raised card the number sits on, in the extra-large corner. */
    private void drawCard(final Context context) {
        final GradientDrawable card = new GradientDrawable();
        card.setColor(ContextCompat.getColor(context, R.color.lumos_surface_raised));
        card.setCornerRadius(context.getResources().getDimension(R.dimen.lumos_radius_xl));
        card.setStroke(
                Math.max(1, Math.round(context.getResources().getDisplayMetrics().density)),
                ContextCompat.getColor(context, R.color.lumos_divider));
        view(R.id.sn_card).setBackground(card);
    }

    /** Four rows of three groups, the digits fitted to the column on this screen. */
    private void drawRows(final Context context, final SafetyNumber number) {
        final LinearLayout rows = view(R.id.sn_rows);
        rows.removeAllViews();
        final float preferred = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, DIGITS_SP, context.getResources().getDisplayMetrics());
        final float size = SafetyNumberText.fit(preferred, groupWidth(context, preferred), column(context));
        final int gap = context.getResources().getDimensionPixelSize(R.dimen.lumos_space_2);
        for (final List<String> row : SafetyNumberText.rows(number)) {
            final LinearLayout line = new LinearLayout(context);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setPadding(0, gap / 2, 0, gap / 2);
            for (final String group : row) {
                final TextView digits = digits(context, size);
                digits.setText(group);
                line.addView(digits, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            rows.addView(line);
        }
    }

    private static TextView digits(final Context context, final float sizePx) {
        final TextView t = new TextView(context);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
        t.setFontFeatureSettings("tnum");
        t.setTextColor(ContextCompat.getColor(context, R.color.lumos_ink));
        t.setLetterSpacing(DIGIT_SPACING);
        return t;
    }

    /** How wide the widest group ("00000") draws at a size, letter spacing included. */
    private static float groupWidth(final Context context, final float sizePx) {
        final TextView probe = digits(context, sizePx);
        final Paint paint = probe.getPaint();
        return paint.measureText("00000");
    }

    /** One column's width: the sheet less its margins and the card's padding, over three. */
    private static float column(final Context context) {
        final android.content.res.Resources res = context.getResources();
        final float density = res.getDisplayMetrics().density;
        final float sheet = Math.min(res.getConfiguration().screenWidthDp, SHEET_MAX_WIDTH_DP) * density;
        final float insets = 2f * (res.getDimension(R.dimen.lumos_space_6) + res.getDimension(R.dimen.lumos_space_4));
        return Math.max(0f, sheet - insets) / SafetyNumberText.GROUPS_PER_ROW;
    }
}

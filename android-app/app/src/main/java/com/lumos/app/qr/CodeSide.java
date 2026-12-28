/*
 * Lumos - android-app/app / How big a code or a viewfinder is on this screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-UX-005
 * ADRs: ADR-019
 * Threading: main
 * Notes: WP-06 S11c2c; shared with the safety-code sheets in S11d2b, so it
 * lives beside QrImage. One rule for every code and viewfinder, so the
 * QR and the viewfinder are the same square on the same phone: the sheet's
 * width (Material caps a bottom sheet at 640 dp on large screens) less its
 * margins, and at most HEIGHT_SHARE of the screen's height, so a landscape
 * phone or a folded screen still shows the whole square with the sheet's
 * button in reach.
 */

package com.lumos.app.qr;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import com.lumos.app.R;

/** The side of the code square, in pixels, for this screen. */
public final class CodeSide {

    /** Material's largest bottom-sheet width; the sheet never grows past it. */
    private static final int SHEET_MAX_WIDTH_DP = 640;
    /** At most this share of the screen's height goes to the square. */
    private static final float HEIGHT_SHARE = 0.45f;

    private CodeSide() {}

    /**
     * @param context the sheet's context
     * @return the square's side in pixels: the sheet's width less its margins, capped by the screen's height
     */
    public static int of(final Context context) {
        final Resources res = context.getResources();
        final Configuration config = res.getConfiguration();
        final float density = res.getDisplayMetrics().density;
        final int margins = 2
                * (res.getDimensionPixelSize(R.dimen.lumos_space_6) + res.getDimensionPixelSize(R.dimen.lumos_space_4));
        final int byWidth = Math.round(Math.min(config.screenWidthDp, SHEET_MAX_WIDTH_DP) * density) - margins;
        final int byHeight = Math.round(config.screenHeightDp * density * HEIGHT_SHARE);
        return Math.max(0, Math.min(byWidth, byHeight));
    }
}

/*
 * Lumos - android-app/app / Drawing a code: whole-pixel modules in Daylight ink on a paper card.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, SRS-IDN-005, TRS-UX-005
 * ADRs: ADR-019
 * Threading: main
 * Notes: WP-06 S11d2b, moved out of ShowCodeSheet so "Your code" and the
 * safety code draw the same way. Every module is a whole number of pixels,
 * so the code is crisp at any density, and the colours are always Daylight
 * ink on paper (about 16:1) whatever the theme, so cameras always get
 * dark-on-light. The paper card carries the extra-large corner.
 */

package com.lumos.app.qr;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import androidx.core.content.ContextCompat;
import com.google.zxing.common.BitMatrix;
import com.lumos.app.R;

/** Draws codes for people to scan. */
public final class QrPicture {

    private QrPicture() {}

    /**
     * @param context any context of the screen
     * @param payload the bytes to carry
     * @param side the square's side, in pixels
     * @return the code at a whole number of pixels per module, as close to side as that allows
     */
    public static Bitmap of(final Context context, final byte[] payload, final int side) {
        final BitMatrix modules = QrImage.draw(payload);
        final int count = modules.getWidth();
        final int scale = Math.max(1, side / count);
        final int size = count * scale;
        final Context paper = daylight(context);
        final int ink = ContextCompat.getColor(paper, R.color.lumos_ink);
        final int ground = ContextCompat.getColor(paper, R.color.lumos_canvas);
        final int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = modules.get(x / scale, y / scale) ? ink : ground;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    /**
     * @param context any context of the screen
     * @return the card a code sits on: Daylight paper with the extra-large corner, in both themes
     */
    public static GradientDrawable paperCard(final Context context) {
        final GradientDrawable shape = new GradientDrawable();
        shape.setColor(ContextCompat.getColor(daylight(context), R.color.lumos_canvas));
        shape.setCornerRadius(context.getResources().getDimension(R.dimen.lumos_radius_xl));
        return shape;
    }

    /** The context as Daylight, to read the paper and ink tokens whatever the theme. */
    private static Context daylight(final Context context) {
        final Configuration light = new Configuration(context.getResources().getConfiguration());
        light.uiMode = (light.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
        return context.createConfigurationContext(light);
    }
}

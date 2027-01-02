/*
 * Lumos - android-app/app / Whether Wi-Fi Aware can run here, and asking for "Nearby devices" once, never in a loop.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, SRS-ONB-004, SRS-ONB-005
 * ADRs: ADR-018
 * Threading: main (the ask); any thread for the checks
 * Notes: WP-06 S10, owner ruling 2026-12-29 points 1 and 4. Wi-Fi Aware runs
 * only on Android 13 (API 33) and newer, on hardware with the feature, with
 * NEARBY_WIFI_DEVICES granted (declared neverForLocation: it asks for no
 * location). It is asked for at most once per install, the first time the
 * person turns Visible Nearby on, after the Bluetooth permissions, and a
 * "no" changes nothing else: Bluetooth and the same-Wi-Fi path carry on, and
 * Lumos never asks again (the person can still allow it in the system's app
 * settings). The "asked once" mark is a plain preference: it says nothing
 * about the person, only that the question was put.
 */

package com.lumos.app.lan;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.content.ContextCompat;

/** Wi-Fi Aware's capability and permission checks. */
public final class AwarePermission {

    /** The permission, on Android 13 and newer (FeaturePermissions.Feature.FAST_WIFI_NEARBY). */
    @SuppressLint("InlinedApi")
    public static final String NEARBY_WIFI = Manifest.permission.NEARBY_WIFI_DEVICES;

    private static final String PREFERENCES = "lumos.aware";
    private static final String ASKED = "asked";

    private AwarePermission() {
        throw new AssertionError("no instances");
    }

    /**
     * @param context any context
     * @return true on Android 13+ hardware with Wi-Fi Aware, whatever the permission
     */
    public static boolean capable(final Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE);
    }

    /**
     * @param context any context
     * @return true when Wi-Fi Aware can run now: capable, and "Nearby devices" allowed
     */
    public static boolean usable(final Context context) {
        return capable(context)
                && ContextCompat.checkSelfPermission(context, NEARBY_WIFI) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * @param context any context
     * @return true when the one question should be put now: capable, not allowed, never asked
     */
    public static boolean shouldAsk(final Context context) {
        return capable(context) && !usable(context) && !preferences(context).getBoolean(ASKED, false);
    }

    /**
     * Records that the question was put, whatever the answer.
     *
     * @param context any context
     */
    public static void asked(final Context context) {
        preferences(context).edit().putBoolean(ASKED, true).apply();
    }

    /**
     * The emergency wipe forgets the mark too, so nothing Lumos wrote is left (SRS-NFR-PRI-012).
     *
     * @param context any context
     */
    public static void forget(final Context context) {
        context.getApplicationContext().deleteSharedPreferences(PREFERENCES);
    }

    private static SharedPreferences preferences(final Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}

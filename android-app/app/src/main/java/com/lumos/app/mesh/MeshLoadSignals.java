/*
 * Lumos - android-app/app / Reads the battery saver, battery-low and thermal states the OS reports.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-ENV-007, TRS-ENV-006, SRS-NFR-BAT-008
 * ADRs: ADR-017
 * Threading: any (binder reads only; no disk, no network)
 * Notes: WP-06 S7a. The thin OS half of MeshLoadPolicy: it asks
 * PowerManager for the battery saver (API 21) and the thermal status
 * (API 29; older phones report none), and the sticky battery broadcast for
 * the OS battery-low flag (API 28; older phones report not low). Nothing is
 * registered, stored or logged. S7 wiring calls current() when the mesh
 * runs and on the OS's change broadcasts.
 */

package com.lumos.app.mesh;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import com.lumos.protocol.transport.MeshLimiter;

/** The OS states MeshLoadPolicy needs. */
public final class MeshLoadSignals {

    private final Context context;

    /** @param context any context; the application's is kept */
    public MeshLoadSignals(final Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * @param userAllowsMesh the person's mesh switch
     * @return the mesh limiter's load now
     */
    public MeshLimiter.Load current(final boolean userAllowsMesh) {
        final PowerManager power = context.getSystemService(PowerManager.class);
        final boolean powerSave = power != null && power.isPowerSaveMode();
        final MeshLoadPolicy.Heat heat = power != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? MeshLoadPolicy.heatOf(power.getCurrentThermalStatus())
                : MeshLoadPolicy.Heat.NONE;
        return MeshLoadPolicy.of(userAllowsMesh, powerSave, batteryLow(), heat);
    }

    private boolean batteryLow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false;
        }
        final Intent sticky = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return sticky != null && sticky.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false);
    }
}

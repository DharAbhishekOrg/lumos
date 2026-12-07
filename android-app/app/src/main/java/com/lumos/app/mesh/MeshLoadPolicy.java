/*
 * Lumos - android-app/app / What the phone's own state allows the mesh to do: normal, constrained or paused.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-ENV-007, TRS-ENV-006, SRS-NFR-BAT-008, SRS-MSH-010
 * ADRs: ADR-017
 * Threading: any (pure)
 * Notes: WP-06 S7a. The mesh relay limiter (S5b, CR-014) takes a load:
 * normal, constrained (MESH_RELAY_CONSTRAINED_PCT of the limits) or paused
 * (nothing forwarded, held envelopes kept, nothing new held). This is the
 * one rule that turns the phone's state into that load, the staged
 * degradation of SRS-NFR-ENV-007: the person's mesh switch off pauses it;
 * severe heat pauses it; moderate heat, the OS battery saver or the OS
 * battery-low state constrains it; otherwise it is normal. Only states the
 * operating system itself reports are used - no battery percentage or
 * temperature of our own - so there is nothing here to calibrate. The iOS
 * twin is MeshLoadPolicy.swift, row for row.
 */

package com.lumos.app.mesh;

import android.os.Build;
import android.os.PowerManager;
import androidx.annotation.RequiresApi;
import com.lumos.protocol.transport.MeshLimiter;

/** The phone's state, as the mesh limiter's load. */
public final class MeshLoadPolicy {

    /** How hot the phone says it is, in three steps. */
    public enum Heat {
        /** No throttling, or light (Android NONE, LIGHT; iOS nominal, fair). */
        NONE,
        /** The OS is throttling (Android MODERATE; iOS serious). */
        MODERATE,
        /** The OS is close to shutting things down (Android SEVERE and up; iOS critical). */
        SEVERE
    }

    private MeshLoadPolicy() {
        throw new AssertionError("no instances");
    }

    /**
     * The load, most restrictive first.
     *
     * @param userAllowsMesh the person's mesh switch (SRS-NFR-BAT-008)
     * @param powerSave the OS battery saver is on
     * @param batteryLow the OS reports the battery low
     * @param heat how hot the phone says it is
     * @return paused, constrained or normal
     */
    public static MeshLimiter.Load of(
            final boolean userAllowsMesh, final boolean powerSave, final boolean batteryLow, final Heat heat) {
        if (!userAllowsMesh || heat == Heat.SEVERE) {
            return MeshLimiter.Load.PAUSED;
        }
        if (heat == Heat.MODERATE || powerSave || batteryLow) {
            return MeshLimiter.Load.CONSTRAINED;
        }
        return MeshLimiter.Load.NORMAL;
    }

    /**
     * Thermal status exists from API 29; on older phones the caller reports no heat.
     *
     * @param thermalStatus a {@code PowerManager.THERMAL_STATUS_*} value
     * @return the step it belongs to; an unknown value counts as severe (fail safe)
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    public static Heat heatOf(final int thermalStatus) {
        switch (thermalStatus) {
            case PowerManager.THERMAL_STATUS_NONE:
            case PowerManager.THERMAL_STATUS_LIGHT:
                return Heat.NONE;
            case PowerManager.THERMAL_STATUS_MODERATE:
                return Heat.MODERATE;
            default:
                return Heat.SEVERE;
        }
    }
}

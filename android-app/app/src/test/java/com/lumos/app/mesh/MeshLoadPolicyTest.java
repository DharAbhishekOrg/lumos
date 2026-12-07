/*
 * Lumos - android-app/app / Tests: the phone's state as the mesh load, every combination.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-ENV-007, TRS-ENV-006, SRS-NFR-BAT-008, TRS-TST-001
 * ADRs: ADR-017
 * Threading: test-only
 * Notes: All 24 combinations of the four inputs against an independent
 * statement of the rule, every Android thermal status mapped to its step,
 * and an unknown status failing safe. MeshLoadPolicyTests.swift states the
 * same table for iOS.
 */

package com.lumos.app.mesh;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.annotation.SuppressLint;
import android.os.PowerManager;
import com.lumos.protocol.transport.MeshLimiter;
import org.junit.jupiter.api.Test;

class MeshLoadPolicyTest {

    @Test
    void everyCombinationFollowsTheStagedRule() {
        int checked = 0;
        for (final boolean user : new boolean[] {true, false}) {
            for (final boolean saver : new boolean[] {true, false}) {
                for (final boolean low : new boolean[] {true, false}) {
                    for (final MeshLoadPolicy.Heat heat : MeshLoadPolicy.Heat.values()) {
                        final MeshLimiter.Load want;
                        if (!user || heat == MeshLoadPolicy.Heat.SEVERE) {
                            want = MeshLimiter.Load.PAUSED;
                        } else if (saver || low || heat == MeshLoadPolicy.Heat.MODERATE) {
                            want = MeshLimiter.Load.CONSTRAINED;
                        } else {
                            want = MeshLimiter.Load.NORMAL;
                        }
                        assertEquals(
                                want,
                                MeshLoadPolicy.of(user, saver, low, heat),
                                user + " " + saver + " " + low + " " + heat);
                        checked++;
                    }
                }
            }
        }
        assertEquals(24, checked);
    }

    @Test
    void theSwitchOffPausesWhateverElseIsTrue() {
        assertEquals(MeshLimiter.Load.PAUSED, MeshLoadPolicy.of(false, false, false, MeshLoadPolicy.Heat.NONE));
        assertEquals(MeshLimiter.Load.NORMAL, MeshLoadPolicy.of(true, false, false, MeshLoadPolicy.Heat.NONE));
    }

    // The THERMAL_STATUS_* values are compile-time constants inlined into this
    // JVM test; nothing here runs on a phone below API 29.
    @SuppressLint("InlinedApi")
    @Test
    void everyThermalStatusHasAStepAndAnUnknownOneFailsSafe() {
        assertEquals(MeshLoadPolicy.Heat.NONE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_NONE));
        assertEquals(MeshLoadPolicy.Heat.NONE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_LIGHT));
        assertEquals(MeshLoadPolicy.Heat.MODERATE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_MODERATE));
        assertEquals(MeshLoadPolicy.Heat.SEVERE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_SEVERE));
        assertEquals(MeshLoadPolicy.Heat.SEVERE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_CRITICAL));
        assertEquals(MeshLoadPolicy.Heat.SEVERE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_EMERGENCY));
        assertEquals(MeshLoadPolicy.Heat.SEVERE, MeshLoadPolicy.heatOf(PowerManager.THERMAL_STATUS_SHUTDOWN));
        assertEquals(MeshLoadPolicy.Heat.SEVERE, MeshLoadPolicy.heatOf(42), "unknown: fail safe");
    }
}

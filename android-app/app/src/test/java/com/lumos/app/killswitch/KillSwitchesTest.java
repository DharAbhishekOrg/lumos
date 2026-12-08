/*
 * Lumos - android-app/app / Tests: kill switches start at the safe baseline, only turn things off, and report lifts.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-OPS-004, TRS-ARCH-010, TRS-TST-001
 * ADRs: ADR-006
 * Threading: test-only
 * Notes: The value, the state's lift reports (which the relay kick hangs
 * on), and the mesh hook: a killed mesh stays paused even with the G-07 gate
 * open and the person's yes. KillSwitchesTests.swift states the same cases.
 */

package com.lumos.app.killswitch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.mesh.MeshLoadPolicy;
import com.lumos.app.mesh.MeshSwitch;
import com.lumos.protocol.transport.MeshLimiter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class KillSwitchesTest {

    private static final KillSwitches.Feature MESH = KillSwitches.Feature.MESH_RELAY;
    private static final KillSwitches.Feature RELAY = KillSwitches.Feature.REMOTE_RELAY;
    private static final KillSwitches.Feature NEARBY = KillSwitches.Feature.NEARBY_DISCOVERY;

    @Test
    void theSafeBaselineKillsNothing() {
        for (final KillSwitches.Feature f : KillSwitches.Feature.values()) {
            assertTrue(KillSwitches.NONE.allows(f), f.name());
        }
        assertTrue(new KillSwitchState(lifted -> {}).current().allows(RELAY), "a fresh process starts at the baseline");
        assertEquals(KillSwitches.NONE, KillSwitches.of(EnumSet.noneOf(KillSwitches.Feature.class)));
    }

    @Test
    void aSwitchTurnsOffOnlyItsOwnFeature() {
        final KillSwitches relayOff = KillSwitches.of(EnumSet.of(RELAY));
        assertFalse(relayOff.allows(RELAY));
        assertTrue(relayOff.allows(MESH));
        assertTrue(relayOff.allows(NEARBY));
        assertEquals(Set.of(RELAY), relayOff.killed());
    }

    @Test
    void liftingASwitchIsReportedOnceAndKillingOneIsNot() {
        final List<Set<KillSwitches.Feature>> heard = new ArrayList<>();
        final KillSwitchState state = new KillSwitchState(heard::add);
        state.apply(KillSwitches.of(EnumSet.of(RELAY, MESH)));
        assertTrue(heard.isEmpty(), "turning things off reports no lift");
        assertFalse(state.current().allows(RELAY));
        state.apply(KillSwitches.of(EnumSet.of(MESH)));
        assertEquals(List.of(Set.of(RELAY)), heard, "the relay came back: the job is kicked");
        state.apply(KillSwitches.of(EnumSet.of(MESH)));
        assertEquals(1, heard.size(), "the same value again reports nothing");
        state.apply(KillSwitches.NONE);
        assertEquals(Set.of(MESH), heard.get(1));
    }

    @Test
    void aKilledMeshStaysPausedEvenWithTheGateOpenAndAYes() {
        final MeshSwitch.Choice yes = new MeshSwitch.Choice(true, true);
        final KillSwitches meshOff = KillSwitches.of(EnumSet.of(MESH));
        assertFalse(MeshSwitch.allowsRelaying(true, yes, meshOff));
        assertEquals(
                MeshLimiter.Load.PAUSED,
                MeshLoadPolicy.of(
                        MeshSwitch.allowsRelaying(true, yes, meshOff), false, false, MeshLoadPolicy.Heat.NONE));
        assertTrue(MeshSwitch.allowsRelaying(true, yes, KillSwitches.NONE), "no kill switch: the person's yes counts");
        assertTrue(
                MeshSwitch.allowsRelaying(true, yes, KillSwitches.of(EnumSet.of(RELAY))), "another switch: unaffected");
    }
}

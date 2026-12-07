/*
 * Lumos - android-app/app / Tests: the help-relay choice is off by default, asked once, and held behind G-07.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-BAT-008, SRS-NFR-ENV-007, TRS-TST-001
 * ADRs: ADR-017
 * Threading: test-only
 * Notes: Over the real store, as ChatSettingsTest is. The owner's ruling of
 * 2026-12-07, line by line: off on a fresh install; offered only when
 * Visible Nearby is just turned on, only once, and never with the G-07 gate
 * closed; with the gate closed the load is paused whatever is stored; an
 * unreadable row is off and never asks again. MeshSwitchTests.swift states
 * the same cases for iOS.
 */

package com.lumos.app.mesh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.store.RecordKind;
import com.lumos.protocol.transport.MeshLimiter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

final class MeshSwitchTest {

    private static final long NOW = 1_755_561_600_000L;

    @Test
    void aFreshInstallIsOffAndNotYetAsked() throws Exception {
        try (Fixtures.Stack stack = Fixtures.openInMemory()) {
            final MeshSwitch.Choice fresh = new MeshSwitch(stack.store()).choice();
            assertFalse(fresh.asked());
            assertFalse(fresh.help(), "off on a fresh install (owner ruling 2026-12-07)");
            assertFalse(MeshSwitch.HELP_DEFAULT);
        }
    }

    @Test
    void theAnswerPersistsBothWaysAndCountsAsAsked() throws Exception {
        try (Fixtures.Stack stack = Fixtures.openInMemory()) {
            new MeshSwitch(stack.store()).answer(true, NOW);
            assertEquals(new MeshSwitch.Choice(true, true), new MeshSwitch(stack.store()).choice());
            new MeshSwitch(stack.store()).answer(false, NOW + 1);
            assertEquals(new MeshSwitch.Choice(true, false), new MeshSwitch(stack.store()).choice());
        }
    }

    @Test
    void anUnreadableRowIsOffAndNeverAsksAgain() throws Exception {
        try (Fixtures.Stack stack = Fixtures.openInMemory()) {
            for (final String payload : new String[] {
                "lumos-mesh-help/2\nhelp=on\n", "garbage", "lumos-mesh-help/1\n", "lumos-mesh-help/1\nhelp=yes\n"
            }) {
                stack.store()
                        .put(
                                RecordKind.CHAT_SETTINGS,
                                MeshSwitch.ROW_ID,
                                payload.getBytes(StandardCharsets.UTF_8),
                                null);
                assertEquals(new MeshSwitch.Choice(true, false), new MeshSwitch(stack.store()).choice(), payload);
            }
        }
    }

    @Test
    void itIsOfferedOnlyWithTheGateOpenWhenVisibleNearbyIsTurnedOnAndOnlyOnce() {
        final MeshSwitch.Choice notAsked = new MeshSwitch.Choice(false, false);
        final MeshSwitch.Choice asked = new MeshSwitch.Choice(true, false);
        assertTrue(MeshSwitch.shouldOffer(true, true, notAsked));
        assertFalse(MeshSwitch.shouldOffer(true, true, asked), "only once");
        assertFalse(MeshSwitch.shouldOffer(true, false, notAsked), "only when Visible Nearby is turned on");
        assertFalse(MeshSwitch.shouldOffer(false, true, notAsked), "never before G-07");
    }

    @Test
    void withTheGateClosedNothingIsOfferedAndTheMeshStaysPaused() {
        assertFalse(MeshGate.RELAY_FOR_OTHERS_CLEARED, "G-07 has not passed");
        final MeshSwitch.Choice yes = new MeshSwitch.Choice(true, true);
        assertFalse(
                MeshSwitch.shouldOffer(MeshGate.RELAY_FOR_OTHERS_CLEARED, true, new MeshSwitch.Choice(false, false)));
        assertFalse(MeshSwitch.allowsRelaying(MeshGate.RELAY_FOR_OTHERS_CLEARED, yes), "even a stored yes");
        assertEquals(
                MeshLimiter.Load.PAUSED,
                MeshLoadPolicy.of(
                        MeshSwitch.allowsRelaying(MeshGate.RELAY_FOR_OTHERS_CLEARED, yes),
                        false,
                        false,
                        MeshLoadPolicy.Heat.NONE));
        assertTrue(MeshSwitch.allowsRelaying(true, yes), "once cleared, the person's yes counts");
        assertFalse(MeshSwitch.allowsRelaying(true, new MeshSwitch.Choice(true, false)));
    }
}

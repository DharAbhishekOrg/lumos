/*
 * Lumos - android-app/app / The person's "help relay" choice: off on a fresh install, offered once, behind G-07.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-BAT-008, SRS-NFR-ENV-007, SRS-MSH-010
 * ADRs: ADR-017
 * Threading: serial-executor (the store's)
 * Notes: The owner's ruling of 2026-12-07 (WP-06 plan). The mesh switch is
 * OFF on a fresh install: off means paused - this phone still receives what
 * is meant for it and never forwards anyone else's. It is offered ONCE, the
 * first time the person turns Visible Nearby on, and never before the G-07
 * review has cleared relaying for others (MeshGate). With the gate closed
 * nothing is offered and the load is paused whatever is stored.
 *
 * One sealed row in the chat-settings record kind (id "mesh-help"), beside
 * the read-receipt row, so the wipe and backup exclusion already cover it.
 * Any row means the person was asked. A row this build cannot read - a newer
 * format, a damaged payload - reads as asked and OFF: a format change never
 * turns relaying on, and never asks again. The row holds the choice and when
 * it was made, nothing about anyone else. The iOS twin is MeshSwitch.swift.
 */

package com.lumos.app.mesh;

import com.lumos.app.killswitch.KillSwitches;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.RecordKind;
import com.lumos.app.store.StoreException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** The person's choice to help relay, and when to ask for it. */
public final class MeshSwitch {

    /** Helping relay with no stored choice: off (owner ruling 2026-12-07). */
    public static final boolean HELP_DEFAULT = false;

    /** The row's identifier within the chat-settings kind. */
    static final String ROW_ID = "mesh-help";

    private static final String VERSION_LINE = "lumos-mesh-help/1";
    private static final String HELP_ON = "help=on";
    private static final String HELP_OFF = "help=off";

    /**
     * What is stored.
     *
     * @param asked the person has been asked (or a row exists that this build cannot read)
     * @param help they chose to help relay
     */
    public record Choice(boolean asked, boolean help) {}

    private final LocalStore store;

    /** @param store the opened local store */
    public MeshSwitch(final LocalStore store) {
        this.store = store;
    }

    /**
     * @return the stored choice; not asked and off with none; asked and off when unreadable
     * @throws StoreException on engine failure
     */
    public Choice choice() throws StoreException {
        final Optional<byte[]> raw = store.get(RecordKind.CHAT_SETTINGS, ROW_ID);
        if (raw.isEmpty()) {
            return new Choice(false, HELP_DEFAULT);
        }
        final String[] lines = new String(raw.get(), StandardCharsets.UTF_8).split("\n", -1);
        return new Choice(true, lines.length >= 2 && VERSION_LINE.equals(lines[0]) && HELP_ON.equals(lines[1]));
    }

    /**
     * Records the person's answer, from the one-time offer or the switch later.
     *
     * @param help true to help relay
     * @param atUtcMillis when they chose it
     * @throws StoreException on low storage or engine failure
     */
    public void answer(final boolean help, final long atUtcMillis) throws StoreException {
        final String payload = VERSION_LINE + "\n" + (help ? HELP_ON : HELP_OFF) + "\n" + atUtcMillis + "\n";
        store.put(RecordKind.CHAT_SETTINGS, ROW_ID, payload.getBytes(StandardCharsets.UTF_8), null);
    }

    /**
     * Whether to show the one-time offer now.
     *
     * @param gateCleared G-07 has cleared relaying for others ({@link MeshGate})
     * @param visibleNearbyJustTurnedOn the person has just turned Visible Nearby on
     * @param stored what is stored
     * @return true only with the gate open, at that moment, and never twice
     */
    public static boolean shouldOffer(
            final boolean gateCleared, final boolean visibleNearbyJustTurnedOn, final Choice stored) {
        return gateCleared && visibleNearbyJustTurnedOn && !stored.asked();
    }

    /**
     * The switch MeshLoadPolicy takes.
     *
     * @param gateCleared G-07 has cleared relaying for others
     * @param stored what is stored
     * @return true only with the gate open and the person's yes
     */
    public static boolean allowsRelaying(final boolean gateCleared, final Choice stored) {
        return gateCleared && stored.help();
    }

    /**
     * As {@link #allowsRelaying(boolean, Choice)}, and the owner has not
     * switched mesh relay off (SRS-OPS-004).
     *
     * @param gateCleared G-07 has cleared relaying for others
     * @param stored what is stored
     * @param kills the kill switches in force
     * @return true only with the gate open, the person's yes, and no kill switch
     */
    public static boolean allowsRelaying(final boolean gateCleared, final Choice stored, final KillSwitches kills) {
        return allowsRelaying(gateCleared, stored) && kills.allows(KillSwitches.Feature.MESH_RELAY);
    }
}

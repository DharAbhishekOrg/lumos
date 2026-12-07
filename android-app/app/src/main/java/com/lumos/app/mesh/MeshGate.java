/*
 * Lumos - android-app/app / Whether relaying for other people has been cleared by the owner's G-07 review.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-BAT-008, SRS-MSH-010
 * ADRs: ADR-017
 * Threading: any (a constant)
 * Notes: G-07 is the owner's cryptographic review of the mesh derivations
 * and of what a holder sees (WP-06 plan, ADR-017). Until it passes, a phone
 * relays nothing for anyone else and the "help relay" switch is not offered
 * (owner ruling 2026-12-07). This constant is the one place that says so; it
 * changes only in a pull request that cites the owner's recorded G-07
 * sign-off - an agent never flips it. The iOS twin is MeshGate in
 * MeshSwitch.swift.
 */

package com.lumos.app.mesh;

/** The G-07 gate on relaying for others. */
public final class MeshGate {

    /** G-07 has not passed: relaying for others stays off and unoffered. */
    public static final boolean RELAY_FOR_OTHERS_CLEARED = false;

    private MeshGate() {
        throw new AssertionError("no instances");
    }
}

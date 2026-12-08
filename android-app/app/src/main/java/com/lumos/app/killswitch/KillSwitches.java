/*
 * Lumos - android-app/app / Which WP-06 features the owner has switched off remotely, as a value.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-OPS-004, TRS-ARCH-010, TRS-CFG-005
 * ADRs: ADR-006
 * Threading: any (immutable)
 * Notes: WP-06 S7d, the kill-switch hooks (WP-06 plan: "WP-06 provides the
 * switch hooks only"; the signed package is protocol/config, the client that
 * fetches and validates it is WP-08, the console WP-09). SRS-OPS-004 names
 * global kill switches; the three WP-06 owns are nearby discovery, mesh relay
 * and remote relay. A kill switch may only turn a feature OFF. The safe
 * baseline (TRS-ARCH-010) is NONE: with no valid signed package nothing is
 * killed, because a package that fails validation is rejected whole and the
 * last-known-good stays active. Mapping the package's key names onto these
 * features is WP-08's, with the names agreed then. The iOS twin is
 * KillSwitches.swift.
 */

package com.lumos.app.killswitch;

import java.util.EnumSet;
import java.util.Set;

/** The features the owner has switched off; immutable. */
public final class KillSwitches {

    /** The WP-06 features a kill switch can turn off. */
    public enum Feature {
        /** Being seen and seeing others nearby (Visible Nearby). */
        NEARBY_DISCOVERY,
        /** Relaying for other people over the mesh. */
        MESH_RELAY,
        /** Sending and fetching through the internet relay. */
        REMOTE_RELAY
    }

    /** The safe baseline: nothing killed. */
    public static final KillSwitches NONE = new KillSwitches(EnumSet.noneOf(Feature.class));

    private final EnumSet<Feature> killed;

    private KillSwitches(final EnumSet<Feature> killed) {
        this.killed = killed;
    }

    /**
     * @param killed the features switched off
     * @return the value
     */
    public static KillSwitches of(final Set<Feature> killed) {
        return killed.isEmpty() ? NONE : new KillSwitches(EnumSet.copyOf(killed));
    }

    /**
     * @param feature a feature
     * @return true unless the owner has switched it off
     */
    public boolean allows(final Feature feature) {
        return !killed.contains(feature);
    }

    /** @return a copy of the features switched off */
    public Set<Feature> killed() {
        return EnumSet.copyOf(killed.isEmpty() ? EnumSet.noneOf(Feature.class) : killed);
    }

    @Override
    public boolean equals(final Object o) {
        return o instanceof KillSwitches other && killed.equals(other.killed);
    }

    @Override
    public int hashCode() {
        return killed.hashCode();
    }
}

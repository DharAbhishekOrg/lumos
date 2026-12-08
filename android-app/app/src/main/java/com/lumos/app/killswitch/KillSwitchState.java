/*
 * Lumos - android-app/app / The kill switches in force now, and what to do when one is lifted.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-OPS-004, TRS-ARCH-010
 * ADRs: ADR-006
 * Threading: any (an atomic reference; the listener runs on the caller's thread)
 * Notes: WP-06 S7d. One per process, held by LumosApplication. It starts at
 * the safe baseline (nothing killed); WP-08's config client applies each
 * validated package. The hooks read current(): the relay job runs no pass
 * while REMOTE_RELAY is killed (messages stay queued, nothing is lost), and
 * MeshSwitch keeps the mesh paused while MESH_RELAY is killed. When a switch
 * is lifted the listener hears which features came back, so the relay job
 * can be kicked at once instead of waiting for its next schedule. Memory
 * only: nothing is stored or logged here.
 */

package com.lumos.app.killswitch;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** The kill switches in force. */
public final class KillSwitchState {

    private final AtomicReference<KillSwitches> current = new AtomicReference<>(KillSwitches.NONE);
    private final Consumer<Set<KillSwitches.Feature>> onLifted;

    /** @param onLifted hears the features a new value brings back (never empty) */
    public KillSwitchState(final Consumer<Set<KillSwitches.Feature>> onLifted) {
        this.onLifted = onLifted;
    }

    /** @return the switches in force now */
    public KillSwitches current() {
        return current.get();
    }

    /**
     * Puts a validated package's switches in force.
     *
     * @param next the new value
     */
    public void apply(final KillSwitches next) {
        final KillSwitches before = current.getAndSet(next);
        final Set<KillSwitches.Feature> lifted = EnumSet.noneOf(KillSwitches.Feature.class);
        for (final KillSwitches.Feature f : KillSwitches.Feature.values()) {
            if (!before.allows(f) && next.allows(f)) {
                lifted.add(f);
            }
        }
        if (!lifted.isEmpty()) {
            onLifted.accept(lifted);
        }
    }
}

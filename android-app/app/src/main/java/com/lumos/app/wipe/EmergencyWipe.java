/*
 * Lumos - android-app/app / Emergency wipe, end to end.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-SAF-009, SRS-SAF-010, SRS-NFR-PRI-012
 * ADRs: ADR-003, ADR-010
 * Threading: serial-executor
 * Notes: Slice S1 built KeysFirstWipe, the executor that runs registered stages
 * in the normative order. This is the thing that registers them - every store
 * that exists today, wired in one place so "what does wipe cover?" has a single
 * answer instead of being distributed across whoever remembered.
 *
 * Two properties this class owes SRS-SAF-009, and it owes them to a person in a
 * bad situation rather than to a reviewer:
 *
 * 1. It cannot be triggered by accident. execute() takes a Confirmation, which
 *    cannot be constructed - only obtained by satisfying a challenge issued
 *    alongside the consequences screen. There is no overload without one.
 * 2. It does not stop. A stage that fails is recorded and the wipe continues;
 *    the key phase runs to completion before any content stage begins, so an
 *    interruption at any point after the key phase leaves ciphertext with no
 *    key. That is KeysFirstWipe's guarantee and this class is careful not to
 *    weaken it - notably, nothing here reads the store between the phases.
 *
 * SRS-SAF-010 names profile, conversations, cached objects, queued packets,
 * venue tokens and app cryptographic state. After WP-05 only venue tokens have
 * no store (WP-08). WipeCoverage says so, out loud, in the type - because "to
 * the documented platform limit" is only honest if the limit is documented.
 *
 * TRS-LOC-007 adds the install's own pieces: the wrapped data key on disk (a
 * key-material stage, so it goes with the KEK) and the scheduled work (a
 * content stage, after the database and the files). InstallWipe registers
 * them for a running install; the order is pinned by InstallWipeTest.
 */

package com.lumos.app.wipe;

import com.lumos.app.keystore.KekStore;
import com.lumos.app.media.MediaObjectStore;
import com.lumos.app.safety.DeliberateConfirmation;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.StoreException;
import java.io.IOException;

/** Wires every store that exists into a keys-first wipe, behind a confirmation. */
public final class EmergencyWipe {

    /** Report of one executed wipe, with the coverage it actually had. */
    public static final class Outcome {

        private final KeysFirstWipe.WipeReport report;
        private final WipeCoverage coverage;

        private Outcome(final KeysFirstWipe.WipeReport report, final WipeCoverage coverage) {
            this.report = report;
            this.coverage = coverage;
        }

        /**
         * What each stage did, in execution order.
         *
         * @return the executor's report
         */
        public KeysFirstWipe.WipeReport report() {
            return report;
        }

        /**
         * What this build could and could not reach.
         *
         * @return the coverage statement the UI must show
         */
        public WipeCoverage coverage() {
            return coverage;
        }

        /**
         * Whether every key-material stage completed.
         *
         * <p>The property that matters. When true, everything the keys
         * protected is unreadable whatever the content phase managed.
         *
         * @return true when the crypto-erasure guarantee holds
         */
        public boolean cryptoErasureHolds() {
            return report.allKeyMaterialDestroyed();
        }
    }

    /** The stage name for destroying the key-encryption key. */
    public static final String STAGE_KEK = "key-encryption key";

    /** The stage name for destroying the local store's derived keys. */
    public static final String STAGE_STORE_KEYS = "local store derived keys";

    /** The stage name for clearing every record table. */
    public static final String STAGE_LOCAL_RECORDS = "local records";

    /** The stage name for deleting every encrypted media file (profile photos). */
    public static final String STAGE_MEDIA_OBJECTS = "media objects";

    /** The stage name for deleting the wrapped data key's file. */
    public static final String STAGE_KEY_ROOT = "wrapped data key";

    /** The stage name for cancelling the install's scheduled work. */
    public static final String STAGE_SCHEDULED_WORK = "scheduled work";

    private final KekStore kek;
    private final LocalStore store;
    private final MediaObjectStore media;
    private KeysFirstWipe.WipeAction keyRoot;
    private KeysFirstWipe.WipeAction scheduledWork;

    /**
     * Assembles the wipe from the stores it must clear.
     *
     * @param kek the key-encryption key, destroyed first
     * @param store the encrypted record store
     */
    public EmergencyWipe(final KekStore kek, final LocalStore store) {
        this(kek, store, null);
    }

    /**
     * Assembles the wipe with the encrypted media store too.
     *
     * <p>The photos are already unreadable once the KEK is gone (their key
     * derives from the root it wraps); deleting the files afterwards is the
     * content pass, so nothing is left even as ciphertext where the app can
     * reach it.
     *
     * @param kek the key-encryption key, destroyed first
     * @param store the encrypted record store
     * @param media the encrypted media store, or null when none is open
     */
    public EmergencyWipe(final KekStore kek, final LocalStore store, final MediaObjectStore media) {
        this.kek = kek;
        this.store = store;
        this.media = media;
    }

    /**
     * The consequences a user must be shown before confirming (SRS-SAF-009).
     *
     * <p>Exposed before execution so the warning screen describes what THIS
     * device will actually lose, rather than a generic sentence. It is also the
     * text the trace matrix points at for "describes irreversible consequences".
     *
     * @return the coverage statement
     */
    public WipeCoverage coverage() {
        WipeCoverage c = WipeCoverage.current();
        if (media != null) {
            c = c.withProfilePhotos();
        }
        return scheduledWork == null ? c : c.withScheduledWork();
    }

    /**
     * Also deletes the file holding the wrapped data key, with the keys.
     *
     * @param action the deletion
     * @return this wipe
     */
    public EmergencyWipe withKeyRoot(final KeysFirstWipe.WipeAction action) {
        this.keyRoot = action;
        return this;
    }

    /**
     * Also cancels the install's scheduled work, after the content.
     *
     * @param action the cancellation
     * @return this wipe
     */
    public EmergencyWipe withScheduledWork(final KeysFirstWipe.WipeAction action) {
        this.scheduledWork = action;
        return this;
    }

    /**
     * Runs the wipe (SRS-SAF-010).
     *
     * <p>Registration order does not matter - KeysFirstWipe runs every
     * key-material stage before any content stage regardless - but it is
     * written in the order it executes anyway, because a reader should not have
     * to know that to follow it.
     *
     * @param confirmation proof the warning was shown and the phrase typed
     * @return the report and the coverage
     * @throws IllegalArgumentException if the confirmation is for another action
     */
    public Outcome execute(final DeliberateConfirmation.Confirmation confirmation) {
        if (confirmation == null
                || confirmation.action() != DeliberateConfirmation.Action.EMERGENCY_WIPE) {
            throw new IllegalArgumentException(
                    "emergency wipe requires a confirmation issued for emergency wipe");
        }
        final KeysFirstWipe wipe = new KeysFirstWipe()
                .registerKeyMaterial(STAGE_KEK, kek::destroy);
        if (keyRoot != null) {
            wipe.registerKeyMaterial(STAGE_KEY_ROOT, keyRoot);
        }
        wipe.registerKeyMaterial(STAGE_STORE_KEYS, store::destroyKeys)
                .registerContent(STAGE_LOCAL_RECORDS, store::deleteEverything);
        if (media != null) {
            wipe.registerContent(STAGE_MEDIA_OBJECTS, () -> {
                try {
                    media.wipeAll();
                } catch (final IOException notDeleted) {
                    throw new StoreException(StoreException.Reason.ENGINE,
                            "media files not all deleted", notDeleted);
                }
            });
        }
        if (scheduledWork != null) {
            wipe.registerContent(STAGE_SCHEDULED_WORK, scheduledWork);
        }
        return new Outcome(wipe.execute(), coverage());
    }
}

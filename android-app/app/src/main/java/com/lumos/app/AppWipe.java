/*
 * Lumos - android-app/app / The emergency wipe of this install: every store, the key root, the scheduled work.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-SAF-009, SRS-SAF-010, TRS-LOC-007
 * ADRs: ADR-003, ADR-010, ADR-012
 * Threading: background (opens the keystore and the database)
 * Notes: EmergencyWipe knows the stages; this knows where an install keeps
 * them. plan() is the pure part, so a JVM test pins the order TRS-LOC-007
 * asks for (owner ruling 2026-08-14: keys first): the KEK, the wrapped data
 * key's file, the store's derived keys; then the database rows, the photo
 * files, the scheduled relay work.
 *
 * If the keystore cannot be opened at all (a damaged install), the wipe still
 * runs without it: the wrapped data key's file is deleted first, which leaves
 * the database and photos unreadable for good, then the files themselves go.
 * Someone in danger must never be told "could not wipe" because a key was
 * already broken. The caller ends the process afterwards, so nothing unlocked
 * stays in memory.
 */

package com.lumos.app;

import android.content.Context;
import com.lumos.app.data.DataKeyHierarchy;
import com.lumos.app.data.KeyRootFile;
import com.lumos.app.keystore.AndroidKekStore;
import com.lumos.app.keystore.KekStore;
import com.lumos.app.lan.AwarePermission;
import com.lumos.app.media.MediaObjectStore;
import com.lumos.app.relay.RelayJobs;
import com.lumos.app.safety.DeliberateConfirmation;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.StoreException;
import com.lumos.app.store.room.LumosRoomDatabase;
import com.lumos.app.wipe.EmergencyWipe;
import com.lumos.app.wipe.KeysFirstWipe;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.ProviderException;
import java.util.Optional;

/** Wipes this install. */
public final class AppWipe {

    private AppWipe() {}

    /**
     * The wipe of an install's parts, in TRS-LOC-007's order.
     *
     * @param kek the key-encryption key
     * @param store the open store
     * @param media the media store, or null
     * @param keyRoot the wrapped data key's file
     * @param cancelWork cancels the scheduled work
     * @return the wipe, ready to execute
     */
    public static EmergencyWipe plan(
            final KekStore kek,
            final LocalStore store,
            final MediaObjectStore media,
            final File keyRoot,
            final KeysFirstWipe.WipeAction cancelWork) {
        return new EmergencyWipe(kek, store, media)
                .withKeyRoot(() -> deleteFile(keyRoot))
                .withScheduledWork(cancelWork);
    }

    /**
     * Runs the emergency wipe of this install.
     *
     * @param context the application context
     * @param confirmation the typed confirmation
     * @return true when every key-material stage completed, so what is left is unreadable
     * @throws IllegalArgumentException if the confirmation is for another action
     */
    public static boolean execute(final Context context, final DeliberateConfirmation.Confirmation confirmation) {
        if (confirmation == null || confirmation.action() != DeliberateConfirmation.Action.EMERGENCY_WIPE) {
            throw new IllegalArgumentException("emergency wipe requires a confirmation issued for emergency wipe");
        }
        final File keyRoot = AppBoot.keyRootFile(context);
        try {
            final Optional<KeyRootFile.Root> root = KeyRootFile.read(keyRoot);
            if (root.isPresent()) {
                final KekStore kek =
                        AndroidKekStore.open(AppBoot.KEK_ALIAS, root.get().protection());
                final LocalStore store = AppBoot.openStore(
                        context, DataKeyHierarchy.restore(kek, root.get().wrappedRoot()), System::currentTimeMillis);
                final MediaObjectStore media = AppBoot.openMediaStore(context).orElse(null);
                return plan(kek, store, media, keyRoot, () -> {
                            RelayJobs.cancelAll(context);
                            AwarePermission.forget(context);
                        })
                        .execute(confirmation)
                        .cryptoErasureHolds();
            }
        } catch (final IOException
                | GeneralSecurityException
                | StoreException
                | ProviderException
                | IllegalStateException unopenable) {
            // Fall through: wipe what is on disk without the keystore.
        }
        return withoutKeystore(context, keyRoot);
    }

    private static boolean withoutKeystore(final Context context, final File keyRoot) {
        boolean keyGone;
        try {
            deleteFile(keyRoot);
            keyGone = true;
        } catch (final StoreException notDeleted) {
            keyGone = false;
        }
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        deleteTree(new File(context.getNoBackupFilesDir(), AppBoot.MEDIA_DIRECTORY));
        AwarePermission.forget(context);
        RelayJobs.cancelAll(context);
        return keyGone;
    }

    private static void deleteFile(final File file) throws StoreException {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (final IOException notDeleted) {
            throw new StoreException(StoreException.Reason.ENGINE, "key root not deleted", notDeleted);
        }
    }

    private static void deleteTree(final File dir) {
        final File[] children = dir.listFiles();
        if (children != null) {
            for (final File child : children) {
                deleteTree(child);
            }
        }
        if (!dir.delete() && dir.exists()) {
            dir.deleteOnExit();
        }
    }
}

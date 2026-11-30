/*
 * Lumos - android-app/app / Tests: the install's wipe runs its stages in TRS-LOC-007's order and leaves nothing.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-LOC-007, SRS-SAF-010
 * ADRs: ADR-003
 * Threading: test-only
 * Notes: A wipe integration test over the real pieces an install has: the
 * software KEK, the sealed store with one row of every kind, an encrypted
 * photo file, the wrapped data key's file and a scheduled-work flag. The order
 * is the owner's keys-first ruling: KEK, wrapped data key, store keys; then
 * rows, photo files, scheduled work.
 */

package com.lumos.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.media.MediaObjectStore;
import com.lumos.app.safety.DeliberateConfirmation;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.RecordKind;
import com.lumos.app.wipe.EmergencyWipe;
import com.lumos.app.wipe.KeysFirstWipe;
import com.lumos.app.wipe.WipeCoverage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppWipeTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String PHRASE = "erase everything";

    @TempDir
    Path dir;

    private static DeliberateConfirmation.Confirmation confirmation() throws Exception {
        return DeliberateConfirmation.issue(DeliberateConfirmation.Action.EMERGENCY_WIPE, PHRASE, NOW)
                .confirm(PHRASE, NOW + 1);
    }

    @Test
    void theInstallsWipeRunsKeysFirstThenEverythingElseAndLeavesNothing() throws Exception {
        try (Fixtures.Stack stack = Fixtures.openInMemory()) {
            for (final RecordKind kind : RecordKind.values()) {
                final byte[] payload = LocalStore.payloadOf("private-" + kind);
                stack.store()
                        .put(
                                kind,
                                kind.name().toLowerCase(Locale.ROOT),
                                payload,
                                kind.isLookedUpByTag() ? payload : null);
            }
            final Path mediaDir = Files.createDirectories(dir.resolve("media"));
            final MediaObjectStore media = new MediaObjectStore(mediaDir, new byte[32]);
            media.put(new byte[] {1, 2, 3});
            final File keyRoot = Files.write(dir.resolve("lumos-key-root.bin"), new byte[] {9})
                    .toFile();
            final AtomicBoolean workCancelled = new AtomicBoolean();

            final EmergencyWipe wipe =
                    AppWipe.plan(stack.kek(), stack.store(), media, keyRoot, () -> workCancelled.set(true));
            final EmergencyWipe.Outcome outcome = wipe.execute(confirmation());

            final List<String> order = new ArrayList<>();
            final List<KeysFirstWipe.Phase> phases = new ArrayList<>();
            for (final KeysFirstWipe.StageResult r : outcome.report().results()) {
                order.add(r.name());
                phases.add(r.phase());
                assertTrue(r.succeeded(), r.name() + " failed");
            }
            assertEquals(
                    List.of(
                            EmergencyWipe.STAGE_KEK,
                            EmergencyWipe.STAGE_KEY_ROOT,
                            EmergencyWipe.STAGE_STORE_KEYS,
                            EmergencyWipe.STAGE_LOCAL_RECORDS,
                            EmergencyWipe.STAGE_MEDIA_OBJECTS,
                            EmergencyWipe.STAGE_SCHEDULED_WORK),
                    order);
            assertEquals(
                    List.of(
                            KeysFirstWipe.Phase.KEY_MATERIAL,
                            KeysFirstWipe.Phase.KEY_MATERIAL,
                            KeysFirstWipe.Phase.KEY_MATERIAL,
                            KeysFirstWipe.Phase.CONTENT,
                            KeysFirstWipe.Phase.CONTENT,
                            KeysFirstWipe.Phase.CONTENT),
                    phases);

            assertTrue(outcome.cryptoErasureHolds());
            assertTrue(stack.kek().isDestroyed(), "the KEK, and with it the key alias, is gone");
            assertFalse(keyRoot.exists(), "the wrapped data key is gone");
            for (final RecordKind kind : RecordKind.values()) {
                assertEquals(0, stack.store().count(kind), kind + " survived");
            }
            try (var left = Files.list(mediaDir)) {
                assertEquals(0, left.count(), "no photo file is left, even as ciphertext");
            }
            assertTrue(workCancelled.get(), "the scheduled relay work is cancelled");
        }
    }

    @Test
    void whatTheWipeCoversIsSaidOutLoudAndOnlyVenueTokensArePending() throws Exception {
        try (Fixtures.Stack stack = Fixtures.openInMemory()) {
            final MediaObjectStore media =
                    new MediaObjectStore(Files.createDirectories(dir.resolve("m")), new byte[32]);
            final WipeCoverage coverage = AppWipe.plan(
                            stack.kek(), stack.store(), media, dir.resolve("k").toFile(), () -> {})
                    .coverage();
            final StringBuilder covered = new StringBuilder();
            for (final WipeCoverage.Item item : coverage.covered()) {
                covered.append(item.what()).append(' ');
            }
            final String all = covered.toString().toLowerCase(Locale.ROOT);
            for (final String thing : List.of(
                    "cryptographic state",
                    "profile",
                    "conversations",
                    "messages",
                    "queued packets",
                    "cached objects",
                    "scheduled background work",
                    "block list")) {
                assertTrue(all.contains(thing), "the covered list does not name " + thing);
            }
            assertEquals(1, coverage.notYetBuilt().size());
            assertTrue(coverage.notYetBuilt().get(0).what().contains("venue tokens"));
            assertTrue(coverage.notYetBuilt().get(0).status().contains("WP-08"));
        }
    }
}

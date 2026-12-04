/// Lumos - ios-app/shell / The emergency wipe of this install: every store, the key root, the scheduled work.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-SAF-009, SRS-SAF-010, TRS-LOC-007
/// ADRs: ADR-003, ADR-010, ADR-012
/// Threading: a lane, never the main actor (opens the Keychain record and the database)
/// Notes: The Swift side of the Android AppWipe. EmergencyWipe knows the
/// stages; this knows where an install keeps them. plan() is the pure part, so
/// a test pins TRS-LOC-007's order (owner ruling 2026-08-14: keys first): the
/// KEK, the wrapped data key (the key root record), the store's derived keys;
/// then the database rows, the photo files, the scheduled relay work.
///
/// If the key root cannot be opened (a damaged install), the wipe still runs
/// without it: the key root record is deleted first, which leaves the database
/// and photos unreadable for good, then the files themselves go. Someone in
/// danger must never be told "could not wipe" because a key was already
/// broken. The app ends the process afterwards, so nothing unlocked stays in
/// memory.

import Foundation

/// Wipes this install.
public enum AppWipe {

    /// The wipe of an install's parts, in TRS-LOC-007's order.
    /// - Parameters:
    ///   - kek: the key-encryption key
    ///   - store: the open store
    ///   - media: the media store, or nil
    ///   - vault: where the key root record lives
    ///   - cancelWork: cancels the scheduled work
    /// - Returns: the wipe, ready to execute
    public static func plan(
        kek: KekStore, store: LocalStore, media: MediaObjectStore?, vault: KeyRootVault,
        cancelWork: @escaping () throws -> Void
    ) -> EmergencyWipe {
        EmergencyWipe(
            kek: kek, store: store, media: media, keyRoot: { try vault.delete() },
            scheduledWork: cancelWork)
    }

    /// Runs the emergency wipe of this install.
    /// - Parameters:
    ///   - config: the install's configuration
    ///   - confirmation: the typed confirmation
    ///   - cancelWork: cancels the scheduled work
    /// - Returns: true when every key-material stage completed, so what is left is unreadable
    /// - Throws: ``NotConfirmed/malformedChallenge`` if the confirmation is for another action
    public static func execute(
        _ config: BootConfig, confirmation: DeliberateConfirmation.Confirmation,
        cancelWork: @escaping () throws -> Void
    ) throws -> Bool {
        guard confirmation.action == .emergencyWipe else { throw NotConfirmed.malformedChallenge }
        if let root = try? KeyRoot.open(from: config.vault),
            let store = try? AppBoot.openStore(root, config)
        {
            let media = try? AppBoot.openMediaStore(root, config)
            return try plan(kek: root.kek, store: store, media: media, vault: config.vault, cancelWork: cancelWork)
                .execute(confirmation: confirmation).cryptoErasureHolds
        }
        return withoutKeyRoot(config, cancelWork: cancelWork)
    }

    private static func withoutKeyRoot(_ config: BootConfig, cancelWork: () throws -> Void) -> Bool {
        let keyGone = (try? config.vault.delete()) != nil
        let files = FileManager.default
        for suffix in [""] + BackupExclusion.sqliteSidecarSuffixes {
            try? files.removeItem(atPath: config.databaseURL.path + suffix)
        }
        try? files.removeItem(at: AppBoot.mediaDirectory(config))
        try? cancelWork()
        return keyGone
    }
}

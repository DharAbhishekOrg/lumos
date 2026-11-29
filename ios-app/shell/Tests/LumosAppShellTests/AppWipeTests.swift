/// Lumos - LumosAppShellTests / The install's wipe runs its stages in TRS-LOC-007's order and leaves nothing.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-LOC-007, SRS-SAF-010, SRS-SAF-009
/// ADRs: ADR-003
/// Threading: test-only
/// Notes: The Swift side of the Android AppWipeTest. A wipe integration test
/// over a real onboarded install on a SQLite file: the key root record in a
/// vault, the store with an identity and one row of every kind, a photo file,
/// and a scheduled-work flag. Then the same install wiped with its key root
/// already unreadable, which must still erase what is on disk.

import Foundation
import XCTest
@testable import LumosAppShell

final class AppWipeTests: XCTestCase {

    private let clock = TestClock(1_700_000_000_000)
    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-wipe-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    private func config(_ vault: KeyRootVault) -> BootConfig {
        let clock = self.clock
        return BootConfig(relayBaseURL: "", databaseURL: directory.appendingPathComponent("lumos.db"), vault: vault,
                          transport: { _ in throw AppBoot.BadRelayBase() }, excludeFromBackup: { _ in },
                          clock: { clock.now() })
    }

    private func confirmation() throws -> DeliberateConfirmation.Confirmation {
        try DeliberateConfirmation.issue(action: .emergencyWipe, requiredPhrase: "erase everything",
                                         nowUtcMillis: 1).confirm(typed: "erase everything", nowUtcMillis: 2)
    }

    /// What an onboarded install has open.
    private struct Install {
        let root: KeyRoot
        let store: LocalStore
        let media: MediaObjectStore
    }

    /// An onboarded install with one row of every kind and one photo.
    @discardableResult
    private func onboardedInstall(_ vault: KeyRootVault) throws -> Install {
        let root = try KeyRoot.create(in: vault, preferHardware: false)
        let store = try AppBoot.openStore(root, config(vault))
        try IdentityRepository(store: store).replace(try IdentityKeyGenerator.generate(kek: root.kek))
        for kind in RecordKind.allCases where kind != .identityKeyRecord {
            let payload = Data("private-\(kind.table)".utf8)
            try store.put(kind: kind, id: kind.table, plaintext: payload, naturalKey: kind.isLookedUpByTag ? payload : nil)
        }
        let media = try AppBoot.openMediaStore(root, config(vault))
        _ = try media.put(Data([1, 2, 3]))
        return Install(root: root, store: store, media: media)
    }

    func testTheInstallsWipeRunsKeysFirstThenEverythingElseAndLeavesNothing() throws {
        let vault = MemoryVault()
        let install = try onboardedInstall(vault)
        let store = install.store
        var workCancelled = false
        let outcome = try AppWipe.plan(kek: install.root.kek, store: store, media: install.media, vault: vault,
                                       cancelWork: { workCancelled = true }).execute(confirmation: try confirmation())

        XCTAssertEqual(outcome.report.results.map(\.name),
                       [EmergencyWipe.stageKek, EmergencyWipe.stageKeyRoot, EmergencyWipe.stageStoreKeys,
                        EmergencyWipe.stageLocalRecords, EmergencyWipe.stageMediaObjects,
                        EmergencyWipe.stageScheduledWork])
        XCTAssertEqual(outcome.report.results.map(\.phase),
                       [.keyMaterial, .keyMaterial, .keyMaterial, .content, .content, .content])
        XCTAssertTrue(outcome.report.results.allSatisfy(\.succeeded))
        XCTAssertTrue(outcome.cryptoErasureHolds)
        XCTAssertNil(try vault.load(), "the wrapped data key is gone")
        for kind in RecordKind.allCases {
            XCTAssertEqual(try store.count(kind: kind), 0, "\(kind) survived")
        }
        let left = try FileManager.default.contentsOfDirectory(atPath: AppBoot.mediaDirectory(config(vault)).path)
        XCTAssertTrue(left.isEmpty, "no photo file is left, even as ciphertext")
        XCTAssertTrue(workCancelled, "the scheduled relay work is cancelled")
        XCTAssertFalse(try AppBoot.isOnboarded(config(vault)), "the next launch starts at onboarding")
    }

    func testAnUnreadableKeyRootStillErasesWhatIsOnDisk() throws {
        let vault = MemoryVault()
        try onboardedInstall(vault)
        vault.record = Data([0xFF, 0x00]) // damaged: KeyRoot.open cannot read it
        var workCancelled = false
        XCTAssertTrue(try AppWipe.execute(config(vault), confirmation: try confirmation(),
                                          cancelWork: { workCancelled = true }))
        XCTAssertNil(try vault.load(), "the damaged record is deleted first")
        XCTAssertFalse(FileManager.default.fileExists(atPath: config(vault).databaseURL.path), "the database is gone")
        XCTAssertFalse(FileManager.default.fileExists(atPath: AppBoot.mediaDirectory(config(vault)).path))
        XCTAssertTrue(workCancelled)
    }

    func testAConfirmationForAnotherActionErasesNothing() throws {
        let vault = MemoryVault()
        try onboardedInstall(vault)
        let reset = try DeliberateConfirmation.issue(action: .identityReset, requiredPhrase: "new identity",
                                                     nowUtcMillis: 1).confirm(typed: "new identity", nowUtcMillis: 2)
        XCTAssertThrowsError(try AppWipe.execute(config(vault), confirmation: reset, cancelWork: {}))
        XCTAssertNotNil(try vault.load(), "nothing was touched")
        XCTAssertTrue(try AppBoot.isOnboarded(config(vault)))
    }

    func testWhatTheWipeCoversIsSaidOutLoudAndOnlyVenueTokensArePending() throws {
        let vault = MemoryVault()
        let install = try onboardedInstall(vault)
        let coverage = AppWipe.plan(kek: install.root.kek, store: install.store, media: install.media, vault: vault,
                                    cancelWork: {}).coverage
        let covered = coverage.covered.map(\.what).joined(separator: " ").lowercased()
        for thing in ["cryptographic state", "profile", "conversations", "messages", "queued packets",
                      "cached objects", "scheduled background work", "block list"] {
            XCTAssertTrue(covered.contains(thing), "the covered list does not name \(thing)")
        }
        XCTAssertEqual(coverage.notYetBuilt.map(\.what), ["venue tokens"])
        XCTAssertTrue(coverage.notYetBuilt[0].status.contains("WP-08"))
    }
}

/// Lumos - ios-app/shell / Post-wipe remnant scan over the real files.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PRI-012, SRS-SAF-009, SRS-SAF-010
/// ADRs: ADR-003
/// Threading: test-only
/// Notes: The iPhone twin of the Android PostWipeRemnantScanTest. The other
/// iPhone wipe tests prove that rows surviving a wipe cannot be opened
/// (crypto-erasure) and that every row is gone; this is the remnant half that
/// SRS-NFR-PRI-012 names, read the way a forensic examiner would: every byte
/// of every file under the install's directory - the database, its WAL and
/// journal, and the media folder - not the store's API.
///
/// The scanner proves it can fail before its pass is believed: a plaintext
/// decoy is planted, found and removed. The documented limit is unchanged:
/// SQLite free pages and flash may hold CIPHERTEXT (threat model LT-14). What
/// this forbids is any PLAINTEXT remnant of a stored value, before or after
/// the wipe - the sealed-row schema and the sealed media objects promise it.

import Foundation
import XCTest

@testable import LumosAppShell

final class PostWipeRemnantScanTests: XCTestCase {

    /// Values the privacy data map classifies as special category.
    private static let specialCategory = [
        "queer, and not looking to explain it", "gender identity: non-binary", "orientation: bisexual"
    ]

    private let clock = TestClock(1_700_000_000_000)
    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-scan-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    private func config(_ vault: KeyRootVault) -> BootConfig {
        let clock = self.clock
        return BootConfig(
            relayBaseURL: "", databaseURL: directory.appendingPathComponent("lumos.db"), vault: vault,
            transport: { _ in throw AppBoot.BadRelayBase() }, excludeFromBackup: { _ in },
            clock: { clock.now() })
    }

    private func confirmation() throws -> DeliberateConfirmation.Confirmation {
        try DeliberateConfirmation.issue(
            action: .emergencyWipe, requiredPhrase: "erase everything",
            nowUtcMillis: 1
        ).confirm(typed: "erase everything", nowUtcMillis: 2)
    }

    private static func sentinel(_ kind: RecordKind) -> String { "remnant-sentinel-\(kind.table)" }

    func testACompletedWipeLeavesNoPlaintextRemnantOfAnyStoredValue() throws {
        let vault = MemoryVault()
        let root = try KeyRoot.create(in: vault, preferHardware: false)
        let store = try AppBoot.openStore(root, config(vault))
        try IdentityRepository(store: store).replace(try IdentityKeyGenerator.generate(kek: root.kek))
        var planted = Self.specialCategory
        for kind in RecordKind.allCases where kind != .identityKeyRecord {
            let payload = Data(Self.sentinel(kind).utf8)
            try store.put(kind: kind, id: kind.table, plaintext: payload, naturalKey: kind.isLookedUpByTag ? payload : nil)
            planted.append(Self.sentinel(kind))
        }
        for value in Self.specialCategory {
            try store.put(kind: .localProfile, plaintext: Data(value.utf8))
        }
        let media = try AppBoot.openMediaStore(root, config(vault))
        _ = try media.put(Data("remnant-sentinel-photo".utf8))
        planted.append("remnant-sentinel-photo")

        try assertScannerCanActuallyFindARemnant()
        for value in planted {
            XCTAssertFalse(
                contains(try everyByte(), Data(value.utf8)),
                "plaintext on disk BEFORE the wipe: the row or object was not sealed: \(value)")
        }

        let outcome = try AppWipe.plan(kek: root.kek, store: store, media: media, vault: vault, cancelWork: {})
            .execute(confirmation: try confirmation())
        XCTAssertTrue(outcome.cryptoErasureHolds, "the scan is only meaningful over a wipe whose key phase completed")
        for kind in RecordKind.allCases {
            XCTAssertEqual(try store.count(kind: kind), 0, "\(kind) survived the wipe")
        }

        let onDisk = try everyByte()
        XCTAssertFalse(onDisk.isEmpty, "the scan must have real files to search, or it proves nothing")
        for value in planted {
            XCTAssertFalse(
                contains(onDisk, Data(value.utf8)), "plaintext remnant found on disk after a completed wipe: \(value)")
        }
    }

    /// Plants a plaintext decoy, proves the scanner finds it, and removes it.
    private func assertScannerCanActuallyFindARemnant() throws {
        let decoy = directory.appendingPathComponent("decoy-remnant.txt")
        let value = Data(Self.specialCategory[0].utf8)
        try value.write(to: decoy)
        XCTAssertTrue(
            contains(try everyByte(), value),
            "the scanner failed to find a remnant that is demonstrably there; its clean verdict would be worthless")
        try FileManager.default.removeItem(at: decoy)
    }

    /// Every byte of every regular file under the install's directory.
    private func everyByte() throws -> Data {
        var out = Data()
        guard let walker = FileManager.default.enumerator(at: directory, includingPropertiesForKeys: nil) else {
            return out
        }
        for case let url as URL in walker {
            var isDirectory: ObjCBool = false
            if FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory), !isDirectory.boolValue {
                out.append(try Data(contentsOf: url))
            }
        }
        return out
    }

    private func contains(_ haystack: Data, _ needle: Data) -> Bool {
        haystack.range(of: needle) != nil
    }
}

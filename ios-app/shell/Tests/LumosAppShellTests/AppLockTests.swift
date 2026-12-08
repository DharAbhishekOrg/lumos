/// Lumos - ios-app/shell / Tests: App Lock and the device-auth policy table.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-003, SRS-NFR-SEC-013, SRS-SAF-009, TRS-TST-001
/// ADRs: ADR-010
/// Threading: test-only
/// Notes: The Android AppLockTest and DeviceAuthPolicyTest, case for case,
/// over a real store on SQLite in memory.

import Foundation
import XCTest

@testable import LumosAppShell

final class AppLockTests: XCTestCase {

    private static let now: Int64 = 1_763_500_000_000

    /// Answers each prompt from a script, and checks what it was asked for.
    private final class ScriptedPrompt: DeviceAuth {
        var next: DeviceAuthResult = .confirmed
        func confirm(_ purpose: DeviceAuthPurpose) -> DeviceAuthResult {
            XCTAssertEqual(purpose, .appUnlock, "the app lock asks for appUnlock and nothing grander")
            return next
        }
    }

    private struct Unlimited: StorageCapacity {
        var usableSpaceBytes: Int64 { Int64.max }
    }

    private var database: Sqlite3Database!
    private var store: LocalStore!

    override func setUpWithError() throws {
        database = try Sqlite3Database(path: ":memory:")
        let hierarchy = try DataKeyHierarchy.create(kek: SoftwareKekStore())
        store = try LocalStore.open(
            database: database, databaseDomainKey: hierarchy.deriveKey(for: .database),
            capacity: Unlimited(), now: { 0 })
    }

    override func tearDown() {
        database?.close()
    }

    func testAbsentRecordMeansNotEnabledAndBackgroundingChangesNothing() throws {
        let lock = AppLock(store: store, deviceAuth: ScriptedPrompt())
        XCTAssertFalse(try lock.isEnabled(), "a protection the person has not added is off")
        try lock.onAppBackgrounded()
        XCTAssertFalse(lock.requiresUnlock, "with the lock off, leaving the app locks nothing")
    }

    func testEnabledLockShutsOnBackgroundAndOpensOnlyOnConfirmed() throws {
        let prompt = ScriptedPrompt()
        let lock = AppLock(store: store, deviceAuth: prompt)
        try lock.enableAfterExplicitUserRequest(atUtcMillis: Self.now)
        XCTAssertTrue(try lock.isEnabled())
        XCTAssertFalse(lock.requiresUnlock, "enabling does not lock the open app")
        try lock.onAppBackgrounded()
        XCTAssertTrue(lock.requiresUnlock, "leaving the app is what locks it")
        prompt.next = .notConfirmed
        XCTAssertEqual(lock.unlock(), .notConfirmed)
        XCTAssertTrue(lock.requiresUnlock, "a failed prompt leaves the lock shut")
        prompt.next = .unavailable
        XCTAssertEqual(lock.unlock(), .unavailable)
        XCTAssertTrue(lock.requiresUnlock, "no device passcode is reported, never treated as a pass")
        prompt.next = .confirmed
        XCTAssertEqual(lock.unlock(), .confirmed)
        XCTAssertFalse(lock.requiresUnlock, "only a confirmation opens the lock")
    }

    func testDisablingTheProtectionDemandsTheSameProofAsPassingIt() throws {
        let prompt = ScriptedPrompt()
        let lock = AppLock(store: store, deviceAuth: prompt)
        try lock.enableAfterExplicitUserRequest(atUtcMillis: Self.now)
        prompt.next = .notConfirmed
        XCTAssertFalse(try lock.disableAfterDeviceAuth(atUtcMillis: Self.now + 1))
        XCTAssertTrue(try lock.isEnabled(), "whoever cannot pass the lock cannot remove it either")
        prompt.next = .unavailable
        XCTAssertFalse(try lock.disableAfterDeviceAuth(atUtcMillis: Self.now + 2))
        XCTAssertTrue(try lock.isEnabled())
        prompt.next = .confirmed
        XCTAssertTrue(try lock.disableAfterDeviceAuth(atUtcMillis: Self.now + 3))
        XCTAssertFalse(try lock.isEnabled())
        try lock.onAppBackgrounded()
        XCTAssertFalse(lock.requiresUnlock, "disabled means backgrounding locks nothing")
    }

    func testTheChoiceSurvivesANewProcessOverTheSameStore() throws {
        try AppLock(store: store, deviceAuth: ScriptedPrompt()).enableAfterExplicitUserRequest(atUtcMillis: Self.now)
        let fresh = AppLock(store: store, deviceAuth: ScriptedPrompt())
        XCTAssertTrue(try fresh.isEnabled(), "the choice is in the record, not the object")
        try fresh.onAppBackgrounded()
        XCTAssertTrue(fresh.requiresUnlock)
    }

    func testTheStoredRecordCarriesTheChoiceAndNothingThatCouldUnlockIt() throws {
        try AppLock(store: store, deviceAuth: ScriptedPrompt()).enableAfterExplicitUserRequest(atUtcMillis: Self.now)
        let raw = try XCTUnwrap(try store.get(kind: .appLock, id: AppLock.appLockID))
        XCTAssertEqual(
            String(bytes: raw, encoding: .utf8), "lumos-app-lock/1\non\n\(Self.now)\n",
            "the whole record, the same bytes as Android: a version line, on|off, and when - no PIN, no secret")
    }

    func testAnUnknownPayloadVersionReadsAsNotEnabled() throws {
        try store.put(kind: .appLock, id: AppLock.appLockID, plaintext: Data("lumos-app-lock/999\non\n0\n".utf8))
        XCTAssertFalse(
            try AppLock(store: store, deviceAuth: ScriptedPrompt()).isEnabled(),
            "a record this build cannot read is not a record saying 'on'")
    }

    func testEveryDeviceAuthPurposeRequiresThePrompt() {
        XCTAssertEqual(
            Set(DeviceAuthPurpose.allCases), [.appUnlock, .emergencyWipe, .recoveryExport, .identityReset],
            "a new purpose must be added here on purpose")
        for purpose in DeviceAuthPurpose.allCases {
            XCTAssertTrue(purpose.requiresDeviceAuth, "\(purpose) would skip the prompt")
        }
    }
}

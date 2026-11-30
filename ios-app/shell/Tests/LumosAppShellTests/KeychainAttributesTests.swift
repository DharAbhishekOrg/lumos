/// Lumos - LumosAppShellTests / Keychain items are added ThisDeviceOnly and never synchronised.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-DAT-012
/// ADRs: ADR-003, ADR-010
/// Threading: test-only
/// Notes: Checks the dictionary KeychainBlobStore adds items with, so no
/// keychain or entitlement is needed: the protection class is
/// AfterFirstUnlockThisDeviceOnly (never migrated, never in an OS backup) and
/// iCloud Keychain synchronisation is never asked for. Whether iOS honours the
/// class during a real backup and restore stays owner-verified on a device
/// (RR-4, TRS-IOS-007). Apple platforms only: Security does not exist on Linux.

#if canImport(Security)
    import Foundation
    import Security
    import XCTest
    @testable import LumosAppShell

    final class KeychainAttributesTests: XCTestCase {

        func testItemsAreAddedThisDeviceOnlyAndNeverSynchronised() {
            let attributes = KeychainBlobStore.itemAttributes(Data([1, 2, 3]), account: "test")
            XCTAssertEqual(
                attributes[kSecAttrAccessible as String] as? String,
                kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String,
                "ThisDeviceOnly: never migrated to a new phone, never in a backup")
            XCTAssertNil(attributes[kSecAttrSynchronizable as String], "never iCloud Keychain")
            XCTAssertEqual(
                attributes[kSecUseDataProtectionKeychain as String] as? Bool, true,
                "the data-protection keychain, where the class governs")
            XCTAssertEqual(attributes[kSecAttrService as String] as? String, KeychainBlobStore.service)
        }
    }
#endif

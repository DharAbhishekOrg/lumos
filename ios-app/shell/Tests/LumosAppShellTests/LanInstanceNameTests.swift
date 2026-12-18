/// Lumos - ios-app/shell / The Wi-Fi advert's instance name is random, fresh and never the device name.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, SRS-TRN-003, TRS-TST-001
/// ADRs: ADR-018
/// Threading: test-only
/// Notes: WP-06 S9b, the twin of Android's LanInstanceNameTest; both hold the
/// same rules: 16 random bytes in lower-case hex, fresh each time, and only
/// hex digits, so no phone or person name can come out.

import XCTest

@testable import LumosAppShell

final class LanInstanceNameTests: XCTestCase {

    func testANameIsSixteenRandomBytesInLowerCaseHex() {
        let name = LanInstanceName.fresh()
        XCTAssertEqual(name.count, 32)
        XCTAssertEqual(LanInstanceName.length, 32)
        XCTAssertTrue(LanInstanceName.isWellFormed(name))
    }

    func testEveryTurnOnGetsAFreshName() {
        var seen = Set<String>()
        for _ in 0..<1000 {
            XCTAssertTrue(seen.insert(LanInstanceName.fresh()).inserted, "a name repeated")
        }
    }

    func testTheNameIsNeverTheDeviceName() {
        let name = LanInstanceName.fresh()
        XCTAssertTrue(name.allSatisfy { ("0"..."9").contains($0) || ("a"..."f").contains($0) })
        XCTAssertFalse(LanInstanceName.isWellFormed("Abhi's iPhone"))
        XCTAssertFalse(LanInstanceName.isWellFormed("iPhone 17 Pro                   "))
    }

    func testMalformedNamesAreRecognised() {
        XCTAssertFalse(LanInstanceName.isWellFormed(nil))
        XCTAssertFalse(LanInstanceName.isWellFormed(""))
        XCTAssertFalse(LanInstanceName.isWellFormed("0123456789ABCDEF0123456789ABCDEF"))
        XCTAssertFalse(LanInstanceName.isWellFormed("0123456789abcdef0123456789abcde"))
    }
}

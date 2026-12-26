/// Lumos - ios-app/shell / The safety number's layout rules.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, SRS-NFR-A11Y-003
/// ADRs: ADR-005
/// Threading: test
/// Notes: WP-06 S11d1, the twin of Android's SafetyNumberTextTest.

import Foundation
import LumosProtocol
import XCTest

@testable import LumosAppShell

final class SafetyNumberTextTests: XCTestCase {

    private let a = Data(repeating: 0x11, count: SafetyNumber.keyLen)
    private let b = Data(repeating: 0xEE, count: SafetyNumber.keyLen)

    func testTwelveGroupsSitInFourRowsOfThreeInReadingOrder() throws {
        let number = try XCTUnwrap(SafetyNumber.derive(a, b))
        let text = SafetyNumberText(number)
        XCTAssertEqual(text.rows.count, 4)
        for row in text.rows {
            XCTAssertEqual(row.count, 3)
            for group in row { XCTAssertEqual(group.count, 5) }
        }
        XCTAssertEqual(text.rows.joined().joined(), number.digits)
    }

    func testAScreenReaderHearsTheGroupsInOrderThenTheEmoji() throws {
        let number = try XCTUnwrap(SafetyNumber.derive(a, b))
        let spoken = SafetyNumberText(number).spoken("Safety number")
        XCTAssertTrue(spoken.hasPrefix("Safety number. \(number.groups[0]), \(number.groups[1])"))
        XCTAssertTrue(spoken.hasSuffix(number.emoji.joined(separator: " ")))
    }

    func testBothPhonesSeeTheSameNumberWhicheverWayRoundTheKeysAre() throws {
        let ab = try XCTUnwrap(SafetyNumber.derive(a, b))
        let ba = try XCTUnwrap(SafetyNumber.derive(b, a))
        XCTAssertEqual(ab, ba)
        XCTAssertEqual(SafetyNumberText(ab), SafetyNumberText(ba))
    }

    func testAKeyOfTheWrongLengthGivesNoNumber() {
        XCTAssertNil(SafetyNumber.derive(Data(count: 31), b))
    }
}

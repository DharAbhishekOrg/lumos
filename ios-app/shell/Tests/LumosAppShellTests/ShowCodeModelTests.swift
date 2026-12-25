/// Lumos - ios-app/shell / The show-code sheet's rules, second by second.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005
/// ADRs: ADR-019, ADR-020
/// Threading: test
/// Notes: WP-06 S11c2, the twin of Android's ShowCodePresenterTest.

import Foundation
import XCTest

@testable import LumosAppShell

final class ShowCodeModelTests: XCTestCase {

    private let t0: Int64 = 1_766_000_000_000
    private var asked: [(MeetByCode.Shown?) -> Void] = []
    private var stopped = 0
    private var drawn: [ShowCodeModel.View] = []
    private var now: Int64 = 0

    private lazy var sheet = ShowCodeModel(
        make: { [unowned self] in asked.append($0) }, stop: { [unowned self] in stopped += 1 },
        clock: { [unowned self] in now }, render: { [unowned self] in drawn.append($0) })

    override func setUp() {
        super.setUp()
        now = t0
    }

    private var last: ShowCodeModel.View { drawn[drawn.count - 1] }

    private func give(_ fill: UInt8, replaceAt: Int64) {
        asked.removeFirst()(MeetByCode.Shown(payload: Data([fill]), replaceAtMillis: replaceAt))
    }

    func testOpeningAsksForACodeAndShowsItWithItsCountdown() {
        sheet.opened()
        XCTAssertEqual(last.phase, .making)
        XCTAssertNil(last.payload)
        give(7, replaceAt: t0 + 161_000)
        XCTAssertEqual(last.phase, .showing)
        XCTAssertEqual(last.payload, Data([7]))
        XCTAssertEqual(last.countdown, "2:41")
        now += 1_500
        sheet.tick()
        XCTAssertEqual(last.countdown, "2:40", "a partial second still counts as a second left")
    }

    func testWhenTheCodesTimeIsUpAFreshOneReplacesItAndOnlyOneIsAskedFor() {
        sheet.opened()
        give(1, replaceAt: t0 + 10_000)
        now = t0 + 10_000
        sheet.tick()
        sheet.tick()
        XCTAssertEqual(asked.count, 1, "one request, however many ticks")
        XCTAssertEqual(last.countdown, "0:00")
        give(2, replaceAt: t0 + 190_000)
        XCTAssertEqual(last.payload, Data([2]))
        XCTAssertEqual(last.countdown, "3:00")
    }

    func testWhenSomeoneIsAcceptedTheCodeComesDownAndTheSheetSaysSo() {
        sheet.opened()
        give(1, replaceAt: t0 + 100_000)
        sheet.shownTo()
        XCTAssertEqual(last.phase, .used)
        XCTAssertNil(last.payload, "no code left on screen")
        XCTAssertEqual(stopped, 1)
        now = t0 + 200_000
        sheet.tick()
        XCTAssertTrue(asked.isEmpty, "no new code after it was used")
    }

    func testWithVisibleNearbyOffTheSheetSaysSoInsteadOfACode() {
        sheet.opened()
        asked.removeFirst()(nil)
        XCTAssertEqual(last.phase, .notVisible)
        XCTAssertNil(last.payload)
    }

    func testClosingTakesTheCodeDownAndALateCodeIsNotShown() {
        sheet.opened()
        sheet.closed()
        XCTAssertEqual(stopped, 1)
        let before = drawn.count
        give(1, replaceAt: t0 + 100_000)
        XCTAssertEqual(drawn.count, before, "nothing drawn after closing")
        XCTAssertEqual(stopped, 2, "the late code is taken down too")
    }

    func testTheClockReadsMinutesAndTwoDigitSeconds() {
        XCTAssertEqual(ShowCodeModel.clock(-3), "0:00")
        XCTAssertEqual(ShowCodeModel.clock(9), "0:09")
        XCTAssertEqual(ShowCodeModel.clock(180), "3:00")
        XCTAssertEqual(ShowCodeModel.clock(605), "10:05")
    }
}

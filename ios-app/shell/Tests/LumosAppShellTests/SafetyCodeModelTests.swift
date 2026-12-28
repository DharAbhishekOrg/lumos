/// Lumos - ios-app/shell / The safety-code sheet's rules.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, TRS-UX-005
/// ADRs: ADR-005, ADR-019
/// Threading: test
/// Notes: WP-06 S11d2b, the twin of Android's SafetyCodePresenterTest.

import Foundation
import XCTest

@testable import LumosAppShell

final class SafetyCodeModelTests: XCTestCase {

    private let t0: Int64 = 1_766_000_000_000
    private let lifeMs: Int64 = 180_000
    private var makes: [(SafetyCodes.Shown?) -> Void] = []
    private var scanned: [Data] = []
    private var answers: [(SafetyCodes.Outcome) -> Void] = []
    private var drawn: [SafetyCodeModel.View] = []
    private var now: Int64 = 0

    private lazy var sheet = SafetyCodeModel(
        make: { [unowned self] done in makes.append(done) },
        scan: { [unowned self] payload, done in
            scanned.append(payload)
            answers.append(done)
        },
        clock: { [unowned self] in now }, render: { [unowned self] in drawn.append($0) })

    override func setUp() {
        super.setUp()
        now = t0
    }

    private var last: SafetyCodeModel.View { drawn[drawn.count - 1] }

    private func shown(_ fill: UInt8, _ expiresAt: Int64) -> SafetyCodes.Shown {
        SafetyCodes.Shown(payload: Data(repeating: fill, count: 42), expiresAtMillis: expiresAt)
    }

    func testShowMakesACodeCountsDownAndMakesAFreshOneWhenItRunsOut() {
        sheet.opened(first: .show, cameraAllowed: false)
        XCTAssertEqual(last.phase, .making)
        makes[0](shown(1, t0 + lifeMs))
        XCTAssertEqual(last.phase, .showing)
        XCTAssertEqual(last.secondsLeft, 180)
        XCTAssertEqual(last.countdown, "3:00")
        now += 179_500
        sheet.tick()
        XCTAssertEqual(last.countdown, "0:01")
        now += 500
        sheet.tick()
        sheet.tick()
        XCTAssertEqual(makes.count, 2, "one fresh code, however many ticks")
        makes[1](shown(2, now + lifeMs))
        XCTAssertEqual(last.payload, Data(repeating: 2, count: 42))
    }

    func testAChatWithNoPinnedIdentityHasNoCode() {
        sheet.opened(first: .show, cameraAllowed: false)
        makes[0](nil)
        XCTAssertEqual(last.phase, .unavailable)
        XCTAssertNil(last.payload)
    }

    func testScanAsksForTheCameraOnlyWhenNeededAndANoPointsToSettings() {
        sheet.opened(first: .scan, cameraAllowed: false)
        XCTAssertEqual(last.phase, .cameraNeeded)
        XCTAssertFalse(last.cameraOn)
        sheet.cameraAnswered(false)
        XCTAssertEqual(last.phase, .cameraOff)
        sheet.cameraAnswered(true)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertTrue(last.cameraOn)
        sheet.cameraUnavailable()
        XCTAssertEqual(last.phase, .noCamera)
    }

    func testAMatchSaysVerifiedAndAMismatchSaysSoWithTryAgain() {
        sheet.opened(first: .scan, cameraAllowed: true)
        sheet.read(Data([1, 2, 3]))
        XCTAssertEqual(last.phase, .checking)
        XCTAssertTrue(last.cameraOn)
        XCTAssertFalse(last.reading)
        sheet.read(Data([4]))
        XCTAssertEqual(scanned.count, 1, "one code checked at a time")
        answers[0](.mismatch)
        XCTAssertEqual(last.phase, .mismatch)
        sheet.retry()
        sheet.read(Data([1, 2, 3]))
        XCTAssertEqual(scanned.count, 2, "after Try again the same code is read afresh")
        answers[1](.match)
        XCTAssertEqual(last.phase, .verified)
        XCTAssertFalse(last.cameraOn, "the camera stops once Verified")
    }

    func testAnotherQrOrAnExpiredCodeOnlyChangesTheHintAndIsNotReadAgain() {
        sheet.opened(first: .scan, cameraAllowed: true)
        sheet.read(Data([9]))
        answers[0](.notASafetyCode)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertEqual(last.hint, .notASafetyCode)
        sheet.read(Data([9]))
        XCTAssertEqual(scanned.count, 1)
        sheet.read(Data([8]))
        answers[1](.expired)
        XCTAssertEqual(last.hint, .ranOut)
    }

    func testTheTabsKeepTheirOwnStateAndCodesAreReadOnlyOnScan() {
        sheet.opened(first: .show, cameraAllowed: true)
        makes[0](shown(1, t0 + lifeMs))
        sheet.read(Data([1]))
        XCTAssertTrue(scanned.isEmpty, "nothing is read while showing")
        sheet.switchTo(.scan)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertNil(last.payload)
        sheet.switchTo(.show)
        XCTAssertEqual(last.phase, .showing)
        sheet.closed()
        let before = drawn.count
        sheet.tick()
        sheet.read(Data([1]))
        XCTAssertEqual(drawn.count, before, "nothing after close")
    }
}

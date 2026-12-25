/// Lumos - ios-app/shell / The scan sheet's rules, from the camera question to connected.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005
/// ADRs: ADR-019
/// Threading: test
/// Notes: WP-06 S11c2c, the twin of Android's ScanCodePresenterTest.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

final class ScanCodeModelTests: XCTestCase {

    private let t0: Int64 = 1_766_000_000_000
    private var t0Sec: UInt64 { UInt64(t0 / 1000) }
    private let lifeSec: UInt64 = 120
    private var scanned: [QrBootstrap.Meet] = []
    private var answers: [(Bool) -> Void] = []
    private var cancelled = 0
    private var drawn: [ScanCodeModel.View] = []
    private var now: Int64 = 0

    private lazy var sheet = ScanCodeModel(
        scan: { [unowned self] meet, accepted in
            scanned.append(meet)
            answers.append(accepted)
        },
        cancel: { [unowned self] in cancelled += 1 },
        clock: { [unowned self] in now }, render: { [unowned self] in drawn.append($0) })

    override func setUp() {
        super.setUp()
        now = t0
    }

    private var last: ScanCodeModel.View { drawn[drawn.count - 1] }

    private func code(_ fill: UInt8, expiresAt: UInt64) -> Data {
        QrBootstrap.encode(
            QrBootstrap.Meet(
                eid: Data(repeating: fill, count: Hello.eidLen),
                token: Data(repeating: fill + 1, count: QrBootstrap.tokenLen), expiresAt: expiresAt))
    }

    func testTheCameraIsAskedForOnlyWhenNotAllowedAndASayNoPointsToSettings() {
        sheet.opened(visible: true, cameraAllowed: true)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertTrue(last.reading)
        sheet.closed()

        sheet.opened(visible: true, cameraAllowed: false)
        XCTAssertEqual(last.phase, .cameraNeeded)
        XCTAssertFalse(last.reading)
        sheet.cameraAnswered(false)
        XCTAssertEqual(last.phase, .cameraOff)
        sheet.cameraAnswered(true)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertEqual(last.hint, .point)
    }

    func testACameraThatCannotStartSaysSoAndReadsNothing() {
        sheet.opened(visible: true, cameraAllowed: true)
        sheet.cameraUnavailable()
        XCTAssertEqual(last.phase, .noCamera)
        XCTAssertFalse(last.reading)
        sheet.read(code(0x5A, expiresAt: t0Sec + lifeSec))
        XCTAssertTrue(scanned.isEmpty)
    }

    func testWithVisibleNearbyOffThereIsNobodyToMeetAndTheCameraIsNotAsked() {
        sheet.opened(visible: false, cameraAllowed: false)
        XCTAssertEqual(last.phase, .notVisible)
        sheet.cameraAnswered(true)
        XCTAssertEqual(last.phase, .notVisible)
        sheet.read(code(0x5A, expiresAt: t0Sec + lifeSec))
        XCTAssertTrue(scanned.isEmpty)
    }

    func testAGoodCodeStopsReadingAndConnectsOnce() {
        sheet.opened(visible: true, cameraAllowed: true)
        let good = code(0x5A, expiresAt: t0Sec + lifeSec)
        sheet.read(good)
        XCTAssertEqual(last.phase, .connecting)
        XCTAssertFalse(last.reading)
        XCTAssertEqual(scanned.count, 1)
        XCTAssertEqual(scanned[0].token, QrBootstrap.decode(good).1?.token)
        sheet.read(good)
        XCTAssertEqual(scanned.count, 1)
        answers[0](true)
        XCTAssertEqual(last.phase, .connecting)
        sheet.met()
        XCTAssertEqual(last.phase, .met)
        sheet.closed()
        XCTAssertEqual(cancelled, 0)
    }

    func testOtherQrsAndRunOutCodesOnlyChangeTheHintOnce() {
        sheet.opened(visible: true, cameraAllowed: true)
        let before = drawn.count
        sheet.read(Data())
        sheet.read(Data("https://example.com".utf8))
        XCTAssertEqual(last.hint, .notLumos)
        sheet.read(Data("https://example.com".utf8))
        XCTAssertEqual(drawn.count, before + 1)
        // Within the allowed clock skew a code still counts; past it, it has run out.
        sheet.read(code(0x5A, expiresAt: t0Sec - UInt64(LumosConstants.meshClockSkewSecDefault) - 1))
        XCTAssertEqual(last.hint, .ranOut)
        XCTAssertEqual(last.phase, .looking)
        XCTAssertTrue(scanned.isEmpty)
    }

    func testARefusedOrUntakenCodeSaysNotConfirmedAndTryAgainReadsAfresh() {
        sheet.opened(visible: true, cameraAllowed: true)
        let good = code(0x5A, expiresAt: t0Sec + lifeSec)
        sheet.read(good)
        answers[0](false)
        XCTAssertEqual(last.phase, .notConfirmed)
        sheet.read(good)
        XCTAssertEqual(scanned.count, 1)
        sheet.retry()
        XCTAssertEqual(last.phase, .looking)
        sheet.read(good)
        XCTAssertEqual(scanned.count, 2)
        sheet.notConfirmed()
        XCTAssertEqual(last.phase, .notConfirmed)
        sheet.met()
        XCTAssertEqual(last.phase, .notConfirmed)
    }

    func testClosingWhileConnectingLetsTheCodeGoAndLateAnswersAreIgnored() {
        sheet.opened(visible: true, cameraAllowed: true)
        sheet.read(code(0x5A, expiresAt: t0Sec + lifeSec))
        let before = drawn.count
        sheet.closed()
        XCTAssertEqual(cancelled, 1)
        answers[0](false)
        sheet.met()
        sheet.notConfirmed()
        XCTAssertEqual(drawn.count, before)
        sheet.closed()
        XCTAssertEqual(cancelled, 1)
    }
}

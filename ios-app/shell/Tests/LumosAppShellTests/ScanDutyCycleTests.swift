/// Lumos - ios-app/shell / The register duty cycle and its saving pace, on virtual time.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NBY-005, SRS-NFR-BAT-001, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TST-001
/// ADRs: ADR-002
/// Threading: test-only
/// Notes: WP-06 S8i, the twin of the Android ScanDutyCycleTest. A fake
/// schedule holds the pending phase, so a day of cycling is a loop of fires.

import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

final class ScanDutyCycleTests: XCTestCase {

    private final class FakeScanner: BleScanning {
        var transitions: [String] = []
        var failure: ((BleScanFailure) -> Void)?

        func start(onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void) {
            transitions.append("start")
            failure = onFailure
        }

        func stop() { transitions.append("stop") }
    }

    /// One pending phase at a time, as the cycle schedules it.
    private final class FakeSchedule {
        var pending: (delay: Int, task: () -> Void)?
        var now = 0

        lazy var schedule: ScanDutyCycle.Schedule = { [unowned self] delay, task in
            self.pending = (delay, task)
            return { [weak self] in self?.pending = nil }
        }

        /// Runs phases until `millis` of virtual time have passed.
        func advance(by millis: Int) {
            let end = now + millis
            while let next = pending, now + next.delay <= end {
                now += next.delay
                pending = nil
                next.task()
            }
            if var next = pending {
                next.delay -= end - now
                pending = next
            }
            now = end
        }
    }

    private let scanner = FakeScanner()
    private let clock = FakeSchedule()

    private func starts() -> Int { scanner.transitions.filter { $0 == "start" }.count }

    func testEveryPaceSitsInsideTheRegisterBounds() {
        for mode in ScanDutyCycle.Mode.allCases {
            XCTAssertTrue(mode.withinRegisterBounds, "\(mode) implies \(mode.dutyPct)% duty")
        }
        XCTAssertEqual(ScanDutyCycle.Mode.foreground.onMillis, LumosConstants.scanWindowFgMSOn)
        XCTAssertEqual(ScanDutyCycle.Mode.foreground.offMillis, LumosConstants.scanWindowFgMSOff)
    }

    func testSavingKeepsTheOnWindowAndStretchesTheOffWindowToTheRegisterFloor() {
        let saving = ScanDutyCycle.Mode.saving
        XCTAssertEqual(saving.onMillis, ScanDutyCycle.Mode.foreground.onMillis, "a window still finds people")
        XCTAssertEqual(saving.dutyPct, LumosConstants.scanWindowFgMSDutyMinPCT, "exactly the register floor")
        XCTAssertGreaterThan(saving.offMillis, ScanDutyCycle.Mode.foreground.offMillis)
    }

    func testTheCycleAlternatesOnTheRegisterWindowsAndMakesExactlyTheBudgetedWindows() {
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        XCTAssertTrue(cycle.scanning)
        clock.advance(by: ScanDutyCycle.Mode.foreground.onMillis)
        XCTAssertFalse(cycle.scanning, "the on window ends on time")
        clock.advance(by: ScanDutyCycle.Mode.foreground.offMillis)
        XCTAssertTrue(cycle.scanning, "the off window ends on time")

        let period = ScanDutyCycle.Mode.foreground.onMillis + ScanDutyCycle.Mode.foreground.offMillis
        clock.advance(by: 5 * period)
        XCTAssertEqual(starts(), 7, "one scan window per period, never more")
        cycle.stop()
    }

    func testThePaceIsAskedAtEveryOnWindowAndAChangeIsReportedOnce() {
        var pace = ScanDutyCycle.Mode.foreground
        var reported: [ScanDutyCycle.Mode] = []
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { pace }, onPace: { reported.append($0) })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })

        pace = .saving
        clock.advance(by: ScanDutyCycle.Mode.foreground.onMillis + ScanDutyCycle.Mode.foreground.offMillis)
        XCTAssertEqual(cycle.mode, .saving)
        XCTAssertEqual(reported, [.saving])

        let before = starts()
        clock.advance(by: ScanDutyCycle.Mode.saving.onMillis + ScanDutyCycle.Mode.foreground.offMillis)
        XCTAssertEqual(starts(), before, "the off-window is the saving one")
        clock.advance(by: ScanDutyCycle.Mode.saving.offMillis - ScanDutyCycle.Mode.foreground.offMillis)
        XCTAssertEqual(reported, [.saving], "no repeat report while the pace holds")

        pace = .foreground
        clock.advance(by: ScanDutyCycle.Mode.saving.onMillis + ScanDutyCycle.Mode.saving.offMillis)
        XCTAssertEqual(reported, [.saving, .foreground], "back to normal")
        cycle.stop()
    }

    func testAPaceWithNoAnswerCountsAsSavingNeverFaster() {
        let cycle = ScanDutyCycle(scanner: scanner, schedule: clock.schedule, pace: { nil }, onPace: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        XCTAssertEqual(cycle.mode, .saving)
        cycle.stop()
    }

    func testAScanFailureStopsTheCycleAndIsDelivered() {
        var delivered: BleScanFailure?
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { delivered = $0 })
        scanner.failure?(.poweredOff)
        XCTAssertNotNil(delivered)
        XCTAssertFalse(cycle.scanning, "a refusing radio is not hot-looped")
        let count = scanner.transitions.count
        clock.advance(by: 45_000)
        XCTAssertEqual(scanner.transitions.count, count, "the cycle stays stopped")
    }

    func testStopIsIdempotentAndCancelsTheNextPhase() {
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        cycle.stop()
        cycle.stop()
        clock.advance(by: 45_000)
        XCTAssertEqual(scanner.transitions, ["start", "stop"], "no phase may fire after stop")
    }

    func testThePaceBoxRecordsTheLastWindow() {
        let pace = ScanPace()
        XCTAssertFalse(pace.saving)
        pace.record(.saving)
        XCTAssertTrue(pace.saving)
        pace.record(.foreground)
        XCTAssertFalse(pace.saving)
    }

    func testEachFinishedCycleReportsItsSightingsToTheLadder() {
        // S8j (TRS-ENV-003): the ladder learns how each window went.
        let mode = ScanDutyCycle.Mode.foreground
        var cycles: [Int] = []
        var onSighting: ((BleSighting) -> Void)?
        let radio = SightingScanner { onSighting = $0 }
        let cycle = ScanDutyCycle(scanner: radio, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.attachLadder(onMillis: { $0.onMillis }, cycleCompleted: { cycles.append($0) })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        let sighting = BleSighting(linkToken: "peer", serviceData: nil, rssiDbm: -60, atMillis: 0)
        onSighting?(sighting)
        onSighting?(sighting)
        clock.advance(by: mode.onMillis + mode.offMillis)
        clock.advance(by: mode.onMillis)
        XCTAssertEqual(cycles, [2, 0], "two sightings, then an empty window")
        cycle.stop()
    }

    func testTheForegroundWindowTakesTheLaddersOnWindow() {
        let mode = ScanDutyCycle.Mode.foreground
        let longer = mode.onMillis + mode.onMillis / 4
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.attachLadder(onMillis: { _ in longer }, cycleCompleted: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        clock.advance(by: mode.onMillis)
        XCTAssertTrue(cycle.scanning, "the longer window is still open when the base one would have closed")
        clock.advance(by: longer - mode.onMillis)
        XCTAssertFalse(cycle.scanning, "and closes exactly at the ladder's window")
        cycle.stop()
    }

    func testTheLadderNeverAppliesAtTheSavingPace() {
        let cycle = ScanDutyCycle(scanner: scanner, schedule: clock.schedule, pace: { .saving }, onPace: { _ in })
        cycle.attachLadder(onMillis: { $0.onMillis * 2 }, cycleCompleted: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        clock.advance(by: ScanDutyCycle.Mode.saving.onMillis)
        XCTAssertFalse(cycle.scanning, "the saving on-window, not the ladder's: degradation never spends more radio")
        cycle.stop()
    }

    func testALadderWindowPastTheDutyCeilingIsRefusedForTheBaseOne() {
        let mode = ScanDutyCycle.Mode.foreground
        let cycle = ScanDutyCycle(
            scanner: scanner, schedule: clock.schedule, pace: { .foreground }, onPace: { _ in })
        cycle.attachLadder(onMillis: { $0.offMillis * 10 }, cycleCompleted: { _ in })
        cycle.start(onSighting: { _ in }, onFailure: { _ in })
        clock.advance(by: mode.onMillis)
        XCTAssertFalse(cycle.scanning, "a window past duty_max_pct never runs; the base window is used")
        cycle.stop()
    }

    /// A scanner that hands its sighting callback to the test.
    private final class SightingScanner: BleScanning {
        private let hand: (@escaping (BleSighting) -> Void) -> Void
        init(_ hand: @escaping (@escaping (BleSighting) -> Void) -> Void) { self.hand = hand }
        func start(onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void) {
            hand(onSighting)
        }
        func stop() {}
    }
}

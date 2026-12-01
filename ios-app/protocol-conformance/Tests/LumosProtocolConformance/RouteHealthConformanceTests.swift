/// Lumos - LumosProtocolConformance / The route-health family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-NFR-REL-008, SRS-NFR-BAT-006, TRS-PAT-002, TRS-TST-001
/// ADRs: ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: backoff table, retry budget and
/// breaker timelines from the committed file, plus the jitter bounds and
/// the budget re-asserted here.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class RouteHealthConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/route_health.json"

    func testCommittedBackoffTableMatches() throws {
        let file = try Vectors.load(path, root: root)
        let cases = try Vectors.array(file, "backoff")
        XCTAssertFalse(cases.isEmpty, "an empty backoff table proves nothing")
        for c in cases {
            let attempt = try Vectors.int(c, "attempt")
            let draw = UInt16(try Vectors.int(c, "draw"))
            XCTAssertEqual(Int64(try Vectors.int(c, "backoff_ms")), RouteHealth.backoffMS(attempt), "attempt \(attempt)")
            XCTAssertEqual(
                Int64(try Vectors.int(c, "jittered_ms")), RouteHealth.jitteredBackoffMS(attempt, draw: draw),
                "attempt \(attempt) draw \(draw)")
        }
    }

    func testCommittedRetryBudgetMatches() throws {
        let file = try Vectors.load(path, root: root)
        XCTAssertEqual(try Vectors.int(file, "retry_budget"), RouteHealth.retryBudget, "retry_budget")
        let cases = try Vectors.array(file, "next_attempt")
        XCTAssertFalse(cases.isEmpty, "an empty budget table proves nothing")
        for c in cases {
            let used = try Vectors.int(c, "attempts_used")
            let draw = UInt16(try Vectors.int(c, "draw"))
            let delay = RouteHealth.nextAttemptDelayMS(used, draw: draw)
            XCTAssertEqual(Vectors.bool(c, "ok"), delay != nil, "used \(used) draw \(draw): ok")
            if let delay {
                XCTAssertEqual(Int64(try Vectors.int(c, "delay_ms")), delay, "used \(used) draw \(draw): delay")
            }
        }
    }

    func testCommittedTimelinesReplayStepForStep() throws {
        let file = try Vectors.load(path, root: root)
        let timelines = try Vectors.array(file, "timelines")
        XCTAssertFalse(timelines.isEmpty, "an empty timeline set proves nothing")
        for timeline in timelines {
            let name = try Vectors.string(timeline, "name")
            var health = RouteHealth()
            for (i, step) in try Vectors.array(timeline, "steps").enumerated() {
                let eventName = try Vectors.string(step, "event")
                let event = try XCTUnwrap(
                    RouteHealth.Event(rawValue: eventName), "\(name) step \(i): unknown event \(eventName)")
                let now = Int64(try Vectors.int(step, "now_ms"))
                health = health.step(event, now)
                XCTAssertEqual(
                    try Vectors.string(step, "expect_circuit"), health.effective(now).rawValue,
                    "\(name) step \(i): circuit")
                XCTAssertEqual(
                    try Vectors.int(step, "expect_failures"), health.consecutiveFailures,
                    "\(name) step \(i): failures")
                XCTAssertEqual(Vectors.bool(step, "expect_usable"), health.usable(now), "\(name) step \(i): usable")
            }
        }
    }

    func testJitterStaysInsideHalfToWholeForEveryEdgeDraw() {
        for attempt in 0..<12 {
            let whole = RouteHealth.backoffMS(attempt)
            for draw: UInt16 in [0, 1, 32767, 65535] {
                let got = RouteHealth.jitteredBackoffMS(attempt, draw: draw)
                XCTAssertTrue(got >= whole / 2 && got < whole, "attempt \(attempt) draw \(draw): \(got)")
            }
        }
        XCTAssertEqual(Int64(LumosConstants.retryBackoffCapMS), RouteHealth.backoffMS(Int.max), "cap")
    }

    func testNoAttemptPastTheBudget() {
        XCTAssertNil(RouteHealth.nextAttemptDelayMS(RouteHealth.retryBudget, draw: 0), "past the budget")
        XCTAssertEqual(0, RouteHealth.nextAttemptDelayMS(0, draw: 65535), "the first send does not wait")
    }
}

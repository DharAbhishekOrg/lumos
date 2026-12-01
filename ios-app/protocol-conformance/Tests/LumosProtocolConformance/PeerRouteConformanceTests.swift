/// Lumos - LumosProtocolConformance / The route state machine family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-TRN-010, SRS-NFR-REL-012, TRS-TRN-009, TRS-PAT-002, TRS-TST-001
/// ADRs: ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: paths, per-path timeouts, the
/// requirement scenes and the seeded walks, compared after every step, with
/// the invariants re-asserted at every step.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class PeerRouteConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/orchestrator_timelines.json"

    func testCommittedPathsAndTimeoutsMatch() throws {
        let file = try Vectors.load(path, root: root)
        let paths = try Vectors.array(file, "paths")
        XCTAssertEqual(paths.count, PeerRoute.State.allCases.count, "one path row per state")
        for c in paths {
            let name = try Vectors.string(c, "state")
            let state = try XCTUnwrap(PeerRoute.State(rawValue: name), "unknown state \(name)")
            XCTAssertEqual(try Vectors.string(c, "path"), PeerRoute.path(of: state).rawValue, name)
        }
        for c in try Vectors.array(file, "attempt_timeouts") {
            let name = try Vectors.string(c, "path")
            let p = try XCTUnwrap(PeerRoute.Path(rawValue: name), "unknown path \(name)")
            XCTAssertEqual(Int64(try Vectors.int(c, "timeout_ms")), PeerRoute.attemptTimeoutMS(p), name)
        }
        XCTAssertEqual(try Vectors.stringArray(file, "events"), PeerRoute.Event.allCases.map(\.rawValue), "event list")
    }

    func testCommittedTimelinesReplayStepForStep() throws {
        try replay(section: "timelines")
    }

    func testCommittedWalksReplayStepForStep() throws {
        try replay(section: "walks")
    }

    private func replay(section: String) throws {
        let file = try Vectors.load(path, root: root)
        let timelines = try Vectors.array(file, section)
        XCTAssertFalse(timelines.isEmpty, "an empty \(section) set proves nothing")
        for timeline in timelines {
            let name = try Vectors.string(timeline, "name")
            var route = PeerRoute()
            for (i, step) in try Vectors.array(timeline, "steps").enumerated() {
                let eventName = try Vectors.string(step, "event")
                let event = try XCTUnwrap(PeerRoute.Event(rawValue: eventName), "\(name) step \(i): unknown event")
                route = route.step(
                    event, fastCapable: Vectors.bool(step, "fast_capable"),
                    draw: UInt16(try Vectors.int(step, "draw")))
                let at = "\(name) step \(i) (\(eventName))"
                XCTAssertEqual(try Vectors.string(step, "expect_state"), route.state.rawValue, "\(at): state")
                XCTAssertEqual(
                    try Vectors.string(step, "expect_path"), PeerRoute.path(of: route.state).rawValue, "\(at): path")
                XCTAssertEqual(Int64(try Vectors.int(step, "expect_retry_after_ms")), route.retryAfterMS, "\(at): retry")
                assertInvariants(route, at)
            }
        }
    }

    private func assertInvariants(_ r: PeerRoute, _ at: String) {
        if r.state == .remoteRelay || r.state == .queued {
            XCTAssertTrue(r.isMatched, "\(at): only a matched peer is relayed or queued")
        }
        if r.state == .remoteRelay {
            XCTAssertTrue(r.relayReachable, "\(at): relay state without a reachable relay")
        }
        if r.state == .fastLocal {
            XCTAssertTrue(
                r.fastCapable && r.fastProbeStreak >= LumosConstants.fastPathHealthTestRequiredSuccesses,
                "\(at): fast path without a passed health test")
        }
        let p = PeerRoute.path(of: r.state)
        if p == .ble || p == .fastLocal {
            XCTAssertTrue(r.visible, "\(at): using the radio while not visible")
        }
        XCTAssertLessThanOrEqual(r.sessionFailures, LumosConstants.retryBudgetPerPathDefault, "\(at): retries past budget")
    }
}

/// Lumos - LumosProtocolConformance / The dedup and migration family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-005, SRS-TRN-006, TRS-TRN-010, SRS-TRN-008, SRS-NFR-REL-008, TRS-TST-001
/// ADRs: ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: dedup timelines, the dual-send
/// classes, and every sender scene and walk, compared after every step, with
/// the frame's identity checked unchanged at every step.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class MigrationConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/dedup_migration.json"

    private func id(_ first: Int) -> Data {
        var d = Data(count: 16)
        d[0] = UInt8(first)
        return d
    }

    func testCommittedDedupTimelinesAndDualSendMatch() throws {
        let file = try Vectors.load(path, root: root)
        let dual = Set(try Vectors.intArray(file, "dual_send_classes"))
        for c in 0...255 {
            XCTAssertEqual(dual.contains(c), FrameSender.dualSendAllowed(UInt8(c)), "class \(c): dual send")
        }
        let timelines = try Vectors.array(file, "dedup")
        XCTAssertFalse(timelines.isEmpty, "an empty dedup section proves nothing")
        for tl in timelines {
            var d = FrameDedup(limit: try Vectors.int(tl, "limit"), windowMS: Int64(try Vectors.int(tl, "window_ms")))
            for (i, step) in try Vectors.array(tl, "steps").enumerated() {
                let key = try XCTUnwrap(
                    FrameDedup.key(
                        conversation: id(try Vectors.int(step, "conversation")),
                        messageID: id(try Vectors.int(step, "message"))))
                let admitted = d.admit(key, nowMS: Int64(try Vectors.int(step, "now_ms")))
                let at = "\(try Vectors.string(tl, "name")) step \(i)"
                XCTAssertEqual(Vectors.bool(step, "expect_admit"), admitted, "\(at): admit")
                XCTAssertEqual(try Vectors.int(step, "expect_len"), d.count, "\(at): size")
            }
        }
    }

    func testCommittedSenderScenesReplayStepForStep() throws {
        let file = try Vectors.load(path, root: root)
        let scenes = try Vectors.array(file, "senders")
        XCTAssertFalse(scenes.isEmpty, "an empty sender section proves nothing")
        for scene in scenes {
            try replay(scene)
        }
    }

    private func replay(_ scene: [String: Any]) throws {
        let name = try Vectors.string(scene, "name")
        let identity = FrameSender.Identity(
            conversation: Data(count: 16), messageID: id(9), seq: 1, classCode: UInt8(try Vectors.int(scene, "class")))
        var s = FrameSender(identity: identity)
        var health: [PeerRoute.Path: RouteHealth] = [:]
        for (i, step) in try Vectors.array(scene, "steps").enumerated() {
            let at = "\(name) step \(i)"
            let now = Int64(try Vectors.int(step, "now_ms"))
            var touched = try XCTUnwrap(PeerRoute.Path(rawValue: try Vectors.string(step, "path")), at)
            switch try Vectors.string(step, "op") {
            case "offer":
                let offered = s.offer(
                    touched, health: health[touched] ?? RouteHealth(), nowMS: now,
                    draw: UInt16(try Vectors.int(step, "draw")))
                s = offered.sender
                health[touched] = offered.health
                let move = offered.move
                XCTAssertEqual(try Vectors.string(step, "expect_move"), move.kind.rawValue, "\(at): move")
                XCTAssertEqual(try Vectors.string(step, "expect_move_path"), move.path.rawValue, "\(at): move path")
                XCTAssertEqual(Int64(try Vectors.int(step, "expect_wait_ms")), move.waitMS, "\(at): wait")
            case "report":
                touched = s.path
                let (next, h) = s.report(
                    accepted: Vectors.bool(step, "accepted"), health: health[touched] ?? RouteHealth(), nowMS: now)
                s = next
                health[touched] = h
            default:
                let event: RouteHealth.Event = Vectors.bool(step, "available") ? .osAvailable : .osUnavailable
                health[touched] = (health[touched] ?? RouteHealth()).step(event, now)
            }
            let h = health[touched] ?? RouteHealth()
            XCTAssertEqual(try Vectors.string(step, "expect_sender_path"), s.path.rawValue, "\(at): sender path")
            XCTAssertEqual(try Vectors.int(step, "expect_attempts"), s.attemptsOnPath, "\(at): attempts")
            XCTAssertEqual(Vectors.bool(step, "expect_done"), s.done, "\(at): done")
            XCTAssertEqual(try Vectors.string(step, "expect_circuit"), h.effective(now).rawValue, "\(at): circuit")
            XCTAssertEqual(try Vectors.int(step, "expect_failures"), h.consecutiveFailures, "\(at): failures")
            XCTAssertEqual(identity, s.identity, "\(at): identity")
        }
    }
}

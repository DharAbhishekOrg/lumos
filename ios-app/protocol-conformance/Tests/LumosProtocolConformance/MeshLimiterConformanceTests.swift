/// Lumos - LumosProtocolConformance / The mesh relay-limit family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-010, SRS-MSH-004, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, TRS-TST-001
/// ADRs: ADR-017, ADR-004
/// Threading: test-only
/// Notes: The Java suite on this platform: the register values against this
/// build's constants, every limiter timeline step for step (outcome and
/// counts after each step), and the composed relay step from the committed
/// transport/mesh_limits.json.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class MeshLimiterConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/mesh_limits.json"

    private func neighbour(_ index: Int) -> Data {
        var identity = Data(count: MeshLimiter.neighbourBytes)
        identity[0] = UInt8(index)
        return MeshLimiter.neighbour(identity)!
    }

    private func load(_ o: [String: Any]) throws -> MeshLimiter.Load {
        try XCTUnwrap(MeshLimiter.Load(rawValue: try Vectors.string(o, "load")), "a known load name")
    }

    private func envelope(_ e: [String: Any]) throws -> FrameHeader {
        FrameHeader(
            type: UInt8(try Vectors.int(e, "type")), flags: UInt16(try Vectors.int(e, "flags")),
            sessionID: Data(count: 16), messageID: try Vectors.hex(e, "message_id_hex"),
            expirySeconds: UInt32(try Vectors.int(e, "expiry_seconds")), hopLimit: UInt8(try Vectors.int(e, "hop_limit")))
    }

    func testRegisterValuesMatchTheGeneratedConstants() throws {
        let register = try Vectors.object(try Vectors.load(path, root: root), "register")
        XCTAssertEqual(try Vectors.int(register, "window_sec"), LumosConstants.meshRelayWindowSecDefault)
        XCTAssertEqual(try Vectors.int(register, "per_neighbour"), LumosConstants.meshRelayPerNeighbourPerWindowDefault)
        XCTAssertEqual(try Vectors.int(register, "total"), LumosConstants.meshRelayTotalPerWindowDefault)
        XCTAssertEqual(try Vectors.int(register, "constrained_pct"), LumosConstants.meshRelayConstrainedPCTDefault)
        XCTAssertEqual(try Vectors.int(register, "table"), LumosConstants.meshRelayNeighbourTableDefault)
        XCTAssertEqual(MeshLimiter.window(Int64(LumosConstants.meshRelayWindowSecDefault)), 1)
        XCTAssertEqual(MeshLimiter.window(-1), 0)
        XCTAssertNotNil(MeshLimiter(), "the register is inside its own bounds")
    }

    func testCommittedTimelinesMatch() throws {
        let timelines = try Vectors.array(try Vectors.load(path, root: root), "timelines")
        XCTAssertFalse(timelines.isEmpty, "an empty section proves nothing")
        for tl in timelines {
            let name = try Vectors.string(tl, "name")
            var limiter = MeshLimiter(
                perNeighbour: try Vectors.int(tl, "per_neighbour"), total: try Vectors.int(tl, "total"),
                constrainedPct: try Vectors.int(tl, "constrained_pct"), table: try Vectors.int(tl, "table"))
            for (i, s) in try Vectors.array(tl, "steps").enumerated() {
                let n = neighbour(try Vectors.int(s, "neighbour"))
                let got = limiter.step(neighbour: n, nowSec: Int64(try Vectors.int(s, "now_sec")), load: try load(s))
                let at = "\(name), step \(i + 1)"
                XCTAssertEqual(got.rawValue, try Vectors.string(s, "expect"), at)
                XCTAssertEqual(limiter.totalForwarded, try Vectors.int(s, "expect_total"), "\(at): total")
                XCTAssertEqual(limiter.count(of: n), try Vectors.int(s, "expect_neighbour_count"), "\(at): count")
                XCTAssertEqual(limiter.neighbours, try Vectors.int(s, "expect_neighbours"), "\(at): neighbours")
                XCTAssertEqual(limiter.count(of: neighbour(1)), try Vectors.int(s, "expect_count_of_neighbour_1"), "\(at): one")
            }
        }
    }

    func testCommittedComposedStepsMatch() throws {
        let cases = try Vectors.array(try Vectors.load(path, root: root), "composed")
        XCTAssertFalse(cases.isEmpty, "an empty section proves nothing")
        var limiter = MeshLimiter(perNeighbour: 1, total: 10, constrainedPct: 50, table: 8)
        for c in cases {
            let name = try Vectors.string(c, "name")
            let mine = Vectors.bool(c, "mine")
            let seen = Vectors.bool(c, "seen")
            let view = MeshRelay.View(neighbourBlocked: false, mine: { _ in (mine: mine, blocked: false) }, seen: { _ in seen })
            let d = limiter.relayStep(
                envelope: try envelope(try Vectors.object(c, "envelope")), payload: try Vectors.hex(c, "payload_hex"),
                nowSec: Int64(try Vectors.int(c, "now_sec")), view: view,
                from: MeshLimiter.Arrival(neighbour: neighbour(try Vectors.int(c, "neighbour")), load: try load(c)))
            XCTAssertEqual(d.verdict.rawValue, try Vectors.string(c, "expect_verdict"), name)
            XCTAssertEqual(d.forwardHops, try Vectors.int(c, "expect_forward_hops"), "\(name): hops")
            XCTAssertEqual(limiter.totalForwarded, try Vectors.int(c, "expect_total"), "\(name): total")
        }
    }
}

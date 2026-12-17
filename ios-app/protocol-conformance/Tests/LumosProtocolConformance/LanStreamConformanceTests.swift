/// Lumos - LumosProtocolConformance / Swift conformance to the Wi-Fi link's stream vectors.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, TRS-TST-001
/// ADRs: ADR-018
/// Threading: test-only
/// Notes: WP-06 S9a. Every case's chunks replay through a fresh StreamReader;
/// each step must return exactly the committed frames, buffered count and
/// stable code. A second test cuts the same back-to-back bytes at every point
/// and requires the same frames.

import Foundation
import LumosProtocol
import XCTest

final class LanStreamConformanceTests: XCTestCase {
    private let root = Vectors.repoRoot()
    private let path = "test-vectors/transport/lan_stream.json"

    func testEveryStepReturnsTheCommittedFramesAndCode() throws {
        let file = try Vectors.load(path, root: root)
        XCTAssertEqual(try Vectors.int(file, "header_len"), FrameCodec.headerLen)
        let cases = try Vectors.array(file, "cases")
        XCTAssertFalse(cases.isEmpty)
        for c in cases {
            let name = try Vectors.string(c, "name")
            var reader = StreamReader()
            for (index, step) in try Vectors.array(c, "steps").enumerated() {
                let result = reader.feed(try Vectors.hex(step, "chunk_hex"))
                let want = try Vectors.stringArray(step, "frames_hex")
                XCTAssertEqual(result.frames.map { Hex.encode($0) }, want, "\(name) step \(index): frames")
                let expected = (step["expected_error"] as? String) ?? ""
                XCTAssertEqual(result.errorCode ?? "", expected, "\(name) step \(index): code")
                XCTAssertEqual(reader.buffered, try Vectors.int(step, "buffered_bytes"), "\(name) step \(index): buffered")
            }
        }
    }

    func testEverySplitOfTheSameBytesGivesTheSameFrames() throws {
        let file = try Vectors.load(path, root: root)
        let cases = try Vectors.array(file, "cases")
        guard let three = try cases.first(where: { try Vectors.string($0, "name") == "three_frames_one_read" }) else {
            return XCTFail("three_frames_one_read is missing")
        }
        let step = try Vectors.array(three, "steps")[0]
        let stream = try Vectors.hex(step, "chunk_hex")
        let want = try Vectors.stringArray(step, "frames_hex")
        for cut in 0...stream.count {
            var reader = StreamReader()
            let a = reader.feed(stream.prefix(cut))
            let b = reader.feed(stream.suffix(from: stream.startIndex + cut))
            XCTAssertNil(a.errorCode, "cut \(cut)")
            XCTAssertNil(b.errorCode, "cut \(cut)")
            XCTAssertEqual((a.frames + b.frames).map { Hex.encode($0) }, want, "cut \(cut)")
            XCTAssertEqual(reader.buffered, 0, "cut \(cut)")
        }
    }
}

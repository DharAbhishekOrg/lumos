/// Lumos - LumosProtocolConformance / Swift conformance to the QR segment vectors.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-TST-001
/// ADRs: ADR-019
/// Threading: test-only
/// Notes: WP-06 S11c. Every ok case reads to its bytes exactly; every refused
/// case reads to nothing. The Go reference and Java replay the same file.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

final class QrSegmentsConformanceTests: XCTestCase {

    func testEveryCaseReadsToItsBytesOrIsRefused() throws {
        let file = try Vectors.load("test-vectors/transport/qr_segments.json", root: Vectors.repoRoot())
        XCTAssertEqual(try Vectors.int(file, "max_bytes"), LumosConstants.qrBootstrapMaxBytesDefault)
        var oks = 0
        var refusals = 0
        for c in try Vectors.array(file, "cases") {
            let name = try Vectors.string(c, "name")
            let got = QrSegments.read(try Vectors.hex(c, "codewords_hex"), version: try Vectors.int(c, "version"))
            if try Vectors.string(c, "expected") == "ok" {
                oks += 1
                XCTAssertEqual(got, try Vectors.hex(c, "bytes_hex"), name)
            } else {
                refusals += 1
                XCTAssertNil(got, "\(name): refused")
            }
        }
        XCTAssertTrue(oks >= 14 && refusals >= 18, "an emptied family proves nothing")
    }
}

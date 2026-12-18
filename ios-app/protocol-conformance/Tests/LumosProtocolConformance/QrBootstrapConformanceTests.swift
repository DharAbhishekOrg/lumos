/// Lumos - LumosProtocolConformance / Swift conformance to the meet-by-code QR vectors.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
/// ADRs: ADR-019
/// Threading: test-only
/// Notes: WP-06 S11a. Every codec case encodes to its text and decodes back;
/// every decode case gives its result; every token timeline replays through a
/// fresh QrTokenBook. The Go reference and Java replay the same file.

import Foundation
import LumosProtocol
import XCTest

final class QrBootstrapConformanceTests: XCTestCase {
    private let root = Vectors.repoRoot()
    private let path = "test-vectors/transport/qr_bootstrap.json"

    func testEveryCodecCaseEncodesToItsTextAndBack() throws {
        let file = try Vectors.load(path, root: root)
        XCTAssertEqual(try Vectors.string(file, "prefix"), QrBootstrap.prefix)
        XCTAssertEqual(try Vectors.int(file, "payload_len"), QrBootstrap.payloadLen)
        let cases = try Vectors.array(file, "codec")
        XCTAssertFalse(cases.isEmpty)
        for c in cases {
            let name = try Vectors.string(c, "name")
            let fields = try Vectors.object(c, "fields")
            let meet = QrBootstrap.Meet(
                eid: try Vectors.hex(fields, "eid_hex"), token: try Vectors.hex(fields, "token_hex"),
                expiresAt: UInt32(try Vectors.int(fields, "expires_at")))
            let text = try Vectors.string(c, "text")
            XCTAssertEqual(QrBootstrap.encode(meet), text, "\(name): encode")
            let (result, back) = QrBootstrap.decode(text)
            XCTAssertEqual(result, .ok, "\(name): decode")
            XCTAssertEqual(back, meet, "\(name): fields")
        }
    }

    func testEveryDecodeCaseGivesItsResult() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "decode") {
            let name = try Vectors.string(c, "name")
            let (result, meet) = QrBootstrap.decode(try Vectors.string(c, "text"))
            XCTAssertEqual(result.rawValue, try Vectors.string(c, "expected"), name)
            if result != .ok { XCTAssertNil(meet, "\(name): no payload unless ok") }
        }
    }

    func testEveryTokenTimelineReplays() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "tokens") {
            let name = try Vectors.string(c, "name")
            var book = QrTokenBook(ttlSec: UInt32(try Vectors.int(c, "ttl_sec")))
            for (index, step) in try Vectors.array(c, "steps").enumerated() {
                let now = UInt32((step["now_sec"] as? Int) ?? 0)
                let token = step["token_hex"] != nil ? try Vectors.hex(step, "token_hex") : Data()
                switch try Vectors.string(step, "op") {
                case "show":
                    XCTAssertEqual(
                        Int(book.show(token, nowSec: now)), try Vectors.int(step, "expected_expires_at"),
                        "\(name) step \(index)")
                case "accept":
                    XCTAssertEqual(book.accept(token, nowSec: now), Vectors.bool(step, "expected"), "\(name) step \(index)")
                case "clear":
                    book.clear()
                default:
                    XCTFail("\(name): unknown op")
                }
            }
        }
    }
}

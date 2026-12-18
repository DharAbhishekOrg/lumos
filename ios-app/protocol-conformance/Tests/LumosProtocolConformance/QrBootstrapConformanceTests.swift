/// Lumos - LumosProtocolConformance / Swift conformance to the meet-by-code QR vectors.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, TRS-TST-001
/// ADRs: ADR-019
/// Threading: test-only
/// Notes: WP-06 S11a (CR-018). Every codec case encodes to its bytes and
/// decodes back; every decode case gives its result; every scan case gives its
/// expiry verdict; every token timeline replays through a fresh QrTokenBook.
/// The Go reference and Java replay the same file.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

final class QrBootstrapConformanceTests: XCTestCase {
    private let root = Vectors.repoRoot()
    private let path = "test-vectors/transport/qr_bootstrap.json"

    func testEveryCodecCaseEncodesToItsBytesAndBack() throws {
        let file = try Vectors.load(path, root: root)
        XCTAssertEqual(try Vectors.int(file, "payload_len"), QrBootstrap.payloadLen)
        XCTAssertEqual(try Vectors.int(file, "clock_skew_sec"), LumosConstants.meshClockSkewSecDefault)
        let cases = try Vectors.array(file, "codec")
        XCTAssertFalse(cases.isEmpty)
        for c in cases {
            let name = try Vectors.string(c, "name")
            let fields = try Vectors.object(c, "fields")
            let meet = QrBootstrap.Meet(
                eid: try Vectors.hex(fields, "eid_hex"), token: try Vectors.hex(fields, "token_hex"),
                expiresAt: try Self.unsigned(fields, "expires_at"))
            let payload = try Vectors.hex(c, "payload_hex")
            XCTAssertEqual(QrBootstrap.encode(meet), payload, "\(name): encode")
            let (result, back) = QrBootstrap.decode(payload)
            XCTAssertEqual(result, .ok, "\(name): decode")
            XCTAssertEqual(back, meet, "\(name): fields")
        }
    }

    func testEveryDecodeCaseGivesItsResult() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "decode") {
            let name = try Vectors.string(c, "name")
            let (result, meet) = QrBootstrap.decode(try Vectors.hex(c, "payload_hex"))
            XCTAssertEqual(result.rawValue, try Vectors.string(c, "expected"), name)
            if result != .ok { XCTAssertNil(meet, "\(name): no payload unless ok") }
        }
    }

    func testEveryScanCaseGivesItsExpiryVerdict() throws {
        let eid = Data(count: Hello.eidLen)
        let token = Data(count: QrBootstrap.tokenLen)
        for c in try Vectors.array(try Vectors.load(path, root: root), "scan") {
            let meet = QrBootstrap.Meet(eid: eid, token: token, expiresAt: try Self.unsigned(c, "expires_at"))
            let now = try Self.unsigned(c, "now_sec")
            let name = try Vectors.string(c, "name")
            XCTAssertEqual(QrBootstrap.expired(meet, nowSec: now), Vectors.bool(c, "expired"), name)
        }
    }

    /// JSON numbers up to 2^64 - 1 (Foundation reads them as NSNumber).
    private static func unsigned(_ object: [String: Any], _ key: String) throws -> UInt64 {
        guard let number = object[key] as? NSNumber else { throw CocoaError(.coderValueNotFound) }
        return number.uint64Value
    }

    func testEveryTokenTimelineReplays() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "tokens") {
            let name = try Vectors.string(c, "name")
            var book = QrTokenBook(ttlSec: try Self.unsigned(c, "ttl_sec"))
            for (index, step) in try Vectors.array(c, "steps").enumerated() {
                let now = (step["now_sec"] as? NSNumber)?.uint64Value ?? 0
                let token = step["token_hex"] != nil ? try Vectors.hex(step, "token_hex") : Data()
                switch try Vectors.string(step, "op") {
                case "show":
                    let want = try Self.unsigned(step, "expected_expires_at")
                    let got = book.show(token, nowSec: now)
                    XCTAssertEqual(got, want, "\(name) step \(index)")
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

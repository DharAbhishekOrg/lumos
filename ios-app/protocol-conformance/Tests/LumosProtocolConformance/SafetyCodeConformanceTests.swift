/// Lumos - LumosProtocolConformance / Swift conformance to the safety-code vectors (CR-020).
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-TST-001
/// ADRs: ADR-005, ADR-019
/// Threading: test
/// Notes: WP-06 S11d2a. Every codec case gives its digest, tag and bytes and
/// decodes back; every decode case gives its result; every check case gives
/// its verdict from the phone's own two keys. The Go reference wrote the cases;
/// Java replays the same file.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

final class SafetyCodeConformanceTests: XCTestCase {
    private let root = Vectors.repoRoot()
    private let path = "test-vectors/transport/safety_code.json"

    private static func unsigned(_ object: [String: Any], _ key: String) throws -> UInt64 {
        guard let number = object[key] as? NSNumber else { throw CocoaError(.coderValueNotFound) }
        return number.uint64Value
    }

    func testEveryCodecCaseGivesItsDigestTagAndBytesAndBack() throws {
        let file = try Vectors.load(path, root: root)
        XCTAssertEqual(try Vectors.int(file, "payload_len"), SafetyCode.payloadLen)
        XCTAssertEqual(try Vectors.int(file, "clock_skew_sec"), LumosConstants.meshClockSkewSecDefault)
        XCTAssertEqual(try Vectors.string(file, "tag_info"), LumosConstants.safetyCodeTagInfoValue)
        let cases = try Vectors.array(file, "codec")
        XCTAssertFalse(cases.isEmpty)
        for c in cases {
            let name = try Vectors.string(c, "name")
            let combined = try XCTUnwrap(
                SafetyNumber.combined(
                    try Vectors.hex(c, "identity_a_ed_pub_hex"), try Vectors.hex(c, "identity_b_ed_pub_hex")))
            XCTAssertEqual(combined, try Vectors.hex(c, "combined_hex"), "\(name): combined")
            let code = SafetyCode.make(
                combined: combined, nonce: try Vectors.hex(c, "nonce_hex"),
                expiresAt: try Self.unsigned(c, "expires_at"))
            XCTAssertEqual(code.tag, try Vectors.hex(c, "tag_hex"), "\(name): tag")
            let payload = try Vectors.hex(c, "payload_hex")
            XCTAssertEqual(code.encode(), payload, "\(name): encode")
            let (result, back) = SafetyCode.decode(payload)
            XCTAssertEqual(result, .ok, "\(name): decode")
            XCTAssertEqual(back, code, "\(name): fields")
        }
    }

    func testEveryDecodeCaseGivesItsResult() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "decode") {
            let name = try Vectors.string(c, "name")
            let (result, code) = SafetyCode.decode(try Vectors.hex(c, "payload_hex"))
            XCTAssertEqual(result.rawValue, try Vectors.string(c, "expected"), name)
            if result != .ok { XCTAssertNil(code, "\(name): no code unless ok") }
        }
    }

    func testEveryCheckCaseGivesItsVerdictFromThePhonesOwnKeys() throws {
        for c in try Vectors.array(try Vectors.load(path, root: root), "check") {
            let name = try Vectors.string(c, "name")
            let (result, decoded) = SafetyCode.decode(try Vectors.hex(c, "payload_hex"))
            XCTAssertEqual(result, .ok, name)
            let code = try XCTUnwrap(decoded, name)
            let combined = try XCTUnwrap(
                SafetyNumber.combined(
                    try Vectors.hex(c, "own_identity_ed_pub_hex"), try Vectors.hex(c, "peer_identity_ed_pub_hex")))
            XCTAssertEqual(
                code.check(combined: combined, nowSec: try Self.unsigned(c, "now_sec")).rawValue,
                try Vectors.string(c, "expected"), name)
        }
    }
}

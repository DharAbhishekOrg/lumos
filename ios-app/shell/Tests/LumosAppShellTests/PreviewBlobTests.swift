/// Lumos - ios-app/shell / The request-stage preview on iPhone: the same bytes as Android, and a hostile one refused.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-002, SRS-PRO-002, SRS-PRO-003, SRS-PRO-007, TRS-TST-001
/// ADRs: ADR-003
/// Threading: test-only
/// Notes: The same cases as Android's PreviewBlobTest, with GOLDEN copied
/// from it character for character: if either app's encoder or reader
/// drifts, one suite fails.

import Foundation
import XCTest
@testable import LumosAppShell

final class PreviewBlobTests: XCTestCase {

    private static let asha = LocalProfile.empty
        .with(.alias, .stated("Asha"))
        .with(.ageBand, .stated("25–34"))
        .with(.pronouns, .stated("she/her"))
        .with(.genderIdentity, .preferNotToSay)
        .with(.orientation, .stated("queer"))
        .with(.bio, .stated("Line one\nthen 100%\tdone"))
        .withMedia([
            ProfileMedia(
                objectId: "0123456789abcdef0123456789abcdef", contentType: "image/jpeg",
                widthPixels: 8, heightPixels: 8, byteCount: 99)
        ])

    private static let ashaPolicy = ProfileFieldPolicy.privateByDefault
        .with(.alias, .requester)
        .with(.ageBand, .requester)
        .with(.pronouns, .nearby)
        .with(.genderIdentity, .requester)
        .with(.bio, .requester)
        .with(.media, .requester)

    /// Copied from PreviewBlobTest.java.
    private static let golden =
        "lumos-profile/1\n"
        + "lifecycle\tACTIVE\n"
        + "field\tALIAS\tSTATED\tAsha\n"
        + "field\tAGE_BAND\tSTATED\t25–34\n"
        + "field\tPRONOUNS\tSTATED\tshe/her\n"
        + "field\tGENDER_IDENTITY\tUNSET\t\n"
        + "field\tORIENTATION\tUNSET\t\n"
        + "field\tRELATIONSHIP_INTENT\tUNSET\t\n"
        + "field\tINTERESTS\tUNSET\t\n"
        + "field\tBIO\tSTATED\tLine one%0Athen 100%25%09done\n"
        + "field\tMEDIA\tUNSET\t\n"

    func testOnlyWhatThePersonChoseIsInTheBlobAndBothAppsWriteTheSameBytes() {
        let encoded = PreviewBlob.encode(Self.asha, policy: Self.ashaPolicy)
        XCTAssertEqual(String(data: encoded.blob, encoding: .utf8), Self.golden)
        XCTAssertEqual(encoded.leftOut, [])
    }

    func testAPeersPreviewReadsBackAsTheStatedFieldsOnly() throws {
        XCTAssertEqual(
            try PreviewBlob.decode(Data(Self.golden.utf8)),
            [.alias: "Asha", .ageBand: "25–34", .pronouns: "she/her", .bio: "Line one\nthen 100%\tdone"])
    }

    func testTheLargestPossiblePreviewStillFitsTheInterestRequest() throws {
        let family = "\u{1F469}\u{200D}\u{1F469}\u{200D}\u{1F467}"
        var full = LocalProfile.empty
        var everyone = ProfileFieldPolicy.privateByDefault
        for field in ProfileEditor.edited {
            let limit =
                field == .bio || field == .interests
                ? ProfileEditor.longMaxCharacters : ProfileEditor.shortMaxCharacters
            full = full.with(field, .stated(String(repeating: family, count: limit / 8)))
            everyone = everyone.with(field, .nearby)
        }
        let encoded = PreviewBlob.encode(full, policy: everyone)
        XCTAssertLessThanOrEqual(encoded.blob.count, PreviewBlob.maxBytes)
        XCTAssertEqual(encoded.leftOut.first, .bio)
        XCTAssertFalse(encoded.leftOut.contains(.alias))
        XCTAssertFalse(encoded.leftOut.contains(.ageBand))
        let shown = try PreviewBlob.decode(encoded.blob)
        for left in encoded.leftOut {
            XCTAssertNil(shown[left])
        }
    }

    private func refused(_ blob: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertThrowsError(try PreviewBlob.decode(Data(blob.utf8)), blob, file: file, line: line)
    }

    func testAHostilePreviewIsRefusedWhole() {
        let head = "lumos-profile/1\nlifecycle\tACTIVE\n"
        refused("")
        refused("lumos-profile/2\n")
        refused(head + "media\t0123\timage/jpeg\t1\t1\t1\n")
        refused(head + "field\tALIAS\tSTATED\n")
        refused(head + "field\tNOT_A_FIELD\tSTATED\tx\n")
        refused(head + "field\tALIAS\tSHOUTED\tx\n")
        refused(head + "field\tMEDIA\tSTATED\tx\n")
        refused(head + "field\tALIAS\tSTATED\tA\nfield\tALIAS\tSTATED\tB\n")
        refused(head + "field\tALIAS\tSTATED\t   \n")
        refused(head + "field\tALIAS\tSTATED\t%41\n")
        refused(head + "field\tALIAS\tSTATED\t%\n")
        refused(
            head + "field\tALIAS\tSTATED\t"
                + String(repeating: "x", count: PreviewBlob.scalarLimit(.alias) + 1) + "\n")
        refused(head + String(repeating: "x", count: PreviewBlob.maxBytes))
        XCTAssertThrowsError(try PreviewBlob.decode(Data([0x6C, 0x75, 0xC3, 0x28])))
        XCTAssertThrowsError(
            try PreviewBlob.decode(Data([0xEF, 0xBB, 0xBF]) + Data(Self.golden.utf8)),
            "a byte-order mark is refused, as Java does")
    }

    func testAPreferNotToSayFromAnOlderPeerShowsNothing() throws {
        let blob = "lumos-profile/1\nfield\tORIENTATION\tPREFER_NOT_TO_SAY\t\nfield\tALIAS\tSTATED\tRavi\n"
        XCTAssertEqual(try PreviewBlob.decode(Data(blob.utf8)), [.alias: "Ravi"])
    }

    func testRandomDamageIsOnlyEverRefused() {
        var generator = SystemRandomNumberGenerator()
        let golden = [UInt8](Self.golden.utf8)
        for _ in 0..<5000 {
            var damaged = golden
            for _ in 0..<Int.random(in: 1...4, using: &generator) {
                damaged[Int.random(in: 0..<damaged.count, using: &generator)] = UInt8.random(
                    in: 0...255,
                    using: &generator)
            }
            do {
                _ = try PreviewBlob.decode(Data(damaged))
            } catch is PreviewBlob.Rejected {
                continue
            } catch {
                XCTFail("only a refusal is acceptable: \(error)")
            }
        }
    }
}

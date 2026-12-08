/// Lumos - ios-app/shell / Tests: the legal documents read as text, not as Markdown.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-002, SRS-NFR-COM-004, TRS-TST-001
/// ADRs: -
/// Threading: test-only
/// Notes: The Android LegalTextTest, case for case, over every SHIPPED document.

import Foundation
import LumosProtocol
import XCTest

@testable import LumosAppShell

final class LegalTextTests: XCTestCase {

    func testEveryShippedDocumentReadsAsTextWithNoMarkdownOrHeaderLeft() throws {
        for document in LegalDocument.allCases {
            let url = Vectors.repoRoot().appendingPathComponent("docs/legal/\(document.assetName)")
            let blocks = LegalText.parse(try String(contentsOf: url, encoding: .utf8))
            XCTAssertEqual(blocks.first?.kind, .title, "\(document) opens on its title")
            XCTAssertEqual(blocks.dropFirst().first?.kind, .version, "\(document) shows its version under the title")
            XCTAssertTrue(blocks.contains { $0.kind == .heading }, "\(document) has sections")
            for block in blocks {
                XCTAssertFalse(block.plain.trimmingCharacters(in: .whitespaces).isEmpty, "\(document) has an empty block")
                for raw in ["<!--", "-->", "**", "](", "`", "Author:", "Implements:"] {
                    XCTAssertFalse(block.plain.contains(raw), "\(document) shows '\(raw)' in: \(block.plain)")
                }
                XCTAssertFalse(block.plain.hasPrefix("#") || block.plain.hasPrefix("- "), "\(document): \(block.plain)")
            }
        }
    }

    func testWrappedLinesJoinIntoOneParagraphAndBlankLinesSplitThem() {
        let blocks = LegalText.parse("# T\n\nOne line\ncontinues here.\n\nNext one.\n")
        XCTAssertEqual(blocks.count, 3)
        XCTAssertEqual(blocks[1].plain, "One line continues here.")
        XCTAssertEqual(blocks[2].plain, "Next one.")
    }

    func testBulletsHeadingsBoldAndLinksBecomeTheirOwnShapes() {
        let source =
            "<!-- header -->\n# Title\n\n**Document version: 1**\n\n## Part\n\n"
            + "- first **strong** item\n- see [Rules](rules.md)\n"
        let blocks = LegalText.parse(source)
        XCTAssertEqual(blocks[1].kind, .version)
        XCTAssertEqual(blocks[1].plain, "Document version: 1")
        XCTAssertEqual(blocks[2].kind, .heading)
        XCTAssertEqual(blocks[2].plain, "Part")
        XCTAssertEqual(blocks[3].kind, .bullet)
        XCTAssertEqual(
            blocks[3].runs,
            [.init(text: "first ", bold: false), .init(text: "strong", bold: true), .init(text: " item", bold: false)])
        XCTAssertEqual(blocks[4].plain, "see Rules")
    }
}

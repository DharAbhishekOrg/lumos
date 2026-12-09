/// Lumos - ios-app/shell / Tests: the offered profile answers.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-PRO-002, SRS-PRO-012, TRS-TST-001
/// ADRs: -
/// Threading: test-only
/// Notes: The Android ProfileChoicesTest, case for case.

import XCTest

import LumosProtocol

@testable import LumosAppShell

final class ProfileChoicesTests: XCTestCase {

    func testTheIdentityQuestionsOfferMoreThanABinaryAndTypedQuestionsOfferNoList() throws {
        let gender = try XCTUnwrap(ProfileChoices.of(.genderIdentity))
        XCTAssertTrue(gender.contains("Non-binary") && gender.count > 2)
        let orientation = try XCTUnwrap(ProfileChoices.of(.orientation))
        XCTAssertTrue(orientation.contains("Gay") && orientation.contains("Bisexual") && orientation.contains("Queer"))
        XCTAssertTrue(try XCTUnwrap(ProfileChoices.of(.pronouns)).contains("they/them"))
        XCTAssertNil(ProfileChoices.of(.alias))
        XCTAssertNil(ProfileChoices.of(.bio))
        XCTAssertNil(ProfileChoices.of(.ageBand), "age has its own editor")
    }

    func testPicksAndOwnWordsRoundTripThroughTheStoredText() {
        let stored = ProfileChoices.write(.orientation, ["Queer", "Bisexual"], "sapphic")
        XCTAssertEqual(stored, "Bisexual, Queer, sapphic", "offered answers in list order, own words last")
        let back = ProfileChoices.read(.orientation, stored)
        XCTAssertEqual(back.chosen, ["Bisexual", "Queer"])
        XCTAssertEqual(back.selfDescribed, "sapphic")
    }

    func testASingleAnswerQuestionKeepsCommasInOwnWordsAndOldTypedAnswersReadAsOwnWords() {
        let typed = ProfileChoices.read(.genderIdentity, "woman, mostly")
        XCTAssertEqual(typed.chosen, [])
        XCTAssertEqual(typed.selfDescribed, "woman, mostly", "an answer typed before the lists keeps its words")
        XCTAssertEqual(ProfileChoices.read(.genderIdentity, "Woman").chosen, ["Woman"])
        XCTAssertEqual(ProfileChoices.write(.pronouns, [], "  "), "")
    }

    func testMultiplePicksAreCappedPerQuestion() {
        XCTAssertEqual(ProfileChoices.maxPicks(.genderIdentity), 1)
        XCTAssertEqual(ProfileChoices.maxPicks(.orientation), 3)
        XCTAssertEqual(ProfileChoices.maxPicks(.interests), 5)
    }

    func testBothPhonesOfferTheSameAnswers() throws {
        let java = try String(
            contentsOf: Vectors.repoRoot().appendingPathComponent(
                "android-app/app/src/main/java/com/lumos/app/profile/ProfileChoices.java"),
            encoding: .utf8)
        for field in ProfileField.allCases {
            for option in ProfileChoices.of(field) ?? [] {
                XCTAssertTrue(java.contains("\"\(option)\""), "Android does not offer \(option) for \(field)")
            }
        }
    }
}

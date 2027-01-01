/// Lumos - ios-app/app / Two people in one room on an iPhone simulator: they find each other, ask, match, or Not now.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NBY-001, SRS-NBY-004, SRS-MAT-001, SRS-MAT-002, TRS-TST-001
/// ADRs: ADR-016
/// Threading: main-actor (XCUITest)
/// Notes: G1 step 3, the iPhone twin of Android's
/// TwoPeopleJourneyInstrumentedTest. The app is launched with the Staging-only
/// `-lumosLoopbackPeer` switch (LoopbackRoom): one other person, Aanya, is in
/// range over loopback radios, built from the shell's production classes,
/// and her one scripted choice ("yes" or "asks") stands in for her taps. A UI
/// test cannot read her phone, so these journeys check what this person
/// sees; Android's twin also checks what reached her. Each journey opens a
/// fresh room, because each launch makes a new one: setUp launches each
/// two-person journey with its room (roomArguments), so nothing relaunches.

import XCTest

extension PersonJourneyUITests {

    private static let loopback = "-lumosLoopbackPeer"
    private static let foundWait: TimeInterval = 45
    /// Several of her hellos: long enough for a card to have come back, had hiding not held.
    private static let quietSeconds = 6
    /// Aanya's scripted choice in each two-person journey; setUp launches with it.
    private static let scripts = [
        "testTwoPeopleInOneRoomFindEachOther": "yes",
        "testTheyAskAanyaSaysYesAndTheMatchShows": "yes",
        "testAanyaAsksAndNotNowTellsHerNothing": "asks",
        "testHidingAanyaKeepsHerHiddenWhileSheIsNear": "yes",
        "testVisibleOnEveryTabAndOneTapAnywhereStopsIt": "yes",
        "testLeavingLumosFromAnotherTabOnlyPausesVisibleNearby": "yes",
        "testTheMatchAtTheLargestTextSize": "yes"
    ]
    /// The largest standard text size (Settings > Display > Text Size), for the size journey.
    private static let largestText = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXXL"]

    /// The launch arguments that put Aanya in the room, for a two-person journey; none otherwise.
    static func roomArguments(for testName: String) -> [String] {
        guard let script = scripts.first(where: { testName.contains($0.key) })?.value else { return [] }
        return [loopback, script] + (testName.contains("LargestTextSize") ? largestText : [])
    }

    /// G1 4.1: going visible, the person meets the one other person nearby, after a real HELLO.
    func testTwoPeopleInOneRoomFindEachOther() throws {
        meetsAanya()
        step("When they turn it off") {
            sees(app.buttons["Stop Nearby"], "Stop Nearby")
            app.buttons["Stop Nearby"].tap()
        }
        step("Then Lumos says they are not visible") {
            sees(app.staticTexts["You're not visible"], "You're not visible")
        }
    }

    /// G1 4.2 to 4.4: they ask, Aanya says yes, and the match shows with a code to check together.
    func testTheyAskAanyaSaysYesAndTheMatchShows() throws {
        meetsAanya()
        step("When they tap Interested on her card") {
            scrollTo(app.buttons["Interested"]).tap()
        }
        step("Then the match shows, with the code to check before meeting, and OK closes it") {
            let match = app.alerts["It's a match"]
            XCTAssertTrue(match.waitForExistence(timeout: Self.foundWait), "expected to see It's a match")
            match.buttons["OK"].tap()
            XCTAssertFalse(app.alerts["It's a match"].waitForExistence(timeout: changeWait / 2), "the moment closed")
        }
    }

    /// G2 on the iPhone, the twin of Android's theMatchAtTheLargestTextSize: at the
    /// largest standard text size her card, its Interested button and the match
    /// all still fit, and the match closes with OK.
    func testTheMatchAtTheLargestTextSize() throws {
        meetsAanya()
        step("Then her card's Interested button is whole on screen") {
            isWhole(scrollTo(app.buttons["Interested"]), "Interested")
        }
        step("When they tap Interested") {
            app.buttons["Interested"].tap()
        }
        step("Then the match shows, whole, and OK closes it") {
            let match = app.alerts["It's a match"]
            XCTAssertTrue(match.waitForExistence(timeout: Self.foundWait), "expected to see It's a match")
            isWhole(match.buttons["OK"], "OK")
            match.buttons["OK"].tap()
            XCTAssertFalse(app.alerts["It's a match"].waitForExistence(timeout: changeWait / 2), "the moment closed")
        }
    }

    /// G1 4.6: Aanya asks first; "Not now" removes the request, and nothing matches.
    func testAanyaAsksAndNotNowTellsHerNothing() throws {
        meetsAanya()
        step("Then they see someone is interested, with her name") {
            sees(app.staticTexts["Someone nearby is interested"], "the request")
            sees(text(startingWith: "Aanya"), "her name")
        }
        step("When they tap Not now") {
            scrollTo(app.buttons["Not now"]).tap()
        }
        step("Then the request goes, and nothing matches") {
            XCTAssertFalse(
                app.staticTexts["Someone nearby is interested"].waitForExistence(timeout: changeWait / 2),
                "the request is gone")
            XCTAssertFalse(app.alerts["It's a match"].waitForExistence(timeout: changeWait), "no match")
        }
    }

    /// J6b, SRS-NBY-003 and SRS-NBY-017: while visible, every tab says so; one tap on any tab stops it everywhere.
    func testVisibleOnEveryTabAndOneTapAnywhereStopsIt() throws {
        meetsAanya()
        step("Then every tab, Nearby too, says they are visible, with Stop Nearby in the same place") {
            for name in ["Nearby", "Matches", "Chats", "Profile"] {
                tab(name).tap()
                sees(app.staticTexts["You are visible to people nearby"], "the visible bar on \(name)")
                isWhole(app.buttons["Stop Nearby"], "Stop Nearby on \(name)")
            }
        }
        step("When on Chats they tap Stop Nearby") {
            tab("Chats").tap()
            app.buttons["Stop Nearby"].tap()
        }
        step("Then the bar goes from every tab, and Nearby says they are not visible, with nobody shown") {
            for name in ["Matches", "Chats", "Profile"] {
                tab(name).tap()
                XCTAssertFalse(
                    app.staticTexts["You are visible to people nearby"].waitForExistence(timeout: changeWait / 2),
                    "no visible bar on \(name)")
            }
            tab("Nearby").tap()
            sees(app.staticTexts["You're not visible"], "You're not visible")
            XCTAssertFalse(app.staticTexts["Someone nearby"].exists, "her card is gone")
        }
    }

    /// SRS-NBY-012: Hide removes her card silently, and she stays hidden while her phone is still in range.
    func testHidingAanyaKeepsHerHiddenWhileSheIsNear() throws {
        meetsAanya()
        step("When they tap Hide on her card") {
            scrollTo(app.buttons["Hide"]).tap()
        }
        step("Then her card goes, and stays gone while her phone keeps saying hello") {
            XCTAssertFalse(
                app.staticTexts["Someone nearby"].waitForExistence(timeout: changeWait / 2), "her card is gone")
            sleep(UInt32(Self.quietSeconds))
            XCTAssertFalse(app.staticTexts["Someone nearby"].exists, "her card did not come back")
        }
    }

    /// The radio follows Lumos on screen, whichever tab shows: it used to follow the
    /// Nearby tab only, so leaving from Profile and coming back left it paused
    /// (found 2027-01-02). The twin of Android's
    /// anotherLumosScreenKeepsThemVisibleAndLeavingLumosOnlyPausesIt.
    func testLeavingLumosFromAnotherTabOnlyPausesVisibleNearby() throws {
        meetsAanya()
        step("When on Profile they look at Emergency wipe and choose Keep everything") {
            tab("Profile").tap()
            scrollTo(app.buttons["Emergency wipe"]).tap()
            sees(app.buttons["Keep everything"], "Keep everything")
            app.buttons["Keep everything"].tap()
        }
        step("When they leave Lumos from Profile and open it again") {
            XCUIDevice.shared.press(.home)
            sleep(2)
            app.activate()
        }
        step("Then on Nearby they are still visible, and Aanya's card is there") {
            tab("Nearby").tap()
            XCTAssertFalse(app.staticTexts["You're not visible"].exists, "still visible")
            XCTAssertTrue(
                app.staticTexts["Someone nearby"].waitForExistence(timeout: Self.foundWait),
                "expected to see Aanya's card again")
        }
    }

    /// Onboard, add a name and age (Nearby asks for both), go visible, and see Aanya's card.
    private func meetsAanya() {
        // setUp opened Lumos with Aanya in the room (roomArguments).
        onboards(checkWhole: false)
        step("When they add a name and age, as Nearby asks first") {
            tab("Profile").tap()
            typeAnswer("Name", personName)
            chooseAge()
            tab("Nearby").tap()
        }
        step("When they choose to be visible for an hour") {
            XCTAssertTrue(tapVisibleOrExplain(), "Be visible for an hour is on")
        }
        step("Then they are visible, with a way to turn it off") {
            sees(app.staticTexts["Visible to people here"], "Visible to people here")
            sees(app.buttons["Stop Nearby"], "Stop Nearby, in the bar at the top")
        }
        step("Then Aanya appears as someone nearby, after a real handshake between the phones") {
            let card = app.staticTexts["Someone nearby"]
            XCTAssertTrue(card.waitForExistence(timeout: Self.foundWait), "expected to see Someone nearby")
            sees(scrollTo(app.buttons["Interested"]), "Interested")
            sees(scrollTo(app.buttons["Hide"]), "Hide")
        }
    }
}

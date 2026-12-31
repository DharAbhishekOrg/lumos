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
/// fresh room, because each launch makes a new one.

import XCTest

extension PersonJourneyUITests {

    private static let loopback = "-lumosLoopbackPeer"
    private static let foundWait: TimeInterval = 45

    /// G1 4.1: going visible, the person meets the one other person nearby, after a real HELLO.
    func testTwoPeopleInOneRoomFindEachOther() throws {
        meetsAanya(script: "yes")
        step("When they turn it off") {
            scrollTo(app.buttons["Turn off"]).tap()
        }
        step("Then Lumos says they are not visible") {
            sees(app.staticTexts["You're not visible"], "You're not visible")
        }
    }

    /// G1 4.2 to 4.4: they ask, Aanya says yes, and the match shows with a code to check together.
    func testTheyAskAanyaSaysYesAndTheMatchShows() throws {
        meetsAanya(script: "yes")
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

    /// G1 4.6: Aanya asks first; "Not now" removes the request, and nothing matches.
    func testAanyaAsksAndNotNowTellsHerNothing() throws {
        meetsAanya(script: "asks")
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

    /// Onboard, add a name and age (Nearby asks for both), go visible, and see Aanya's card.
    private func meetsAanya(script: String) {
        app.launchArguments = [Self.loopback, script]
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
            sees(scrollTo(app.buttons["Turn off"]), "Turn off")
        }
        step("Then Aanya appears as someone nearby, after a real handshake between the phones") {
            let card = app.staticTexts["Someone nearby"]
            XCTAssertTrue(card.waitForExistence(timeout: Self.foundWait), "expected to see Someone nearby")
            sees(scrollTo(app.buttons["Interested"]), "Interested")
            sees(scrollTo(app.buttons["Hide"]), "Hide")
        }
    }
}

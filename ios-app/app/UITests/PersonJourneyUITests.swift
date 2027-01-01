/// Lumos - ios-app/app / One person's journeys, end to end on an iPhone simulator, as Given/When/Then.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-ONB-002, SRS-ONB-004, SRS-ONB-005, SRS-ONB-006, SRS-ONB-008, SRS-PRO-001,
///             SRS-PRO-003, SRS-PRO-008, SRS-PRO-010, SRS-SAF-009, SRS-SAF-010,
///             SRS-NFR-A11Y-001, TRS-TST-001
/// ADRs: ADR-003
/// Threading: main-actor (XCUITest)
/// Notes: The iPhone twin of Android's FirstDayJourneyInstrumentedTest, and
/// journeys J1 to J10 of docs/acceptance/user-journeys.md, on the real app
/// (no gallery, no scripted source). Every step is a tap or typing found by
/// the words a person sees, including iOS's own permission alert, answered
/// "Don't Allow". Unlike Android, the iPhone wipe returns to the age gate in
/// the same process, so the first day ends with a real wipe and the next
/// journey starts from a fresh install; setUp also wipes an install a failed
/// journey left onboarded, so one red journey never turns the rest red.
/// Runs in the swift conformance job on every change to the iPhone app. The step helpers
/// every journey shares are in PersonJourneySteps.swift.

import XCTest

@MainActor
final class PersonJourneyUITests: XCTestCase {

    let app = XCUIApplication()
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let screenWait: TimeInterval = 30
    let changeWait: TimeInterval = 10
    let personName = "Asha"
    let band = "25–34"
    let wipeWords = "erase everything"
    /// The arguments the running app was launched with.
    var launchedWith: [String] = []

    override func setUpWithError() throws {
        continueAfterFailure = false
        // A fresh phone: forget a remembered age refusal (a Staging-only switch;
        // the simulator cannot uninstall between tests), and wipe an install a
        // failed journey left behind.
        // The app is left open on the age gate: each journey starts there
        // without a second launch (on CI's simulators a launch straight after
        // a terminate could hang for many minutes; run 52848567428).
        // A two-person journey launches with its room here (one launch, not a
        // relaunch after the wipe: run 52971655589 lost the app after one).
        app.launchArguments =
            ["-lumosForgetAgeRefusal"] + Self.roomArguments(for: name) + Self.edgeArguments(for: name)
        app.launch()
        launchedWith = app.launchArguments
        var screen = waitForEither(app.staticTexts["How old are you?"], tab("Nearby"))
        if screen < 0 {
            // XCTest can lose the app's event loop at launch ("Unable to monitor
            // event loop", the same run): open it once more before judging.
            reopens(with: launchedWith)
            screen = waitForEither(app.staticTexts["How old are you?"], tab("Nearby"))
        }
        XCTAssertGreaterThanOrEqual(screen, 0, "Lumos opened on the age gate or at home")
        if screen == 1 {
            wipe()
        }
        app.launchArguments = []
    }

    // MARK: - Journeys

    /// J1b: someone under 18 is stopped, with no way forward, and stays stopped after reopening.
    func testAPersonUnderEighteenIsStoppedAtTheDoor() throws {
        step("Given a phone that has never had Lumos, opened") {
            opensLumos()
            sees(app.staticTexts["How old are you?"], "the age gate")
            XCTAssertFalse(app.buttons["Continue"].isEnabled, "Continue waits for a date")
        }
        step("When they give a date of birth that is under 18 and continue") {
            // The wheel starts on today; one day back is still a newborn.
            let wheels = app.datePickers.pickerWheels
            sees(wheels.firstMatch, "the date wheels")
            wheels.element(boundBy: 0).swipeDown()
            sleep(1)
            XCTAssertTrue(app.buttons["Continue"].isEnabled, "choosing a date turns Continue on")
            app.buttons["Continue"].tap()
        }
        step("Then they are told they must be 18, and there is no button forward") {
            sees(app.staticTexts["You need to be 18 to use Lumos"], "the under-18 screen")
            XCTAssertFalse(app.buttons["Continue"].exists, "no Continue")
            XCTAssertFalse(app.buttons["I have read these and I accept them"].exists, "no documents")
        }
        step("When they close Lumos and open it again (owner ruling Q1)") {
            sleep(1)  // the refusal is written on the desk lane
            reopens()
        }
        step("Then it opens on the same refusal, not on the age gate") {
            sees(app.staticTexts["You need to be 18 to use Lumos"], "the under-18 screen after reopening")
            XCTAssertFalse(app.datePickers.firstMatch.exists, "no date wheels")
            XCTAssertFalse(app.buttons["Continue"].exists, "no Continue")
        }
    }

    /// J1 to J9: onboarding, an empty home, the profile and who sees it, Nearby, reopening, the wipe.
    func testAPersonsFirstDay() throws {
        onboards(checkWhole: false)
        step("When they look at Matches and Chats") {
            tab("Matches").tap()
            sees(text(startingWith: "No matches yet."), "the empty matches sentence")
            tab("Chats").tap()
            sees(text(startingWith: "No chats yet."), "the empty chats sentence")
        }
        var tapped = false
        step("When they try to be visible before their profile is ready") {
            tab("Nearby").tap()
            tapped = tapVisibleOrExplain()
        }
        step("Then Lumos says to add a name and age first (or why it cannot), and they stay invisible") {
            if tapped {
                sees(text(startingWith: "Add your name and age in Profile first"), "the profile-first note")
            }
            XCTAssertFalse(app.staticTexts["You are visible to people nearby"].exists, "not visible")
        }
        fillsTheProfileAndChoosesWhoSeesIt()
        step("When they ask to be visible for an hour, and iOS asks for Bluetooth") {
            tab("Nearby").tap()
            tapVisibleOrExplain()
            answerSystemAlert("Don’t Allow", "Don't Allow")
        }
        step("Then Lumos never goes visible without it, and says in words what is missing") {
            sees(explanation(), "an explanation of what Nearby cannot do")
            XCTAssertFalse(app.staticTexts["You are visible to people nearby"].exists, "not visible")
        }
        step("When they close Lumos and open it again") {
            reopens()
        }
        step("Then it opens at home, not the age gate, with the profile kept") {
            sees(tab("Nearby"), "home")
            XCTAssertFalse(app.staticTexts["How old are you?"].exists, "not the age gate")
            tab("Profile").tap()
            sees(app.staticTexts["\(personName), \(band)"], "the card with name and age")
        }
        step("When they open the emergency wipe and type the wrong words") {
            openWipe()
            sees(text(startingWith: "This erases everything Lumos holds on this phone."), "what the wipe erases")
            sees(text(startingWith: "This cannot be undone"), "that it cannot be undone")
            typeIntoWipe("erase every thing")
            app.buttons["Erase everything now"].tap()
        }
        step("Then nothing is erased and the screen says the words did not match") {
            sees(text(startingWith: "Those words don't match"), "the not-confirmed sentence")
        }
        step("When they choose Keep everything") {
            app.buttons["Keep everything"].tap()
        }
        step("Then their profile is still there") {
            sees(app.staticTexts["\(personName), \(band)"], "the card with name and age")
        }
        step("When they wipe with the right words") {
            openWipe()
            typeIntoWipe(wipeWords)
            app.buttons["Erase everything now"].tap()
        }
        step("Then Lumos starts again from the age gate, as on a new phone") {
            sees(app.staticTexts["How old are you?"], "the age gate after the wipe")
        }
        step("And reopening still starts from the age gate") {
            reopens()
            sees(app.staticTexts["How old are you?"], "the age gate after reopening")
        }
    }

    /// J4b, J6d: learning how Nearby works, a time chooser left alone, and a fuller profile.
    func testAPersonLearnsHowNearbyWorksAndShapesTheirProfile() throws {
        onboards(checkWhole: false)
        step("When they open How this works") {
            scrollTo(app.buttons["How this works"]).tap()
        }
        step("Then it says Lumos never turns visible by itself, and that seeing others needs being seen") {
            sees(text(startingWith: "Lumos never turns this on by itself"), "that it never turns on by itself")
            sees(text(startingWith: "You see people nearby only while they can see you too."), "that it is mutual")
            app.buttons["Got it"].tap()
            sees(app.staticTexts["You're not visible"], "You're not visible")
        }
        step("When they open Choose how long and change their mind (or are told why they cannot)") {
            let choose = scrollTo(app.buttons["Choose how long"])
            sees(choose, "Choose how long")
            if choose.isEnabled {
                choose.tap()
                sees(app.navigationBars["For a time you choose"], "the time chooser")
                app.navigationBars["For a time you choose"].buttons["Cancel"].tap()
            } else {
                sees(explanation(), "a sentence saying why it is off")
            }
        }
        step("Then nothing changed: they are still not visible") {
            sees(app.staticTexts["You're not visible"], "You're not visible")
            XCTAssertFalse(app.staticTexts["You are visible to people nearby"].exists, "not visible")
        }
        step("Given a name and an age") {
            tab("Profile").tap()
            typeAnswer("Name", personName)
            chooseAge()
        }
        step("When they pick their pronouns and what they are looking for") {
            pick("Pronouns", "she/her")
            pick("Looking for", "New friends")
        }
        step("When they would rather not say their sexuality") {
            scrollTo(button(startingWith: "Sexuality")).tap()
            let decline = app.buttons["Prefer not to say"]
            sees(decline, "Prefer not to say")
            decline.tap()
        }
        step("Then the line says Prefer not to say, kept as itself") {
            let line = scrollTo(button(startingWith: "Sexuality"))
            XCTAssertTrue(line.label.contains("Prefer not to say"), "the line reads: \(line.label)")
        }
        step("Then a match sees each answer, and never the one they declined") {
            previewAs(
                "As a match", shows: [personName, band, "she/her", "New friends"],
                hides: ["Prefer not to say", "Sexuality"])
        }
        step("Then someone nearby still sees nothing") {
            preview(shows: nil, hides: personName)
        }
    }

    /// J11c: Apple's own accessibility audit on every screen of the first day: labels, touch
    /// areas, clipped text, text that does not scale, and contrast. Every issue is reported in one
    /// run (continueAfterFailure), so one Mac run shows the whole list.
    func testEveryScreenPassesTheAccessibilityAudit() throws {
        guard #available(iOS 17.0, *) else { return XCTFail("the audit needs iOS 17; this simulator is older") }
        continueAfterFailure = true
        opensLumos()
        sees(app.staticTexts["How old are you?"], "the age gate")
        try audit("the age gate")
        let year = app.datePickers.pickerWheels.element(boundBy: app.datePickers.pickerWheels.count - 1)
        for _ in 0..<3 {
            year.swipeDown(velocity: .fast)
            sleep(1)
        }
        app.buttons["Continue"].tap()
        sees(app.buttons["I have read these and I accept them"], "the documents step")
        try audit("the documents step")
        button(containing: "Terms of Use").tap()
        sleep(1)
        try audit("a document")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["I have read these and I accept them"].tap()
        sees(tab("Nearby"), "home")
        try audit("Nearby")
        scrollTo(app.buttons["How this works"]).tap()
        sees(app.buttons["Got it"], "How this works")
        try audit("How this works")
        app.buttons["Got it"].tap()
        for name in ["Matches", "Chats", "Profile"] {
            tab(name).tap()
            sleep(1)
            try audit(name)
        }
        openWipe()
        try audit("the wipe screen")
        app.buttons["Keep everything"].tap()
    }

    @available(iOS 17.0, *)
    private func audit(_ screen: String) throws {
        try XCTContext.runActivity(named: "Then \(screen) passes the accessibility audit") { _ in
            try app.performAccessibilityAudit()
        }
    }

    /// J10: the first day at the largest standard text size; every step's action stays whole on screen.
    func testTheFirstDayAtTheLargestTextSize() throws {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXXL"]
        onboards(checkWhole: true)
        step("Then each tab and the main actions are whole on screen") {
            for label in ["Nearby", "Matches", "Chats", "Profile"] {
                isWhole(tab(label), label)
            }
            tab("Nearby").tap()
            isWhole(scrollTo(app.buttons["Be visible for an hour"]), "Be visible for an hour")
            tab("Profile").tap()
            isWhole(scrollTo(app.buttons["Emergency wipe"]), "Emergency wipe")
        }
    }

    /// J11d: home on its side; nothing the person needs is cut off (CI also runs this on the
    /// smallest iPhone and an iPad).
    func testTheFirstDayInLandscape() throws {
        onboards(checkWhole: true)
        step("When the phone is turned on its side") {
            XCUIDevice.shared.orientation = .landscapeLeft
            sleep(1)
        }
        step("Then each tab and the main actions are whole on screen") {
            for label in ["Nearby", "Matches", "Chats", "Profile"] {
                isWhole(tab(label), label)
            }
            tab("Nearby").tap()
            isWhole(scrollTo(app.buttons["Be visible for an hour"]), "Be visible for an hour")
            tab("Profile").tap()
            isWhole(scrollTo(app.buttons["Emergency wipe"]), "Emergency wipe")
        }
    }

    override func tearDownWithError() throws {
        XCUIDevice.shared.orientation = .portrait
    }

    // MARK: - Shared journeys

    func onboards(checkWhole: Bool) {
        acceptsTheDocuments(checkWhole: checkWhole)
        step("Then Lumos sets up on the phone and home opens on Nearby, not visible to anyone") {
            sees(tab("Nearby"), "home")
            sees(app.staticTexts["You're not visible"], "You're not visible")
            XCTAssertFalse(app.staticTexts["You are visible to people nearby"].exists, "not visible")
        }
    }

    /// Onboarding up to the moment set-up starts: the age gate, the documents, accept.
    func acceptsTheDocuments(checkWhole: Bool) {
        step("Given a phone that has never had Lumos, opened") {
            opensLumos()
            sees(app.staticTexts["How old are you?"], "the age gate")
            XCTAssertFalse(app.buttons["Continue"].isEnabled, "Continue waits for a date")
            if checkWhole { isWhole(app.buttons["Continue"], "Continue") }
        }
        step("When they give an adult date of birth and continue") {
            let wheels = app.datePickers.pickerWheels
            sees(wheels.firstMatch, "the date wheels")
            // A few fast flicks of the year wheel always reach an adult year
            // (adjust(toPickerWheelValue:) can spin without end off screen).
            let year = wheels.element(boundBy: wheels.count - 1)
            for _ in 0..<3 {
                year.swipeDown(velocity: .fast)
                sleep(1)
            }
            app.buttons["Continue"].tap()
        }
        step("Then the four documents are offered, and one opens to be read in full") {
            let accept = app.buttons["I have read these and I accept them"]
            sees(accept, "the documents step")
            for title in ["Terms of Use", "Privacy Notice", "Community Rules", "radio"] {
                XCTAssertTrue(button(containing: title).exists, "\(title) is offered")
            }
            button(containing: "Terms of Use").tap()
            sees(app.navigationBars.buttons.element(boundBy: 0), "the document's way back")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            sees(accept, "the documents step again")
            if checkWhole { isWhole(accept, "the accept button") }
        }
        step("When they accept the documents") {
            app.buttons["I have read these and I accept them"].tap()
        }
    }

    private func fillsTheProfileAndChoosesWhoSeesIt() {
        step("Given an empty profile") {
            tab("Profile").tap()
            sees(app.staticTexts["Your name"], "the card's Your name")
        }
        step("Then someone nearby sees nothing of it") {
            preview(shows: nil, hides: nil)
        }
        step("When they type their name and save it") {
            typeAnswer("Name", personName)
        }
        step("When they choose their age band") {
            chooseAge()
        }
        step("Then the card shows name and age, and the add-name-and-age note is gone") {
            app.swipeDown()
            sees(app.staticTexts["\(personName), \(band)"], "the card with name and age")
            XCTAssertFalse(
                button(containing: "Add your name and age so people nearby can see you.").exists
                    || text(startingWith: "Add your name and age so people").exists,
                "the note is gone")
        }
        step("Then by default someone nearby still sees nothing: every answer is for matches only") {
            preview(shows: nil, hides: personName)
        }
        step("When they let anyone nearby see their name") {
            let nameLine = scrollTo(button(startingWith: "Name"))
            let lines = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Who can see this"))
            let below = lines.allElementsBoundByIndex.first { $0.frame.minY >= nameLine.frame.maxY - 1 }
            guard let audience = below else { return XCTFail("the name has a who-can-see line") }
            audience.tap()
            let anyone = app.buttons["Anyone near you on Lumos"]
            sees(anyone, "Anyone near you on Lumos")
            anyone.tap()
        }
        step("Then someone nearby sees the name and nothing else") {
            preview(shows: personName, hides: band)
        }
    }
}

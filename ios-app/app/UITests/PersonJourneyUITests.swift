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
/// Runs in the swift conformance job on every change to the iPhone app.

import XCTest

@MainActor
final class PersonJourneyUITests: XCTestCase {

    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private let screenWait: TimeInterval = 60
    private let changeWait: TimeInterval = 10
    private let name = "Asha"
    private let band = "25–34"
    private let wipeWords = "erase everything"

    override func setUpWithError() throws {
        continueAfterFailure = false
        app.launchArguments = []
        app.launch()
        if waitForEither(app.staticTexts["How old are you?"], tab("Nearby")) == 1 {
            wipe()
        }
        app.terminate()
    }

    // MARK: - Journeys

    /// J1b: someone under 18 is stopped, with no way forward.
    func testAPersonUnderEighteenIsStoppedAtTheDoor() throws {
        step("Given a phone that has never had Lumos, opened") {
            app.launch()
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
            app.terminate()
            app.launch()
        }
        step("Then it opens at home, not the age gate, with the profile kept") {
            sees(tab("Nearby"), "home")
            XCTAssertFalse(app.staticTexts["How old are you?"].exists, "not the age gate")
            tab("Profile").tap()
            sees(app.staticTexts["\(name), \(band)"], "the card with name and age")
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
            sees(app.staticTexts["\(name), \(band)"], "the card with name and age")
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
            app.terminate()
            app.launch()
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
            typeAnswer("Name", name)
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
                "As a match", shows: [name, band, "she/her", "New friends"],
                hides: ["Prefer not to say", "Sexuality"])
        }
        step("Then someone nearby still sees nothing") {
            preview(shows: nil, hides: name)
        }
    }

    /// J11c: Apple's own accessibility audit on every screen of the first day: labels, touch
    /// areas, clipped text, text that does not scale, and contrast. Every issue is reported in one
    /// run (continueAfterFailure), so one Mac run shows the whole list.
    func testEveryScreenPassesTheAccessibilityAudit() throws {
        guard #available(iOS 17.0, *) else { return XCTFail("the audit needs iOS 17; this simulator is older") }
        continueAfterFailure = true
        app.launch()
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
            for tab in ["Nearby", "Matches", "Chats", "Profile"] {
                isWhole(tab(tab), tab)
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
            for tab in ["Nearby", "Matches", "Chats", "Profile"] {
                isWhole(tab(tab), tab)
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

    private func onboards(checkWhole: Bool) {
        step("Given a phone that has never had Lumos, opened") {
            app.launch()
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
        step("Then Lumos sets up on the phone and home opens on Nearby, not visible to anyone") {
            sees(tab("Nearby"), "home")
            sees(app.staticTexts["You're not visible"], "You're not visible")
            XCTAssertFalse(app.staticTexts["You are visible to people nearby"].exists, "not visible")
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
            typeAnswer("Name", name)
        }
        step("When they choose their age band") {
            chooseAge()
        }
        step("Then the card shows name and age, and the add-name-and-age note is gone") {
            app.swipeDown()
            sees(app.staticTexts["\(name), \(band)"], "the card with name and age")
            XCTAssertFalse(
                button(containing: "Add your name and age so people nearby can see you.").exists
                    || text(startingWith: "Add your name and age so people").exists,
                "the note is gone")
        }
        step("Then by default someone nearby still sees nothing: every answer is for matches only") {
            preview(shows: nil, hides: name)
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
            preview(shows: name, hides: band)
        }
    }

    // MARK: - Steps

    private func step(_ sentence: String, _ body: () -> Void) {
        XCTContext.runActivity(named: sentence) { _ in body() }
    }

    private func sees(_ element: XCUIElement, _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.waitForExistence(timeout: screenWait), "expected to see \(what)", file: file, line: line)
    }

    /// A home tab. iPadOS 18 and later draw the tab bar at the top, where it may not be a classic tab bar.
    private func tab(_ name: String) -> XCUIElement {
        let classic = app.tabBars.buttons[name]
        return classic.exists ? classic : app.buttons[name]
    }

    private func text(startingWith words: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", words)).firstMatch
    }

    private func button(startingWith words: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", words)).firstMatch
    }

    private func button(containing words: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
    }

    /// The first of two elements to appear: 0, 1, or -1 when neither does.
    private func waitForEither(_ first: XCUIElement, _ second: XCUIElement) -> Int {
        let deadline = Date().addingTimeInterval(screenWait)
        while Date() < deadline {
            if first.exists { return 0 }
            if second.exists { return 1 }
            usleep(200_000)
        }
        return -1
    }

    /// Swipes up until the element is on screen (hittable), then returns it.
    @discardableResult
    private func scrollTo(_ element: XCUIElement) -> XCUIElement {
        for _ in 0..<8 where !(element.exists && element.isHittable) {
            app.swipeUp()
        }
        return element
    }

    private func isWhole(_ element: XCUIElement, _ what: String) {
        XCTAssertTrue(element.waitForExistence(timeout: changeWait), "expected to see \(what)")
        let window = app.windows.firstMatch.frame
        XCTAssertTrue(
            window.contains(element.frame) && !element.frame.isEmpty,
            "\(what) is not whole on screen: \(element.frame) in \(window)")
    }

    /// Opens "As someone nearby": it shows exactly `shows` (or nothing), never `hides`.
    private func preview(shows: String?, hides: String?) {
        previewAs(
            "As someone nearby", shows: shows.map { [$0] } ?? ["They see nothing from your profile yet."],
            hides: hides.map { [$0] } ?? [])
    }

    /// Opens one audience's preview: it shows every one of `shows` and none of `hides`.
    private func previewAs(_ title: String, shows: [String], hides: [String]) {
        scrollTo(button(startingWith: title)).tap()
        let alert = app.alerts[title]
        sees(alert, "the preview \(title.lowercased())")
        let body = alert.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator: "\n")
        for one in shows {
            XCTAssertTrue(body.contains(one), "the preview shows \(one): \(body)")
        }
        for one in hides {
            XCTAssertFalse(body.contains(one), "the preview never shows \(one): \(body)")
        }
        alert.buttons["Close"].tap()
    }

    /// Types an answer to a typed question and saves it.
    private func typeAnswer(_ label: String, _ words: String) {
        scrollTo(button(startingWith: label)).tap()
        let field = app.textFields.firstMatch
        sees(field, "the \(label.lowercased()) field")
        field.tap()
        field.typeText(words)
        app.buttons["Save"].tap()
    }

    /// Chooses the 25 to 34 age band.
    private func chooseAge() {
        scrollTo(button(startingWith: "Age")).tap()
        let choice = button(startingWith: band)
        sees(choice, "the \(band) band")
        choice.tap()
    }

    /// Picks one choice for a question with a list, and saves it.
    private func pick(_ label: String, _ choice: String) {
        scrollTo(button(startingWith: label)).tap()
        let option = button(startingWith: choice)
        sees(option, "the '\(choice)' choice")
        option.tap()
        app.buttons["Save"].tap()
        let line = scrollTo(button(startingWith: label))
        XCTAssertTrue(line.label.contains(choice), "the \(label) line reads: \(line.label)")
    }

    /// Taps "Be visible for an hour"; if it is off, the screen must say why in words.
    /// - Returns: whether it was tapped
    @discardableResult
    private func tapVisibleOrExplain() -> Bool {
        let visible = scrollTo(app.buttons["Be visible for an hour"])
        sees(visible, "Be visible for an hour")
        if visible.isEnabled {
            visible.tap()
            return true
        }
        sees(explanation(), "a sentence saying why Be visible is off")
        return false
    }

    /// Any of the screen's honest sentences about what Nearby cannot do now.
    private func explanation() -> XCUIElement {
        let sentences = [
            "Add your name and age in Profile first", "Lumos is not allowed to use Bluetooth",
            "This phone cannot be visible over Bluetooth", "Bluetooth is off", "Bluetooth did not start",
            "Nearby is not available on this phone", "Lumos needs Bluetooth permission"
        ]
        let any = NSCompoundPredicate(
            orPredicateWithSubpredicates: sentences.map { NSPredicate(format: "label BEGINSWITH %@", $0) })
        return app.staticTexts.matching(any).firstMatch
    }

    /// Answers iOS's own alert, if it shows, with the first button label present.
    private func answerSystemAlert(_ labels: String...) {
        let alert = springboard.alerts.firstMatch
        guard alert.waitForExistence(timeout: changeWait) else { return }
        for label in labels where alert.buttons[label].exists {
            alert.buttons[label].tap()
            return
        }
    }

    private func openWipe() {
        tab("Profile").tap()
        scrollTo(app.buttons["Emergency wipe"]).tap()
        sees(app.navigationBars["Emergency wipe"], "the wipe screen")
    }

    private func typeIntoWipe(_ words: String) {
        let field = app.textFields.firstMatch
        sees(field, "the words field")
        field.tap()
        field.typeText(words)
    }

    /// Wipes an install a failed journey left behind, back to the age gate.
    private func wipe() {
        openWipe()
        typeIntoWipe(wipeWords)
        app.buttons["Erase everything now"].tap()
        sees(app.staticTexts["How old are you?"], "the age gate after the reset wipe")
    }
}

/// Lumos - ios-app/app / The person journeys' shared steps: finding things by their words, waiting, scrolling.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TST-001
/// ADRs: -
/// Threading: main-actor (XCUITest)
/// Notes: Split from PersonJourneyUITests.swift to keep each type within
/// TRS-CODE-004's 500-line budget. Every lookup is by what a person sees on
/// screen: a label's opening words, a button's name, or iOS's own alert.

import XCTest

extension PersonJourneyUITests {

    func step(_ sentence: String, _ body: () -> Void) {
        XCTContext.runActivity(named: sentence) { _ in body() }
    }

    func sees(_ element: XCUIElement, _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.waitForExistence(timeout: screenWait), "expected to see \(what)", file: file, line: line)
    }

    /// A home tab. iPadOS 18 and later draw the tab bar at the top, where it may not be a classic tab bar.
    func tab(_ name: String) -> XCUIElement {
        let classic = app.tabBars.buttons[name]
        return classic.exists ? classic : app.buttons[name]
    }

    func text(startingWith words: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", words)).firstMatch
    }

    func button(startingWith words: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", words)).firstMatch
    }

    func button(containing words: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
    }

    /// The first of two elements to appear: 0, 1, or -1 when neither does.
    func waitForEither(_ first: XCUIElement, _ second: XCUIElement) -> Int {
        let deadline = Date().addingTimeInterval(screenWait)
        while Date() < deadline {
            if first.exists { return 0 }
            if second.exists { return 1 }
            usleep(200_000)
        }
        return -1
    }

    /// Scrolls until the element is on screen (hittable), then returns it: down
    /// the page first, then back up, as a person looks for a line they passed.
    /// (Up-only missed Profile's Name row after the page had scrolled to "As
    /// someone nearby", run 53138079038, 2027-01-01.)
    @discardableResult
    func scrollTo(_ element: XCUIElement) -> XCUIElement {
        for _ in 0..<8 where !(element.exists && element.isHittable) {
            app.swipeUp()
        }
        for _ in 0..<8 where !(element.exists && element.isHittable) {
            app.swipeDown()
        }
        return element
    }

    func isWhole(_ element: XCUIElement, _ what: String) {
        XCTAssertTrue(element.waitForExistence(timeout: changeWait), "expected to see \(what)")
        let window = app.windows.firstMatch.frame
        XCTAssertTrue(
            window.contains(element.frame) && !element.frame.isEmpty,
            "\(what) is not whole on screen: \(element.frame) in \(window)")
    }

    /// Opens "As someone nearby": it shows exactly `shows` (or nothing), never `hides`.
    func preview(shows: String?, hides: String?) {
        previewAs(
            "As someone nearby", shows: shows.map { [$0] } ?? ["They see nothing from your profile yet."],
            hides: hides.map { [$0] } ?? [])
    }

    /// Opens one audience's preview: it shows every one of `shows` and none of `hides`.
    func previewAs(_ title: String, shows: [String], hides: [String]) {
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
    func typeAnswer(_ label: String, _ words: String) {
        scrollTo(button(startingWith: label)).tap()
        let field = app.textFields.firstMatch
        sees(field, "the \(label.lowercased()) field")
        field.tap()
        field.typeText(words)
        app.buttons["Save"].tap()
    }

    /// Chooses the 25 to 34 age band.
    func chooseAge() {
        scrollTo(button(startingWith: "Age")).tap()
        let choice = button(startingWith: band)
        sees(choice, "the \(band) band")
        choice.tap()
    }

    /// Picks one choice for a question with a list, and saves it.
    func pick(_ label: String, _ choice: String) {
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
    func tapVisibleOrExplain() -> Bool {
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
    func explanation() -> XCUIElement {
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
    func answerSystemAlert(_ labels: String...) {
        let alert = springboard.alerts.firstMatch
        guard alert.waitForExistence(timeout: changeWait) else { return }
        for label in labels where alert.buttons[label].exists {
            alert.buttons[label].tap()
            return
        }
    }

    func openWipe() {
        tab("Profile").tap()
        scrollTo(app.buttons["Emergency wipe"]).tap()
        sees(app.navigationBars["Emergency wipe"], "the wipe screen")
    }

    func typeIntoWipe(_ words: String) {
        let field = app.textFields.firstMatch
        sees(field, "the words field")
        field.tap()
        field.typeText(words)
    }

    /// Wipes an install a failed journey left behind, back to the age gate.
    /// Opens Lumos for a journey's first step: the app setUp left on the age gate, unless the
    /// journey asked for other launch arguments (a text size), when it is reopened with them.
    func opensLumos() {
        let wanted = app.launchArguments
        if app.state == .runningForeground && (wanted.isEmpty || wanted == launchedWith) { return }
        reopens(with: wanted)
    }

    /// Closes Lumos and opens it again, as a person does. It waits until the app has really
    /// stopped before launching: a launch racing the terminate could hang in "Setting up
    /// automation session" on CI's simulators (run 52848567428, 19 minutes).
    func reopens(with arguments: [String] = []) {
        app.terminate()
        XCTAssertTrue(app.wait(for: .notRunning, timeout: changeWait), "Lumos stopped")
        app.launchArguments = arguments
        app.launch()
        launchedWith = arguments
    }

    func wipe() {
        openWipe()
        typeIntoWipe(wipeWords)
        app.buttons["Erase everything now"].tap()
        sees(app.staticTexts["How old are you?"], "the age gate after the reset wipe")
    }
}

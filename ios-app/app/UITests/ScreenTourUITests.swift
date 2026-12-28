/// Lumos - ios-app/app / Screenshots of every iPhone screen, for design review.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-UX-003, SRS-UX-005, TRS-TST-001
/// ADRs: -
/// Threading: main-actor (XCUITest)
/// Notes: The iPhone twin of Android's ScreenTourInstrumentedTest. It walks
/// a fresh install through onboarding (an adult date of birth on the wheel,
/// one document opened, acceptance) and then every tab, saving a PNG of each
/// screen. It runs only in the "screens" workflow (never in conformance or
/// TestFlight), on a simulator; it shows no names and no photos, and it uses
/// no secrets. Screenshots go to LUMOS_SCREENS_DIR when the runner sets it
/// (xcodebuild passes TEST_RUNNER_LUMOS_SCREENS_DIR through), and are always
/// kept as test attachments too.
/// 2026-12-18 (owner report: text cut off on his iPhone): the tour also opens
/// the longest document title, sets one answer to the longest audience
/// ("Anyone near you on Lumos"), and relaunches at the largest standard text
/// size to photograph the tabs again, so truncation shows in review.

import XCTest

@MainActor
final class ScreenTourUITests: XCTestCase {

    private let app = XCUIApplication()

    func testTourOfEveryScreen() throws {
        // A missing screen should not hide the rest of the tour.
        continueAfterFailure = true
        addUIInterruptionMonitor(withDescription: "system permission") { alert in
            for label in ["Don’t Allow", "Don't Allow", "Not Now", "OK"] where alert.buttons[label].exists {
                alert.buttons[label].tap()
                return true
            }
            return false
        }
        app.launch()

        // Age gate: the wheel starts on today, which does not pass; an adult year turns Continue on.
        let wheels = app.datePickers.pickerWheels
        XCTAssertTrue(wheels.firstMatch.waitForExistence(timeout: 30), "the age gate did not appear")
        shot("01-age-gate")
        // A bounded turn of the year wheel. adjust(toPickerWheelValue:) can spin
        // without end when a wheel is partly off screen, which stalls the tour
        // until the runner's limit; a few flicks always reach an adult year.
        let year = wheels.element(boundBy: wheels.count - 1)
        let next = app.buttons["Continue"]
        for _ in 0..<8 where !next.isEnabled {
            year.swipeDown(velocity: .fast)
            sleep(1)
        }
        XCTAssertTrue(next.isEnabled, "no adult year was reached on the wheel")
        shot("02-age-chosen")
        next.tap()

        // Documents: the list, one document read in full, then acceptance.
        let accept = app.buttons["I have read these and I accept them"]
        XCTAssertTrue(accept.waitForExistence(timeout: 15), "the documents step did not appear")
        shot("03-documents")
        let terms = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "Terms of Use")).firstMatch
        if terms.exists {
            terms.tap()
            sleep(1)
            shot("04-terms")
            app.swipeUp()
            shot("05-terms-scrolled")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            XCTAssertTrue(accept.waitForExistence(timeout: 10))
        }
        let radio = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "radio")).firstMatch
        if radio.exists {
            radio.tap()
            sleep(1)
            shot("05b-radio-document")
            app.navigationBars.buttons.element(boundBy: 0).tap()
            XCTAssertTrue(accept.waitForExistence(timeout: 10))
        }
        accept.tap()

        // Setup, then home.
        let nearbyTab = app.tabBars.buttons["Nearby"]
        if !nearbyTab.waitForExistence(timeout: 5) {
            shot("06-setting-up")
        }
        XCTAssertTrue(nearbyTab.waitForExistence(timeout: 60), "home did not appear")
        sleep(1)
        shot("07-nearby")
        app.tap()  // lets the interruption monitor answer any permission prompt
        for (number, tab) in [("08", "Matches"), ("09", "Chats"), ("10", "Profile")] {
            app.tabBars.buttons[tab].tap()
            sleep(1)
            shot("\(number)-\(tab.lowercased())")
        }
        // The longest audience on one answer, so its line must wrap, not cut off.
        app.swipeUp()
        let audience = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "Who can see this")).element(
            boundBy: 1)
        if audience.waitForExistence(timeout: 5) {
            audience.tap()
            let longest = app.buttons["Anyone near you on Lumos"]
            if longest.waitForExistence(timeout: 5) { longest.tap() }
            sleep(1)
        }
        shot("11-profile-middle")
        app.swipeUp()
        shot("12-profile-bottom")

        // The same tabs at the largest standard text size (Settings > Display > Text Size).
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXXL"]
        app.launch()
        XCTAssertTrue(nearbyTab.waitForExistence(timeout: 60), "home did not appear at large text")
        sleep(1)
        shot("13-large-text-nearby")
        for (number, tab) in [("14", "Matches"), ("15", "Chats"), ("16", "Profile")] {
            app.tabBars.buttons[tab].tap()
            sleep(1)
            shot("\(number)-large-text-\(tab.lowercased())")
        }
        app.swipeUp()
        shot("17-large-text-profile-middle")
    }

    /// WP-06 S11d2b: a chat's safety screens, over the debug-only gallery's scripted
    /// chat (-lumosGallery; never in the App Store build), at the default and the
    /// largest standard text size.
    func testSafetyScreensGallery() throws {
        continueAfterFailure = true
        for (prefix, size) in [("20", ""), ("30", "UICTContentSizeCategoryXXXL")] {
            app.terminate()
            app.launchArguments = ["-lumosGallery"]
            if !size.isEmpty {
                app.launchArguments += ["-UIPreferredContentSizeCategoryName", size]
            }
            app.launch()
            let shield = app.buttons["Safety options"]
            XCTAssertTrue(shield.waitForExistence(timeout: 60), "the gallery chat did not appear")
            sleep(1)
            let large = size.isEmpty ? "" : "large-text-"
            shot("\(prefix)-\(large)safety-chat")
            shield.tap()
            let number = app.buttons["Safety number"]
            XCTAssertTrue(number.waitForExistence(timeout: 10), "the shield menu did not open")
            shot("\(prefix)a-\(large)safety-menu")
            number.tap()
            let scan = app.buttons["Scan their code"]
            XCTAssertTrue(scan.waitForExistence(timeout: 15), "the safety number did not appear")
            sleep(1)
            shot("\(prefix)b-\(large)safety-number")
            app.buttons["Show my code"].tap()
            let theirs = app.buttons["Their code"]
            XCTAssertTrue(theirs.waitForExistence(timeout: 15), "the safety-code sheet did not appear")
            sleep(2)
            shot("\(prefix)c-\(large)safety-my-code")
            theirs.tap()
            sleep(1)
            shot("\(prefix)d-\(large)safety-their-code")
        }
    }

    /// Saves the screen as a PNG (when the runner names a folder) and as a kept attachment,
    /// inside a named XCTest activity, so the test log shows how far the tour got.
    private func shot(_ name: String) {
        XCTContext.runActivity(named: "shot ios-\(name)") { activity in
            let screenshot = XCUIScreen.main.screenshot()
            let attachment = XCTAttachment(screenshot: screenshot)
            attachment.name = "ios-\(name)"
            attachment.lifetime = .keepAlways
            activity.add(attachment)
            if let dir = ProcessInfo.processInfo.environment["LUMOS_SCREENS_DIR"], !dir.isEmpty {
                let url = URL(fileURLWithPath: dir).appendingPathComponent("ios-\(name).png")
                try? screenshot.pngRepresentation.write(to: url)
            }
        }
    }
}

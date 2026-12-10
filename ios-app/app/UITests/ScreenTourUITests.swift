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
        wheels.element(boundBy: wheels.count - 1).adjust(toPickerWheelValue: "1996")
        shot("02-age-chosen")
        app.buttons["Continue"].tap()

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
        app.swipeUp()
        shot("11-profile-middle")
        app.swipeUp()
        shot("12-profile-bottom")
    }

    /// Saves the screen as a PNG (when the runner names a folder) and as a kept attachment.
    private func shot(_ name: String) {
        let screenshot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = "ios-\(name)"
        attachment.lifetime = .keepAlways
        add(attachment)
        if let dir = ProcessInfo.processInfo.environment["LUMOS_SCREENS_DIR"], !dir.isEmpty {
            let url = URL(fileURLWithPath: dir).appendingPathComponent("ios-\(name).png")
            try? screenshot.pngRepresentation.write(to: url)
        }
    }
}

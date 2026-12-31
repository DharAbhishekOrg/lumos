/// Lumos - ios-app/app / Onboarding edges on an iPhone simulator: a set-up that fails says so, and Try again works.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-ONB-006, TRS-TST-001
/// ADRs: -
/// Threading: main-actor (XCUITest)
/// Notes: J1d (gap G4), the iPhone twin of Android's
/// OnboardingEdgesJourneyInstrumentedTest.aSetUpThatFailsSaysSoAndTryAgainWorks.
/// The Staging-only `-lumosFailSetUpOnce` launch switch makes the Keychain
/// refuse the first save of the key root, so set-up really fails once through
/// the real code path, and Try again then really succeeds. The App Store build
/// has no such switch.

import XCTest

extension PersonJourneyUITests {

    /// The launch arguments an onboarding-edge journey needs; none otherwise.
    static func edgeArguments(for testName: String) -> [String] {
        testName.contains("testASetUpThatFailsSaysSoAndTryAgainWorks") ? ["-lumosFailSetUpOnce"] : []
    }

    /// J1d: set-up fails on the phone, says so plainly, and Try again works.
    func testASetUpThatFailsSaysSoAndTryAgainWorks() throws {
        acceptsTheDocuments(checkWhole: false)
        step("Then it says it could not finish, that nothing was sent, and offers Try again") {
            sees(app.staticTexts["Something went wrong"], "Something went wrong")
            sees(text(startingWith: "Lumos could not finish setting up on this phone. Nothing was sent"), "why")
            sees(app.buttons["Try again"], "Try again")
            XCTAssertFalse(tab("Nearby").exists, "home is not open")
        }
        step("When they tap Try again") {
            app.buttons["Try again"].tap()
        }
        step("Then Lumos sets up, and home opens on Nearby, not visible to anyone") {
            sees(tab("Nearby"), "home")
            sees(app.staticTexts["You're not visible"], "You're not visible")
        }
    }
}

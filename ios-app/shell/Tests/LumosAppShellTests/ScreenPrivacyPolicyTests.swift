/// Lumos - ios-app/shell / Tests: the ADR-011 policy on every surface, and the cover whenever the app is not active.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-013, SRS-SAF-004, TRS-TST-001
/// ADRs: ADR-011
/// Threading: test-only
/// Notes: The Android ScreenPrivacyPolicyTest, case for case, plus the
/// iPhone's cover rule. Drawing the cover is SwiftUI in the app target
/// (RootView), compiled by the macOS job; the decision is here.

import XCTest

@testable import LumosAppShell

final class ScreenPrivacyPolicyTests: XCTestCase {

    func testTheRecentsSnapshotIsRedactedOnEverySurface() {
        for surface in AppSurface.allCases {
            XCTAssertTrue(ScreenPrivacyPolicy.recentsRedacted(surface), "\(surface) would leave content on disk")
        }
    }

    func testCaptureIsNeverBlockedBecauseEvidenceCaptureIsASafetyFeature() {
        for surface in AppSurface.allCases {
            XCTAssertFalse(ScreenPrivacyPolicy.captureBlocked(surface), "\(surface) would block evidence capture")
        }
    }

    func testScreenshotWarningsApplyToConversationsAndNowhereElse() {
        for surface in AppSurface.allCases {
            XCTAssertEqual(ScreenPrivacyPolicy.screenshotDetectAndWarn(surface), surface == .conversations, "\(surface)")
        }
    }

    func testTheCoverIsDrawnWheneverTheAppIsNotActive() {
        XCTAssertFalse(ScreenPrivacyPolicy.covered(.active), "the person sees the app while using it")
        XCTAssertTrue(ScreenPrivacyPolicy.covered(.inactive), "the app switcher's snapshot is taken here")
        XCTAssertTrue(ScreenPrivacyPolicy.covered(.background))
    }
}

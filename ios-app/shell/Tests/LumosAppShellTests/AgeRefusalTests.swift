/// Lumos - ios-app/shell / The age gate's remembered refusal: what it keeps and when it holds.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-NFR-LEG-007
/// ADRs: ADR-004
/// Threading: any
/// Notes: Owner ruling Q1 (2026-12-30), the twin of Android's AgeRefusalTest.
/// The marker must hold nothing about the person, must be kept out of
/// backups, and must shut the machine only from the age gate.

import XCTest

@testable import LumosAppShell

final class AgeRefusalTests: XCTestCase {

    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-age-\\(UUID().uuidString)")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    func testAFreshPhoneHasNoRefusalAndRememberingOneKeepsAnEmptyExcludedFile() throws {
        let refusal = AgeRefusal(directory: directory)
        XCTAssertFalse(refusal.remembered, "a fresh phone has no refusal")
        var excluded: [URL] = []
        try refusal.remember(excludeFromBackup: { excluded.append($0) })
        XCTAssertTrue(refusal.remembered)
        XCTAssertEqual(try Data(contentsOf: refusal.url).count, 0, "no date, no age, no time")
        XCTAssertEqual(excluded, [refusal.url], "kept out of backups")
        try refusal.remember(excludeFromBackup: { _ in })
        XCTAssertTrue(AgeRefusal(directory: directory).remembered, "written twice, read by a new value")
    }

    func testARememberedRefusalShutsTheGateOnlyFromTheGate() {
        XCTAssertEqual(OnboardingMachine().on(.refusalRemembered), .blockedUnderAge)
        for past in [OnboardingState.legalConsent, .identityCreation, .complete] {
            XCTAssertEqual(OnboardingMachine(state: past).on(.refusalRemembered), past, "never moves \\(past)")
        }
    }

    func testAnAdultDateAfterARememberedRefusalDoesNotOpenTheGate() {
        let service = OnboardingService(clock: { 0 })
        service.refusalRemembered()
        let today = Date(timeIntervalSince1970: 1_798_588_800)  // 2026-12-30
        let adult = today.addingTimeInterval(-30 * 365 * 86_400)
        XCTAssertEqual(service.declareAge(dateOfBirth: adult, today: today), .blockedUnderAge)
    }
}

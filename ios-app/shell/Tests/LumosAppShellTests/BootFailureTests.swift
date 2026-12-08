/// Lumos - ios-app/shell / Tests: the failure screen's code names the stage and nothing else.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-013, TRS-OBS-002, TRS-TST-001
/// ADRs: ADR-012
/// Threading: test-only
/// Notes: The code is what a person reads out from a phone that will not
/// start, so each stage must map to its own code, the stage hint must apply
/// only when the error names none, and the line must never carry the
/// error's own text.

import Foundation
import XCTest

@testable import LumosAppShell

final class BootFailureTests: XCTestCase {

    private struct Opaque: Error, CustomStringConvertible {
        var description: String { "secret-path /var/mobile/alias=Asha" }
    }

    private struct KeychainLike: BootFailureClassified {
        var bootFailure: BootFailure { .keys }
        var bootDetail: String? { "-25308" }
    }

    func testStoreErrorsMapToTheirOwnCodes() {
        XCTAssertEqual(BootFailure.of(StoreError.lowStorage), .storage)
        XCTAssertEqual(BootFailure.of(StoreError.schemaFromTheFuture(found: 9, understood: 3)), .newerData)
        XCTAssertEqual(BootFailure.of(StoreError.unreadable), .unreadable)
        XCTAssertEqual(BootFailure.of(StoreError.engine("disk I/O error")), .store)
        XCTAssertEqual(BootFailure.of(StoreError.migrationLadder("gap")), .store)
    }

    func testAnErrorThatNamesNoStageTakesTheStageItWasThrownIn() {
        XCTAssertEqual(BootFailure.of(Opaque(), at: .keys), .keys)
        XCTAssertEqual(BootFailure.of(Opaque(), at: .assembly), .assembly)
        XCTAssertEqual(BootFailure.of(Opaque()), .other)
        XCTAssertEqual(BootFailure.of(StoreError.lowStorage, at: .keys), .storage, "the error's own stage wins")
    }

    func testTheLineCarriesTheCodeAndASystemStatusButNeverTheErrorsText() {
        XCTAssertEqual(BootFailure.line(for: Opaque(), at: .identity), "I1")
        XCTAssertEqual(BootFailure.line(for: KeychainLike(), at: .store), "K1 -25308")
        XCTAssertFalse(BootFailure.line(for: Opaque(), at: .keys).contains("Asha"))
    }

    func testEveryCodeIsShortAndDistinctAndOnlyStorageIsTheirsToFix() {
        let codes = BootFailure.allCases.map(\.code)
        XCTAssertEqual(Set(codes).count, codes.count)
        for code in codes { XCTAssertEqual(code.count, 2, code) }
        XCTAssertEqual(BootFailure.allCases.filter(\.personCanFix), [.storage])
    }
}

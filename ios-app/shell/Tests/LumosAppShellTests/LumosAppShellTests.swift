/// Lumos - ios-app/shell / Tests for the empty iOS shell.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-REP-004, TRS-REP-007
/// ADRs: -
/// Threading: any
/// Notes: TestShellDeclaresNoCapabilities is the one worth keeping past WP-01.
/// An empty shell stays empty only if something asserts it, and "we did not add
/// anything yet" is not a property a reader can verify from a diff.

import XCTest
@testable import LumosAppShell

final class LumosAppShellTests: XCTestCase {

    func testFourEnvironmentsAreSeparated() {
        let all = LumosEnvironment.allCases.map(\.rawValue)
        XCTAssertEqual(
            all, ["development", "test", "staging", "production"],
            "TRS-REP-004 separates exactly these four environments")
    }

    func testBuildProvenanceIsReported() {
        let build = LumosBuildInfo(version: "0.0.0-dev", revision: "abc1234", environment: .development)
        let shell = LumosAppShell(build: build)
        XCTAssertTrue(shell.isReady())
        XCTAssertTrue(build.summary.contains("0.0.0-dev"))
        XCTAssertTrue(build.summary.contains("abc1234"))
        XCTAssertTrue(build.summary.contains("development"))
    }

    func testEmptyVersionIsNotReady() {
        let shell = LumosAppShell(
            build: LumosBuildInfo(version: "", revision: "r", environment: .production))
        XCTAssertFalse(shell.isReady(), "an artefact with no version is not release-shaped")
    }

    func testTheBuildNamesItsVersionProtocolConstantsAndRevision() {
        let build = LumosBuildInfo(version: "0.1.0", revision: "abc1234", environment: .staging)
        XCTAssertEqual(LumosBuildInfo.protocolVersion, "1.0", "PROTOCOL_VERSION 1.0 is encoded 16")
        XCTAssertTrue(LumosBuildInfo.constantsHash.hasPrefix("sha256:"))
        let hash = String(LumosBuildInfo.constantsHash.dropFirst(7).prefix(8))
        XCTAssertEqual(build.provenance, "Lumos 0.1.0 · protocol 1.0 · constants \(hash) · build abc1234")
    }
}

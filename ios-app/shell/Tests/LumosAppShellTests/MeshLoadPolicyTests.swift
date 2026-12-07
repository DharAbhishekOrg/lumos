/// Lumos - ios-app/shell / Tests: the phone's state as the mesh load, every combination.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-ENV-007, TRS-ENV-006, SRS-NFR-BAT-008, TRS-TST-001
/// ADRs: ADR-017
/// Threading: test-only
/// Notes: The same table as the Android MeshLoadPolicyTest: all 24
/// combinations against an independent statement of the rule, and every
/// thermal state mapped to its step.

import Foundation
import LumosProtocol
import XCTest
@testable import LumosAppShell

final class MeshLoadPolicyTests: XCTestCase {

    func testEveryCombinationFollowsTheStagedRule() {
        var checked = 0
        for user in [true, false] {
            for saver in [true, false] {
                for low in [true, false] {
                    for heat in MeshLoadPolicy.Heat.allCases {
                        let want: MeshLimiter.Load
                        if !user || heat == .severe {
                            want = .paused
                        } else if saver || low || heat == .moderate {
                            want = .constrained
                        } else {
                            want = .normal
                        }
                        XCTAssertEqual(
                            MeshLoadPolicy.load(userAllowsMesh: user, powerSave: saver, batteryLow: low, heat: heat),
                            want, "\(user) \(saver) \(low) \(heat)")
                        checked += 1
                    }
                }
            }
        }
        XCTAssertEqual(checked, 24)
    }

    #if canImport(Darwin)
        func testEveryThermalStateHasAStep() {
            XCTAssertEqual(MeshLoadPolicy.heat(.nominal), .none)
            XCTAssertEqual(MeshLoadPolicy.heat(.fair), .none)
            XCTAssertEqual(MeshLoadPolicy.heat(.serious), .moderate)
            XCTAssertEqual(MeshLoadPolicy.heat(.critical), .severe)
        }

        func testTheSwitchOffPausesWhateverTheOsSays() {
            XCTAssertEqual(MeshLoadPolicy.current(userAllowsMesh: false), .paused)
        }
    #endif
}

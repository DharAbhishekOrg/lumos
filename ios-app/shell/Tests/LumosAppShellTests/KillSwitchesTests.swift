/// Lumos - ios-app/shell / Tests: kill switches start at the safe baseline, only turn things off, and report lifts.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-OPS-004, TRS-ARCH-010, TRS-TST-001
/// ADRs: ADR-006
/// Threading: test-only
/// Notes: The Android KillSwitchesTest, case for case.

import Foundation
import LumosProtocol
import XCTest
@testable import LumosAppShell

/// Collects lift reports from any thread.
private final class Heard: @unchecked Sendable {
    private let lock = NSLock()
    private var all: [Set<KillSwitches.Feature>] = []
    func add(_ s: Set<KillSwitches.Feature>) {
        lock.lock()
        all.append(s)
        lock.unlock()
    }
    var value: [Set<KillSwitches.Feature>] {
        lock.lock()
        defer { lock.unlock() }
        return all
    }
}

final class KillSwitchesTests: XCTestCase {

    func testTheSafeBaselineKillsNothing() {
        for f in KillSwitches.Feature.allCases {
            XCTAssertTrue(KillSwitches.none.allows(f), "\(f)")
        }
        XCTAssertTrue(KillSwitchState().current.allows(.remoteRelay), "a fresh process starts at the baseline")
    }

    func testASwitchTurnsOffOnlyItsOwnFeature() {
        let relayOff = KillSwitches(killed: [.remoteRelay])
        XCTAssertFalse(relayOff.allows(.remoteRelay))
        XCTAssertTrue(relayOff.allows(.meshRelay))
        XCTAssertTrue(relayOff.allows(.nearbyDiscovery))
    }

    func testLiftingASwitchIsReportedOnceAndKillingOneIsNot() {
        let heard = Heard()
        let state = KillSwitchState(onLifted: { heard.add($0) })
        state.apply(KillSwitches(killed: [.remoteRelay, .meshRelay]))
        XCTAssertTrue(heard.value.isEmpty, "turning things off reports no lift")
        XCTAssertFalse(state.current.allows(.remoteRelay))
        state.apply(KillSwitches(killed: [.meshRelay]))
        XCTAssertEqual(heard.value, [[.remoteRelay]], "the relay came back: the job is kicked")
        state.apply(KillSwitches(killed: [.meshRelay]))
        XCTAssertEqual(heard.value.count, 1, "the same value again reports nothing")
        state.apply(.none)
        XCTAssertEqual(heard.value.last, [.meshRelay])
    }

    func testAKilledMeshStaysPausedEvenWithTheGateOpenAndAYes() {
        let yes = MeshSwitch.Choice(asked: true, help: true)
        let meshOff = KillSwitches(killed: [.meshRelay])
        XCTAssertFalse(MeshSwitch.allowsRelaying(gateCleared: true, stored: yes, kills: meshOff))
        XCTAssertEqual(
            MeshLoadPolicy.load(
                userAllowsMesh: MeshSwitch.allowsRelaying(gateCleared: true, stored: yes, kills: meshOff),
                powerSave: false, batteryLow: false, heat: .none),
            .paused)
        XCTAssertTrue(MeshSwitch.allowsRelaying(gateCleared: true, stored: yes, kills: .none))
        XCTAssertTrue(
            MeshSwitch.allowsRelaying(gateCleared: true, stored: yes, kills: KillSwitches(killed: [.remoteRelay])),
            "another switch: unaffected")
    }
}

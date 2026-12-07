/// Lumos - ios-app/shell / Tests: the help-relay choice is off by default, asked once, and held behind G-07.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-BAT-008, SRS-NFR-ENV-007, TRS-TST-001
/// ADRs: ADR-017
/// Threading: test-only
/// Notes: The Android MeshSwitchTest, case for case, over the real store.

import Foundation
import LumosProtocol
import XCTest
@testable import LumosAppShell

final class MeshSwitchTests: XCTestCase {

    private static let now: Int64 = 1_755_561_600_000

    private func openInMemory() throws -> LocalStore {
        let database = try Sqlite3Database(path: ":memory:")
        let key = try DataKeyHierarchy.create(kek: SoftwareKekStore()).deriveKey(for: .database)
        return try LocalStore.open(database: database, databaseDomainKey: key, capacity: NoCapacityLimit(), now: { 0 })
    }

    func testAFreshInstallIsOffAndNotYetAsked() throws {
        XCTAssertEqual(try MeshSwitch(store: try openInMemory()).choice(), MeshSwitch.Choice(asked: false, help: false))
        XCTAssertFalse(MeshSwitch.helpDefault, "off on a fresh install (owner ruling 2026-12-07)")
    }

    func testTheAnswerPersistsBothWaysAndCountsAsAsked() throws {
        let store = try openInMemory()
        try MeshSwitch(store: store).answer(help: true, atUtcMillis: Self.now)
        XCTAssertEqual(try MeshSwitch(store: store).choice(), MeshSwitch.Choice(asked: true, help: true))
        try MeshSwitch(store: store).answer(help: false, atUtcMillis: Self.now + 1)
        XCTAssertEqual(try MeshSwitch(store: store).choice(), MeshSwitch.Choice(asked: true, help: false))
    }

    func testAnUnreadableRowIsOffAndNeverAsksAgain() throws {
        let store = try openInMemory()
        for payload in [
            "lumos-mesh-help/2\nhelp=on\n", "garbage", "lumos-mesh-help/1\n", "lumos-mesh-help/1\nhelp=yes\n"
        ] {
            try store.put(kind: .chatSettings, id: MeshSwitch.rowID, plaintext: Data(payload.utf8))
            XCTAssertEqual(try MeshSwitch(store: store).choice(), MeshSwitch.Choice(asked: true, help: false), payload)
        }
    }

    func testItIsOfferedOnlyWithTheGateOpenWhenVisibleNearbyIsTurnedOnAndOnlyOnce() {
        let notAsked = MeshSwitch.Choice(asked: false, help: false)
        let asked = MeshSwitch.Choice(asked: true, help: false)
        XCTAssertTrue(MeshSwitch.shouldOffer(gateCleared: true, visibleNearbyJustTurnedOn: true, stored: notAsked))
        XCTAssertFalse(
            MeshSwitch.shouldOffer(gateCleared: true, visibleNearbyJustTurnedOn: true, stored: asked), "only once")
        XCTAssertFalse(
            MeshSwitch.shouldOffer(gateCleared: true, visibleNearbyJustTurnedOn: false, stored: notAsked),
            "only when Visible Nearby is turned on")
        XCTAssertFalse(
            MeshSwitch.shouldOffer(gateCleared: false, visibleNearbyJustTurnedOn: true, stored: notAsked),
            "never before G-07")
    }

    func testWithTheGateClosedNothingIsOfferedAndTheMeshStaysPaused() {
        XCTAssertFalse(MeshGate.relayForOthersCleared, "G-07 has not passed")
        let yes = MeshSwitch.Choice(asked: true, help: true)
        XCTAssertFalse(
            MeshSwitch.shouldOffer(
                gateCleared: MeshGate.relayForOthersCleared, visibleNearbyJustTurnedOn: true,
                stored: MeshSwitch.Choice(asked: false, help: false)))
        XCTAssertFalse(
            MeshSwitch.allowsRelaying(gateCleared: MeshGate.relayForOthersCleared, stored: yes), "even a stored yes")
        XCTAssertEqual(
            MeshLoadPolicy.load(
                userAllowsMesh: MeshSwitch.allowsRelaying(gateCleared: MeshGate.relayForOthersCleared, stored: yes),
                powerSave: false, batteryLow: false, heat: .none),
            .paused)
        XCTAssertTrue(MeshSwitch.allowsRelaying(gateCleared: true, stored: yes), "once cleared, the person's yes counts")
        XCTAssertFalse(MeshSwitch.allowsRelaying(gateCleared: true, stored: MeshSwitch.Choice(asked: true, help: false)))
    }
}

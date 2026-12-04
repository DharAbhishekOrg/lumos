/// Lumos - ios-app/shell / Tests: the Nearby desk reads and writes on its lane and answers the screen on the main thread.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NBY-001, SRS-NBY-003, SRS-NBY-017, SRS-PRO-010, TRS-TST-001
/// ADRs: ADR-002
/// Threading: test-only (tests start on the main thread, as XCTest runs them)
/// Notes: The desk over the real VisibleNearbyController, DiscoveryVisibility
/// and profile store, with the scripted radio of DiscoveringAdvertiserTests.
/// Every action - refresh, turn on, turn off, leave the screen, the match
/// moment - runs with the main-thread watcher seeing nothing and answers on
/// the main thread; turning on is refused for a profile that cannot be shown
/// and allowed once it can, judged in the same hop; a change that starts on
/// the lane reaches the screen through onChange with the snapshot a refresh
/// would give.

import Foundation
import XCTest
@testable import LumosAppShell

/// Counts main-thread watched operations, from any thread.
private final class Counter: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    func bump() {
        lock.lock()
        n += 1
        lock.unlock()
    }
    var value: Int {
        lock.lock()
        defer { lock.unlock() }
        return n
    }
}

/// A box a main-actor callback writes into.
private final class Box<T>: @unchecked Sendable {
    var value: T?
    var onMain = false
}

/// The radio, read after the lane answered.
private final class Radio: BleAdvertising, @unchecked Sendable {
    private let lock = NSLock()
    private var on = false
    func start(onFailure: @escaping (BleAdvertiseFailure) -> Void) {
        lock.lock()
        on = true
        lock.unlock()
    }
    func stop() {
        lock.lock()
        on = false
        lock.unlock()
    }
    var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return on
    }
}

private struct Roomy: StorageCapacity {
    var usableSpaceBytes: Int64 { Int64.max }
}

final class NearbyDeskTests: XCTestCase {

    private let watched = Counter()
    private let radio = Radio()
    private var store: LocalStore!
    private var profiles: ProfileRepository!
    private var desk: NearbyDesk!

    override func setUpWithError() throws {
        let database = try Sqlite3Database(path: ":memory:")
        let key = try DataKeyHierarchy.create(kek: SoftwareKekStore()).deriveKey(for: .database)
        store = try LocalStore.open(database: database, databaseDomainKey: key, capacity: Roomy(), now: { 0 })
        profiles = ProfileRepository(store: store)
        desk = NearbyDesk(
            lane: SerialLane(label: "test.desk"), visibility: DiscoveryVisibility(store: store),
            advertiser: DiscoveringAdvertiser(advertiser: radio, discovery: nil), discovery: nil, consent: nil,
            profiles: profiles, clock: { Int64(Date().timeIntervalSince1970 * 1000) })
    }

    override func tearDown() {
        MainThreadWatch.onMain = nil
    }

    private func watch() {
        let watched = self.watched
        MainThreadWatch.onMain = { watched.bump() }
    }

    /// Waits for a main-actor answer, spinning the main run loop.
    private func answer(_ what: String, _ start: (@escaping NearbyDesk.Answer) -> Void) -> Box<NearbyDesk.Snapshot> {
        let box = Box<NearbyDesk.Snapshot>()
        let done = expectation(description: what)
        start { value in
            box.value = value
            box.onMain = Thread.isMainThread
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        XCTAssertTrue(box.onMain, "\(what) answers on the main thread")
        return box
    }

    /// A profile that can be shown (SRS-PRO-010), written before the watcher is installed.
    private func makeProfileShowable() {
        let editor = ProfileEditor(repository: profiles)
        editor.set(.alias, .statement("Asha"))
        editor.set(.ageBand, .statement(ProfileEditor.ageBands[1]))
        XCTAssertTrue(editor.isShowable)
    }

    func testAnUnavailableDeskAnswersOffAndRefusesNothingLoudly() {
        let none = NearbyDesk(
            lane: SerialLane(label: "test.none"), visibility: nil,
            advertiser: DiscoveringAdvertiser(advertiser: radio, discovery: nil), discovery: nil, consent: nil,
            profiles: nil, clock: { 0 })
        XCTAssertFalse(none.available)
        watch()
        let shown = answer("refresh") { none.refresh($0) }
        XCTAssertEqual(shown.value, .unavailable)
        XCTAssertEqual(watched.value, 0)
    }

    func testTurningOnNeedsAShowableProfileJudgedInTheSameHop() {
        XCTAssertTrue(desk.available)
        watch()
        let refused = answer("turn on, no profile") { desk.turnOn(.defaultSession, $0) }
        XCTAssertEqual(refused.value?.profileNeeded, true)
        XCTAssertEqual(refused.value?.indicator.visible, false)
        XCTAssertFalse(radio.running, "nothing is broadcast for a profile nobody can see")
        XCTAssertEqual(watched.value, 0, "the profile and the visibility were read on the lane")

        MainThreadWatch.onMain = nil
        makeProfileShowable()
        watch()
        let allowed = answer("turn on") { desk.turnOn(.defaultSession, $0) }
        XCTAssertEqual(allowed.value?.profileNeeded, false)
        XCTAssertEqual(allowed.value?.indicator.visible, true)
        XCTAssertEqual(allowed.value?.advertising, true)
        XCTAssertTrue(radio.running)
        XCTAssertEqual(allowed.value?.feed, .notVisible, "no discovery in this test, so no cards")
        XCTAssertEqual(watched.value, 0, "the write happened on the lane")
    }

    func testLeavingTheScreenAndTurningOffStopTheRadioOnTheLane() {
        makeProfileShowable()
        watch()
        _ = answer("turn on") { desk.turnOn(.defaultSession, $0) }
        let away = answer("background") { desk.setForeground(false, $0) }
        XCTAssertEqual(away.value?.indicator.visible, true, "the window keeps running")
        XCTAssertEqual(away.value?.advertising, false, "but nothing is broadcast while the app is away")
        XCTAssertFalse(radio.running)
        let back = answer("foreground") { desk.setForeground(true, $0) }
        XCTAssertEqual(back.value?.advertising, true)
        let off = answer("turn off") { desk.turnOff($0) }
        XCTAssertEqual(off.value?.indicator.visible, false)
        XCTAssertEqual(off.value?.advertising, false)
        XCTAssertEqual(off.value?.endedOnItsOwn, false, "turned off by the person, not the clock")
        XCTAssertFalse(radio.running)
        let shown = answer("moment shown") { desk.momentShown($0) }
        XCTAssertEqual(shown.value?.consent, .empty)
        XCTAssertEqual(watched.value, 0, "every read and write ran on the lane")
    }

    func testAChangeThatStartsOnTheLaneReachesTheScreenAsTheSameSnapshotARefreshGives() {
        makeProfileShowable()
        let pushed = Box<NearbyDesk.Snapshot>()
        let arrived = expectation(description: "onChange")
        desk.onChange { next in
            pushed.value = next
            pushed.onMain = Thread.isMainThread
            arrived.fulfill()
        }
        watch()
        let shown = answer("turn on") { desk.turnOn(.defaultSession, $0) }
        let live: NearbyDesk = desk
        live.lane.async { live.changed() }
        wait(for: [arrived], timeout: 10)
        XCTAssertTrue(pushed.onMain, "a push arrives on the main thread")
        XCTAssertEqual(pushed.value, shown.value, "built from the same fields the action answered with")
        XCTAssertEqual(watched.value, 0, "a push reads nothing from the store")
    }
}

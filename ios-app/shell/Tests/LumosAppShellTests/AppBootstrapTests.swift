/// Lumos - ios-app/shell / Tests: boot, identity creation and the wipe run on the lanes and answer on the main thread.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-ONB-006, SRS-SAF-009, SRS-SAF-010, TRS-LOC-002, TRS-LOC-007, TRS-TST-001
/// ADRs: ADR-003, ADR-012
/// Threading: test-only (tests start on the main thread, as XCTest runs them)
/// Notes: The iPhone twin of Android's boot-on-the-executor tests, with the
/// Q2 watcher: a counting vault and the main-thread watcher show that a cold
/// start opens the key root exactly once and touches no key, store or media
/// on the main thread, that an un-onboarded install answers so, that
/// identity creation makes an install the next start opens, and that the
/// wipe runs behind whatever both lanes still had queued and leaves nothing.
/// The radios are inert doubles: nothing here needs Bluetooth.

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
    var at: Date?
}

/// A vault in memory that counts how often the record is read.
private final class CountingVault: KeyRootVault, @unchecked Sendable {
    private let lock = NSLock()
    private var record: Data?
    private var loadCount = 0
    func load() throws -> Data? {
        lock.lock()
        defer { lock.unlock() }
        loadCount += 1
        return record
    }
    func save(_ record: Data) throws {
        lock.lock()
        self.record = record
        lock.unlock()
    }
    func delete() throws {
        lock.lock()
        record = nil
        lock.unlock()
    }
    var loads: Int {
        lock.lock()
        defer { lock.unlock() }
        return loadCount
    }
    var isEmpty: Bool {
        lock.lock()
        defer { lock.unlock() }
        return record == nil
    }
    func resetCount() {
        lock.lock()
        loadCount = 0
        lock.unlock()
    }
}

/// A radio that does nothing: discovery is built but never started here.
private final class InertRadio: LinkRadio, BleScanning, BleAdvertising, @unchecked Sendable {
    func bind(_ engine: DiscoveryEngine) {}
    func openServer() -> Bool { false }
    func close() {}
    func connect(handle: String, linkToken: String) {}
    func send(handle: String, frame: Data) {}
    func disconnect(handle: String) {}
    func start(onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void) {}
    func start(onFailure: @escaping (BleAdvertiseFailure) -> Void) {}
    func stop() {}
}

private struct Passthrough: PhotoReencoder, PhotoThumbnailer {
    func reencode(_ picked: Data) throws -> Data { picked }
    func thumbnail(_ photo: Data) throws -> Data { photo }
}

final class AppBootstrapTests: XCTestCase {

    private let clock = TestClock(1_764_028_800_000)
    private var directory: URL!
    private let watched = Counter()

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-boot-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        MainThreadWatch.onMain = nil
        try? FileManager.default.removeItem(at: directory)
    }

    private func watch() {
        let watched = self.watched
        MainThreadWatch.onMain = { watched.bump() }
    }

    private func config(_ vault: KeyRootVault) -> BootConfig {
        let clock = self.clock
        return BootConfig(
            relayBaseURL: "", databaseURL: directory.appendingPathComponent("lumos.db"), vault: vault,
            transport: { _ in throw AppBoot.BadRelayBase() }, excludeFromBackup: { _ in },
            clock: { clock.now() })
    }

    private struct Lanes {
        let chat = ChatLane(label: "test.chat")
        let desk = SerialLane(label: "test.desk")
    }

    private func bootstrap(_ vault: KeyRootVault, lanes: Lanes) -> AppBootstrap {
        AppBootstrap(
            config: config(vault), chat: lanes.chat, desk: lanes.desk, links: DispatchQueue(label: "test.links"),
            radios: Radios(
                link: { _, _ in InertRadio() }, scanner: { _, _ in InertRadio() }, advertiser: { InertRadio() }),
            reencoder: Passthrough(), thumbnailer: Passthrough(), routes: RouteBook())
    }

    /// Waits for a main-actor callback, spinning the main run loop.
    private func result<T>(_ what: String, _ start: (@escaping @MainActor @Sendable (T) -> Void) -> Void) -> Box<T> {
        let box = Box<T>()
        let done = expectation(description: what)
        start { value in
            box.value = value
            box.onMain = Thread.isMainThread
            box.at = Date()
            done.fulfill()
        }
        wait(for: [done], timeout: 20)
        return box
    }

    /// The consent onboarding holds after the documents, for the shipped documents at one version.
    private func consent() throws -> ConsentRecord {
        let shown = try LegalDocuments.load { _ in
            """
            # Document

            Document version: 1

            """
        }
        return ConsentRecord(
            affirmedAtUtcMillis: clock.now(), minimumAgeYears: AgeGate.minimumAgeYears,
            acceptedVersions: shown.versions)
    }

    private func isReady(_ outcome: AppBootstrap.Outcome?) -> AppBootstrap.Ready? {
        if case .ready(let ready)? = outcome { return ready }
        return nil
    }

    func testAFreshInstallAnswersNotOnboardedOffTheMainThread() throws {
        let vault = CountingVault()
        let boot = bootstrap(vault, lanes: Lanes())
        watch()
        let outcome: Box<AppBootstrap.Outcome> = result("start") { boot.start($0) }
        guard case .notOnboarded? = outcome.value else {
            return XCTFail("a fresh install is not onboarded: \(String(describing: outcome.value))")
        }
        XCTAssertTrue(outcome.onMain, "the answer arrives on the main thread")
        XCTAssertEqual(watched.value, 0, "the key root was asked for on the lane, not here")
        XCTAssertEqual(vault.loads, 1)
    }

    func testARememberedAgeRefusalIsTheFirstScreenOfAFreshInstall() throws {
        let vault = CountingVault()
        let boot = bootstrap(vault, lanes: Lanes())
        boot.rememberAgeRefusal()
        // The desk lane is serial: the refusal is written before the start runs.
        let outcome: Box<AppBootstrap.Outcome> = result("start") { boot.start($0) }
        guard case .refusedBefore? = outcome.value else {
            return XCTFail("a refused phone starts refused: \(String(describing: outcome.value))")
        }
        let marker = directory.appendingPathComponent(AgeRefusal.name)
        XCTAssertEqual(try Data(contentsOf: marker).count, 0, "the marker holds nothing about the person")
        XCTAssertEqual(vault.loads, 1, "nothing else was opened")
    }

    func testCreatingTheInstallThenStartingOpensItWithOneKeyRootRead() throws {
        let vault = CountingVault()
        let lanes = Lanes()
        let boot = bootstrap(vault, lanes: lanes)
        let consent = try consent()
        watch()
        let created: Box<String?> = result("create") { boot.createInstall(consent: consent, $0) }
        XCTAssertEqual(created.value, .some(nil), "no failure code: the install exists")
        XCTAssertTrue(created.onMain)
        XCTAssertFalse(vault.isEmpty, "the key root exists")
        vault.resetCount()

        let outcome: Box<AppBootstrap.Outcome> = result("start") { boot.start($0) }
        let ready = try XCTUnwrap(isReady(outcome.value), "an onboarded install opens")
        XCTAssertTrue(outcome.onMain)
        XCTAssertNil(ready.runtime, "no relay in this configuration, so no chat runtime")
        XCTAssertNil(lanes.chat.runtime)
        XCTAssertTrue(ready.nearby.available, "the store opened, so Visible Nearby's controls work")
        XCTAssertEqual(vault.loads, 1, "the key root is read once per launch")
        XCTAssertEqual(watched.value, 0, "keys, store, identity and photos were all opened on the lane")

        let profile: Box<ProfileFeed.Snapshot> = result("profile") { ready.profile.refresh($0) }
        XCTAssertEqual(profile.value?.unreadable, false)
        XCTAssertEqual(profile.value?.photosAvailable, true, "the media store opened beside the database")
        XCTAssertEqual(watched.value, 0)
    }

    func testASecondSetupOverLeftoversStartsCleanSoTheNextStartIsNotS4() throws {
        // The owner's iPhone showed S4 on every start: a setup that failed
        // part-way had left records sealed under a key root that a later
        // setup replaced. Setup must start from an empty store.
        let vault = MemoryVault()
        let config = self.config(vault)
        let first = try OnboardingService.createInstall(
            consent: try consent(), vault: vault, preferHardware: false,
            openStore: { try AppBoot.openStore($0, config) })
        try first.put(kind: .localProfile, id: "left-behind", plaintext: Data([1, 2, 3]))
        XCTAssertEqual(try first.count(kind: .localProfile), 1)

        let second = try OnboardingService.createInstall(
            consent: try consent(), vault: vault, preferHardware: false,
            openStore: { try AppBoot.openStore($0, config) })
        XCTAssertEqual(
            try second.count(kind: .localProfile), 0, "a record sealed under the old key would be unreadable forever")

        let reopened = try XCTUnwrap(try KeyRoot.open(from: vault))
        let store = try AppBoot.openStore(reopened, config)
        XCTAssertNotNil(try IdentityRepository(store: store).load(), "the next start opens the new identity")
    }

    func testTheWipeWaitsForBothLanesThenLeavesNothingAndTheNextStartIsOnboarding() throws {
        let vault = CountingVault()
        let lanes = Lanes()
        let boot = bootstrap(vault, lanes: lanes)
        let consent = try consent()
        let created: Box<String?> = result("create") { boot.createInstall(consent: consent, $0) }
        XCTAssertEqual(created.value, .some(nil), "no failure code: the install exists")
        let opened: Box<AppBootstrap.Outcome> = result("start") { boot.start($0) }
        XCTAssertNotNil(isReady(opened.value))
        watch()

        let laneWork = Box<Date>()
        lanes.chat.async {
            Thread.sleep(forTimeInterval: 0.3)
            laneWork.at = Date()
        }
        lanes.desk.async { Thread.sleep(forTimeInterval: 0.3) }
        let confirmation = try DeliberateConfirmation.issue(
            action: .emergencyWipe, requiredPhrase: "erase everything", nowUtcMillis: 1
        ).confirm(typed: "erase everything", nowUtcMillis: 2)
        let cancelled = Box<Bool>()
        let erased: Box<Bool> = result("wipe") {
            boot.wipe(confirmation: confirmation, cancelWork: { cancelled.value = true }, $0)
        }
        XCTAssertEqual(erased.value, true, "every key-material stage completed")
        XCTAssertTrue(erased.onMain)
        XCTAssertEqual(cancelled.value, true, "the scheduled work is cancelled")
        XCTAssertTrue(vault.isEmpty, "the wrapped data key is gone")
        XCTAssertEqual(watched.value, 0, "the wipe ran on the lanes")
        if let finished = erased.at, let busy = laneWork.at {
            XCTAssertGreaterThanOrEqual(finished, busy, "the wipe ran behind what the chat lane still had queued")
        } else {
            XCTFail("both timestamps are recorded")
        }

        let after: Box<AppBootstrap.Outcome> = result("start again") { boot.start($0) }
        guard case .notOnboarded? = after.value else {
            return XCTFail("the next launch starts at onboarding: \(String(describing: after.value))")
        }
    }
}

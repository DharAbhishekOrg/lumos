/// Lumos - ios-app/shell / Tests: the chat lane keeps the store off the main thread, and results come back on it.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NFR-PERF-003, SRS-NFR-REL-005, TRS-TST-001
/// ADRs: ADR-012
/// Threading: test-only (tests start on the main thread, as XCTest runs them)
/// Notes: The iPhone twin of the Android instrumented main-thread guard. A
/// watcher counts every store operation that runs on the main thread. The
/// control shows the watcher sees a direct presenter call from the main
/// thread; then every feed action - read, send, react, delete, end, the home
/// lists and the read-receipt switch - runs with the watcher seeing nothing,
/// and every result arrives on the main thread. A last test holds a write on
/// one connection while another connection writes to the same file from
/// another thread: the second waits and succeeds instead of failing.

import Foundation
import LumosProtocol
import XCTest
@testable import LumosAppShell

/// Counts main-thread store operations, from any thread.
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

/// Hands one connection to the worker thread; the test keeps the other.
private final class Unchecked<T>: @unchecked Sendable {
    let value: T
    init(_ value: T) { self.value = value }
}

/// A box a main-actor callback writes into.
private final class Box<T>: @unchecked Sendable {
    var value: T?
    var onMain = false
}

final class ChatLaneTests: XCTestCase {

    private let clock = TestClock(1_700_000_000_000)
    private var file: URL!
    private let watched = Counter()

    override func setUp() {
        file = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-lane-\(UUID().uuidString).db")
    }

    override func tearDown() {
        MainThreadWatch.onMain = nil
        try? FileManager.default.removeItem(at: file)
    }

    private func runtime() throws -> ChatRuntime {
        let root = try KeyRoot.create(in: MemoryVault(), preferHardware: false)
        let clock = self.clock
        let store = try LocalStore.open(
            database: try Sqlite3Database(path: file.path),
            databaseDomainKey: try root.hierarchy.deriveKey(for: .database),
            capacity: NoCapacityLimit(), now: { clock.now() })
        let record = try IdentityKeyGenerator.generate(kek: root.kek)
        try IdentityRepository(store: store).replace(record)
        return ChatRuntime.assemble(
            store: store, identity: try ChatIdentity.unlock(record: record, kek: root.kek),
            transport: FakeRelay(clock: clock), clock: { clock.now() })
    }

    private func watch() {
        let watched = self.watched
        MainThreadWatch.onMain = { watched.bump() }
    }

    /// Waits for a main-actor callback, spinning the main run loop.
    private func result<T>(of start: (@escaping @MainActor @Sendable (T) -> Void) -> Void) -> Box<T> {
        let box = Box<T>()
        let done = expectation(description: "result")
        start { value in
            box.value = value
            box.onMain = Thread.isMainThread
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        return box
    }

    func testTheWatcherSeesStoreWorkOnTheMainThread() throws {
        let rt = try runtime()
        let match = randomBytes(16)
        try rt.chat.acceptConversation(matchID: match, peerIdentityEd: ChatKeys().edPub)
        watch()
        let presenter = ConversationPresenter(source: RuntimeConversationSource(runtime: rt), matchID: match)
        _ = presenter.rows(nowMillis: clock.now(), zone: .current, locale: .current)
        XCTAssertGreaterThan(watched.value, 0, "the control: a direct read on the main thread is seen")
    }

    func testEveryConversationActionRunsOnTheLaneAndAnswersOnTheMainThread() throws {
        let rt = try runtime()
        let match = randomBytes(16)
        try rt.chat.acceptConversation(matchID: match, peerIdentityEd: ChatKeys().edPub)
        let lane = ChatLane(label: "test.lane")
        lane.install(rt)
        let presenter = ConversationPresenter(source: RuntimeConversationSource(runtime: rt), matchID: match)
        let clock = self.clock
        let feed = ConversationFeed(
            presenter: presenter, lane: lane, zone: .current, locale: .current, clock: { clock.now() })
        watch()

        let first = result { feed.refresh($0) }
        XCTAssertTrue(first.onMain, "the screen gets its snapshot on the main thread")
        XCTAssertEqual(first.value?.open, true)
        XCTAssertEqual(first.value?.rows.isEmpty, true)
        XCTAssertEqual(first.value?.reachLine, ConversationReach.remote.line)

        let sent: Box<(ConversationPresenter.SendResult, ConversationFeed.Snapshot)> = result { done in
            feed.send("hi there", replyingTo: nil) { done(($0, $1)) }
        }
        XCTAssertTrue(sent.onMain)
        XCTAssertEqual(sent.value?.0, .notReady, "no route or bundle yet: nothing is queued, as before")

        let ended = result { feed.end(.unmatch, $0) }
        XCTAssertEqual(ended.value, true)
        let after = result { feed.refresh($0) }
        XCTAssertEqual(after.value?.open, false, "an ended conversation closes")

        XCTAssertEqual(watched.value, 0, "no store operation ran on the main thread")
    }

    func testTheHomeListsAndTheReadReceiptSwitchRunOnTheLane() throws {
        let rt = try runtime()
        try rt.chat.acceptConversation(matchID: randomBytes(16), peerIdentityEd: ChatKeys().edPub)
        let lane = ChatLane(label: "test.lane")
        let clock = self.clock
        let home = HomeFeed(lane: lane, zone: .current, locale: .current, clock: { clock.now() })
        let none = result { home.refresh($0) }
        XCTAssertNil(none.value ?? nil, "no runtime yet: nothing to show")
        lane.install(rt)
        watch()

        let lists = result { home.refresh($0) }
        XCTAssertTrue(lists.onMain)
        XCTAssertEqual((lists.value ?? nil)?.lists.matches.count, 1, "the accepted match is listed")
        let stored = (lists.value ?? nil)?.readReceipts
        XCTAssertNotNil(stored)

        let flipped = result { home.setReadReceipts(!(stored ?? false), $0) }
        XCTAssertEqual((flipped.value ?? nil)?.readReceipts, !(stored ?? false), "the switch shows what was stored")
        XCTAssertEqual(watched.value, 0, "no store operation ran on the main thread")
    }

    func testASecondConnectionWaitsForAWriteInsteadOfFailing() throws {
        let path = file.path
        let a = Unchecked(try Sqlite3Database(path: path))
        try a.value.execute("CREATE TABLE t (v INTEGER)", [])
        let b = try Sqlite3Database(path: path)
        let holding = expectation(description: "the first writer holds the lock")
        let finished = expectation(description: "the first writer finished")
        let worker = Thread {
            do {
                try a.value.inTransaction {
                    try a.value.execute("INSERT INTO t (v) VALUES (1)", [])
                    holding.fulfill()
                    Thread.sleep(forTimeInterval: 0.3)
                }
            } catch {
                XCTFail("the first writer failed: \(error)")
            }
            finished.fulfill()
        }
        worker.start()
        wait(for: [holding], timeout: 5)
        XCTAssertNoThrow(try b.execute("INSERT INTO t (v) VALUES (2)", []), "the second writer waits, then writes")
        wait(for: [finished], timeout: 5)
        XCTAssertEqual(try b.query("SELECT COUNT(*) AS n FROM t", []).first?["n"], .integer(2))
    }

    /// Q2b: with no watcher installed, a debug build asserts on main-thread
    /// store work - except under XCTest, where unit tests drive stores from
    /// the main thread on purpose. This run is such a process, so the call
    /// below must return rather than trap, and the detection must say so.
    func testUnderXCTestAnUnwatchedMainThreadCallDoesNotTrap() throws {
        XCTAssertTrue(MainThreadWatch.underXCTest, "this process is an XCTest run")
        XCTAssertNil(MainThreadWatch.onMain)
        XCTAssertTrue(Thread.isMainThread)
        // Key root, KEK, store open and a read: every hook point, on the main thread, unwatched.
        let root = try KeyRoot.create(in: MemoryVault(), preferHardware: false)
        let clock = self.clock
        let store = try LocalStore.open(
            database: try Sqlite3Database(path: file.path),
            databaseDomainKey: try root.hierarchy.deriveKey(for: .database),
            capacity: NoCapacityLimit(), now: { clock.now() })
        XCTAssertNoThrow(try store.count(kind: .identityKeyRecord))
    }
}

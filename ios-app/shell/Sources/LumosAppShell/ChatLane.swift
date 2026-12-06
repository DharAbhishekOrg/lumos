/// Lumos - ios-app/shell / The app's two serial lanes: screens draw, the lanes read, seal, sync and open keys.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NFR-PERF-003, SRS-RMT-001, SRS-RMT-018
/// ADRs: ADR-012
/// Threading: any for the API; what a lane holds is only ever touched on that lane's queue
/// Notes: Quality slices Q2 and Q2b (owner ruling 2026-12-02). Two serial
/// queues keep the main thread drawing (SRS-NFR-PERF-004):
/// - the chat lane ("lumos.chat"): the chat runtime's store, its sealing and
///   opening, nearby chat, the route exchange and the relay passes. A relay
///   pass blocks its thread for a whole HTTP round trip, so this lane can be
///   busy for seconds;
/// - the desk lane ("lumos.desk"): boot, the Nearby desk (discovery's store
///   side, the consent desk, Visible Nearby's state), the Profile tab and the
///   wipe. Nothing on it does network or an unbounded wait, so the Bluetooth
///   link queue may wait on it, briefly and bounded, for a block-list answer.
/// Each lane has its own SQLite connection. Work hands its Sendable result
/// back to the main actor in order. The booted runtime is set once and read
/// under a lock. The Android twin is the app's single relay executor plus
/// StrictMode (Q1).

import Foundation

/// One serial queue, with the hop back to the main actor.
public class SerialLane: @unchecked Sendable {

    /// The queue every use of what this lane holds runs on.
    public let queue: DispatchQueue

    /// - Parameter label: the queue's label
    public init(label: String) {
        queue = DispatchQueue(label: label)
    }

    /// Runs work on the lane.
    public func async(_ work: @escaping @Sendable () -> Void) {
        queue.async(execute: work)
    }

    /// Runs work on the lane, then hands its result to the main actor, in order.
    public func run<T: Sendable>(
        _ work: @escaping @Sendable () -> T, then done: @escaping @MainActor @Sendable (T) -> Void
    ) {
        queue.async {
            let result = work()
            DispatchQueue.main.async { MainActor.assumeIsolated { done(result) } }
        }
    }
}

/// The chat runtime's lane: the serial queue plus the runtime it carries.
public final class ChatLane: SerialLane, @unchecked Sendable {

    private let lock = NSLock()
    private var current: ChatRuntime?

    /// - Parameter label: the queue's label
    public override init(label: String = "lumos.chat") {
        super.init(label: label)
    }

    /// The booted runtime, or nil. Read anywhere; use only on ``queue``.
    public var runtime: ChatRuntime? {
        lock.lock()
        defer { lock.unlock() }
        return current
    }

    /// Sets the booted runtime (nil after a wipe).
    public func install(_ runtime: ChatRuntime?) {
        lock.lock()
        current = runtime
        lock.unlock()
    }
}

/// Notes main-thread use of the store, the keys and the media files.
///
/// Tests install ``onMain`` and count. With no watcher, a debug build that is
/// not running under XCTest stops at the first offender (SRS-NFR-PERF-004's
/// "runtime strict-mode test", the iPhone twin of Android's StrictMode in Q1);
/// unit tests drive stores from XCTest's main thread on purpose and are left
/// alone. A release build compiles the check out: nothing is logged, nothing
/// crashes. Xcode builds a package dependency as Release under any project
/// configuration not named Debug, so the app's Staging build cannot define
/// DEBUG here: the app target, where the condition does apply, sets
/// ``assertsInThisProcess`` instead and the check stays live on the phone.
public enum MainThreadWatch {
    /// Called when a watched operation runs on the main thread; nil by default.
    nonisolated(unsafe) public static var onMain: (@Sendable () -> Void)?

    /// Set by the app target's debug builds before any lane runs: the first
    /// offender stops the process even when this package was built as Release.
    nonisolated(unsafe) public static var assertsInThisProcess = false

    /// Whether this process is an XCTest run, judged once.
    public static let underXCTest: Bool = {
        if NSClassFromString("XCTestCase") != nil || NSClassFromString("XCTest.XCTestCase") != nil {
            return true
        }
        let process = ProcessInfo.processInfo
        if process.environment["XCTestConfigurationFilePath"] != nil { return true }
        return process.arguments.first.map { $0.hasSuffix(".xctest") || $0.hasSuffix("xctest") } ?? false
    }()

    /// Reports a watched operation on the main thread.
    /// - Parameter what: which kind of work, for the assertion's message
    @inline(__always)
    static func note(_ what: StaticString = "store") {
        guard Thread.isMainThread else { return }
        if let onMain {
            onMain()
            return
        }
        if underXCTest { return }
        #if DEBUG
            assertionFailure("\(what) work on the main thread (SRS-NFR-PERF-004): move it onto a lane")
        #else
            if assertsInThisProcess {
                preconditionFailure("\(what) work on the main thread (SRS-NFR-PERF-004): move it onto a lane")
            }
        #endif
    }
}

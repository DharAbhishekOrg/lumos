/// Lumos - ios-app/shell / One serial lane for the chat runtime: screens draw, the lane reads, seals and syncs.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NFR-PERF-003, SRS-RMT-001, SRS-RMT-018
/// ADRs: ADR-012
/// Threading: any for the API; the runtime is only ever touched on the lane's queue
/// Notes: Quality slice Q2 (owner ruling 2026-12-02). The chat runtime's store,
/// its sealing and opening, nearby chat and the relay passes all run on this
/// one serial queue, so the main thread only draws (SRS-NFR-PERF-004) and the
/// runtime is never used from two threads at once. The booted runtime is set
/// once and read under a lock; work hands its Sendable result back to the
/// main actor in order. The Android twin is the app's single relay executor.

import Foundation

/// The chat runtime's one serial queue.
public final class ChatLane: @unchecked Sendable {

    /// The queue every runtime use runs on.
    public let queue: DispatchQueue
    private let lock = NSLock()
    private var current: ChatRuntime?

    /// - Parameter label: the queue's label
    public init(label: String = "lumos.chat") {
        queue = DispatchQueue(label: label)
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

/// Notes main-thread use of the store, for tests that prove the lane holds.
/// Release and debug builds leave it unset: nothing is logged, nothing crashes.
public enum MainThreadWatch {
    /// Called when a store operation runs on the main thread; nil by default.
    nonisolated(unsafe) public static var onMain: (@Sendable () -> Void)?

    /// Reports a store operation on the main thread to the watcher, if any.
    @inline(__always)
    static func note() {
        if let onMain, Thread.isMainThread { onMain() }
    }
}

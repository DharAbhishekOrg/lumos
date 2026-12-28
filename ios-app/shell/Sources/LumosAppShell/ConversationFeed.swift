/// Lumos - ios-app/shell / The conversation screen's work, on the chat lane; the screen only draws the result.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NFR-PERF-003, SRS-RMT-003, SRS-RMT-005, SRS-TRN-008
/// ADRs: -
/// Threading: any for the API; the presenter runs on the lane, results arrive on the main actor
/// Notes: Quality slice Q2. Every presenter call - reading the messages,
/// marking them read (which seals a receipt), sealing a send, a reaction or a
/// delete, ending the conversation - runs on the chat lane, and the screen
/// gets one Sendable snapshot back on the main actor. Each action re-reads
/// the conversation in the same lane hop, so the screen never shows a state
/// between an action and its result.

import Foundation
import LumosProtocol

/// The conversation screen's lane-side half.
public final class ConversationFeed: @unchecked Sendable {

    /// What the screen draws.
    public struct Snapshot: Sendable, Equatable {
        /// Whether the conversation may still be shown.
        public let open: Bool
        /// The rows.
        public let rows: [ConversationRows.Row]
        /// How a message reaches them now, in words.
        public let reachLine: String
        /// The offline line, or nil while online.
        public let offlineLine: String?
    }

    private let presenter: ConversationPresenter
    private let lane: ChatLane
    private let zone: TimeZone
    private let locale: Locale
    private let clock: @Sendable () -> Int64

    /// - Parameters:
    ///   - presenter: the conversation's presenter; used only on the lane from now on
    ///   - lane: the chat lane
    ///   - zone: the person's zone
    ///   - locale: the person's locale
    ///   - clock: wall clock, milliseconds
    public init(
        presenter: ConversationPresenter, lane: ChatLane, zone: TimeZone, locale: Locale,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.presenter = presenter
        self.lane = lane
        self.zone = zone
        self.locale = locale
        self.clock = clock
    }

    /// Lane only.
    private func snapshot(markRead: Bool) -> Snapshot {
        guard presenter.isOpen else { return Snapshot(open: false, rows: [], reachLine: "", offlineLine: nil) }
        let rows = presenter.rows(nowMillis: clock(), zone: zone, locale: locale)
        if markRead { presenter.markRead() }
        return Snapshot(open: true, rows: rows, reachLine: presenter.reach.line, offlineLine: presenter.offline.line)
    }

    /// Re-reads the conversation and marks what is now on screen read.
    public func refresh(_ done: @escaping @MainActor @Sendable (Snapshot) -> Void) {
        lane.run({ self.snapshot(markRead: true) }, then: done)
    }

    /// Sends a text, or a reply when one is being answered.
    public func send(
        _ draft: String, replyingTo: ConversationRows.Bubble?,
        _ done: @escaping @MainActor @Sendable (ConversationPresenter.SendResult, Snapshot) -> Void
    ) {
        lane.run(
            {
                let result = replyingTo.map { self.presenter.sendReply(draft, to: $0) } ?? self.presenter.sendText(draft)
                return (result, self.snapshot(markRead: true))
            }, then: { done($0.0, $0.1) })
    }

    /// Reacts to a bubble.
    public func react(
        _ b: ConversationRows.Bubble, _ reaction: String, _ done: @escaping @MainActor @Sendable (Snapshot) -> Void
    ) {
        lane.run(
            {
                _ = self.presenter.react(b, reaction)
                return self.snapshot(markRead: false)
            }, then: done)
    }

    /// Deletes a message from this phone only.
    public func deleteForMe(_ b: ConversationRows.Bubble, _ done: @escaping @MainActor @Sendable (Snapshot) -> Void) {
        lane.run(
            {
                _ = self.presenter.deleteForMe(b)
                return self.snapshot(markRead: false)
            }, then: done)
    }

    /// Deletes one of your own messages for both people.
    public func deleteForEveryone(
        _ b: ConversationRows.Bubble, _ done: @escaping @MainActor @Sendable (Snapshot) -> Void
    ) {
        lane.run(
            {
                _ = self.presenter.deleteForEveryone(b)
                return self.snapshot(markRead: false)
            }, then: done)
    }

    /// Unmatches or blocks; true when it finished.
    public func end(_ how: ConversationSafety.Ending, _ done: @escaping @MainActor @Sendable (Bool) -> Void) {
        lane.run({ self.presenter.end(how) }, then: done)
    }

    /// A fresh safety code from the lane (CR-020); nil when none can be made.
    public func showSafetyCode(_ done: @escaping @MainActor @Sendable (SafetyCodes.Shown?) -> Void) {
        lane.run({ self.presenter.showSafetyCode() }, then: done)
    }

    /// What a scanned code says, checked on the lane; a match marks the chat Verified.
    public func scanSafetyCode(_ payload: Data, _ done: @escaping @MainActor @Sendable (SafetyCodes.Outcome) -> Void) {
        lane.run({ self.presenter.scanSafetyCode(payload) }, then: done)
    }

    /// Whether the chat is Verified, read on the lane.
    public func verified(_ done: @escaping @MainActor @Sendable (Bool) -> Void) {
        lane.run({ self.presenter.verified() }, then: done)
    }

    /// Derives the safety number on the lane (ADR-005), ready to draw; nil when this conversation has no pinned identity.
    public func safetyNumber(_ done: @escaping @MainActor @Sendable (SafetyNumberText?) -> Void) {
        lane.run({ self.presenter.safetyNumber().map(SafetyNumberText.init) }, then: done)
    }
}

/// The home tabs' lane-side half: the lists and the read-receipt choice.
public final class HomeFeed: @unchecked Sendable {

    /// What the home tabs draw.
    public struct Snapshot: Sendable, Equatable {
        /// The Matches and Chats lists.
        public let lists: HomeLists.Lists
        /// The stored read-receipt choice; nil when it cannot be read.
        public let readReceipts: Bool?
    }

    private let lane: ChatLane
    private let zone: TimeZone
    private let locale: Locale
    private let clock: @Sendable () -> Int64

    /// - Parameters:
    ///   - lane: the chat lane, holding the runtime
    ///   - zone: the person's zone
    ///   - locale: the person's locale
    ///   - clock: wall clock, milliseconds
    public init(
        lane: ChatLane, zone: TimeZone, locale: Locale,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.lane = lane
        self.zone = zone
        self.locale = locale
        self.clock = clock
    }

    /// Lane only. A list read that fails keeps nothing: the caller keeps its last lists.
    private func snapshot() -> Snapshot? {
        guard let runtime = lane.runtime, let summaries = try? runtime.conversations.all() else { return nil }
        return Snapshot(
            lists: HomeLists.build(summaries, nowMillis: clock(), zone: zone, locale: locale),
            readReceipts: try? runtime.settings.readReceipts())
    }

    /// Re-reads the lists; nil when there is no runtime or the read failed.
    public func refresh(_ done: @escaping @MainActor @Sendable (Snapshot?) -> Void) {
        lane.run({ self.snapshot() }, then: done)
    }

    /// Stores the read-receipt choice, then re-reads, so a failed save shows the stored choice.
    public func setReadReceipts(_ enabled: Bool, _ done: @escaping @MainActor @Sendable (Snapshot?) -> Void) {
        lane.run(
            {
                try? self.lane.runtime?.settings.setReadReceipts(enabled, atUtcMillis: self.clock())
                return self.snapshot()
            }, then: done)
    }
}

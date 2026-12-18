/// Lumos - ios-app/shell / Transport counts for debug builds: how the nearby link and the relay are doing, nothing else.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-015, SRS-TRN-015
/// ADRs: ADR-017
/// Threading: any (lock-protected)
/// Notes: WP-06 S12a, the twin of the Android TransportMetrics, count for
/// count. Privacy-scrubbed by construction: only counts since the app
/// started, held in memory. No person, conversation, message, time, address
/// or payload is ever recorded, so nothing here can identify anyone or be
/// joined across people (TRS-TRN-016). Nothing is stored, logged or sent; the
/// apps do not log at all (lumoslint's no-logging rule). The counts are shown
/// only in debug builds, at the foot of the Profile tab (SRS-TRN-015). The
/// route book owns one.

import Foundation

/// Counts of what the transports did since the app started.
public final class TransportMetrics: @unchecked Sendable {

    /// The counts at one moment.
    public struct Snapshot: Sendable, Equatable {
        /// Items the nearby link delivered.
        public var nearbySent: Int64 = 0
        /// Items the nearby link could not deliver.
        public var nearbyFailed: Int64 = 0
        /// Items that arrived again and were dropped.
        public var nearbyDuplicates: Int64 = 0
        /// Times a matched person became reachable on a local link.
        public var linksUp: Int64 = 0
        /// Times one stopped being.
        public var linksLost: Int64 = 0
        /// Relay runs where the relay answered.
        public var relayAnswered: Int64 = 0
        /// Relay runs where it did not.
        public var relayDown: Int64 = 0
        /// People verified over the Wi-Fi local link (WP-06 S9b).
        public var wifiMet: Int64 = 0
        /// Consent items handed to the Wi-Fi local link.
        public var wifiCarried: Int64 = 0

        /// One line for a debug screen, in plain words (Android's, word for word).
        public var summary: String {
            "Nearby: \(nearbySent) sent, \(nearbyFailed) failed, \(nearbyDuplicates) repeats dropped"
                + " · Links: \(linksUp) up, \(linksLost) lost"
                + " · Internet: \(relayAnswered) answered, \(relayDown) not"
                + " · Wi-Fi: \(wifiMet) met, \(wifiCarried) carried"
        }
    }

    private let lock = NSLock()
    private var counts = Snapshot()

    public init() {}

    private func bump(_ path: WritableKeyPath<Snapshot, Int64>) {
        lock.lock()
        defer { lock.unlock() }
        counts[keyPath: path] += 1
    }

    /// The nearby link reported what became of one item.
    public func nearbyOutcome(delivered: Bool) { bump(delivered ? \.nearbySent : \.nearbyFailed) }

    /// An item arrived again and was dropped before the chat store.
    public func nearbyDuplicate() { bump(\.nearbyDuplicates) }

    /// A matched person became reachable on a local link (counted on the change).
    func linkUp() { bump(\.linksUp) }

    /// A matched person stopped being reachable on a local link.
    func linkLost() { bump(\.linksLost) }

    /// A relay run ended.
    func relayRun(answered: Bool) { bump(answered ? \.relayAnswered : \.relayDown) }

    /// Someone was verified over the Wi-Fi local link (WP-06 S9b).
    public func wifiMet() { bump(\.wifiMet) }

    /// A consent item was handed to the Wi-Fi local link (WP-06 S9b).
    public func wifiCarried() { bump(\.wifiCarried) }

    /// The counts now.
    public var snapshot: Snapshot {
        lock.lock()
        defer { lock.unlock() }
        return counts
    }
}

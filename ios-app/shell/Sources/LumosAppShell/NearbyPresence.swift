/// Lumos - ios-app/shell / Which matched people are near this phone right now, for the conversation screen.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-008, SRS-UX-002, SRS-RMT-018
/// ADRs: ADR-016
/// Threading: any (lock-protected)
/// Notes: The Swift twin of the Android NearbyPresence. NearbyChat notes a
/// conversation each time its matched person is reachable on a consent link
/// (their card showing, an item to them landing). The conversation screen
/// reads it to say "Here now" and, when this phone is offline, that messages
/// still reach them while they are near each other - an outcome, never a
/// transport (SRS-UX-002). A person counts as near for the presence age-out
/// after they were last seen, the same window a card stays on the Nearby
/// feed; Visible Nearby going off forgets everyone at once. Memory only:
/// nothing here is stored, logged or sent.

import Foundation
import LumosProtocolGenerated

/// When each matched person was last reachable nearby.
public final class NearbyPresence: @unchecked Sendable {

    /// As long as a card stays on the Nearby feed.
    public static let windowMillis = Int64(LumosConstants.presenceAgeoutSecDefault) * 1000

    private let lock = NSLock()
    private var lastSeen: [Data: Int64] = [:]

    public init() {}

    /// Their matched person was reachable nearby now.
    public func saw(matchID: Data, nowMillis: Int64) {
        lock.lock()
        defer { lock.unlock() }
        lastSeen[matchID] = nowMillis
    }

    /// Whether the conversation's person was reachable nearby within the window.
    public func near(matchID: Data, nowMillis: Int64) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let seen = lastSeen[matchID] else { return false }
        return nowMillis >= seen && nowMillis - seen <= Self.windowMillis
    }

    /// Visible Nearby went off: nobody is near any more.
    public func clear() {
        lock.lock()
        defer { lock.unlock() }
        lastSeen.removeAll()
    }
}

/// Lumos - ios-app/shell / How a message reaches the other person right now, and what to say when offline.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-008, SRS-UX-002, SRS-RMT-018
/// ADRs: -
/// Threading: any
/// Notes: The Swift twin of the Android PeerSummary.Reach, the
/// ConversationPresenter.Offline rule and their copy in strings_chat.xml, word
/// for word. Reach is an outcome, never a transport (SRS-UX-002): here now (a
/// matched person reachable nearby within the presence window), not nearby
/// but still reachable over the internet, or not nearby with messages waiting
/// until they meet. Offline is a waiting state, never a fatal error
/// (SRS-TRN-008): while they are near, messages still reach them; otherwise
/// they send when the phone is back online. Nothing here promises delivery.

import Foundation

/// How a message reaches them right now.
public enum ConversationReach: Sendable, Equatable {
    /// Near each other now.
    case hereNow
    /// Not nearby; messages still reach them over the internet.
    case remote
    /// Not nearby and no internet path is configured; messages wait until they meet.
    case waitsUntilNearby

    /// Here now wins; without an internet path they wait until they meet.
    public static func of(near: Bool, relayConfigured: Bool) -> ConversationReach {
        if near { return .hereNow }
        return relayConfigured ? .remote : .waitsUntilNearby
    }

    /// The line under their name.
    public var line: String {
        switch self {
        case .hereNow: return "Here now"
        case .remote: return "Not nearby. Messages still get through."
        case .waitsUntilNearby: return "Not nearby. Messages send when you meet."
        }
    }
}

/// What the offline line says.
public enum ConversationOffline: Sendable, Equatable {
    /// Online: no line.
    case none
    /// Offline, but they are near: messages still reach them.
    case stillReachesThem
    /// Offline and not near: messages wait until the phone is back online.
    case waits

    /// The rule: nothing while online; while offline, whether they are near.
    public static func of(online: Bool, reach: ConversationReach) -> ConversationOffline {
        if online { return .none }
        return reach == .hereNow ? .stillReachesThem : .waits
    }

    /// The line, or nil for none.
    public var line: String? {
        switch self {
        case .none: return nil
        case .stillReachesThem: return "You are offline. While you are near each other, messages still reach them."
        case .waits: return "You are offline. Messages send when you are back online."
        }
    }
}

extension ConversationSource {
    /// Default: reachable over the internet (a source with no nearby view).
    public func reach(_ matchID: Data) -> ConversationReach { .remote }
    /// Default: online (a source with no connectivity view).
    public func online() -> Bool { true }
}

extension ConversationPresenter {
    /// How a message reaches them right now.
    public var reach: ConversationReach { source.reach(matchID) }

    /// What the offline line says now.
    public var offline: ConversationOffline {
        ConversationOffline.of(online: source.online(), reach: reach)
    }
}

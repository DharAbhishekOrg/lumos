/// Lumos - ios-app/shell / Presence: authenticated peers, and nothing else.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-ENV-002, SRS-NBY-006, SRS-NBY-007, SRS-IDN-002, TRS-PROTO-017
/// ADRs: ADR-002, ADR-008
/// Threading: serial-executor
/// Notes: The Apple half of the zero-false-positive rule, enforced the same
/// way: the ONLY way into this table is a HelloExchange.Peer, and the only
/// way to hold one is a verified HELLO_ACK to one's own fresh HELLO. Cards
/// key on the SRS-IDN-002 identifier, so one rotating peer stays one card
/// however many EIDs it burns (SRS-NBY-006), and stale cards age out on the
/// register bound (SRS-NBY-007). The raw identity key and the link token
/// stay out of the card (SRS-NBY-008's data half).

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Authenticated nearby presence (TRS-ENV-002).
public final class PresenceTable {

    /// How a HELLO reached this phone (WP-06 S9b).
    public enum Transport: Sendable {
        /// Over Bluetooth: the person is physically close.
        case bluetooth
        /// Over the Wi-Fi local link: the person shares the network and may be anywhere on it.
        case wifi
    }

    /// One present peer, as the Nearby surfaces may know it.
    public struct Card: Sendable, Equatable {
        /// The hex SRS-IDN-002 identifier - the dedup key, not UI copy.
        public let peerKey: String
        /// The authenticated capability bits.
        public let capabilityBits: Int
        /// The authenticated venue hint.
        public let venueHint: Int64
        /// When the peer last completed an authenticated HELLO.
        public let confirmedAtMillis: Int64
        /// When the peer last completed one over Bluetooth, or nil if never.
        public let bluetoothAtMillis: Int64?

        /// Whether this person is known only over Wi-Fi: no Bluetooth HELLO
        /// within the age-out bound of the latest one. Such a card says "On the
        /// same Wi-Fi", not "Here right now" (owner decision, 2026-12-19).
        public var onlyOnWifi: Bool {
            guard let bluetooth = bluetoothAtMillis else { return true }
            return confirmedAtMillis - bluetooth > PresenceTable.ageOutMillis
        }
    }

    private static var ageOutMillis: Int64 { Int64(LumosConstants.presenceAgeoutSecDefault) * 1000 }

    private var cards: [String: Card] = [:]

    /// Creates an empty table.
    public init() {}

    /// How many peers are currently present.
    public var count: Int { cards.count }

    /// Records a completed, authenticated exchange. The parameter type is the
    /// requirement: nothing but a HelloExchange.Peer can ever become presence.
    /// - Parameters:
    ///   - peer: the authenticated peer
    ///   - nowMillis: the caller's clock
    ///   - transport: how the HELLO arrived; a peer met over both is one
    ///     card, keyed on identity, never on the transport (TRS-PROTO-018)
    /// - Returns: the card, new or refreshed
    @discardableResult
    public func record(_ peer: HelloExchange.Peer, nowMillis: Int64, over transport: Transport = .bluetooth) -> Card {
        let key = Self.keyFor(peerId: peer.id)
        let card = Card(
            peerKey: key,
            capabilityBits: peer.fields.capabilityBits,
            venueHint: peer.fields.venueHint,
            confirmedAtMillis: nowMillis,
            bluetoothAtMillis: transport == .bluetooth ? nowMillis : cards[key]?.bluetoothAtMillis)
        cards[key] = card
        return card
    }

    /// The card key for a peer identifier - the one hidden and blocked lists
    /// are keyed by, so a refusal can be decided before a card exists.
    /// - Parameter peerId: the peer identifier (Hello.peerId of its signing key)
    /// - Returns: the key, hex
    public static func keyFor(peerId: Data) -> String {
        peerId.map { String(format: "%02x", $0) }.joined()
    }

    /// Drops cards not re-confirmed within the register age-out bound
    /// (SRS-NBY-007; the TRS-ENV-002 stale bound).
    /// - Parameter nowMillis: the caller's clock
    /// - Returns: how many cards aged out
    @discardableResult
    public func prune(nowMillis: Int64) -> Int {
        let bound = Self.ageOutMillis
        let before = cards.count
        cards = cards.filter { nowMillis - $0.value.confirmedAtMillis <= bound }
        return before - cards.count
    }

    /// Forgets every card at once (discovery stopped: nothing stale may linger).
    public func clear() {
        cards.removeAll()
    }

    /// Every live card, most recently confirmed first.
    /// - Returns: the sorted cards
    public func all() -> [Card] {
        cards.values.sorted { $0.confirmedAtMillis > $1.confirmedAtMillis }
    }
}

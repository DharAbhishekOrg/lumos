/// Lumos - ios-app/shell / Who hears about a matched person's consent link: the route swap and nearby chat.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-RMT-001, SRS-MAT-006, SRS-TRN-004, SRS-TRN-010
/// ADRs: ADR-002, ADR-016
/// Threading: serial-executor (the desk's)
/// Notes: The Swift twin of the Android MatchedLinks. After a match the
/// consent link carries two kinds of conversation item: RELAY_ROUTE (CR-005),
/// the swap that lets two phones reach each other through the relay later,
/// and nearby chat (a text or its receipts, with the message's own id).
/// ConsentDesk keeps the consent gate; this is only the fan-out to the two
/// listeners that act on those items - NearbyRoutes and NearbyChat - so the
/// desk itself stays about requests and matches. Nothing here decides consent.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// The two listeners on a matched person's consent link.
public final class MatchedLinks {

    /// The relay layer's side of the RELAY_ROUTE swap. Called on the desk's
    /// queue; implementations hop to their own.
    public protocol Routes: AnyObject {
        /// A matched person is reachable on a consent link now.
        func reachable(peerKey: String, matchID: Data)
        /// Their RELAY_ROUTE passed the consent gate.
        func routeArrived(peerKey: String, matchID: Data, payload: Data)
        /// What became of this phone's last RELAY_ROUTE to them.
        func routeOutcome(peerKey: String, delivered: Bool)
    }

    /// The chat layer's side of nearby text (text and its receipts over the
    /// consent link). Called on the desk's queue; implementations hop to their own.
    public protocol Chat: AnyObject {
        /// A matched person is reachable on a consent link now.
        func reachable(peerKey: String, matchID: Data)
        /// A text or receipt from them passed the consent gate; the envelope is
        /// exactly as the relay would carry it.
        func chatArrived(peerKey: String, matchID: Data, messageClass: MessageClass, messageID: Data, payload: Data)
        /// What became of this phone's last chat item to them.
        func chatOutcome(peerKey: String, delivered: Bool)
        /// Two people just matched: the conversation is pinned to the identity key
        /// their authenticated HELLO carried, so Matches lists it and a session can
        /// start (found 2027-01-02: nothing made the conversation).
        func matched(peerKey: String, matchID: Data, peerIdentityEd: Data)
        /// Their card left the feed: their consent link is gone.
        func linkGone(peerKey: String, matchID: Data)
        /// Visible Nearby went off: nobody is reachable on a consent link any more.
        func allGone()
    }

    private var identities: [String: Data] = [:]
    private var routes: Routes?
    private var chat: Chat?

    func attach(_ listener: Routes) {
        routes = listener
    }

    func attach(_ listener: Chat) {
        chat = listener
    }

    /// Whether anyone listens, so the desk can skip reading the ledger.
    var listening: Bool { routes != nil || chat != nil }

    /// Whether this is a nearby chat class: a text, or a delivery or read receipt.
    public static func isChat(_ cls: MessageClass) -> Bool {
        cls == .textMessage || cls == .deliveryReceipt || cls == .readReceipt
    }

    /// Remembers a person's identity key, from their authenticated HELLO.
    func identified(peerKey: String, ed25519Public: Data) {
        identities[peerKey] = ed25519Public
    }

    /// Visible Nearby went off: the identity keys held in memory go too (ADR-016).
    func forgetIdentities() {
        identities.removeAll()
    }

    /// Two people matched: the chat layer pins the conversation to the identity their HELLO carried.
    func matched(peerKey: String, matchID: Data) {
        guard let chat, let identity = identities[peerKey] else { return }
        chat.matched(peerKey: peerKey, matchID: matchID, peerIdentityEd: identity)
    }

    /// A matched person is reachable: both listeners hear it.
    func reachable(peerKey: String, matchID: Data) {
        routes?.reachable(peerKey: peerKey, matchID: matchID)
        chat?.reachable(peerKey: peerKey, matchID: matchID)
    }

    /// Their card left the feed: the chat layer hears their link is gone.
    func linkGone(peerKey: String, matchID: Data) {
        chat?.linkGone(peerKey: peerKey, matchID: matchID)
    }

    /// Visible Nearby went off: the chat layer forgets who was near.
    func allGone() {
        chat?.allGone()
    }

    /// A conversation item from a matched person passed the gate.
    func arrived(peerKey: String, matchID: Data, messageClass cls: MessageClass, messageID: Data, payload: Data) {
        if cls == .relayRoute, let routes {
            routes.routeArrived(peerKey: peerKey, matchID: matchID, payload: payload)
        } else if Self.isChat(cls), let chat {
            chat.chatArrived(peerKey: peerKey, matchID: matchID, messageClass: cls, messageID: messageID, payload: payload)
        }
    }

    /// What became of an item the link carried.
    /// - Returns: true when it was a route or chat item (handled here), false for a consent item
    func outcome(peerKey: String, messageClass: UInt8, delivered: Bool) -> Bool {
        if messageClass == MessageClass.relayRoute.rawValue {
            routes?.routeOutcome(peerKey: peerKey, delivered: delivered)
            return true
        }
        if let cls = MessageClass(rawValue: messageClass), Self.isChat(cls) {
            chat?.chatOutcome(peerKey: peerKey, delivered: delivered)
            return true
        }
        return false
    }
}

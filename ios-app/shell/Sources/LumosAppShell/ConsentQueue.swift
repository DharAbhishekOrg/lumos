/// Lumos - ios-app/shell / The interest requests and answers waiting for a consent link, and for the person's address (ADR-016).
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005, SRS-NFR-PRI-002
/// ADRs: ADR-016
/// Threading: serial-executor (the discovery engine's)
/// Notes: The Swift twin of Android's ConsentQueue and ConsentListener.
/// One item per person (their card key) may wait or be on a link at a time;
/// a person's radio address is learnt only from a link this phone dialled
/// that verified them; an item gives up at PRESENCE_AGEOUT_SEC. A person who
/// reached this phone first (on a card, no address yet) is not refused: the
/// item waits, undialled, until this phone's own link verifies them, or gives
/// up at its deadline (the two-person journey's finding, 2026-12-31). In
/// memory only, and cleared on stop: a preview never waits on disk.

import Foundation
import LumosProtocol

/// Hears how consent items fared, and receives the ones sent to this phone.
public protocol ConsentListener: AnyObject {
    /// The item was sealed and written to the verified person's phone.
    func delivered(peerKey: String, messageClass: UInt8)
    /// The item could not reach the person; nothing was sent.
    func unreachable(peerKey: String, messageClass: UInt8)
    /// A verified person sent this phone a sealed consent item.
    func received(peer: HelloExchange.Peer, messageClass: UInt8, plaintext: Data)
    /// As ``received(peer:messageClass:plaintext:)``, with the message id the
    /// sealed header carried (nearby chat: the same id the relay would carry).
    func received(peer: HelloExchange.Peer, messageClass: UInt8, messageID: Data, plaintext: Data)
}

extension ConsentListener {
    /// Listeners that only take consent items drop the id.
    public func received(peer: HelloExchange.Peer, messageClass: UInt8, messageID: Data, plaintext: Data) {
        received(peer: peer, messageClass: messageClass, plaintext: plaintext)
    }
}

/// Consent items waiting for a link, and where each person was last reached.
final class ConsentQueue {

    /// One request or answer for one person.
    struct Item: Equatable {
        let peerKey: String
        let messageClass: UInt8
        let plaintext: Data
        let deadlineMillis: Int64
        /// The 16-byte id the sealed header carries.
        var messageID = Data(count: 16)
    }

    private var tokenByPeer: [String: String] = [:]
    private var waitingOrder: [Item] = []
    private var inFlight: [String: Item] = [:]

    func remember(peerKey: String, linkToken: String) {
        tokenByPeer[peerKey] = linkToken
    }

    func token(_ peerKey: String) -> String? {
        tokenByPeer[peerKey]
    }

    /// Queues one item; false when one already waits for the person or is on a link to them.
    /// An item for someone this phone has not reached yet waits for their address.
    func offer(_ item: Item) -> Bool {
        guard !waitingOrder.contains(where: { $0.peerKey == item.peerKey }),
            !inFlight.values.contains(where: { $0.peerKey == item.peerKey })
        else { return false }
        waitingOrder.append(item)
        return true
    }

    var waiting: [Item] { waitingOrder }

    func dialled(handle: String, item: Item) {
        waitingOrder.removeAll { $0.peerKey == item.peerKey }
        inFlight[handle] = item
    }

    func finish(_ handle: String) -> Item? {
        inFlight.removeValue(forKey: handle)
    }

    func carries(_ handle: String) -> Bool {
        inFlight[handle] != nil
    }

    /// Removes every waiting item past its deadline and returns them.
    func expire(nowMillis: Int64) -> [Item] {
        let gone = waitingOrder.filter { $0.deadlineMillis <= nowMillis }
        waitingOrder.removeAll { $0.deadlineMillis <= nowMillis }
        return gone
    }

    func clear() {
        tokenByPeer.removeAll()
        waitingOrder.removeAll()
        inFlight.removeAll()
    }
}

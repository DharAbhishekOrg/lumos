/// Lumos - ios-app/shell / Nearby text: a matched person in range gets messages over the consent link, no internet needed.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-004, SRS-TRN-005, SRS-TRN-006, SRS-TRN-007, TRS-TRN-010, SRS-MAT-006, TRS-TRN-009
/// ADRs: ADR-004, ADR-016
/// Threading: any for the MatchedLinks.Chat calls; the chat store runs on the runtime's queue, the desk on its own
/// Notes: The Swift twin of the Android NearbyChat, rule for rule. The chat
/// store's outbox is one queue for two paths. When the desk says a matched
/// person is reachable on a consent link, their oldest waiting item (a text
/// or a receipt) goes over BLE with the message id it already has, so the
/// receiver's dedup and chat store see one message whichever path - or both
/// - carried it (SRS-TRN-005, TRS-TRN-010). One item per person at a time
/// (the link takes one); the next goes when the link reports the last
/// delivered, which is also when it is marked accepted - the same tick the
/// relay gives. A failed item stays in the outbox, where the relay pass still
/// finds it; nothing is ever lost to the nearby path.
///
/// Bounded by the S1/S4 policy: each person's BLE link keeps one RouteHealth
/// (three failures open its breaker, so a person at the edge of range is not
/// hammered); each item a FrameSender, so its BLE attempts are budgeted and a
/// jittered wait is honoured as a not-before time. Retries are driven by
/// events (cards, deliveries), never a timer. Inbound, a text or receipt that
/// passed the consent gate is checked against the transport dedup window
/// before the chat store sees it and remembered only after the store
/// committed it, so a crash mid-commit cannot lose it.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Sends and receives chat over the nearby consent link.
public final class NearbyChat: MatchedLinks.Chat, @unchecked Sendable {

    /// Runs work on a serial queue.
    public typealias Hop = (@escaping @Sendable () -> Void) -> Void
    /// Sends one item through the desk's consent gate; false when nothing was sent.
    public typealias Sender = (_ peerKey: String, _ messageClass: MessageClass, _ messageID: Data, _ envelope: Data) ->
        Bool

    private struct InFlight {
        let matchID: Data
        let messageID: Data
    }

    private let runtimeQueue: Hop
    private let deskQueue: Hop
    private let chat: () -> ChatStore?
    private let clock: () -> Int64
    private let draws: () -> UInt16
    private let sender: Sender
    private let routes: RouteBook

    // Runtime-queue state.
    private var inFlight: [String: InFlight] = [:]
    private var health: [String: RouteHealth] = [:]
    private var senders: [Data: FrameSender] = [:]
    private var notBefore: [Data: Int64] = [:]
    private var dedup = FrameDedup()

    /// - Parameters:
    ///   - runtimeQueue: runs work where the chat store lives
    ///   - deskQueue: runs work where the desk lives
    ///   - chat: the chat store, or nil while the chat runtime is not booted
    ///   - clock: wall clock, milliseconds
    ///   - draws: uniform 16-bit random numbers for the retry jitter
    ///   - sender: the desk's chat sender
    ///   - routes: the orchestrator's route book, told when a link comes and goes
    public init(
        runtimeQueue: @escaping Hop, deskQueue: @escaping Hop, chat: @escaping () -> ChatStore?,
        clock: @escaping () -> Int64, draws: @escaping () -> UInt16, sender: @escaping Sender,
        routes: RouteBook
    ) {
        self.runtimeQueue = runtimeQueue
        self.deskQueue = deskQueue
        self.chat = chat
        self.clock = clock
        self.draws = draws
        self.sender = sender
        self.routes = routes
    }

    public func reachable(peerKey: String, matchID: Data) {
        routes.visible(true)
        routes.linkUp(matchID: matchID)
        runtimeQueue { self.offerNext(peerKey, matchID) }
    }

    public func matched(peerKey: String, matchID: Data, peerIdentityEd: Data) {
        runtimeQueue {
            guard let store = self.chat() else { return }
            // A conversation already there keeps its identity and its Verified mark;
            // an identity change is the sessions' question, not this one.
            let existing = (try? store.peerIdentity(matchID: matchID)) ?? nil
            if existing == nil {
                try? store.acceptConversation(matchID: matchID, peerIdentityEd: peerIdentityEd)
            }
        }
    }

    public func allGone() {
        routes.visible(false)
    }

    public func linkGone(peerKey: String, matchID: Data) {
        routes.linkLost(matchID: matchID)
    }

    public func chatOutcome(peerKey: String, delivered: Bool) {
        runtimeQueue { self.outcome(peerKey, delivered) }
    }

    public func chatArrived(
        peerKey: String, matchID: Data, messageClass: MessageClass, messageID: Data, payload: Data
    ) {
        runtimeQueue { self.take(matchID, messageClass, messageID, payload) }
    }

    /// Runtime queue.
    private func take(_ matchID: Data, _ cls: MessageClass, _ messageID: Data, _ envelope: Data) {
        guard let store = chat(), let key = FrameDedup.key(conversation: matchID, messageID: messageID) else {
            return
        }
        let now = clock()
        guard !dedup.contains(key, nowMS: now) else {
            routes.metrics.nearbyDuplicate()
            return
        }
        do {
            if cls == .textMessage {
                _ = try store.receive(matchID: matchID, outerID: messageID, envelope: envelope)
            } else {
                _ = try store.receiveReceipt(matchID: matchID, outerID: messageID, kind: cls, envelope: envelope)
            }
            _ = dedup.admit(key, nowMS: now)
        } catch {
            // Not remembered: the same item, over either path, can still land.
        }
    }

    /// Runtime queue.
    private func outcome(_ peerKey: String, _ delivered: Bool) {
        guard let sent = inFlight.removeValue(forKey: peerKey) else { return }
        routes.metrics.nearbyOutcome(delivered: delivered)
        if let s = senders[sent.messageID] {
            let (next, h) = s.report(accepted: delivered, health: healthOf(peerKey), nowMS: clock())
            health[peerKey] = h
            senders[sent.messageID] = next
        }
        if delivered, let store = chat() {
            do {
                try store.markAccepted(messageID: sent.messageID)
                senders[sent.messageID] = nil
            } catch {
                // The relay pass may send it again; the receiver's dedup answers that.
            }
        }
        if delivered {
            offerNext(peerKey, sent.matchID)
        }
    }

    private func healthOf(_ peerKey: String) -> RouteHealth {
        health[peerKey] ?? RouteHealth()
    }

    /// Runtime queue: sends this person's oldest waiting item, if the link and the budget allow.
    private func offerNext(_ peerKey: String, _ matchID: Data) {
        guard inFlight[peerKey] == nil, let store = chat(), let pending = try? store.pendingOutbox() else {
            // Nothing offered; the next sign the person is reachable tries again.
            return
        }
        let now = clock()
        for item in pending where item.matchID == matchID {
            if tryItem(peerKey, matchID, item, now) { return }
        }
    }

    /// - Returns: true when this item is now in flight or must be waited for (order is kept)
    private func tryItem(_ peerKey: String, _ matchID: Data, _ item: ChatRecords.OutboxItem, _ now: Int64) -> Bool {
        if let wait = notBefore[item.messageID] {
            if now < wait { return true }
            notBefore[item.messageID] = nil
            send(peerKey, matchID, item)
            return true
        }
        let s =
            senders[item.messageID]
            ?? FrameSender(
                identity: FrameSender.Identity(
                    conversation: matchID, messageID: item.messageID,
                    seq: UInt32(truncatingIfNeeded: item.sequence), classCode: item.messageClass.rawValue))
        let o = s.offer(.ble, health: healthOf(peerKey), nowMS: now, draw: draws())
        senders[item.messageID] = o.sender
        health[peerKey] = o.health
        switch o.move.kind {
        case .sendNow:
            if o.move.waitMS > 0 {
                notBefore[item.messageID] = now + o.move.waitMS
            } else {
                send(peerKey, matchID, item)
            }
            return true
        case .waitForPath:
            return true
        default:
            // This item's BLE budget is spent: it stays for the relay; try the next.
            return false
        }
    }

    private func send(_ peerKey: String, _ matchID: Data, _ item: ChatRecords.OutboxItem) {
        inFlight[peerKey] = InFlight(matchID: matchID, messageID: item.messageID)
        let cls = item.messageClass
        let id = item.messageID
        let envelope = item.envelope
        deskQueue {
            if !self.sender(peerKey, cls, id, envelope) {
                self.runtimeQueue { self.outcome(peerKey, false) }
            }
        }
    }
}

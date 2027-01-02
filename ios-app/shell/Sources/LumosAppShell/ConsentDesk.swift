/// Lumos - ios-app/shell / From a tap on a card to a match: requests out, requests in, the match moment.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-005, SRS-MAT-008, SRS-NBY-009
/// ADRs: ADR-002, ADR-016
/// Threading: serial-executor (the store's; the desk lane in the app, Q2b); snapshot is safe from any thread
/// Notes: The Swift twin of the Android ConsentDesk, rule for rule. Tapping
/// Interested runs the ledger (rate limit first); its one outbound frame goes
/// to the courier, the engine's fresh keyed consent link (ADR-016). A request
/// that arrives is opened by InterestSession, its preview read by
/// PreviewBlob's strict reader and kept in memory only, until the person
/// answers, the age-out passes, or Visible Nearby goes off. "Not now" sends
/// nothing (SRS-MAT-004). When both have said yes, the match moment carries
/// the token both screens show (SRS-MAT-008). Before a request nothing about
/// the other person is fetched; the only preview that crosses is the asker's
/// own, inside the request (SRS-NBY-009). After a match the same consent link
/// carries RELAY_ROUTE (CR-005): the desk tells its Routes listener when a
/// matched person is reachable (the match moment, their card, any item to
/// them landing), sends a route through InterestSession's consent gate, and
/// hands a route that passed the gate to the listener (NearbyRoutes). Nearby
/// chat (a text or its receipts, with the message's own id) crosses the same
/// gate the same way, to NearbyChat; MatchedLinks fans both out.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Interest requests, both ways, for the Nearby screen.
public final class ConsentDesk: @unchecked Sendable {

    /// Carries one consent item to one person nearby; false when nothing was queued.
    public typealias Courier = (_ peerKey: String, _ messageClass: UInt8, _ messageID: Data, _ payload: Data) -> Bool

    /// How a request this person sent is doing.
    public enum Sent: Sendable, Equatable {
        /// Queued on a consent link.
        case sending
        /// Sealed and written to their phone.
        case delivered
        /// They could not be reached; nothing was sent.
        case unreachable
        /// The hourly request limit refused it; nothing was sent.
        case limited
    }

    /// Someone nearby who asked to connect, with what they chose to show.
    public struct Incoming: Sendable, Equatable {
        /// Their card key.
        public let peerKey: String
        /// Their REQUESTER-audience preview, field by field.
        public let fields: [ProfileField: String]
        /// When it arrived.
        public let receivedAtMillis: Int64
    }

    /// The moment both said yes.
    public struct Moment: Sendable, Equatable {
        /// Their card key.
        public let peerKey: String
        /// The shared match identifier.
        public let matchIDHex: String
        /// What both screens show (SRS-MAT-008).
        public let token: MatchToken
        /// Their name from the request, or empty.
        public let name: String

        /// The token's two emoji, as both screens show them.
        public var tokenEmoji: String { "\(token.emoji.0) \(token.emoji.1)" }
        /// The token's colour name.
        public var tokenColor: String { token.colorName }
    }

    /// What the screen draws.
    public struct Snapshot: Sendable, Equatable {
        /// The status of each request this person sent, by card key.
        public let sent: [String: Sent]
        /// The requests waiting for an answer, oldest first.
        public let incoming: [Incoming]
        /// A match moment not yet shown.
        public let moment: Moment?

        /// Nothing sent, nothing waiting.
        public static let empty = Snapshot(sent: [:], incoming: [], moment: nil)
    }

    private static let ageOutMillis = Int64(LumosConstants.presenceAgeoutSecDefault) * 1000

    private let ledger: InterestLedger
    private let ownPreview: () -> Data
    private let courier: Courier
    private let changed: () -> Void
    private var sessions: [String: InterestSession] = [:]
    private var inboundSequence: [String: UInt32] = [:]
    private var sent: [String: Sent] = [:]
    private var incoming: [Incoming] = []
    /// When each asker was last on a card: their request ages out from then, not from receipt.
    private var seenAt: [String: Int64] = [:]
    private var names: [String: String] = [:]
    private var moment: Moment?
    private let links = MatchedLinks()
    /// Matched people told reachable and still on a card: peer key to match id.
    private var reachableNow: [String: Data] = [:]
    private let lock = NSLock()
    private var latest = Snapshot.empty

    /// - Parameters:
    ///   - ledger: the persisted interest ledger
    ///   - ownPreview: this person's REQUESTER-audience preview blob, read when a request goes
    ///   - courier: the consent link
    ///   - changed: called after the snapshot changes, on this desk's queue
    public init(
        ledger: InterestLedger, ownPreview: @escaping () -> Data, courier: @escaping Courier,
        changed: @escaping () -> Void
    ) {
        self.ledger = ledger
        self.ownPreview = ownPreview
        self.courier = courier
        self.changed = changed
    }

    /// The desk of an onboarded install (ADR-016): its ledger keyed by this
    /// install's own peer identifier, its preview read from the profile at the
    /// moment a request goes. Nil when no identity is stored yet.
    /// - Parameters:
    ///   - store: the install's open store
    ///   - profiles: the profile store
    ///   - courier: the consent link
    ///   - changed: called after the snapshot changes
    /// - Returns: the desk, or nil
    public static func forInstall(
        store: LocalStore, profiles: ProfileRepository?, courier: @escaping Courier,
        changed: @escaping () -> Void
    ) -> ConsentDesk? {
        guard let record = try? IdentityRepository(store: store).load() else { return nil }
        let ledger = InterestLedger(
            store: store, budget: PersistedBudget(store: store),
            ownPeerID: Hello.peerId(record.ed25519Public))
        return ConsentDesk(
            ledger: ledger,
            ownPreview: {
                guard let profiles, let profile = try? profiles.load(), let policy = try? profiles.loadPolicy() else {
                    return Data()
                }
                return PreviewBlob.encode(profile, policy: policy).blob
            }, courier: courier, changed: changed)
    }

    /// What the screen draws now.
    public var snapshot: Snapshot {
        lock.lock()
        defer { lock.unlock() }
        return latest
    }

    private func session(_ peerKey: String) -> InterestSession {
        if let existing = sessions[peerKey] { return existing }
        let made = InterestSession(
            ledger: ledger, peerKey: peerKey, requestStagePreview: ownPreview(),
            outbox: { [unowned self] frame in self.forward(peerKey, frame) })
        made.onConversation(identified: { [unowned self] cls, messageID, payload, state in
            self.conversationFrame(peerKey, cls, messageID, payload, state)
        })
        sessions[peerKey] = made
        return made
    }

    /// A conversation frame that passed the gate: the route swap or nearby chat.
    private func conversationFrame(
        _ peerKey: String, _ cls: MessageClass, _ messageID: Data, _ payload: Data, _ state: MatchMachine.State
    ) {
        guard state == .matched, let id = Self.bytes(matchIDOf(peerKey)) else { return }
        links.arrived(peerKey: peerKey, matchID: id, messageClass: cls, messageID: messageID, payload: payload)
    }

    /// Connects the relay layer's side of the RELAY_ROUTE swap. Desk queue.
    public func attachRoutes(_ listener: MatchedLinks.Routes) {
        links.attach(listener)
    }

    /// Connects the chat layer's side of nearby text. Desk queue.
    public func attachChat(_ listener: MatchedLinks.Chat) {
        links.attach(listener)
    }

    /// Sends one chat item (a text or a receipt envelope, with its own message
    /// id) to a matched person through the consent gate. Desk queue. The
    /// outcome arrives through chatOutcome.
    /// - Returns: false when the gate refused or it is not a chat class: nothing was sent
    public func sendChat(peerKey: String, messageClass: MessageClass, messageID: Data, envelope: Data) -> Bool {
        guard MatchedLinks.isChat(messageClass) else { return false }
        return (try? session(peerKey).sendConversation(messageClass, messageID: messageID, envelope)) ?? false
    }

    /// A person is on a card now. If they are matched, the relay layer hears
    /// they are reachable, so a route not yet delivered is offered again.
    public func seen(peerKey: String) {
        tellReachable(peerKey)
    }

    /// The feed's cards now. A matched person told reachable whose card is no
    /// longer here has lost their consent link (the route book's
    /// localLinkLost, WP-06 S8f). Desk queue.
    /// - Parameter onCards: the peer keys on the feed's cards
    public func present(_ onCards: Set<String>) {
        for (peerKey, matchID) in reachableNow where !onCards.contains(peerKey) {
            reachableNow[peerKey] = nil
            links.linkGone(peerKey: peerKey, matchID: matchID)
        }
    }

    /// Sends this phone's RELAY_ROUTE to a matched person through the consent
    /// gate. Desk queue. The outcome arrives through routeOutcome.
    /// - Returns: false when the gate refused or it could not be encoded: nothing was sent
    public func sendRoute(peerKey: String, route: Data) -> Bool {
        (try? session(peerKey).sendConversation(.relayRoute, route)) ?? false
    }

    private func tellReachable(_ peerKey: String) {
        guard links.listening, (try? ledger.stateOf(peerKey: peerKey)) == .matched,
            let id = Self.bytes(matchIDOf(peerKey))
        else { return }
        reachableNow[peerKey] = id
        links.reachable(peerKey: peerKey, matchID: id)
    }

    private func forward(_ peerKey: String, _ encoded: Data) {
        guard let frame = try? FrameCodec.decode(encoded) else {
            sent[peerKey] = .unreachable
            return
        }
        let request = frame.header.type == MessageClass.interestRequest.rawValue
        if request {
            sent[peerKey] = .sending
        }
        if !courier(peerKey, frame.header.type, frame.header.messageID, frame.payload) && request {
            sent[peerKey] = .unreachable
        }
    }

    private static func asked(_ state: MatchMachine.State) -> Bool {
        state == .requestedIn || state == .bothRequested
    }

    /// The person tapped Interested: a request, or the yes to their request.
    public func interested(peerKey: String, nowMillis: Int64) {
        let answering = incoming.contains { $0.peerKey == peerKey }
        incoming.removeAll { $0.peerKey == peerKey }
        do {
            let before = try ledger.stateOf(peerKey: peerKey)
            let outcome = try session(peerKey).local(
                Self.asked(before) ? .localAccept : .localRequest,
                nowMillis: nowMillis)
            if outcome.rateLimited {
                sent[peerKey] = .limited
            } else if let matchID = outcome.matchIDHex, outcome.effect.establishes {
                matched(peerKey, matchID)
            }
        } catch {
            if !answering {
                sent[peerKey] = .unreachable
            }
        }
        publish()
    }

    /// The person tapped Not now on a request: nothing is sent, ever (SRS-MAT-004).
    public func notNow(peerKey: String, nowMillis: Int64) {
        incoming.removeAll { $0.peerKey == peerKey }
        names[peerKey] = nil
        _ = try? session(peerKey).local(.localDecline, nowMillis: nowMillis)
        publish()
    }

    /// The engine wrote an item to the person's phone.
    public func delivered(peerKey: String, messageClass: UInt8) {
        if links.outcome(peerKey: peerKey, messageClass: messageClass, delivered: true) {
            return
        }
        if messageClass == MessageClass.interestRequest.rawValue {
            sent[peerKey] = .delivered
            publish()
        }
        // The link is free again: a route that waited behind this item may go now.
        tellReachable(peerKey)
    }

    /// The engine could not reach the person; nothing was sent.
    public func unreachable(peerKey: String, messageClass: UInt8) {
        if links.outcome(peerKey: peerKey, messageClass: messageClass, delivered: false) {
            return
        }
        guard messageClass == MessageClass.interestRequest.rawValue else { return }
        sent[peerKey] = .unreachable
        publish()
    }

    /// A verified person sent this phone a consent item.
    public func received(peerKey: String, messageClass: UInt8, payload: Data, nowMillis: Int64) {
        received(
            peerKey: peerKey, messageClass: messageClass, messageID: Data(count: 16), payload: payload,
            nowMillis: nowMillis)
    }

    /// As ``received(peerKey:messageClass:payload:nowMillis:)``, with the
    /// message id the sealed header carried (nearby chat needs it).
    public func received(peerKey: String, messageClass: UInt8, messageID: Data, payload: Data, nowMillis: Int64) {
        defer { publish() }
        let session = session(peerKey)
        guard let before = try? session.state() else { return }
        let sequence = (inboundSequence[peerKey] ?? 0) &+ 1
        inboundSequence[peerKey] = sequence
        let header = FrameHeader(
            type: messageClass, sessionID: Data(count: 16),
            messageID: messageID.count == 16 ? messageID : Data(count: 16), sequence: sequence)
        guard let encoded = try? FrameCodec.encode(header: header, payload: payload),
            let inbound = try? session.onFrame(encoded, nowMillis: nowMillis), inbound.delivered
        else { return }
        if messageClass == MessageClass.interestRequest.rawValue && Self.asked(inbound.state) {
            guard let fields = try? PreviewBlob.decode(session.lastReceivedPreview) else {
                incoming.removeAll { $0.peerKey == peerKey }
                return
            }
            incoming.removeAll { $0.peerKey == peerKey }
            incoming.append(Incoming(peerKey: peerKey, fields: fields, receivedAtMillis: nowMillis))
            names[peerKey] = fields[.alias] ?? ""
        } else if inbound.state == .matched && before != .matched {
            matched(peerKey, matchIDOf(peerKey))
        }
    }

    private func matchIDOf(_ peerKey: String) -> String {
        let lines = ((try? ledger.matchRecordOf(peerKey: peerKey)) ?? nil)?.components(separatedBy: "\n") ?? []
        return lines.count > 1 ? lines[1] : ""
    }

    private func matched(_ peerKey: String, _ matchIDHex: String) {
        sent[peerKey] = nil
        incoming.removeAll { $0.peerKey == peerKey }
        guard let id = Self.bytes(matchIDHex), let token = try? MatchToken.derive(matchID: id) else { return }
        moment = Moment(peerKey: peerKey, matchIDHex: matchIDHex, token: token, name: names[peerKey] ?? "")
        links.matched(peerKey: peerKey, matchID: id)
        tellReachable(peerKey)
    }

    /// The peer's identity key from the authenticated HELLO; at a match it pins the conversation.
    public func identified(peerKey: String, ed25519Public: Data) {
        links.identified(peerKey: peerKey, ed25519Public: ed25519Public)
    }

    /// The screen showed the match moment.
    public func momentShown() {
        moment = nil
        publish()
    }

    /// Drops the requests of people who have left: those not seen on a card for
    /// the age-out bound (ADR-016). A person still on a card is still there, so
    /// their request stays however long the answer takes; measured from receipt,
    /// a request vanished after 90 s with the asker right there (2027-01-01).
    /// - Parameters:
    ///   - nowMillis: now
    ///   - onCards: the card keys shown now
    public func ageOut(nowMillis: Int64, onCards: Set<String> = []) {
        for request in incoming where onCards.contains(request.peerKey) {
            seenAt[request.peerKey] = nowMillis
        }
        let before = incoming.count
        incoming.removeAll {
            nowMillis - max($0.receivedAtMillis, seenAt[$0.peerKey] ?? 0) > Self.ageOutMillis
        }
        let kept = Set(incoming.map(\.peerKey))
        seenAt = seenAt.filter { kept.contains($0.key) }
        if incoming.count != before { publish() }
    }

    /// Visible Nearby went off: everything held in memory goes (ADR-016).
    public func clear() {
        sent.removeAll()
        incoming.removeAll()
        seenAt.removeAll()
        names.removeAll()
        moment = nil
        links.forgetIdentities()
        radioStopped()
    }

    /// The radio stopped while Visible Nearby stays on (the app left the screen
    /// for a moment): the links and anything in flight go; requests wait for
    /// age-out or Visible Nearby off (ADR-016), and a match moment still shows.
    public func radioStopped() {
        sessions.removeAll()
        inboundSequence.removeAll()
        sent = sent.filter { $0.value != .sending }
        reachableNow.removeAll()
        links.allGone()
        publish()
    }

    private func publish() {
        let next = Snapshot(sent: sent, incoming: incoming, moment: moment)
        lock.lock()
        latest = next
        lock.unlock()
        changed()
    }

    /// A waiting request's preview as lines: name and age first, then each
    /// remaining field with its label, in profile order.
    public static func previewLines(_ fields: [ProfileField: String]) -> [String] {
        let head = [fields[.alias], fields[.ageBand]].compactMap { $0 }.filter { !$0.isEmpty }
        var lines = head.isEmpty ? [] : [head.joined(separator: ", ")]
        for field in ProfileField.allCases where field != .alias && field != .ageBand {
            if let value = fields[field] {
                lines.append("\(ProfileEditor.label(field)): \(value)")
            }
        }
        return lines
    }

    private static func bytes(_ hex: String) -> Data? {
        guard hex.count % 2 == 0, !hex.isEmpty else { return nil }
        var out = Data(capacity: hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let byte = UInt8(hex[index..<next], radix: 16) else { return nil }
            out.append(byte)
            index = next
        }
        return out
    }
}

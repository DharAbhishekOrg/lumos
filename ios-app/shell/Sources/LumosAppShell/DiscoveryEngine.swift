/// Lumos - LumosAppShell / Sightings to cards: triage, budgeted links, both HELLOs, presence.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-ENV-001, TRS-ENV-002, TRS-PROTO-017, SRS-NBY-005, SRS-NBY-006, SRS-NBY-007, SRS-NBY-017,
///             SRS-SAF-002
/// ADRs: ADR-002, ADR-013
/// Threading: serial-executor (one queue drives every call)
/// Notes: The Swift twin of the Android DiscoveryEngine: sightings go into
/// DiscoveryTriage; each tick spends the connect budget
/// (MAX_CONCURRENT_GATT_LINKS, any state, either role) on the strongest
/// candidates, keeping one slot for links others open to us (without it a
/// room of phones all connecting at once refuses each other); each link runs
/// a LinkSession; a DONE link's Peer goes into PresenceTable (the only way a
/// card exists); finished and failed links close at once; a peer on a fresh
/// card is not connected again under the same key; stop() closes every link,
/// forgets every card and starts nothing. The radio is a seam - CoreBluetooth central and
/// peripheral adapters once CR-010 names the characteristics, an in-memory
/// air in tests. Link handles never leave this class.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// The radio, as discovery uses it.
public protocol DiscoveryRadio: AnyObject {
    /// Connects out to a sighted peer as the central; the adapter later
    /// reports ready, frames and closure under the same handle.
    func connect(handle: String, linkToken: String)
    /// Sends one whole frame on a link (the adapter fragments it).
    func send(handle: String, frame: Data)
    /// Closes a link. Idempotent.
    func disconnect(handle: String)
}

/// One device's discovery.
public final class DiscoveryEngine {

    /// Links kept free for peers that connect to us.
    static let inboundReserve = 1

    private let radio: DiscoveryRadio
    private let freshExchange: () -> HelloExchange
    private let freshHandshake: (() -> LinkHandshake)?
    private let nonces: () -> Data
    private let handshakeTimeoutMillis: Int64
    private let triage = DiscoveryTriage()
    private let presence: PresenceTable
    private var links: [String: LinkSession] = [:]
    private var order: [String] = []
    private var peerByCandidate: [String: String] = [:]
    private var candidateByLink: [String: String] = [:]
    /// The radio address each outgoing link dialled (a candidate's key may be its EID, not its address).
    private var tokenByLink: [String: String] = [:]
    private var refusedUntil: [String: Int64] = [:]
    private let refuses: (String) -> Bool
    private let consent = ConsentQueue()
    private var listeningSince: [String: Int64] = [:]
    private let rendezvous = Rendezvous()
    /// Hears about consent items (ADR-016); weak, so it never keeps its owner alive.
    public weak var onConsent: ConsentListener?
    /// Hears how a meet-by-code went (ADR-019); weak, so it never keeps its owner alive.
    public weak var onRendezvous: RendezvousListener?
    private var nextHandle = 0
    /// True between start and stop.
    public private(set) var running = false

    /// - Parameters:
    ///   - radio: the radio seam
    ///   - freshExchange: this device's identity, as a fresh exchange per link
    ///   - nonces: fresh HELLO nonces
    ///   - handshakeTimeoutMillis: how long a link may take (CR-010's register value on a device)
    ///   - presence: the presence table the Nearby feed reads, so the feed's
    ///     vetoes (hidden, blocked, interest) apply to what discovery finds;
    ///     the engine is still its only writer
    ///   - refuses: identities never answered or recorded - the block list
    ///     (SRS-SAF-002); a refused sighting is not dialled again until the
    ///     presence age-out bound passes
    ///   - freshHandshake: a keyed (HELLO v2, CR-011) handshake per link; nil keeps v1
    public init(
        radio: DiscoveryRadio, freshExchange: @escaping () -> HelloExchange,
        nonces: @escaping () -> Data, handshakeTimeoutMillis: Int64,
        presence: PresenceTable = PresenceTable(),
        refuses: @escaping (String) -> Bool = { _ in false },
        freshHandshake: (() -> LinkHandshake)? = nil
    ) {
        self.refuses = refuses
        self.freshHandshake = freshHandshake
        self.radio = radio
        self.freshExchange = freshExchange
        self.nonces = nonces
        self.handshakeTimeoutMillis = handshakeTimeoutMillis
        self.presence = presence
    }

    /// The links open now, in either role.
    public var activeLinks: Int { links.count }

    /// The authenticated cards.
    public var cards: [PresenceTable.Card] { presence.all() }

    /// Hears about every peer a link verified, on the engine's queue (the
    /// app's feed copies it onto its own). Set before start.
    public var onFound: ((HelloExchange.Peer, Int64) -> Void)?

    /// Starts discovery.
    public func start() {
        running = true
    }

    /// Queues one sealed consent item for a person on a card (ADR-016): a fresh
    /// keyed link is dialled for it, it is sealed and written, and the link ends.
    /// - Returns: false when discovery is off, this phone never reached them, or one is already waiting
    public func sendConsent(peerKey: String, messageClass: UInt8, plaintext: Data, nowMillis: Int64) -> Bool {
        sendConsent(
            peerKey: peerKey, messageClass: messageClass, messageID: Data(count: 16), plaintext: plaintext,
            nowMillis: nowMillis)
    }

    /// As ``sendConsent(peerKey:messageClass:plaintext:nowMillis:)``, with the
    /// message id the sealed header carries: a conversation frame's own id, so
    /// the receiver deduplicates it against the same message over the relay.
    public func sendConsent(
        peerKey: String, messageClass: UInt8, messageID: Data, plaintext: Data, nowMillis: Int64
    ) -> Bool {
        // SRS-MAT-001: only a currently or recently discovered peer (on a card now).
        guard running, messageID.count == 16, LinkSession.carries(messageClass),
            presence.all().contains(where: { $0.peerKey == peerKey })
        else { return false }
        return consent.offer(
            ConsentQueue.Item(
                peerKey: peerKey, messageClass: messageClass, plaintext: plaintext,
                deadlineMillis: nowMillis + Int64(LumosConstants.presenceAgeoutSecDefault) * 1000,
                messageID: messageID))
    }

    /// Starts showing a meet-by-code with a fresh token (WP-06 S11b); any
    /// earlier code is forgotten. The token is accepted once, before the
    /// expiry on this phone's clock, from the first sealed frame of a keyed
    /// inbound link. Returns the code's expiry, Unix seconds, for the payload.
    public func showCode(token: Data, nowMillis: Int64) -> UInt64 {
        rendezvous.show(token, nowMillis: nowMillis)
    }

    /// Stops showing the code.
    public func clearCode() { rendezvous.clearShown() }

    /// Meets the person whose code was scanned (WP-06 S11b): the next keyed
    /// link that verifies the code's EID carries the token as its first sealed
    /// frame, and the shown phone echoes it. A person already on a card is
    /// dialled again for it. False when discovery is off or the code has run out.
    public func meetByCode(_ meet: QrBootstrap.Meet, nowMillis: Int64) -> Bool {
        running && rendezvous.scan(meet, nowMillis: nowMillis)
    }

    /// The one-action stop (SRS-NBY-017): every link closes, nothing new
    /// starts, and candidates and everyone found are forgotten, so a restart
    /// dials a peer still in the room rather than skipping it as present.
    public func stop() {
        running = false
        for handle in order where links[handle] != nil {
            radio.disconnect(handle: handle)
        }
        links.removeAll()
        order.removeAll()
        presence.clear()
        peerByCandidate.removeAll()
        candidateByLink.removeAll()
        tokenByLink.removeAll()
        refusedUntil.removeAll()
        listeningSince.removeAll()
        consent.clear()
        rendezvous.clear()
        for candidate in triage.candidates() {
            _ = triage.remove(key: candidate.key)
        }
    }

    /// The scanner saw an advertiser.
    public func onSighting(_ sighting: BleSighting) {
        if running {
            _ = triage.ingest(sighting)
        }
    }

    /// Advances time: ends overdue links, ages out, spends the free budget.
    public func tick(nowMillis: Int64) {
        for handle in order {
            guard let link = links[handle] else { continue }
            link.tick(nowMillis: nowMillis)
            settle(handle, link, nowMillis)
        }
        _ = triage.prune(nowMillis: nowMillis)
        _ = presence.prune(nowMillis: nowMillis)
        refusedUntil = refusedUntil.filter { $0.value > nowMillis }
        for gone in consent.expire(nowMillis: nowMillis) {
            onConsent?.unreachable(peerKey: gone.peerKey, messageClass: gone.messageClass)
        }
        if rendezvous.scannedExpired(nowMillis: nowMillis) {
            rendezvousNotConfirmed()
        }
        guard running else { return }
        // A peer already on a card is dropped from rotation without spending
        // budget; otherwise the same strongest few, all known, would fill
        // every wave and starve the peers still to be found.
        var budget = LumosConstants.maxConcurrentGATTLinksDefault - links.count - Self.inboundReserve
        // Consent items go first: a person waiting on an answer outranks a new card.
        for item in consent.waiting where budget > 0 {
            guard let token = consent.token(item.peerKey) else { continue }
            budget -= 1
            nextHandle += 1
            let handle = "k\(nextHandle)"
            add(handle, session(.central, handle))
            consent.dialled(handle: handle, item: item)
            radio.connect(handle: handle, linkToken: token)
        }
        // A scanned code's phone, already on a card, is dialled again for it (ADR-019).
        if budget > 0, let address = rendezvous.takeDial() {
            budget -= 1
            nextHandle += 1
            let handle = "q\(nextHandle)"
            add(handle, session(.central, handle))
            tokenByLink[handle] = address
            radio.connect(handle: handle, linkToken: address)
        }
        for candidate in triage.candidates() where budget > 0 {
            _ = triage.remove(key: candidate.key)
            if alreadyPresent(candidate.key) || refusedUntil[candidate.key] != nil {
                continue
            }
            budget -= 1
            nextHandle += 1
            let handle = "c\(nextHandle)"
            add(handle, session(.central, handle))
            candidateByLink[handle] = candidate.key
            tokenByLink[handle] = candidate.linkToken
            radio.connect(handle: handle, linkToken: candidate.linkToken)
        }
    }

    private func alreadyPresent(_ candidateKey: String) -> Bool {
        guard let peerKey = peerByCandidate[candidateKey] else { return false }
        if presence.all().contains(where: { $0.peerKey == peerKey }) {
            return true
        }
        peerByCandidate[candidateKey] = nil
        return false
    }

    private func session(_ role: LinkSession.Role, _ handle: String) -> LinkSession {
        let handshake = freshHandshake?() ?? LinkHandshake(exchange: freshExchange(), keyring: nil)
        return LinkSession(
            role: role, exchange: handshake.exchange,
            outbox: { [weak radio] frame in radio?.send(handle: handle, frame: frame) },
            nonces: nonces, timeoutMillis: handshakeTimeoutMillis, refuses: refuses,
            keyring: handshake.keyring)
    }

    private func add(_ handle: String, _ link: LinkSession) {
        links[handle] = link
        order.append(handle)
    }

    /// A central link is connected and subscribed: say HELLO.
    public func onLinkReady(handle: String, nowMillis: Int64) {
        guard let link = links[handle] else { return }
        link.open(nowMillis: nowMillis)
        settle(handle, link, nowMillis)
    }

    /// A central subscribed to our LINK_OUT: a peripheral link opens.
    public func onCentralSubscribed(handle: String, nowMillis: Int64) {
        guard running, links[handle] == nil,
            links.count < LumosConstants.maxConcurrentGATTLinksDefault
        else {
            radio.disconnect(handle: handle)
            return
        }
        let link = session(.peripheral, handle)
        add(handle, link)
        link.open(nowMillis: nowMillis)
        settle(handle, link, nowMillis)
    }

    /// A whole frame arrived on a link.
    public func onFrame(handle: String, frame: Data, nowMillis: Int64) {
        guard let link = links[handle] else { return }
        if link.state == .done && listeningSince[handle] != nil {
            receiveSealed(handle, link, frame, nowMillis)
            return
        }
        link.onFrame(frame, nowMillis: nowMillis)
        settle(handle, link, nowMillis)
    }

    /// A sealed frame on a done link that listens: a meet-by-code token or
    /// echo, a consent item, or the link ends with nothing kept.
    private func receiveSealed(_ handle: String, _ link: LinkSession, _ blob: Data, _ nowMillis: Int64) {
        let opened = try? link.receiveSealed(blob)
        if let opened, opened.header.type == MessageClass.qrRendezvous.rawValue {
            if RoutePolicy.flagsAgree(opened.header.type, opened.header.flags),
                rendezvousFrame(handle, link, opened.payload, nowMillis)
            {
                return
            }
            close(handle)
            return
        }
        // CR-013: a frame whose routing flags contradict its class is dropped
        // before anything uses it; nothing is kept.
        if let peer = link.peer, let opened, RoutePolicy.flagsAgree(opened.header.type, opened.header.flags) {
            onConsent?.received(
                peer: peer, messageClass: opened.header.type, messageID: opened.header.messageID,
                plaintext: opened.payload)
        }
        close(handle)
    }

    /// A QR_RENDEZVOUS frame (CR-019): on the scanning phone, the shown phone's
    /// echo; on the shown phone, the scanner's token. True keeps the link up
    /// (the shown phone waits for the scanner to hang up).
    private func rendezvousFrame(_ handle: String, _ link: LinkSession, _ token: Data, _ nowMillis: Int64) -> Bool {
        if rendezvous.echoAwaited(handle) {
            if rendezvous.echoMatches(token), let peer = link.peer {
                rendezvous.clearScanned()
                onRendezvous?.met(peer: peer)
            } else {
                rendezvousNotConfirmed()
            }
            return false
        }
        guard link.role == .peripheral, token.count == QrBootstrap.tokenLen,
            rendezvous.accept(token, nowMillis: nowMillis), sealToken(handle, link, token),
            let peer = link.peer
        else {
            // A wrong, used or expired token: the link ends with nothing kept (ADR-019 decision 3.4).
            return false
        }
        onRendezvous?.shownTo(peer: peer)
        listeningSince[handle] = nowMillis
        return true
    }

    /// Seals a meet-by-code token on this link: local-only, never meshed (CR-019).
    private func sealToken(_ handle: String, _ link: LinkSession, _ token: Data) -> Bool {
        let type = MessageClass.qrRendezvous.rawValue
        guard let flags = RoutePolicy.requiredFlags(type) else { return false }
        let header = FrameHeader(
            type: type, flags: flags, sessionID: Data(count: 16), messageID: Data(count: 16),
            expirySeconds: UInt32(LumosConstants.meshFrameTTLSecDefault))
        guard let sealed = try? link.seal(header: header, plaintext: token) else { return false }
        radio.send(handle: handle, frame: sealed)
        return true
    }

    private func rendezvousNotConfirmed() {
        rendezvous.clearScanned()
        onRendezvous?.notConfirmed()
    }

    /// The link dropped.
    public func onLinkClosed(handle: String) {
        if rendezvous.echoAwaited(handle) {
            // The shown phone hung up without echoing: a wrong, used or expired code.
            rendezvousNotConfirmed()
        }
        forget(handle)
        if let item = consent.finish(handle) {
            onConsent?.unreachable(peerKey: item.peerKey, messageClass: item.messageClass)
        }
    }

    private func settle(_ handle: String, _ link: LinkSession, _ nowMillis: Int64) {
        if let peer = link.peer {
            if let since = listeningSince[handle] {
                if nowMillis - since >= handshakeTimeoutMillis { close(handle) }
                return
            }
            let card = presence.record(peer, nowMillis: nowMillis)
            onFound?(peer, nowMillis)
            if let candidate = candidateByLink[handle] {
                peerByCandidate[candidate] = card.peerKey
                if let token = tokenByLink[handle] {
                    consent.remember(peerKey: card.peerKey, linkToken: token)
                }
            }
            let eid = peer.fields.eid
            rendezvous.remember(eid, address: tokenByLink[handle])
            if !consent.carries(handle), link.role == .central, link.encrypted, rendezvous.isTarget(eid),
                let token = rendezvous.scanned?.token, sealToken(handle, link, token)
            {
                // ADR-019 decision 3.2: the token is the first sealed frame; wait for the echo.
                rendezvous.sent(handle)
                listeningSince[handle] = nowMillis
                return
            }
            if consent.carries(handle) {
                deliver(handle, link, card.peerKey)
                // Stay up until the receiver hangs up (or the timeout), so the
                // written frame is never cut off by our own disconnect.
                listeningSince[handle] = nowMillis
                return
            }
            if link.role == .peripheral && link.encrypted {
                // An inbound keyed link may be a consent link: listen briefly for one item.
                listeningSince[handle] = nowMillis
                return
            }
            close(handle)
        } else if link.state == .failed {
            if let item = consent.finish(handle) {
                onConsent?.unreachable(peerKey: item.peerKey, messageClass: item.messageClass)
            }
            if link.refused, let candidate = candidateByLink[handle] {
                refusedUntil[candidate] = nowMillis + Int64(LumosConstants.presenceAgeoutSecDefault) * 1000
            }
            close(handle)
        }
    }

    /// Seals the consent item to the verified person on this link, or reports it unreachable.
    private func deliver(_ handle: String, _ link: LinkSession, _ verifiedPeerKey: String) {
        guard let item = consent.finish(handle) else { return }
        guard item.peerKey == verifiedPeerKey, link.encrypted else {
            // The address now belongs to someone else, or an old phone: nothing is sent.
            onConsent?.unreachable(peerKey: item.peerKey, messageClass: item.messageClass)
            return
        }
        // The class decides the routing flags (CR-013); consent frames are
        // local-only and never meshed (SRS-MSH-005).
        guard let flags = RoutePolicy.requiredFlags(item.messageClass) else {
            onConsent?.unreachable(peerKey: item.peerKey, messageClass: item.messageClass)
            return
        }
        let header = FrameHeader(
            type: item.messageClass, flags: flags,
            sessionID: Data(count: 16), messageID: item.messageID,
            expirySeconds: UInt32(LumosConstants.meshFrameTTLSecDefault))
        do {
            radio.send(handle: handle, frame: try link.seal(header: header, plaintext: item.plaintext))
            onConsent?.delivered(peerKey: item.peerKey, messageClass: item.messageClass)
        } catch {
            onConsent?.unreachable(peerKey: item.peerKey, messageClass: item.messageClass)
        }
    }

    private func close(_ handle: String) {
        if rendezvous.echoAwaited(handle) {
            // No echo before the listening time ran out.
            rendezvousNotConfirmed()
        }
        forget(handle)
        radio.disconnect(handle: handle)
    }

    private func forget(_ handle: String) {
        listeningSince[handle] = nil
        tokenByLink[handle] = nil
        links[handle] = nil
        order.removeAll { $0 == handle }
        candidateByLink[handle] = nil
    }
}

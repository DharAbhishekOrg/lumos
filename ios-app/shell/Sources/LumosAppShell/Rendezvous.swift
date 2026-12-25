/// Lumos - ios-app/shell / Meet by code (ADR-019): the shown code, the scanned code, and who is who.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
/// ADRs: ADR-019
/// Threading: serial-executor (the discovery engine's link queue; never shared)
/// Notes: WP-06 S11b, the Swift twin of Android's Rendezvous, with the same
/// rules. Shown side: the one code this phone is showing, through S11a's
/// QrTokenBook (accepted once, before its expiry on this phone's clock).
/// Scanning side: the one code this phone scanned, whether a dial for it is
/// due, and which links wait for the shown phone's echo. It remembers which
/// radio address each verified EID answered at, so a person already on a card
/// can be dialled again for the code. Cleared when discovery stops.
/// It also does the meet-by-code part of a link, so the engine only hands it
/// frames and link events: it seals the token (local-only, never meshed,
/// CR-019), checks it on the shown phone, matches the echo on the scanning
/// phone, and tells the listener how it went. The token only ever leaves this
/// phone sealed, on a keyed link to the code's own EID (ADR-019 decision 3.3).

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Hears how a meet-by-code went (ADR-019). After it, the two phones are
/// exactly as if Bluetooth had found them: interest still goes through the consent link.
public protocol RendezvousListener: AnyObject {
    /// The scanning phone: the shown phone confirmed the code.
    func met(peer: HelloExchange.Peer)
    /// The scanning phone: the code was refused, or ran out before its phone was reached.
    func notConfirmed()
    /// The shown phone: someone scanned this phone's code and it was accepted.
    func shownTo(peer: HelloExchange.Peer)
}

/// Meet by code: show a code, meet the person whose code was scanned. Use on the engine's queue.
public final class Rendezvous: MeetDesk {

    /// Hears how a meet-by-code went; weak, so it never keeps its owner alive.
    public weak var listener: RendezvousListener?

    private let radio: DiscoveryRadio
    private var shown = QrTokenBook(ttlSec: UInt64(LumosConstants.qrBootstrapTTLSecDefault))
    private var addressByEID: [Data: String] = [:]
    private var awaitingEcho: Set<String> = []
    private var scanned: QrBootstrap.Meet?
    private var dialDue = false
    private var running = false

    init(radio: DiscoveryRadio) {
        self.radio = radio
    }

    // MARK: shown side

    /// Starts showing a code with a fresh token; any earlier one is forgotten.
    /// The token is accepted once, before this expiry on this phone's clock,
    /// from the first sealed frame of a keyed inbound link. Returns the code's
    /// expiry, Unix seconds, for the QR payload.
    public func show(_ token: Data, nowMillis: Int64) -> UInt64 {
        shown.show(token, nowSec: Self.seconds(nowMillis))
    }

    /// Stops showing the code.
    public func clearShown() { shown.clear() }

    // MARK: scanning side

    /// Meets the person whose code was scanned: the next keyed link that
    /// verifies the code's EID carries the token as its first sealed frame,
    /// and the shown phone echoes it. A person already on a card is dialled
    /// again for it. False when discovery is off or the code is past its
    /// expiry and the clock skew.
    public func scan(_ meet: QrBootstrap.Meet, nowMillis: Int64) -> Bool {
        guard running, !QrBootstrap.expired(meet, nowSec: Self.seconds(nowMillis)) else { return false }
        scanned = meet
        dialDue = addressByEID[meet.eid] != nil
        return true
    }

    /// Forgets the scanned code without reporting anything (another engine met the person).
    public func cancelScan() { clearScanned() }

    // MARK: the engine's hooks

    /// Discovery started: codes may be scanned.
    func start() { running = true }

    /// Discovery stopped: everything is forgotten.
    func stop() {
        running = false
        clearShown()
        clearScanned()
        addressByEID.removeAll()
    }

    /// The address to dial for the scanned code once, or nil.
    func takeDial() -> String? {
        guard dialDue, let meet = scanned else { return nil }
        dialDue = false
        return addressByEID[meet.eid]
    }

    /// A tick: a scanned code that ran out (expiry plus clock skew) is not confirmed.
    func expire(nowMillis: Int64) {
        if let meet = scanned, QrBootstrap.expired(meet, nowSec: Self.seconds(nowMillis)) {
            notConfirmed()
        }
    }

    /// A link verified its peer. Remembers the address its EID answered at;
    /// on a free outgoing keyed link to the scanned code's EID, sends the
    /// token as the first sealed frame (ADR-019 decision 3.2). True when the
    /// token went out: the link waits for the echo.
    func offer(_ handle: String, _ link: LinkSession, address: String?, free: Bool) -> Bool {
        guard let peer = link.peer else { return false }
        let eid = peer.fields.eid
        if let address { addressByEID[eid] = address }
        guard free, link.role == .central, link.encrypted, let meet = scanned, meet.eid == eid,
            seal(handle, link, meet.token)
        else { return false }
        awaitingEcho.insert(handle)
        return true
    }

    /// A sealed QR_RENDEZVOUS frame (CR-019): on the scanning phone, the
    /// shown phone's echo; on the shown phone, the scanner's token. A wrong,
    /// used or expired token ends the link with nothing kept (ADR-019
    /// decision 3.4). True keeps the link up (the shown phone waits for the
    /// scanner to hang up).
    func onFrame(_ handle: String, _ link: LinkSession, _ token: Data, nowMillis: Int64) -> Bool {
        if awaitingEcho.remove(handle) != nil {
            if let meet = scanned, Self.same(meet.token, token), let peer = link.peer {
                clearScanned()
                listener?.met(peer: peer)
            } else {
                notConfirmed()
            }
            return false
        }
        guard link.role == .peripheral, token.count == QrBootstrap.tokenLen,
            shown.accept(token, nowSec: Self.seconds(nowMillis)), seal(handle, link, token),
            let peer = link.peer
        else { return false }
        listener?.shownTo(peer: peer)
        return true
    }

    /// A link ended (either side, or the listening time ran out): an awaited echo never came.
    func linkGone(_ handle: String) {
        if awaitingEcho.remove(handle) != nil { notConfirmed() }
    }

    private func seal(_ handle: String, _ link: LinkSession, _ token: Data) -> Bool {
        let type = MessageClass.qrRendezvous.rawValue
        guard let flags = RoutePolicy.requiredFlags(type) else { return false }
        let header = FrameHeader(
            type: type, flags: flags, sessionID: Data(count: 16), messageID: Data(count: 16),
            expirySeconds: UInt32(LumosConstants.meshFrameTTLSecDefault))
        guard let sealed = try? link.seal(header: header, plaintext: token) else { return false }
        radio.send(handle: handle, frame: sealed)
        return true
    }

    private func notConfirmed() {
        clearScanned()
        listener?.notConfirmed()
    }

    private func clearScanned() {
        scanned = nil
        dialDue = false
        awaitingEcho.removeAll()
    }

    private static func seconds(_ nowMillis: Int64) -> UInt64 { UInt64(max(0, nowMillis / 1000)) }

    /// Constant-time comparison.
    private static func same(_ lhs: Data, _ rhs: Data) -> Bool {
        lhs.count == rhs.count && zip(lhs, rhs).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }
}

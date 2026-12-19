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

/// The engine's meet-by-code state.
final class Rendezvous {

    private var shown = QrTokenBook(ttlSec: UInt64(LumosConstants.qrBootstrapTTLSecDefault))
    private var addressByEID: [Data: String] = [:]
    private var awaitingEcho: Set<String> = []
    private(set) var scanned: QrBootstrap.Meet?
    private var dialDue = false

    // MARK: shown side

    /// Starts showing a code; returns its expiry, Unix seconds.
    func show(_ token: Data, nowMillis: Int64) -> UInt64 {
        shown.show(token, nowSec: UInt64(max(0, nowMillis / 1000)))
    }

    /// Stops showing the code.
    func clearShown() { shown.clear() }

    /// Whether this is the shown code's token, in time; it is used up if so.
    func accept(_ token: Data, nowMillis: Int64) -> Bool {
        shown.accept(token, nowSec: UInt64(max(0, nowMillis / 1000)))
    }

    // MARK: scanning side

    /// Remembers a scanned code; false when it is already past expiry plus the clock skew.
    func scan(_ meet: QrBootstrap.Meet, nowMillis: Int64) -> Bool {
        guard !QrBootstrap.expired(meet, nowSec: UInt64(max(0, nowMillis / 1000))) else { return false }
        scanned = meet
        dialDue = addressByEID[meet.eid] != nil
        return true
    }

    /// The address to dial for the scanned code once, or nil.
    func takeDial() -> String? {
        guard dialDue, let meet = scanned else { return nil }
        dialDue = false
        return addressByEID[meet.eid]
    }

    /// Whether a verified EID is the scanned code's.
    func isTarget(_ eid: Data) -> Bool { scanned?.eid == eid }

    /// The token went out on this link; its echo is awaited.
    func sent(_ handle: String) { awaitingEcho.insert(handle) }

    /// Whether this link waits for the echo (and stops waiting).
    func echoAwaited(_ handle: String) -> Bool { awaitingEcho.remove(handle) != nil }

    /// Whether the echo is the scanned token (constant time).
    func echoMatches(_ echo: Data) -> Bool {
        guard let token = scanned?.token, token.count == echo.count else { return false }
        return zip(token, echo).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }

    /// Whether the scanned code has run out (expiry plus clock skew).
    func scannedExpired(nowMillis: Int64) -> Bool {
        guard let meet = scanned else { return false }
        return QrBootstrap.expired(meet, nowSec: UInt64(max(0, nowMillis / 1000)))
    }

    /// The scanned code is finished with: met, refused or expired.
    func clearScanned() {
        scanned = nil
        dialDue = false
        awaitingEcho.removeAll()
    }

    // MARK: addresses

    /// A verified EID answered at this radio address.
    func remember(_ eid: Data, address: String?) {
        if let address { addressByEID[eid] = address }
    }

    /// Discovery stopped: everything is forgotten.
    func clear() {
        clearShown()
        clearScanned()
        addressByEID.removeAll()
    }
}

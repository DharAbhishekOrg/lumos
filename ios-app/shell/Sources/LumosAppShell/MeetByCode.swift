/// Lumos - ios-app/shell / Meet by code across the Bluetooth and Wi-Fi engines: one code, one outcome.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-020
/// Threading: any for the public methods; every desk is touched on the link queue, and every
///   outcome reaches the listener on the queue it was given with
/// Notes: WP-06 S11c2, the Swift twin of Android's MeetByCode. Each discovery
/// engine has its own Rendezvous (MeetDesk); a phone runs one for Bluetooth
/// and, with Wi-Fi, one more. The person sees one code and one result:
/// - Showing: one fresh token goes to every desk; the first to accept it
///   reports "shown to" and the code is taken off the others, so it still
///   works exactly once (ADR-019 decision 3.4).
/// - Scanning: the scan goes to every desk that will take it; the first "met"
///   wins and the others forget the scan silently; "not confirmed" comes only
///   when every desk that took the scan has given up.
/// A code carries the phone's current rotating EID (ADR-020), so it is only
/// made while Visible Nearby runs, and it is replaced at its own expiry or
/// when the EID's epoch ends, whichever is first. The token's copy here is wiped.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// One engine's meet-by-code operations; Rendezvous is the real one.
public protocol MeetDesk: AnyObject {
    /// Starts showing a code with this token; returns its expiry, Unix seconds.
    func show(_ token: Data, nowMillis: Int64) -> UInt64
    /// Stops showing the code.
    func clearShown()
    /// Meets the person whose code was scanned; false when this engine is off or the code ran out.
    func scan(_ meet: QrBootstrap.Meet, nowMillis: Int64) -> Bool
    /// Forgets the scanned code without reporting anything (another engine met the person).
    func cancelScan()
    /// Who hears how a meet-by-code went on this engine.
    var listener: RendezvousListener? { get set }
}

/// How a meet-by-code went, delivered on the listener's queue.
public protocol MeetByCodeListener: AnyObject {
    /// The scanning phone: the shown phone confirmed the code.
    func met(peerKey: String)
    /// The scanning phone: the code was refused, or ran out before its phone was reached.
    func notConfirmed()
    /// The shown phone: someone scanned this phone's code and it was accepted.
    func shownTo(peerKey: String)
}

/// One meet-by-code for the person, over every engine's desk.
public final class MeetByCode: @unchecked Sendable {

    /// A code to show: the QR payload, and when to replace it.
    public struct Shown: Equatable, Sendable {
        /// The 38-byte QR payload (CR-018).
        public let payload: Data
        /// When to make a fresh code: its expiry or the EID's epoch end, whichever is first.
        public let replaceAtMillis: Int64

        /// - Parameters:
        ///   - payload: the QR payload
        ///   - replaceAtMillis: when to make a fresh code
        public init(payload: Data, replaceAtMillis: Int64) {
            self.payload = payload
            self.replaceAtMillis = replaceAtMillis
        }
    }

    private let currentEID: (Int64) -> Data
    private let desks: [MeetDesk]
    private var deskListeners: [DeskListener] = []
    private let linkQueue: DispatchQueue
    private let clock: @Sendable () -> Int64
    private let lock = NSLock()
    private weak var listenerRef: MeetByCodeListener?
    private var deliver: DispatchQueue?

    // Link-queue state.
    private var scanning: Set<Int> = []

    /// - Parameters:
    ///   - currentEID: this phone's current EID for a millisecond time (zeros when not visible)
    ///   - desks: one desk per running engine, Bluetooth first
    ///   - linkQueue: the serial queue the engines run on
    ///   - clock: the millisecond clock
    public init(
        currentEID: @escaping (Int64) -> Data, desks: [MeetDesk], linkQueue: DispatchQueue,
        clock: @escaping @Sendable () -> Int64
    ) {
        self.currentEID = currentEID
        self.desks = desks
        self.linkQueue = linkQueue
        self.clock = clock
        deskListeners = desks.indices.map { DeskListener(owner: self, index: $0) }
        for (desk, listener) in zip(desks, deskListeners) { desk.listener = listener }
    }

    /// Sets who hears the outcomes (weakly), and on which queue.
    public func setListener(_ listener: MeetByCodeListener?, on queue: DispatchQueue) {
        lock.lock()
        defer { lock.unlock() }
        listenerRef = listener
        deliver = queue
    }

    /// Makes a fresh code and starts accepting it on every engine; nil while Visible Nearby is off.
    public func show(on queue: DispatchQueue, _ shown: @escaping @Sendable (Shown?) -> Void) {
        linkQueue.async {
            let now = self.clock()
            let eid = self.currentEID(now)
            guard eid.contains(where: { $0 != 0 }) else {
                queue.async { shown(nil) }
                return
            }
            var token = SymmetricKey(size: SymmetricKeySize(bitCount: QrBootstrap.tokenLen * 8)).withUnsafeBytes {
                Data($0)
            }
            defer { token.resetBytes(in: 0..<token.count) }
            var expiresAt: UInt64 = 0
            for desk in self.desks { expiresAt = desk.show(token, nowMillis: now) }
            let payload = QrBootstrap.encode(QrBootstrap.Meet(eid: eid, token: token, expiresAt: expiresAt))
            let code = Shown(
                payload: payload,
                replaceAtMillis: min(Int64(expiresAt) * 1000, NearbyEid.epochEndsAt(nowMillis: now)))
            queue.async { shown(code) }
        }
    }

    /// Stops showing the code on every engine.
    public func stopShowing() {
        linkQueue.async { self.desks.forEach { $0.clearShown() } }
    }

    /// Meets the person whose code was scanned; the outcome reaches the listener. `accepted` is
    /// false when no engine took it (Visible Nearby off, or the code ran out).
    public func scan(_ meet: QrBootstrap.Meet, on queue: DispatchQueue, _ accepted: @escaping @Sendable (Bool) -> Void) {
        linkQueue.async {
            let now = self.clock()
            self.desks.forEach { $0.cancelScan() }
            self.scanning = Set(self.desks.indices.filter { self.desks[$0].scan(meet, nowMillis: now) })
            let taken = !self.scanning.isEmpty
            queue.async { accepted(taken) }
        }
    }

    /// Stops trying to meet a scanned code, reporting nothing.
    public func cancelScan() {
        linkQueue.async {
            self.scanning.removeAll()
            self.desks.forEach { $0.cancelScan() }
        }
    }

    private func tell(_ outcome: @escaping @Sendable (MeetByCodeListener) -> Void) {
        lock.lock()
        let queue = deliver
        let listener = listenerRef
        lock.unlock()
        guard let queue, let listener else { return }
        let box = ListenerBox(listener)
        queue.async { outcome(box.listener) }
    }

    fileprivate func met(_ peer: HelloExchange.Peer, desk index: Int) {
        guard scanning.remove(index) != nil else { return }
        for other in scanning { desks[other].cancelScan() }
        scanning.removeAll()
        let key = PresenceTable.keyFor(peerId: peer.id)
        tell { $0.met(peerKey: key) }
    }

    fileprivate func notConfirmed(desk index: Int) {
        if scanning.remove(index) != nil && scanning.isEmpty { tell { $0.notConfirmed() } }
    }

    fileprivate func shownTo(_ peer: HelloExchange.Peer, desk index: Int) {
        for (other, desk) in desks.enumerated() where other != index { desk.clearShown() }
        let key = PresenceTable.keyFor(peerId: peer.id)
        tell { $0.shownTo(peerKey: key) }
    }
}

/// Carries the listener across to its queue (it is only ever called there).
private struct ListenerBox: @unchecked Sendable {
    let listener: MeetByCodeListener
    init(_ listener: MeetByCodeListener) { self.listener = listener }
}

/// One desk's outcomes, handed to the coordinator on the link queue.
private final class DeskListener: RendezvousListener {
    private weak var owner: MeetByCode?
    private let index: Int

    init(owner: MeetByCode, index: Int) {
        self.owner = owner
        self.index = index
    }

    func met(peer: HelloExchange.Peer) { owner?.met(peer, desk: index) }
    func notConfirmed() { owner?.notConfirmed(desk: index) }
    func shownTo(peer: HelloExchange.Peer) { owner?.shownTo(peer, desk: index) }
}

/// Lumos - ios-app/shell / The RELAY_ROUTE swap between matched phones, over the nearby consent link.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-RMT-001, SRS-RMT-016, SRS-MAT-005, SRS-MAT-006, SRS-TRN-010
/// ADRs: ADR-002, ADR-016
/// Threading: any for the MatchedLinks.Routes calls; the exchange runs on the runtime's queue, the desk on its own
/// Notes: The Swift twin of the Android NearbyRoutes, rule for rule. Two
/// matched phones can only reach each other through the relay once each
/// holds the other's RELAY_ROUTE (CR-005), and that route can only cross
/// nearby. This connects the consent desk (the consent gate and the link) to
/// the route exchange (what a route says), each on its own serial queue, with
/// explicit hops. An offer counts as done only when the link reports it
/// delivered to the peer's phone; an unreachable outcome forgets it, and the
/// next sign the person is reachable offers it again. A route the relay
/// layer cannot offer yet (not registered) is not offered; a changed route
/// (a new routing id) is offered once more. Nothing here decides consent.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Offers and takes RELAY_ROUTE between matched phones nearby.
public final class NearbyRoutes: MatchedLinks.Routes, @unchecked Sendable {

    /// Runs work on a serial queue.
    public typealias Hop = (@escaping @Sendable () -> Void) -> Void
    /// Sends a route through the desk's consent gate; false when nothing was sent.
    public typealias Sender = (_ peerKey: String, _ route: Data) -> Bool

    private let runtimeQueue: Hop
    private let deskQueue: Hop
    private let exchange: () -> RouteExchange?
    private let sender: Sender

    // Runtime-queue state.
    private var inFlight: [String: Data] = [:]
    private var delivered: [String: Data] = [:]

    /// - Parameters:
    ///   - runtimeQueue: runs work where the route exchange lives
    ///   - deskQueue: runs work where the desk lives
    ///   - exchange: the route exchange, or nil while the chat runtime is not booted
    ///   - sender: the desk's route sender
    public init(
        runtimeQueue: @escaping Hop, deskQueue: @escaping Hop, exchange: @escaping () -> RouteExchange?,
        sender: @escaping Sender
    ) {
        self.runtimeQueue = runtimeQueue
        self.deskQueue = deskQueue
        self.exchange = exchange
        self.sender = sender
    }

    public func reachable(peerKey: String, matchID: Data) {
        runtimeQueue { self.offer(peerKey, matchID) }
    }

    public func routeArrived(peerKey: String, matchID: Data, payload: Data) {
        runtimeQueue {
            // The peer sends it again whenever it changes; nothing is half-taken.
            _ = try? self.exchange()?.take(matchID: matchID, state: .matched, payload: payload)
        }
    }

    public func routeOutcome(peerKey: String, delivered wasDelivered: Bool) {
        runtimeQueue {
            let sent = self.inFlight.removeValue(forKey: peerKey)
            if wasDelivered, let sent { self.delivered[peerKey] = sent }
        }
    }

    /// Runtime queue.
    private func offer(_ peerKey: String, _ matchID: Data) {
        guard inFlight[peerKey] == nil, let ex = exchange(),
            let route = try? ex.offer(matchID: matchID, state: .matched), route != delivered[peerKey]
        else { return }
        inFlight[peerKey] = route
        deskQueue {
            if !self.sender(peerKey, route) {
                self.runtimeQueue { self.inFlight[peerKey] = nil }
            }
        }
    }
}

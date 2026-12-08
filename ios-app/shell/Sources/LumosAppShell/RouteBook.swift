/// Lumos - ios-app/shell / The route toward each matched person, written only by the orchestrator.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-007, SRS-TRN-008, SRS-UX-002, SRS-RMT-018
/// ADRs: ADR-004, ADR-016, ADR-017
/// Threading: any (lock-protected; every step is a pure PeerRoute step)
/// Notes: WP-06 S8f, the twin of the Android RouteBook rule for rule, and the
/// plan's guardrail: "only the orchestrator writes route state; no adapter
/// may promote itself". One PeerRoute (S2, held to the Go reference by the
/// committed timelines) per conversation. Adapters only report events:
/// Visible Nearby on or off; a matched person reachable on a consent link
/// (peerDiscovered then sessionEstablished); their card gone from the feed
/// (localLinkLost); the relay reachable or not after a pass (relayUp /
/// relayDown). Book-wide events reach every conversation, and a conversation
/// first touched later starts from them, so the order the adapters speak in
/// never matters.
///
/// "Here now" is the route being in a local session (secure session, BLE or
/// fast local) - no timer of our own, unlike the NearbyPresence window this
/// replaces. Memory only: nothing is stored, logged or sent.

import Foundation
import LumosProtocol

/// The route toward each matched person.
public final class RouteBook: @unchecked Sendable {

    private let lock = NSLock()
    private var routes: [Data: PeerRoute] = [:]
    private var visibleNow = false
    private var relayUpNow = false

    /// The transport counts (debug builds show them; S12a).
    public let metrics = TransportMetrics()

    public init() {}

    private func routeOf(_ key: Data) -> PeerRoute {
        if let route = routes[key] { return route }
        var route = PeerRoute()
        if visibleNow { route = route.step(.visibleOn) }
        route = route.step(.matched)
        if relayUpNow { route = route.step(.relayUp) }
        return route
    }

    private func step(_ key: Data, _ event: PeerRoute.Event) {
        routes[key] = routeOf(key).step(event)
    }

    private func stepAll(_ event: PeerRoute.Event) {
        for (key, route) in routes {
            let next = route.step(event)
            if Self.local(route.state) && !Self.local(next.state) { metrics.linkLost() }
            routes[key] = next
        }
    }

    private static func local(_ state: PeerRoute.State) -> Bool {
        state == .secureSession || state == .localActive || state == .fastLocal
    }

    /// Visible Nearby turned on or off.
    public func visible(_ on: Bool) {
        lock.lock()
        defer { lock.unlock() }
        guard on != visibleNow else { return }
        visibleNow = on
        stepAll(on ? .visibleOn : .visibleOff)
    }

    /// A relay pass found the relay reachable or not.
    public func relay(up: Bool) {
        lock.lock()
        defer { lock.unlock() }
        metrics.relayRun(answered: up)
        guard up != relayUpNow else { return }
        relayUpNow = up
        stepAll(up ? .relayUp : .relayDown)
    }

    /// Their consent link is up: they were seen and the sealed session holds.
    public func linkUp(matchID: Data) {
        lock.lock()
        defer { lock.unlock() }
        let key = Data(matchID)
        let was = Self.local(routeOf(key).state)
        step(key, .peerDiscovered)
        step(key, .sessionEstablished)
        if !was && Self.local(routeOf(key).state) { metrics.linkUp() }
    }

    /// Their card left the feed: the local link is gone.
    public func linkLost(matchID: Data) {
        lock.lock()
        defer { lock.unlock() }
        let key = Data(matchID)
        let was = Self.local(routeOf(key).state)
        step(key, .localLinkLost)
        if was && !Self.local(routeOf(key).state) { metrics.linkLost() }
    }

    /// Where the conversation's route stands now.
    public func stateOf(matchID: Data) -> PeerRoute.State {
        lock.lock()
        defer { lock.unlock() }
        return routeOf(Data(matchID)).state
    }

    /// Whether they are reachable on a local link now ("Here now").
    public func here(matchID: Data) -> Bool {
        Self.local(stateOf(matchID: matchID))
    }
}

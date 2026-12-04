/// Lumos - LumosProtocol / The relay limits: forwards per neighbour and in all, per window (SRS-MSH-010, CR-014), mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-010, SRS-NFR-ENV-007, TRS-ENV-006, TRS-TRN-013, SRS-SAF-002
/// ADRs: ADR-017
/// Threading: confined (one owner; not safe for concurrent use)
/// Notes: The Go reference (protocol/transport/meshlimit.go) step for step,
/// held to it by the committed transport/mesh_limits.json. Counts are kept
/// per fixed window (floor of unix seconds / MESH_RELAY_WINDOW_SEC), per
/// neighbour (the keyed link the envelope arrived over) and in all; a higher
/// window resets every count, a clock going backwards refunds nothing. Under
/// load the limits shrink to MESH_RELAY_CONSTRAINED_PCT of themselves (never
/// below one); a paused phone forwards nothing. The neighbour table is
/// bounded by MESH_RELAY_NEIGHBOUR_TABLE: the neighbour admitted least
/// recently goes first, ties by admission order. A refusal changes nothing.
/// Deliveries are never limited: relayStep consults the limiter only for a
/// forward. A value type, so the one owner holds the one copy.

import Foundation
import LumosProtocolGenerated

/// One phone's forwarding budget, per neighbour and in all.
public struct MeshLimiter: Sendable {

    /// The neighbour identity's length in bytes.
    public static let neighbourBytes = 32

    /// The phone's state, as the platform reports it (S7/S8 wiring).
    public enum Load: String, Sendable, CaseIterable {
        /// The register's limits apply.
        case normal
        /// Low battery or heat: MESH_RELAY_CONSTRAINED_PCT of the limits apply.
        case constrained
        /// Mesh is paused: nothing is forwarded.
        case paused
    }

    /// The limiter's answer to one forward, in the order the checks run.
    public enum Outcome: String, Sendable {
        /// Counted; forward it.
        case admitted
        /// Mesh is paused on this phone.
        case refusedPaused = "refused_paused"
        /// This neighbour had its share this window.
        case refusedNeighbour = "refused_neighbour"
        /// This phone forwarded its total this window.
        case refusedTotal = "refused_total"
    }

    /// The link-side facts of one arrival the limiter needs: who handed it
    /// over and how this phone is doing. Grouped so ``relayStep(envelope:payload:nowSec:view:from:)``
    /// keeps the Go and Java steps' order within SwiftLint's parameter budget.
    public struct Arrival: Sendable {
        /// From ``neighbour(_:)``: the keyed link the envelope arrived over.
        public var neighbour: Data
        /// The phone's state.
        public var load: Load

        /// Creates an arrival.
        /// - Parameters:
        ///   - neighbour: from ``MeshLimiter/neighbour(_:)``
        ///   - load: the phone's state
        public init(neighbour: Data, load: Load) {
            self.neighbour = neighbour
            self.load = load
        }
    }

    private struct Seen: Sendable {
        var count: Int
        var tick: UInt64
    }

    private static let percent = 100  // lumoslint:allow-literal - the percentage denominator, not a register value

    private let perNeighbour: Int
    private let total: Int
    private let pct: Int
    private let table: Int
    private var window: Int64 = 0
    private var tick: UInt64 = 0
    private var totalCount = 0
    private var seen: [Data: Seen] = [:]

    /// Uses the register's values; nil when the register is outside its own bounds.
    public init?() {
        let per = LumosConstants.meshRelayPerNeighbourPerWindowDefault
        let total = LumosConstants.meshRelayTotalPerWindowDefault
        let pct = LumosConstants.meshRelayConstrainedPCTDefault
        let table = LumosConstants.meshRelayNeighbourTableDefault
        guard (LumosConstants.meshRelayPerNeighbourPerWindowMin...LumosConstants.meshRelayPerNeighbourPerWindowMax).contains(per),
            (LumosConstants.meshRelayTotalPerWindowMin...LumosConstants.meshRelayTotalPerWindowMax).contains(total),
            (LumosConstants.meshRelayConstrainedPCTMin...LumosConstants.meshRelayConstrainedPCTMax).contains(pct),
            (LumosConstants.meshRelayNeighbourTableMin...LumosConstants.meshRelayNeighbourTableMax).contains(table)
        else { return nil }
        self.init(perNeighbour: per, total: total, constrainedPct: pct, table: table)
    }

    /// Explicit limits, for tests and vectors.
    /// - Parameters:
    ///   - perNeighbour: forwards per neighbour per window
    ///   - total: forwards in all per window
    ///   - constrainedPct: the share of both under load, in percent
    ///   - table: the most neighbours remembered
    public init(perNeighbour: Int, total: Int, constrainedPct: Int, table: Int) {
        self.perNeighbour = perNeighbour
        self.total = total
        self.pct = constrainedPct
        self.table = table
    }

    /// floor(nowSec / MESH_RELAY_WINDOW_SEC); 0 before 1970.
    public static func window(_ nowSec: Int64) -> Int64 {
        nowSec < 0 ? 0 : nowSec / Int64(LumosConstants.meshRelayWindowSecDefault)
    }

    /// The neighbour key the limiter counts under, or nil when the identity is not 32 bytes.
    public static func neighbour(_ identity: Data) -> Data? {
        identity.count == neighbourBytes ? identity : nil
    }

    /// How many forwards this window has counted.
    public var totalForwarded: Int { totalCount }

    /// How many neighbours are remembered.
    public var neighbours: Int { seen.count }

    /// One neighbour's forwards this window; 0 when not remembered.
    public func count(of neighbour: Data) -> Int {
        seen[neighbour]?.count ?? 0
    }

    /// Asks whether one forward for a neighbour may go now, and counts it when
    /// it may. The checks run in a fixed order: the window, paused, the
    /// neighbour's share, the phone's total. A refusal changes nothing.
    /// - Parameters:
    ///   - neighbour: from ``neighbour(_:)``
    ///   - nowSec: this phone's clock, seconds since 1970
    ///   - load: the phone's state
    /// - Returns: the outcome
    public mutating func step(neighbour: Data, nowSec: Int64, load: Load) -> Outcome {
        let w = Self.window(nowSec)
        if w > window {
            window = w
            totalCount = 0
            seen = [:]
        }
        if load == .paused { return .refusedPaused }
        let per = load == .constrained ? constrained(perNeighbour) : perNeighbour
        let tot = load == .constrained ? constrained(total) : total
        if let s = seen[neighbour], s.count >= per { return .refusedNeighbour }
        if totalCount >= tot { return .refusedTotal }
        admit(neighbour)
        return .admitted
    }

    /// floor(limit * pct / 100), never below one.
    private func constrained(_ limit: Int) -> Int {
        max(1, limit * pct / Self.percent)
    }

    private mutating func admit(_ neighbour: Data) {
        tick += 1
        totalCount += 1
        if var s = seen[neighbour] {
            s.count += 1
            s.tick = tick
            seen[neighbour] = s
            return
        }
        if seen.count >= table {
            evictOldest()
        }
        seen[neighbour] = Seen(count: 1, tick: tick)
    }

    /// Forgets the neighbour admitted least recently (the smallest tick; ticks are unique).
    private mutating func evictOldest() {
        guard let oldest = seen.min(by: { $0.value.tick < $1.value.tick }) else { return }
        seen[oldest.key] = nil
    }

    /// Runs the ADR-017 relay rules and then, for a forward only, this phone's
    /// relay limits: a forward the limiter refuses becomes `.dropLimited` with
    /// no hops to pass on. Deliveries and every other verdict are returned as
    /// ``MeshRelay/check(envelope:payload:nowSec:view:)`` gave them, and the
    /// limiter is not asked.
    /// - Parameters:
    ///   - envelope: the outer MESH_RELAY header
    ///   - payload: the sealed original it carries
    ///   - nowSec: this phone's clock, seconds since 1970
    ///   - view: what the relay rules ask of this phone
    ///   - from: the neighbour it arrived from and the phone's state
    /// - Returns: the relay decision, `.dropLimited` when the limits refuse a forward
    public mutating func relayStep(
        envelope: FrameHeader, payload: Data, nowSec: Int64, view: MeshRelay.View, from: Arrival
    ) -> MeshRelay.Decision {
        let d = MeshRelay.check(envelope: envelope, payload: payload, nowSec: nowSec, view: view)
        guard d.verdict == .forward else { return d }
        if step(neighbour: from.neighbour, nowSec: nowSec, load: from.load) != .admitted {
            return MeshRelay.Decision(verdict: .dropLimited, forwardHops: 0)
        }
        return d
    }
}

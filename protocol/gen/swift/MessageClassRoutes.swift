/// Lumos - protocol/gen/swift / Generated per-class route, mesh and queue rules.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-CONST-001, TRS-CONST-002, TRS-CONST-005, TRS-REP-002
/// ADRs: ADR-002, ADR-004
/// Threading: any
/// GENERATED - DO NOT EDIT. Generator: tools/constantsgen
/// Source register: protocol/constants/lumos_constants.json
/// Baseline: TRS v1.1 Sec. 23 / EDP v1.0 Sec. 4 (ADR-004)
/// constants_hash: sha256:e293aef55664b9aebf43b37121e2e9d328bf5081fcb644926b319276a4d34c77

/// Every message class's CR-013 routing rule, generated from the constants register.
public enum MessageClassRoutes {

    /// Where a class may travel.
    public enum Route: String, Sendable {
        case control
        case local
        case relay
    }

    /// What happens to a class's frame when no path exists.
    public enum Queue: String, Sendable {
        case dropped = "none"
        case outbox = "outbox"
        case localOutbox = "local_outbox"
    }

    /// One message class's routing rule.
    /// route is control (this link only, never forwarded), local (nearby paths only) or relay
    /// (may also use the internet relay); mesh says whether a mesh relay may carry it (ADR-017);
    /// queue is what happens with no path: outbox (persisted, any eligible path later),
    /// local_outbox (persisted, nearby paths only) or none (dropped).
    public struct Rule: Sendable, Equatable {
        /// Where it may travel.
        public let route: Route
        /// Whether a mesh relay may carry it.
        public let mesh: Bool
        /// What happens with no path.
        public let queue: Queue
    }

    /// The rule for every class this protocol version defines.
    public static let rules: [MessageClass: Rule] = [
        .hello: Rule(route: .control, mesh: false, queue: .dropped),
        .helloAck: Rule(route: .control, mesh: false, queue: .dropped),
        .interestRequest: Rule(route: .local, mesh: false, queue: .dropped),
        .interestResponse: Rule(route: .local, mesh: false, queue: .dropped),
        .profilePreview: Rule(route: .local, mesh: false, queue: .dropped),
        .profileFull: Rule(route: .local, mesh: false, queue: .localOutbox),
        .relayRoute: Rule(route: .local, mesh: false, queue: .localOutbox),
        .qrRendezvous: Rule(route: .control, mesh: false, queue: .dropped),
        .textMessage: Rule(route: .relay, mesh: true, queue: .outbox),
        .deliveryReceipt: Rule(route: .relay, mesh: true, queue: .outbox),
        .readReceipt: Rule(route: .relay, mesh: true, queue: .outbox),
        .typing: Rule(route: .local, mesh: false, queue: .dropped),
        .objectMeta: Rule(route: .local, mesh: true, queue: .localOutbox),
        .objectChunk: Rule(route: .local, mesh: true, queue: .localOutbox),
        .objectAck: Rule(route: .local, mesh: true, queue: .localOutbox),
        .objectCancel: Rule(route: .local, mesh: true, queue: .localOutbox),
        .voiceMeta: Rule(route: .local, mesh: true, queue: .localOutbox),
        .meshRelay: Rule(route: .control, mesh: false, queue: .dropped),
        .storeForward: Rule(route: .control, mesh: false, queue: .dropped),
        .venuePackageHint: Rule(route: .local, mesh: false, queue: .dropped),
        .venueRoomEvent: Rule(route: .local, mesh: false, queue: .dropped),
        .voucherToken: Rule(route: .local, mesh: false, queue: .dropped),
        .heartbeat: Rule(route: .control, mesh: false, queue: .dropped),
        .error: Rule(route: .control, mesh: false, queue: .dropped),
    ]
}

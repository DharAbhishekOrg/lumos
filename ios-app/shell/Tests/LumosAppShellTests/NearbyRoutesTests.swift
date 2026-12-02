/// Lumos - ios-app/shell / Tests: the RELAY_ROUTE swap through two real consent desks, then chat over the relay.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-RMT-001, SRS-RMT-016, SRS-MAT-005, SRS-MAT-006, SRS-TRN-010, TRS-TST-001
/// ADRs: ADR-002, ADR-016
/// Threading: test-only
/// Notes: The Android NearbyRoutesTest, scene for scene. A ConsentDesk over a
/// real interest ledger, NearbyRoutes over a real RelayDevice's route
/// exchange, and a stand-in consent link that behaves as the discovery engine
/// does: one item per person at a time (a second is reported unreachable at
/// once), an item written only when pumped, unreachable while the person is
/// away.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest
@testable import LumosAppShell

final class NearbyRoutesTests: XCTestCase {

    private static let now: Int64 = 1_755_561_600_000
    private static let route = MessageClass.relayRoute.rawValue

    private let clock = TestClock(1_700_000_000_000)
    private lazy var relay = FakeRelay(clock: clock)

    /// One phone: relay device, ledger, desk, route coordinator and its consent link.
    private final class Phone {
        let me: String
        let device: RelayDevice
        var desk: ConsentDesk!
        var written: [UInt8] = []
        weak var other: Phone?
        var waiting: (UInt8, Data)?
        var away = false

        init(seed: UInt8, clock: TestClock, relay: FakeRelay) throws {
            me = String(repeating: String(format: "%02x", seed), count: 16)
            device = try RelayDevice(clock: clock, transport: relay)
            let preview = PreviewBlob.encode(
                LocalProfile.empty.with(.alias, .stated("P\(seed)")),
                policy: ProfileFieldPolicy.privateByDefault.with(.alias, .requester)
            ).blob
            let ledger = InterestLedger(
                store: device.store, budget: PersistedBudget(store: device.store),
                ownPeerID: Data(repeating: seed, count: 16))
            desk = ConsentDesk(
                ledger: ledger, ownPreview: { preview },
                courier: { [unowned self] to, messageClass, _, payload in self.carry(to, messageClass, payload) },
                changed: {})
            let device = self.device
            desk.attachRoutes(
                NearbyRoutes(
                    runtimeQueue: { $0() }, deskQueue: { $0() }, exchange: { device.exchange },
                    sender: { [unowned self] key, route in self.desk.sendRoute(peerKey: key, route: route) }))
        }

        /// The engine's sendConsent: one item per person, refused at once when busy or away.
        private func carry(_ to: String, _ messageClass: UInt8, _ payload: Data) -> Bool {
            if away || waiting != nil {
                desk.unreachable(peerKey: to, messageClass: messageClass)
                return true
            }
            waiting = (messageClass, payload)
            return true
        }

        /// The engine writes the waiting item to the other phone.
        func pump() -> Bool {
            guard let (cls, payload) = waiting, let other else { return false }
            waiting = nil
            written.append(cls)
            other.desk.received(peerKey: me, messageClass: cls, payload: payload, nowMillis: NearbyRoutesTests.now)
            desk.delivered(peerKey: other.me, messageClass: cls)
            return true
        }

        var routesWritten: Int { written.filter { $0 == NearbyRoutesTests.route }.count }
    }

    private var phones: [Phone] = []

    private func pair() throws -> (Phone, Phone) {
        let asha = try Phone(seed: 0x11, clock: clock, relay: relay)
        let ravi = try Phone(seed: 0x22, clock: clock, relay: relay)
        asha.other = ravi
        ravi.other = asha
        phones = [asha, ravi]
        return (asha, ravi)
    }

    private func pumpAll(_ a: Phone, _ b: Phone) {
        var moved = true
        while moved {
            let x = a.pump()
            let y = b.pump()
            moved = x || y
        }
    }

    private func register(_ phones: Phone...) throws {
        for p in phones { _ = try p.device.sync.run() }
    }

    private func matched(_ a: Phone, _ b: Phone) throws -> Data {
        a.desk.interested(peerKey: b.me, nowMillis: Self.now)
        pumpAll(a, b)
        b.desk.interested(peerKey: a.me, nowMillis: Self.now + 1)
        let moment = try XCTUnwrap(b.desk.snapshot.moment, "the accept makes the match")
        return try RelayHex.decode(moment.matchIDHex, count: 16)
    }

    func testTheRoutesCrossAfterTheMatchAndTheyChatOverTheRelayAlone() throws {
        let (asha, ravi) = try pair()
        try register(asha, ravi)
        let matchID = try matched(asha, ravi)
        XCTAssertEqual(ravi.routesWritten, 0, "his accept is still waiting, so his first offer was refused as busy")
        pumpAll(asha, ravi)
        XCTAssertEqual(asha.routesWritten, 1, "Asha offers her route once she hears the accept")
        XCTAssertEqual(ravi.routesWritten, 1, "Ravi offers his once the link is free")

        asha.desk.seen(peerKey: ravi.me)
        ravi.desk.seen(peerKey: asha.me)
        pumpAll(asha, ravi)
        XCTAssertEqual(asha.routesWritten, 1, "a delivered route is not sent again")
        XCTAssertEqual(ravi.routesWritten, 1)

        try asha.device.chat.acceptConversation(matchID: matchID, peerIdentityEd: ravi.device.edPub)
        try ravi.device.chat.acceptConversation(matchID: matchID, peerIdentityEd: asha.device.edPub)
        try register(asha, ravi)
        XCTAssertTrue(try asha.device.sessions.start(matchID: matchID, peerIdentityEd: ravi.device.edPub))
        try asha.device.chat.send(
            matchID: matchID,
            event: try RemoteText.TextEvent(kind: .text, target: nil, body: Data("Made it home".utf8)))
        XCTAssertEqual(try asha.device.sync.run().sent, 1, "the relay took it: Asha holds Ravi's route")
        XCTAssertEqual(try ravi.device.sync.run().shown, 1, "Ravi sees it: the route crossed both ways")
    }

    func testARouteThatCouldNotBeDeliveredIsOfferedAgainWhenThePersonIsBack() throws {
        let (asha, ravi) = try pair()
        try register(asha, ravi)
        _ = try matched(asha, ravi)
        pumpAll(asha, ravi)
        XCTAssertEqual(ravi.routesWritten, 1)

        try ravi.device.account.forget()
        try register(ravi)
        ravi.away = true
        ravi.desk.seen(peerKey: asha.me)
        XCTAssertEqual(ravi.routesWritten, 1, "nothing can be written while she is away")

        ravi.away = false
        ravi.desk.seen(peerKey: asha.me)
        pumpAll(asha, ravi)
        XCTAssertEqual(ravi.routesWritten, 2, "the changed route goes when she is back")
    }

    func testNoRouteIsOfferedBeforeThisPhoneIsRegisteredThenItIs() throws {
        let (asha, ravi) = try pair()
        _ = try matched(asha, ravi)
        pumpAll(asha, ravi)
        XCTAssertEqual(asha.routesWritten + ravi.routesWritten, 0, "no registration yet, so no route to offer")

        try register(asha, ravi)
        asha.desk.seen(peerKey: ravi.me)
        ravi.desk.seen(peerKey: asha.me)
        pumpAll(asha, ravi)
        XCTAssertEqual(asha.routesWritten, 1)
        XCTAssertEqual(ravi.routesWritten, 1)
    }

    func testAnUnmatchedPersonOnACardIsNeverOfferedARoute() throws {
        let (asha, ravi) = try pair()
        try register(asha, ravi)
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        pumpAll(asha, ravi)
        asha.desk.seen(peerKey: ravi.me)
        ravi.desk.seen(peerKey: asha.me)
        pumpAll(asha, ravi)
        XCTAssertEqual(asha.routesWritten + ravi.routesWritten, 0, "a request is not a match (SRS-MAT-006)")
    }
}

/// Lumos - ios-app/shell / Tests: chat between matched phones over the nearby consent link, beside the relay.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-004, SRS-TRN-005, SRS-TRN-006, SRS-TRN-007, TRS-TRN-010, SRS-MAT-006, TRS-TST-001
/// ADRs: ADR-004, ADR-016
/// Threading: test-only
/// Notes: The Android NearbyChatTest, scene for scene. Two phones as the app
/// composes them: a ConsentDesk with NearbyRoutes and NearbyChat attached,
/// over a real RelayDevice (chat store, sessions, relay client against the
/// fake relay). The stand-in consent link behaves as the discovery engine
/// does: one item per person at a time, an item written only when pumped,
/// unreachable while the person is away, and it carries the message id in
/// the sealed header. The relay is used for what still needs it -
/// registration and the first session's prekeys - and then the scenes check
/// that text and its receipts cross nearby without a relay pass, that one
/// message over both paths shows once, that a person out of range leaves it
/// for the relay, and that a failing link is not hammered.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest
@testable import LumosAppShell

final class NearbyChatTests: XCTestCase {

    private static let now: Int64 = 1_755_561_600_000
    private static let text = MessageClass.textMessage.rawValue
    /// Sightings spaced wider than any backoff before the breaker opens (2 s).
    private static let betweenSightingsMS: Int64 = 2_000

    private let clock = TestClock(1_700_000_000_000)
    private lazy var relay = FakeRelay(clock: clock)
    private var phones: [Phone] = []

    private struct Item {
        let messageClass: UInt8
        let messageID: Data
        let payload: Data
    }

    /// One phone as the app composes it, with its stand-in consent link.
    private final class Phone {
        let me: String
        let device: RelayDevice
        var desk: ConsentDesk!
        let routes = RouteBook()
        var written: [UInt8] = []
        var attempts = 0
        weak var other: Phone?
        var waiting: Item?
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
                courier: { [unowned self] to, cls, id, payload in self.carry(to, cls, id, payload) },
                changed: {})
            let device = self.device
            let routes = self.routes
            desk.attachRoutes(
                NearbyRoutes(
                    runtimeQueue: { $0() }, deskQueue: { $0() }, exchange: { device.exchange },
                    sender: { [unowned self] key, route in self.desk.sendRoute(peerKey: key, route: route) }))
            desk.attachChat(
                NearbyChat(
                    runtimeQueue: { $0() }, deskQueue: { $0() }, chat: { device.chat }, clock: { clock.now() },
                    draws: { 0 },
                    sender: { [unowned self] key, cls, id, envelope in
                        self.desk.sendChat(peerKey: key, messageClass: cls, messageID: id, envelope: envelope)
                    }, routes: routes))
        }

        /// The engine's sendConsent: one item per person, refused at once when busy or away.
        private func carry(_ to: String, _ cls: UInt8, _ id: Data, _ payload: Data) -> Bool {
            attempts += 1
            if away || waiting != nil {
                desk.unreachable(peerKey: to, messageClass: cls)
                return true
            }
            waiting = Item(messageClass: cls, messageID: id, payload: payload)
            return true
        }

        /// The engine writes the waiting item to the other phone.
        func pump() -> Bool {
            guard let item = waiting, let other else { return false }
            waiting = nil
            written.append(item.messageClass)
            // As discovery does: the frame's authenticated HELLO names the sender's identity key.
            other.desk.identified(peerKey: me, ed25519Public: device.edPub)
            other.desk.received(
                peerKey: me, messageClass: item.messageClass, messageID: item.messageID, payload: item.payload,
                nowMillis: NearbyChatTests.now)
            desk.delivered(peerKey: other.me, messageClass: item.messageClass)
            return true
        }

        func written(_ cls: UInt8) -> Int { written.filter { $0 == cls }.count }

        func messages(_ matchID: Data) throws -> [ChatRecords.Message] {
            try device.chat.messages(matchID: matchID)
        }
    }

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

    private func seeEachOther(_ a: Phone, _ b: Phone) {
        a.desk.seen(peerKey: b.me)
        b.desk.seen(peerKey: a.me)
        pumpAll(a, b)
    }

    /// Match, swap routes, and start the session (the relay is needed once, for prekeys).
    private func conversation(_ asha: Phone, _ ravi: Phone) throws -> Data {
        _ = try asha.device.sync.run()
        _ = try ravi.device.sync.run()
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        pumpAll(asha, ravi)
        ravi.desk.interested(peerKey: asha.me, nowMillis: Self.now + 1)
        pumpAll(asha, ravi)
        let moment = try XCTUnwrap(ravi.desk.snapshot.moment, "the accept makes the match")
        let matchID = try RelayHex.decode(moment.matchIDHex, count: 16)
        // The match itself pins each conversation to the other's identity key
        // (found 2027-01-02: nothing did, so Matches stayed empty after a match).
        XCTAssertEqual(try asha.device.chat.peerIdentity(matchID: matchID), ravi.device.edPub)
        XCTAssertEqual(try ravi.device.chat.peerIdentity(matchID: matchID), asha.device.edPub)
        _ = try asha.device.sync.run()
        _ = try ravi.device.sync.run()
        XCTAssertTrue(try asha.device.sessions.start(matchID: matchID, peerIdentityEd: ravi.device.edPub))
        return matchID
    }

    private func say(_ p: Phone, _ matchID: Data, _ text: String) throws {
        _ = try p.device.chat.send(
            matchID: matchID, event: try RemoteText.TextEvent(kind: .text, target: nil, body: Data(text.utf8)))
    }

    func testTextAndItsReceiptCrossNearbyWithNoRelayPass() throws {
        let (asha, ravi) = try pair()
        let matchID = try conversation(asha, ravi)

        try say(asha, matchID, "Coffee at the counter?")
        seeEachOther(asha, ravi)

        XCTAssertEqual(asha.written(Self.text), 1, "the text went over the consent link")
        XCTAssertEqual(try ravi.messages(matchID).count, 1, "Ravi sees it with no relay pass")
        XCTAssertEqual(String(bytes: try ravi.messages(matchID)[0].body, encoding: .utf8), "Coffee at the counter?")
        XCTAssertTrue(
            try asha.device.chat.pendingOutbox().isEmpty, "delivered nearby, so accepted: nothing left for the relay")

        XCTAssertTrue(asha.routes.here(matchID: matchID), "the conversation can say Here now")
        seeEachOther(asha, ravi)
        XCTAssertEqual(
            try asha.messages(matchID)[0].state, .delivered, "Ravi's delivery receipt came back over the link too")
    }

    func testHereNowIsTheOrchestratorsRouteAndEndsWhenTheCardGoesOrVisibleNearbyGoesOff() throws {  // SRS-TRN-008
        let (asha, ravi) = try pair()
        let matchID = try conversation(asha, ravi)
        XCTAssertTrue(asha.routes.here(matchID: matchID), "the match itself showed them reachable on the link")
        XCTAssertEqual(asha.routes.stateOf(matchID: matchID), .localActive)
        asha.desk.present([ravi.me])
        XCTAssertTrue(asha.routes.here(matchID: matchID), "still on a card: still here")
        asha.desk.present([])
        XCTAssertFalse(asha.routes.here(matchID: matchID), "their card left the feed: the link is gone")
        asha.desk.seen(peerKey: ravi.me)
        XCTAssertTrue(asha.routes.here(matchID: matchID), "seen again: here again")
        asha.desk.clear()
        XCTAssertFalse(asha.routes.here(matchID: matchID), "Visible Nearby off: nobody is near")
        XCTAssertFalse(asha.routes.here(matchID: Data(count: matchID.count)), "another conversation was never seen")
    }

    func testOneMessageOverBothPathsShowsOnce() throws {
        let (asha, ravi) = try pair()
        let matchID = try conversation(asha, ravi)

        try say(asha, matchID, "Here")
        asha.desk.seen(peerKey: ravi.me)  // in flight on the link, not yet written
        XCTAssertEqual(try asha.device.sync.run().sent, 1, "the relay pass sends the same message too")
        pumpAll(asha, ravi)
        XCTAssertEqual(try ravi.messages(matchID).count, 1)
        XCTAssertEqual(try ravi.device.sync.run().shown, 0, "the relay copy is the same message: not shown again")
        XCTAssertEqual(try ravi.messages(matchID).count, 1)
    }

    func testAPersonOutOfRangeLeavesTheMessageForTheRelay() throws {
        let (asha, ravi) = try pair()
        let matchID = try conversation(asha, ravi)

        asha.away = true
        try say(asha, matchID, "Are you still here?")
        asha.desk.seen(peerKey: ravi.me)
        XCTAssertEqual(asha.written(Self.text), 0)
        XCTAssertEqual(try asha.device.chat.pendingOutbox().count, 1, "not lost: still waiting")
        XCTAssertEqual(try asha.device.sync.run().sent, 1, "the relay carries it")
        XCTAssertEqual(try ravi.device.sync.run().shown, 1)
    }

    func testAFailingLinkIsNotHammeredAndIsTriedAgainLater() throws {
        let (asha, ravi) = try pair()
        let matchID = try conversation(asha, ravi)

        asha.away = true
        try say(asha, matchID, "Hello?")
        let before = asha.attempts
        asha.desk.seen(peerKey: ravi.me)
        XCTAssertEqual(asha.attempts - before, 1)
        asha.desk.seen(peerKey: ravi.me)
        XCTAssertEqual(asha.attempts - before, 1, "a sighting within the jittered backoff sends nothing")
        for _ in 0..<10 {
            clock.advance(Self.betweenSightingsMS)
            asha.desk.seen(peerKey: ravi.me)
        }
        XCTAssertEqual(
            asha.attempts - before, LumosConstants.circuitBreakerOpenAfterFails,
            "three failures open the link's breaker; the later sightings send nothing")

        asha.away = false
        clock.advance(Int64(LumosConstants.circuitBreakerHalfOpenAfterSec) * 1000)
        asha.desk.seen(peerKey: ravi.me)  // the probe slot is taken; the 4th attempt's backoff still applies
        clock.advance(Self.betweenSightingsMS * 2)
        asha.desk.seen(peerKey: ravi.me)
        pumpAll(asha, ravi)
        XCTAssertEqual(try ravi.messages(matchID).count, 1, "after the breaker's window one probe goes, and lands")
    }
}

/// Lumos - LumosAppShellTests / Two phones' consent desks, from Interested to the match moment.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-008, SRS-NBY-009
/// ADRs: ADR-002, ADR-016
/// Threading: test-only
/// Notes: The Swift twin of the Android ConsentDeskTest, scenario for
/// scenario. Two desks over two sealed stores and two real ledgers; the
/// courier stands in for the consent link and records what crossed.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest
@testable import LumosAppShell

final class ConsentDeskTests: XCTestCase {

    private static let now: Int64 = 1_755_561_600_000

    private static func key(_ seed: UInt8) -> String {
        String(repeating: String(format: "%02x", seed), count: 16)
    }

    /// One phone: a store, a ledger, a desk, and what it sent.
    private final class Phone {
        let me: String
        var desk: ConsentDesk!
        var sentClasses: [UInt8] = []
        weak var other: Phone?
        var reachable = true

        init(seed: UInt8, name: String, bio: ProfileFieldPolicy.Audience) throws {
            me = ConsentDeskTests.key(seed)
            let store = try TestStores.openInMemory()
            let profile = LocalProfile.empty
                .with(.alias, .stated(name))
                .with(.ageBand, .stated("25–34"))
                .with(.bio, .stated("Here for the jazz"))
            let policy = ProfileFieldPolicy.privateByDefault
                .with(.alias, .requester)
                .with(.ageBand, .requester)
                .with(.bio, bio)
            let preview = PreviewBlob.encode(profile, policy: policy).blob
            let ledger = InterestLedger(
                store: store, budget: PersistedBudget(store: store),
                ownPeerID: Data(repeating: seed, count: 16))
            desk = ConsentDesk(
                ledger: ledger, ownPreview: { preview },
                courier: { [unowned self] to, messageClass, _, payload in
                    self.carry(to, messageClass, payload)
                }, changed: {})
        }

        private func carry(_ to: String, _ messageClass: UInt8, _ payload: Data) -> Bool {
            guard reachable, let other else { return false }
            sentClasses.append(messageClass)
            other.desk.received(peerKey: me, messageClass: messageClass, payload: payload, nowMillis: ConsentDeskTests.now)
            desk.delivered(peerKey: to, messageClass: messageClass)
            return true
        }
    }

    private var phones: [Phone] = []

    private func pair() throws -> (asha: Phone, ravi: Phone) {
        let asha = try Phone(seed: 0x11, name: "Asha", bio: .match)
        let ravi = try Phone(seed: 0x22, name: "Ravi", bio: .requester)
        asha.other = ravi
        ravi.other = asha
        phones = [asha, ravi]
        return (asha, ravi)
    }

    func testARequestCarriesOnlyWhatTheAskerShowsAndBothYesesMakeOneMoment() throws {
        let (asha, ravi) = try pair()
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        XCTAssertEqual(asha.sentClasses, [MessageClass.interestRequest.rawValue], "one request")
        XCTAssertEqual(asha.desk.snapshot.sent[ravi.me], .delivered)

        let waiting = ravi.desk.snapshot.incoming
        XCTAssertEqual(waiting.count, 1)
        XCTAssertEqual(waiting.first?.fields[.alias], "Asha")
        XCTAssertEqual(waiting.first?.fields[.ageBand], "25–34")
        XCTAssertNil(waiting.first?.fields[.bio], "her bio is for matches only, so it never crossed (SRS-MAT-002)")

        ravi.desk.interested(peerKey: asha.me, nowMillis: Self.now + 1)
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty)
        let his = try XCTUnwrap(ravi.desk.snapshot.moment)
        let hers = try XCTUnwrap(asha.desk.snapshot.moment)
        XCTAssertEqual(his.matchIDHex, hers.matchIDHex, "one match, one identifier")
        XCTAssertEqual(his.token, hers.token, "both screens show the same token")
        XCTAssertEqual(his.name, "Asha")
        XCTAssertEqual(his.tokenEmoji, hers.tokenEmoji)
        XCTAssertEqual(his.tokenColor, hers.tokenColor)
        XCTAssertTrue(asha.desk.snapshot.sent.isEmpty, "a match is not a pending request")
        asha.desk.momentShown()
        XCTAssertNil(asha.desk.snapshot.moment)
    }

    func testNotNowSendsNothingAndTheAskerSeesNoDifference() throws {
        let (asha, ravi) = try pair()
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        ravi.desk.notNow(peerKey: asha.me, nowMillis: Self.now + 1)
        XCTAssertTrue(ravi.sentClasses.isEmpty, "a decline transmits nothing (SRS-MAT-004)")
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty)
        XCTAssertEqual(asha.desk.snapshot.sent[ravi.me], .delivered, "Asha's screen is exactly as before")
        XCTAssertNil(asha.desk.snapshot.moment)
    }

    func testSomeoneWhoLeftIsUnreachableAndTheLimitIsCheckedFirst() throws {
        let (asha, ravi) = try pair()
        asha.reachable = false
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        XCTAssertEqual(asha.desk.snapshot.sent[ravi.me], .unreachable)
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty)

        asha.reachable = true
        let sink = try Phone(seed: 0x7F, name: "Sink", bio: .match)
        phones.append(sink)
        asha.other = sink
        for i in 0..<LumosConstants.interestRateLimitPerHourDefault {
            asha.desk.interested(peerKey: Self.key(UInt8(0x40 + i)), nowMillis: Self.now + 10)
        }
        let before = asha.sentClasses.count
        asha.desk.interested(peerKey: Self.key(0x7E), nowMillis: Self.now + 11)
        XCTAssertEqual(asha.desk.snapshot.sent[Self.key(0x7E)], .limited)
        XCTAssertEqual(asha.sentClasses.count, before, "a limited request sends nothing")
    }

    func testARequestStaysWhileTheAskerIsStillOnACardAndAgesOutFromWhenTheyLeft() throws {
        // The two-person journey's finding (2027-01-01): measured from receipt, a
        // request vanished after 90 s with the asker right there.
        let (asha, ravi) = try pair()
        let bound = Int64(LumosConstants.presenceAgeoutSecDefault) * 1000
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        ravi.desk.ageOut(nowMillis: Self.now + bound + 1, onCards: [asha.me])
        XCTAssertEqual(ravi.desk.snapshot.incoming.count, 1, "she is still on a card: still there")
        ravi.desk.ageOut(nowMillis: Self.now + 3 * bound, onCards: [asha.me])
        XCTAssertEqual(ravi.desk.snapshot.incoming.count, 1, "however long the answer takes")
        ravi.desk.ageOut(nowMillis: Self.now + 4 * bound, onCards: [])
        XCTAssertEqual(ravi.desk.snapshot.incoming.count, 1, "her card went only just now")
        ravi.desk.ageOut(nowMillis: Self.now + 5 * bound + 1, onCards: [])
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty, "gone for the bound: she has left")
    }

    func testARequestAndAMatchMomentOutlastARadioPauseAndGoOnlyWithVisibleNearby() throws {
        // The two-person journey's finding (2027-01-01): a pause of the radio (the app
        // off screen for a moment) threw away the request she had sent.
        let (asha, ravi) = try pair()
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        ravi.desk.radioStopped()
        XCTAssertEqual(ravi.desk.snapshot.incoming.count, 1, "still waiting for his answer")
        ravi.desk.interested(peerKey: asha.me, nowMillis: Self.now + 1)
        XCTAssertNotNil(ravi.desk.snapshot.moment, "his yes after the pause still matches")
        XCTAssertNotNil(asha.desk.snapshot.moment)
        ravi.desk.radioStopped()
        XCTAssertNotNil(ravi.desk.snapshot.moment, "the moment still shows after a pause")
        ravi.desk.clear()
        XCTAssertNil(ravi.desk.snapshot.moment, "Visible Nearby off: all of it goes")
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty)
    }

    func testWaitingRequestsAgeOutAndVisibleNearbyOffForgetsEverything() throws {
        let (asha, ravi) = try pair()
        asha.desk.interested(peerKey: ravi.me, nowMillis: Self.now)
        let bound = Int64(LumosConstants.presenceAgeoutSecDefault) * 1000
        ravi.desk.ageOut(nowMillis: Self.now + bound)
        XCTAssertEqual(ravi.desk.snapshot.incoming.count, 1, "still inside the bound")
        ravi.desk.ageOut(nowMillis: Self.now + bound + 1)
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty, "they have left")

        asha.desk.clear()
        XCTAssertTrue(asha.desk.snapshot.sent.isEmpty, "nothing about anyone stays in memory")
    }

    func testAGarbledPreviewNeverReachesTheScreen() throws {
        let (_, ravi) = try pair()
        ravi.desk.received(
            peerKey: Self.key(0x33), messageClass: MessageClass.interestRequest.rawValue,
            payload: Data([9, 9, 9]), nowMillis: Self.now)
        XCTAssertTrue(ravi.desk.snapshot.incoming.isEmpty)
    }

    func testARequestReadsNameAndAgeFirstThenLabelledFields() {
        let lines = ConsentDesk.previewLines([.pronouns: "she/her", .alias: "Asha", .ageBand: "25–34"])
        XCTAssertEqual(lines, ["Asha, 25–34", "\(ProfileEditor.label(.pronouns)): she/her"])
    }
}

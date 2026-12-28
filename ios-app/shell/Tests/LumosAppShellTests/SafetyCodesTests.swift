/// Lumos - ios-app/shell / Safety codes through two real chat stores, and the Verified mark.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
/// ADRs: ADR-005, ADR-019
/// Threading: test
/// Notes: WP-06 S11d2b, the twin of Android's SafetyCodesTest. Alice and Bob
/// each pin the other as a match does; Alice shows a code and Bob scans it. A
/// match marks only Bob's chat Verified; a code from someone else, a changed
/// code, an expired code or another QR does not. Re-pinning another identity
/// clears the mark; re-pinning the same one keeps it; a record stored before
/// the mark existed reads as not verified.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

final class SafetyCodesTests: XCTestCase {

    private let t0: Int64 = 1_766_000_000_000
    private let match = Data(repeating: 0x4D, count: 16)
    private var now: Int64 = 0

    override func setUp() {
        super.setUp()
        now = t0
    }

    private func pinnedPair() throws -> (ChatDevice, ChatDevice) {
        let clock = TestClock(t0)
        let alice = try ChatDevice(ChatKeys(), clock: clock)
        let bob = try ChatDevice(ChatKeys(), clock: clock)
        try alice.chat.acceptConversation(matchID: match, peerIdentityEd: bob.keys.edPub)
        try bob.chat.acceptConversation(matchID: match, peerIdentityEd: alice.keys.edPub)
        return (alice, bob)
    }

    private func codes(_ d: ChatDevice) -> SafetyCodes {
        SafetyCodes(chat: d.chat, clock: { [unowned self] in now })
    }

    func testACodeShownByOneScansAsAMatchOnTheOtherAndMarksOnlyThatChatVerified() throws {
        let (alice, bob) = try pinnedPair()
        let shown = try XCTUnwrap(try codes(alice).show(matchID: match))
        XCTAssertEqual(shown.payload.count, SafetyCode.payloadLen)
        XCTAssertEqual(shown.expiresAtMillis, t0 + Int64(LumosConstants.qrBootstrapTtlSecDefault) * 1000)
        XCTAssertFalse(try bob.chat.verified(matchID: match))
        XCTAssertEqual(try codes(bob).scan(matchID: match, payload: shown.payload), .match)
        XCTAssertTrue(try bob.chat.verified(matchID: match), "the scanning phone's chat is Verified")
        XCTAssertFalse(try alice.chat.verified(matchID: match), "the showing phone verifies by scanning back")
        XCTAssertEqual(try bob.chat.peerIdentity(matchID: match), alice.keys.edPub)
    }

    func testAFreshNonceMakesEveryCodeDifferent() throws {
        let (alice, _) = try pinnedPair()
        XCTAssertNotEqual(
            try codes(alice).show(matchID: match)?.payload, try codes(alice).show(matchID: match)?.payload)
    }

    func testSomeoneInBetweenAChangedCodeAnExpiredCodeOrAnotherQrNeverVerify() throws {
        let (alice, bob) = try pinnedPair()
        let mallory = try ChatDevice(ChatKeys(), clock: TestClock(t0))
        try mallory.chat.acceptConversation(matchID: match, peerIdentityEd: bob.keys.edPub)
        let fromMallory = try XCTUnwrap(try codes(mallory).show(matchID: match)).payload
        XCTAssertEqual(try codes(bob).scan(matchID: match, payload: fromMallory), .mismatch)

        var changed = try XCTUnwrap(try codes(alice).show(matchID: match)).payload
        changed[changed.startIndex + 2] ^= 1
        XCTAssertEqual(try codes(bob).scan(matchID: match, payload: changed), .mismatch)

        let old = try XCTUnwrap(try codes(alice).show(matchID: match)).payload
        now += Int64(LumosConstants.qrBootstrapTtlSecDefault + LumosConstants.meshClockSkewSecDefault + 1) * 1000
        XCTAssertEqual(try codes(bob).scan(matchID: match, payload: old), .expired)

        XCTAssertEqual(try codes(bob).scan(matchID: match, payload: Data("https://example.com".utf8)), .notASafetyCode)
        XCTAssertEqual(try codes(bob).scan(matchID: Data(repeating: 1, count: 16), payload: old), .noConversation)
        XCTAssertFalse(try bob.chat.verified(matchID: match))
        XCTAssertNil(try codes(bob).show(matchID: Data(repeating: 1, count: 16)))
    }

    func testReAcceptingTheSameIdentityKeepsTheMarkAndAnotherIdentityClearsIt() throws {
        let (alice, bob) = try pinnedPair()
        XCTAssertTrue(try bob.chat.markVerified(matchID: match))
        try bob.chat.acceptConversation(matchID: match, peerIdentityEd: alice.keys.edPub)
        XCTAssertTrue(try bob.chat.verified(matchID: match), "same identity, mark kept")
        try bob.chat.acceptConversation(matchID: match, peerIdentityEd: Data(repeating: 0x77, count: 32))
        XCTAssertFalse(try bob.chat.verified(matchID: match), "another identity, mark cleared")
        XCTAssertFalse(try bob.chat.markVerified(matchID: Data(repeating: 1, count: 16)))
    }

    func testARecordStoredBeforeTheMarkReadsAsNotVerifiedAndAVerifiedOneRoundTrips() throws {
        let before = ChatRecords.Conversation(matchID: match, peerIdentityEd: Data(repeating: 0x22, count: 32))
        XCTAssertFalse(try ChatRecords.Conversation.decode(before.encoded).verified)
        let verified = before.asVerified.encoded
        XCTAssertEqual(verified.count, before.encoded.count + 1, "one trailing byte, only when set")
        XCTAssertTrue(try ChatRecords.Conversation.decode(verified).verified)
        var bad = verified
        bad[bad.index(before: bad.endIndex)] = 2
        XCTAssertThrowsError(try ChatRecords.Conversation.decode(bad))
    }
}

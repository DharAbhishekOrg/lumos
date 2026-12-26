/// Lumos - ios-app/shell / The safety number through the real chat store, on both people's phones.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014
/// ADRs: ADR-005
/// Threading: test
/// Notes: WP-06 S11d1 follow-up, the twin of Android's
/// ChatStoreTest.bothPeoplesPhonesShowTheSameSafetyNumber. Two real stores,
/// each pinning the other's identity as a match does, derive the same number;
/// a conversation the phone never accepted has none.

import Foundation
import LumosProtocol
import XCTest

@testable import LumosAppShell

final class SafetyNumberStoreTests: XCTestCase {

    private let match = Data(repeating: 0x4D, count: 16)

    func testBothPeoplesPhonesShowTheSameSafetyNumber() throws {
        let clock = TestClock(1_766_000_000_000)
        let alice = try ChatDevice(ChatKeys(), clock: clock)
        let bob = try ChatDevice(ChatKeys(), clock: clock)
        try alice.chat.acceptConversation(matchID: match, peerIdentityEd: bob.keys.edPub)
        try bob.chat.acceptConversation(matchID: match, peerIdentityEd: alice.keys.edPub)

        let onAlice = try XCTUnwrap(try alice.chat.safetyNumber(matchID: match))
        let onBob = try XCTUnwrap(try bob.chat.safetyNumber(matchID: match))
        XCTAssertEqual(onAlice, onBob, "the same number on both phones")
        XCTAssertEqual(onAlice, SafetyNumber.derive(alice.keys.edPub, bob.keys.edPub))
        XCTAssertNil(try alice.chat.safetyNumber(matchID: Data(repeating: 0x01, count: 16)), "no chat, no number")
    }
}

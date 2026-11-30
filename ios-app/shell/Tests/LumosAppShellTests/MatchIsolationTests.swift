/// Lumos - LumosAppShellTests / Two matches are two separate cryptographic contexts.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-007
/// ADRs: ADR-001, ADR-003
/// Threading: test-only
/// Notes: The Swift side of the Android MatchIsolationTest, scenario for
/// scenario. SRS-IDN-007 is verified by "unit test and key-state inspection":
/// an envelope from one of Bob's conversations, delivered under the other,
/// opens nothing and changes nothing there; and no secret of one stored
/// ratchet state (own ratchet private key, root key, chain keys) appears
/// anywhere in the other. Each party is a real ChatStore over a real SQLite
/// file, with real Ed25519 identities from CryptoKit.

import Foundation
import LumosProtocol
import XCTest
@testable import LumosAppShell

final class MatchIsolationTests: XCTestCase {

    private let matchAlice = randomBytes(16)
    private let matchCarol = randomBytes(16)
    private let clock = TestClock(1_700_000_000_000)
    private static let keyLen = 32

    private func text(_ s: String) throws -> RemoteText.TextEvent {
        try RemoteText.TextEvent(kind: .text, target: nil, body: Data(s.utf8))
    }

    private func storedState(_ d: ChatDevice, _ match: Data) throws -> Data {
        let sessions = ChatSessions(
            store: d.store, own: try d.keys.identity(), clock: { 0 },
            ratchetKeys: { randomBytes(32) })
        return try XCTUnwrap(try sessions.session(match)).ratchetState
    }

    private func only(_ d: ChatDevice) throws -> ChatRecords.OutboxItem {
        let items = try d.chat.pendingOutbox()
        XCTAssertEqual(items.count, 1)
        let item = try XCTUnwrap(items.first)
        try d.chat.markAccepted(messageID: item.messageID)
        return item
    }

    private func isRejected(_ o: ChatStore.Outcome) -> Bool {
        if case .rejected = o { return true }
        return false
    }

    /// Bob and the two people he is matched with.
    private struct People {
        let bob: ChatDevice
        let alice: ChatDevice
        let carol: ChatDevice
    }

    /// Bob is matched with Alice and with Carol.
    private func bobWithTwoMatches() throws -> People {
        let bob = try ChatDevice(ChatKeys(), clock: clock)
        let alice = try ChatDevice(ChatKeys(), clock: clock)
        let carol = try ChatDevice(ChatKeys(), clock: clock)
        try alice.publishPrekeys()
        try carol.publishPrekeys()
        try alice.chat.acceptConversation(matchID: matchAlice, peerIdentityEd: bob.keys.edPub)
        try carol.chat.acceptConversation(matchID: matchCarol, peerIdentityEd: bob.keys.edPub)
        try bob.chat.startSession(
            matchID: matchAlice, peerIdentityEd: alice.keys.edPub, bundle: try alice.keys.bundle(),
            ephemeralPriv: randomBytes(32), ratchetPriv: randomBytes(32))
        try bob.chat.startSession(
            matchID: matchCarol, peerIdentityEd: carol.keys.edPub, bundle: try carol.keys.bundle(),
            ephemeralPriv: randomBytes(32), ratchetPriv: randomBytes(32))
        return People(bob: bob, alice: alice, carol: carol)
    }

    func testOneMatchsEnvelopeOpensNothingAndChangesNothingInAnother() throws {
        let people = try bobWithTwoMatches()
        let bob = people.bob, alice = people.alice, carol = people.carol
        try bob.chat.send(matchID: matchAlice, event: try text("for Alice only"))
        let toAlice = try only(bob)
        try bob.chat.send(matchID: matchCarol, event: try text("for Carol only"))
        let toCarol = try only(bob)

        // Alice's envelope handed to Carol, under Carol's conversation with Bob.
        let carolPrekeys = try carol.store.count(kind: .prekeySecret)
        XCTAssertTrue(
            isRejected(
                try carol.chat.receive(
                    matchID: matchCarol, outerID: toAlice.messageID,
                    envelope: toAlice.envelope)))
        XCTAssertTrue(
            try carol.chat.messages(matchID: matchCarol).isEmpty,
            "nothing of Alice's conversation shows to Carol")
        XCTAssertEqual(
            try carol.store.count(kind: .prekeySecret), carolPrekeys,
            "Carol's one-time prekey is not spent on it")
        XCTAssertEqual(
            try carol.chat.receive(matchID: matchCarol, outerID: toCarol.messageID, envelope: toCarol.envelope),
            .displayed, "and Carol's own conversation still opens")
        XCTAssertEqual(
            try alice.chat.receive(matchID: matchAlice, outerID: toAlice.messageID, envelope: toAlice.envelope),
            .displayed)

        // Alice's reply delivered to Bob under his conversation with Carol.
        try alice.chat.send(matchID: matchAlice, event: try text("hi Bob"))
        let reply = try XCTUnwrap(try alice.chat.pendingOutbox().first { $0.messageClass == .textMessage })
        let carolStateBefore = try storedState(bob, matchCarol)
        XCTAssertTrue(
            isRejected(
                try bob.chat.receive(
                    matchID: matchCarol, outerID: reply.messageID,
                    envelope: reply.envelope)))
        XCTAssertEqual(try storedState(bob, matchCarol), carolStateBefore, "Bob's session with Carol is untouched")
        XCTAssertFalse(try bob.chat.messages(matchID: matchCarol).contains { $0.body == Data("hi Bob".utf8) })
        XCTAssertEqual(
            try bob.chat.receive(matchID: matchAlice, outerID: reply.messageID, envelope: reply.envelope),
            .displayed, "under its own conversation it opens")
    }

    /// The secret keys a stored ratchet state holds: own ratchet private key, root key, chain keys.
    private func secrets(of state: Data) throws -> [Data] {
        let bytes = [UInt8](state)
        var at = 1  // format
        func key() throws -> Data {
            guard at + MatchIsolationTests.keyLen <= bytes.count else { throw StoreError.engine("short state") }
            defer { at += MatchIsolationTests.keyLen }
            return Data(bytes[at..<at + MatchIsolationTests.keyLen])
        }
        func optional() throws -> Data? {
            let present = bytes[at] != 0
            at += 1
            return present ? try key() : nil
        }
        var out = [try key()]  // own ratchet private key
        _ = try optional()  // the peer's ratchet public key: public
        out.append(try key())  // root key
        if let cks = try optional() { out.append(cks) }
        if let ckr = try optional() { out.append(ckr) }
        return out
    }

    func testTwoMatchesShareNoKeyMaterialAtRest() throws {
        let bob = try bobWithTwoMatches().bob
        try bob.chat.send(matchID: matchAlice, event: try text("one"))
        try bob.chat.send(matchID: matchCarol, event: try text("two"))
        let withAlice = try storedState(bob, matchAlice)
        let withCarol = try storedState(bob, matchCarol)
        let alices = try secrets(of: withAlice)
        XCTAssertEqual(alices.count, 3, "an initiator holds its ratchet key, a root key and a sending chain")
        for secret in alices {
            XCTAssertNotEqual(secret, Data(count: MatchIsolationTests.keyLen), "no empty key")
            XCTAssertNil(withCarol.range(of: secret), "a secret of Bob's match with Alice is in his match with Carol")
        }
        for secret in try secrets(of: withCarol) {
            XCTAssertNil(withAlice.range(of: secret), "a secret of Bob's match with Carol is in his match with Alice")
        }
    }
}

/// Lumos - ios-app/shell / Tests: the route book follows the orchestrator, whatever order the adapters speak in.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-008, TRS-TST-001
/// ADRs: ADR-004, ADR-017
/// Threading: test-only
/// Notes: The Android RouteBookTest, case for case. The states asserted here
/// are the ones the Go reference gives for the same event sequences
/// (protocol/transport/orchestrator.go, replayed on every platform by
/// orchestrator_timelines.json).

import Foundation
import LumosProtocol
import XCTest

@testable import LumosAppShell

final class RouteBookTests: XCTestCase {

    private func id(_ n: UInt8) -> Data {
        var bytes = Data(count: 16)
        bytes[0] = n
        return bytes
    }

    func testAMatchWithNoPathIsQueuedAndTheRelayMakesItRemote() {
        let book = RouteBook()
        XCTAssertEqual(book.stateOf(matchID: id(1)), .queued)
        book.relay(up: true)
        XCTAssertEqual(book.stateOf(matchID: id(1)), .remoteRelay)
        XCTAssertEqual(book.stateOf(matchID: id(2)), .remoteRelay, "a conversation first touched later starts there")
        book.relay(up: false)
        XCTAssertEqual(book.stateOf(matchID: id(1)), .queued)
        XCTAssertFalse(book.here(matchID: id(1)))
    }

    func testALinkMakesThemHereAndLosingItFallsBackToTheRelay() {
        let book = RouteBook()
        book.relay(up: true)
        book.visible(true)
        book.linkUp(matchID: id(1))
        XCTAssertEqual(book.stateOf(matchID: id(1)), .localActive)
        XCTAssertTrue(book.here(matchID: id(1)))
        XCTAssertFalse(book.here(matchID: id(2)), "only the person whose link is up")
        book.linkLost(matchID: id(1))
        XCTAssertEqual(book.stateOf(matchID: id(1)), .remoteRelay)
        XCTAssertFalse(book.here(matchID: id(1)))
    }

    func testVisibleNearbyOffEndsEveryLinkAndALinkNeedsItOn() {
        let book = RouteBook()
        book.visible(true)
        book.linkUp(matchID: id(1))
        book.linkUp(matchID: id(2))
        book.visible(false)
        XCTAssertFalse(book.here(matchID: id(1)))
        XCTAssertFalse(book.here(matchID: id(2)))
        XCTAssertEqual(book.stateOf(matchID: id(1)), .queued, "no relay heard yet: queued")
        book.linkUp(matchID: id(1))
        XCTAssertFalse(book.here(matchID: id(1)), "a link report while Visible Nearby is off proves nothing")
    }

    func testTheOrderTheAdaptersSpeakInDoesNotMatter() {
        let first = RouteBook()
        first.visible(true)
        first.relay(up: true)
        first.linkUp(matchID: id(1))
        let second = RouteBook()
        second.relay(up: true)
        second.visible(true)
        second.linkUp(matchID: id(1))
        XCTAssertEqual(first.stateOf(matchID: id(1)), second.stateOf(matchID: id(1)))
        first.relay(up: true)
        first.visible(true)
        XCTAssertEqual(first.stateOf(matchID: id(1)), .localActive, "repeating a book-wide fact changes nothing")
    }

    func testAMatchIDSliceIsTheSameConversation() {
        let book = RouteBook()
        book.visible(true)
        let framed = Data([0xFF]) + id(1)
        book.linkUp(matchID: framed.dropFirst())
        XCTAssertTrue(book.here(matchID: id(1)), "Data slices key by their bytes")
    }
}

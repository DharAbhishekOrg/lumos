/// Lumos - ios-app/shell / Tests: the route book follows the orchestrator, whatever order the adapters speak in.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-009, SRS-TRN-003, SRS-TRN-008, TRS-TRN-015, TRS-TST-001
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

    func testTheCountsFollowRealChangesAndHoldNoIdentifiers() {
        let book = RouteBook()
        book.visible(true)
        book.linkUp(matchID: id(1))
        book.linkUp(matchID: id(1))
        book.linkUp(matchID: id(2))
        book.linkLost(matchID: id(1))
        book.linkLost(matchID: id(1))
        book.visible(false)
        book.relay(up: true)
        book.relay(up: true)
        book.relay(up: false)
        book.metrics.nearbyOutcome(delivered: true)
        book.metrics.nearbyOutcome(delivered: false)
        book.metrics.nearbyDuplicate()
        book.metrics.wifiMet()
        book.metrics.wifiMet()
        book.metrics.wifiCarried()
        let counts = book.metrics.snapshot
        XCTAssertEqual(counts.linksUp, 2, "a repeated report is not a new link")
        XCTAssertEqual(counts.linksLost, 2, "one card gone, one ended by Visible Nearby going off")
        XCTAssertEqual(counts.relayAnswered, 2, "every run counts, not only changes")
        XCTAssertEqual(counts.relayDown, 1)
        XCTAssertEqual(counts.nearbySent, 1)
        XCTAssertEqual(counts.nearbyFailed, 1)
        XCTAssertEqual(counts.nearbyDuplicates, 1)
        XCTAssertEqual(counts.wifiMet, 2)
        XCTAssertEqual(counts.wifiCarried, 1)
        XCTAssertEqual(
            counts.summary,
            "Nearby: 1 sent, 1 failed, 1 repeats dropped · Links: 2 up, 2 lost · Internet: 2 answered, 1 not"
                + " · Wi-Fi: 2 met, 1 carried",
            "numbers and plain words only, the same line as Android")
    }
}

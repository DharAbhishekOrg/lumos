/// Lumos - ios-app/shell / The person's "help relay" choice: off on a fresh install, offered once, behind G-07.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-BAT-008, SRS-NFR-ENV-007, SRS-MSH-010
/// ADRs: ADR-017
/// Threading: the store's queue
/// Notes: The twin of the Android MeshSwitch and MeshGate, case for case;
/// the owner's ruling of 2026-12-07 (WP-06 plan). Off on a fresh install
/// (paused: receives what is meant for it, never forwards anyone else's);
/// offered once, the first time Visible Nearby is turned on; never before the
/// G-07 review has cleared relaying for others. One sealed row in the
/// chat-settings kind (id "mesh-help"); any row means the person was asked;
/// an unreadable row is asked and off.

import Foundation

/// The G-07 gate on relaying for others. It changes only in a pull request
/// that cites the owner's recorded G-07 sign-off; an agent never flips it.
public enum MeshGate {
    /// G-07 has not passed: relaying for others stays off and unoffered.
    public static let relayForOthersCleared = false
}

/// The person's choice to help relay, and when to ask for it.
public struct MeshSwitch {

    /// Helping relay with no stored choice: off (owner ruling 2026-12-07).
    public static let helpDefault = false

    /// The row's identifier within the chat-settings kind.
    static let rowID = "mesh-help"

    private static let versionLine = "lumos-mesh-help/1"
    private static let helpOn = "help=on"
    private static let helpOff = "help=off"

    /// What is stored.
    public struct Choice: Sendable, Equatable {
        /// The person has been asked (or a row exists that this build cannot read).
        public let asked: Bool
        /// They chose to help relay.
        public let help: Bool

        /// Creates a choice.
        public init(asked: Bool, help: Bool) {
            self.asked = asked
            self.help = help
        }
    }

    private let store: LocalStore

    /// - Parameter store: the opened local store
    public init(store: LocalStore) {
        self.store = store
    }

    /// The stored choice: not asked and off with none; asked and off when unreadable.
    public func choice() throws -> Choice {
        guard let raw = try store.get(kind: .chatSettings, id: Self.rowID) else {
            return Choice(asked: false, help: Self.helpDefault)
        }
        let lines = (String(bytes: raw, encoding: .utf8) ?? "").components(separatedBy: "\n")
        return Choice(asked: true, help: lines.count >= 2 && lines[0] == Self.versionLine && lines[1] == Self.helpOn)
    }

    /// Records the person's answer, from the one-time offer or the switch later.
    public func answer(help: Bool, atUtcMillis: Int64) throws {
        let payload = "\(Self.versionLine)\n\(help ? Self.helpOn : Self.helpOff)\n\(atUtcMillis)\n"
        try store.put(kind: .chatSettings, id: Self.rowID, plaintext: Data(payload.utf8))
    }

    /// Whether to show the one-time offer now: only with the gate open, as
    /// Visible Nearby is turned on, and never twice.
    public static func shouldOffer(gateCleared: Bool, visibleNearbyJustTurnedOn: Bool, stored: Choice) -> Bool {
        gateCleared && visibleNearbyJustTurnedOn && !stored.asked
    }

    /// The switch MeshLoadPolicy takes: only with the gate open and the person's yes.
    public static func allowsRelaying(gateCleared: Bool, stored: Choice) -> Bool {
        gateCleared && stored.help
    }
}

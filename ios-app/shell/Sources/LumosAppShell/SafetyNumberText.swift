/// Lumos - ios-app/shell / How the safety number is laid out and spoken.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, SRS-NFR-A11Y-003, TRS-UX-005
/// ADRs: ADR-005, ADR-009
/// Threading: any (a value)
/// Notes: WP-06 S11d1, the twin of Android's SafetyNumberText. Twelve groups
/// of five digits in four rows of three, the way both phones show them, so two
/// people reading aloud keep their place row by row. A screen reader hears one
/// sentence: the groups in order, then the emoji (which it names itself). The
/// SwiftUI sheet fits each row to its width (one line, scaled down only when it
/// would not fit), so every row is whole on any phone at any text size.

import Foundation
import LumosProtocol

/// A safety number, ready to draw.
public struct SafetyNumberText: Equatable, Sendable {

    /// Groups in one row: 4 rows of 3 hold the 12 groups.
    public static let groupsPerRow = 3

    /// The groups, `groupsPerRow` to a row, in reading order.
    public let rows: [[String]]
    /// The six emoji, spaced, on one line.
    public let emoji: String
    /// All sixty digits, for comparison in tests.
    public let digits: String

    /// - Parameter number: the derived safety number
    public init(_ number: SafetyNumber) {
        let groups = number.groups
        rows = stride(from: 0, to: groups.count, by: Self.groupsPerRow).map {
            Array(groups[$0..<min($0 + Self.groupsPerRow, groups.count)])
        }
        emoji = number.emoji.joined(separator: " ")
        digits = number.digits
    }

    /// What a screen reader says: the groups in order, then the emoji.
    /// - Parameter label: the words before it ("Safety number")
    public func spoken(_ label: String) -> String {
        "\(label). " + rows.joined().joined(separator: ", ") + ". " + emoji
    }
}

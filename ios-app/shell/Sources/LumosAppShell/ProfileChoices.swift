/// Lumos - ios-app/shell / The answers Lumos offers for each profile question, so a person taps instead of typing.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-PRO-001, SRS-PRO-002, SRS-PRO-012, SRS-NFR-A11Y-008
/// ADRs: -
/// Threading: any (pure)
/// Notes: The twin of the Android ProfileChoices, word for word: inclusive
/// answers in a neutral order, "Self-describe" for the person's own words on
/// every listed question, prefer-not-to-say as the existing FieldValue. The
/// chosen answers are stored as the same text the field always held, joined
/// with ", " where several are allowed, so the store, the previews and what a
/// peer receives do not change.

import Foundation

/// The tappable answers for a profile question.
public enum ProfileChoices {

    /// How a stored answer reads back into choices.
    public struct Selection: Sendable, Equatable {
        /// The offered answers that are picked.
        public var chosen: Set<String>
        /// The person's own words, or empty.
        public var selfDescribed: String
    }

    /// What separates several answers in the stored text.
    public static let join = ", "

    /// The offered answers, or nil for a typed question (name, bio) or one with its own editor (age).
    public static func of(_ field: ProfileField) -> [String]? {
        switch field {
        case .pronouns:
            return ["she/her", "he/him", "they/them", "she/they", "he/they", "any pronouns", "ask me"]
        case .genderIdentity:
            return [
                "Woman", "Man", "Non-binary", "Trans woman", "Trans man", "Genderqueer", "Genderfluid", "Agender",
                "Two-Spirit", "Questioning"
            ]
        case .orientation:
            return [
                "Straight", "Gay", "Lesbian", "Bisexual", "Pansexual", "Queer", "Asexual", "Demisexual", "Questioning"
            ]
        case .relationshipIntent:
            return [
                "A long-term relationship", "Something casual", "New friends", "Still figuring it out",
                "Open to anything"
            ]
        case .interests:
            return [
                "Live music", "Dancing", "Coffee", "Food", "Cooking", "Travel", "Art", "Books", "Film", "Gaming",
                "Fitness", "Running", "Yoga", "Hiking", "Sport", "Tech", "Photography", "Fashion", "Nightlife",
                "Animals", "Volunteering", "Theatre"
            ]
        default:
            return nil
        }
    }

    /// How many answers may be picked together.
    public static func maxPicks(_ field: ProfileField) -> Int {
        switch field {
        case .orientation: return 3
        case .interests: return 5
        default: return 1
        }
    }

    /// Reads a stored answer back: offered answers are picked, anything else is the person's own words.
    public static func read(_ field: ProfileField, _ stored: String) -> Selection {
        let offered = of(field) ?? []
        let parts = maxPicks(field) > 1 ? stored.components(separatedBy: join) : [stored]
        var chosen = Set<String>()
        var own: [String] = []
        for raw in parts {
            let part = raw.trimmingCharacters(in: .whitespaces)
            if part.isEmpty { continue }
            if offered.contains(part) { chosen.insert(part) } else { own.append(part) }
        }
        return Selection(chosen: chosen, selfDescribed: own.joined(separator: join))
    }

    /// Writes picks and own words as the stored text, offered answers in list order first.
    public static func write(_ field: ProfileField, _ chosen: Set<String>, _ selfDescribed: String) -> String {
        var out = (of(field) ?? []).filter { chosen.contains($0) }
        let own = selfDescribed.trimmingCharacters(in: .whitespacesAndNewlines)
        if !own.isEmpty { out.append(own) }
        return out.joined(separator: join)
    }
}

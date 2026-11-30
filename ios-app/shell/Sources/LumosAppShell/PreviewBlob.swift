/// Lumos - ios-app/shell / The preview an interest request carries: what one person chose to show.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-002, SRS-PRO-002, SRS-PRO-003, SRS-PRO-007, SRS-PRO-008
/// ADRs: ADR-003
/// Threading: any
/// Notes: The Swift twin of Android's PreviewBlob, rule for rule, so each app
/// reads the other's previews (the golden blob is pinned in both suites).
/// The register fixes the format (INTEREST_REQUEST_V1_LAYOUT): the profile
/// codec's bytes for the REQUESTER audience. encode() keeps only stated
/// values that audience may see - never a hidden field, never "Prefer not to
/// say" (SRS-PRO-002), never a photo identifier - and leaves out whole
/// fields, long ones first and never name or age, until it fits the
/// request. decode() is a strict, bounded reader, not ProfileCodec's
/// decoder (which trusts the sealed rows this phone wrote): known lines,
/// fields and kinds only, edited fields only, at most eight Unicode scalars
/// per allowed character, strict escapes, valid UTF-8. Anything odd refuses
/// the whole blob. Trimming is ASCII control-and-space only (U+0000 to
/// U+0020), exactly Java's String.trim, so both apps accept the same bytes.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// Encodes this person's request-stage preview and reads a peer's, defensively.
public enum PreviewBlob {

    /// The largest blob: the request's payload bound less its version byte and
    /// length prefix, and less the link's AEAD tag, because on a HELLO v2 link
    /// the bound covers the sealed payload (CR-011).
    public static let maxBytes =
        LumosConstants.qrBootstrapMaxBytesDefault
        - LumosConstants.interestRequestV1LayoutVersionLen
        - LumosConstants.interestRequestV1LayoutPreviewLenLen
        - LinkCipher.tagLen

    /// The fields left out, in this order, when a preview would not fit (as Android).
    public static let droppedFirst: [ProfileField] = [
        .bio, .interests, .relationshipIntent, .pronouns,
        .orientation, .genderIdentity
    ]

    /// One visible character may be up to this many Unicode scalars (as Android).
    static let scalarsPerCharacter = 8

    /// Why a peer's blob was refused.
    public struct Rejected: Error, Equatable, Sendable {
        /// What was wrong, carrying no content.
        public let detail: String
    }

    /// An encoded preview.
    public struct Encoded: Equatable, Sendable {
        /// The bytes, never longer than ``maxBytes``.
        public let blob: Data
        /// The visible fields left out so it fits, in the order they were dropped.
        public let leftOut: [ProfileField]
    }

    private static let versionLine = "lumos-profile/1"
    private static let asciiSpace = CharacterSet(charactersIn: Unicode.Scalar(0)...Unicode.Scalar(0x20))

    /// This person's preview for someone they show interest in.
    /// - Parameters:
    ///   - profile: the stored profile
    ///   - policy: who may see each field
    /// - Returns: the blob and what was left out
    public static func encode(_ profile: LocalProfile, policy: ProfileFieldPolicy) -> Encoded {
        let preview = ProfilePreview.derive(profile: profile, policy: policy, audience: .requester)
        var shown = LocalProfile.empty
        for (field, value) in preview.visibleValues {
            if case .stated = value {
                shown = shown.with(field, value)
            }
        }
        var leftOut: [ProfileField] = []
        var blob = ProfileCodec.encode(shown)
        for field in droppedFirst where blob.count > maxBytes {
            if case .stated = shown.value(field) {
                shown = shown.with(field, .unset)
                leftOut.append(field)
                blob = ProfileCodec.encode(shown)
            }
        }
        return Encoded(blob: blob, leftOut: leftOut)
    }

    /// The most Unicode scalars a peer's answer may hold.
    static func scalarLimit(_ field: ProfileField) -> Int {
        let characters =
            field == .bio || field == .interests
            ? ProfileEditor.longMaxCharacters : ProfileEditor.shortMaxCharacters
        return characters * scalarsPerCharacter
    }

    /// A peer's preview: the answered fields they chose to show.
    /// - Parameter blob: the bytes the interest request carried
    /// - Returns: field to text, only stated values of edited fields
    /// - Throws: ``Rejected`` when anything about the blob is out of bounds
    public static func decode(_ blob: Data) throws -> [ProfileField: String] {
        guard blob.count <= maxBytes else { throw Rejected(detail: "blob over the request bound") }
        // A byte-order mark is refused outright: Foundation may drop one
        // silently, Java keeps it, and both apps must accept the same bytes.
        guard !blob.starts(with: [0xEF, 0xBB, 0xBF]),
            let text = String(data: blob, encoding: .utf8)
        else { throw Rejected(detail: "not UTF-8") }
        let lines = text.components(separatedBy: "\n")
        guard lines.first == versionLine else { throw Rejected(detail: "not a lumos-profile/1 blob") }
        let fields = Dictionary(
            uniqueKeysWithValues: ProfileField.allCases.map {
                (ProfileCodec.wireName($0.rawValue), $0)
            })
        let kinds: Set<String> = ["UNSET", "PREFER_NOT_TO_SAY", "STATED"]
        var shown: [ProfileField: String] = [:]
        for (index, line) in lines.enumerated().dropFirst() where !line.isEmpty {
            let parts = line.components(separatedBy: "\t")
            if parts[0] == "lifecycle" && parts.count == 2 { continue }
            guard parts[0] == "field", parts.count == 4 else { throw Rejected(detail: "unexpected line \(index)") }
            guard let field = fields[parts[1]] else { throw Rejected(detail: "unknown ProfileField") }
            guard kinds.contains(parts[2]) else { throw Rejected(detail: "unknown Kind") }
            guard parts[2] == "STATED" else { continue }
            guard ProfileEditor.edited.contains(field), shown[field] == nil else {
                throw Rejected(detail: "a value for \(field) cannot be shown")
            }
            let value = try unescape(parts[3]).trimmingCharacters(in: asciiSpace)
            guard !value.isEmpty, value.unicodeScalars.count <= scalarLimit(field) else {
                throw Rejected(detail: "a value out of bounds for \(field)")
            }
            shown[field] = value
        }
        return shown
    }

    /// ProfileCodec's escaping, reversed, refusing any escape it never writes.
    private static func unescape(_ escaped: String) throws -> String {
        var out = String.UnicodeScalarView()
        var scalars = Array(escaped.unicodeScalars)[...]
        while let scalar = scalars.popFirst() {
            guard scalar == "%" else {
                out.append(scalar)
                continue
            }
            let code = String(String.UnicodeScalarView(scalars.prefix(2)))
            switch code {
            case "25": out.append("%")
            case "0A": out.append("\n")
            case "09": out.append("\t")
            default: throw Rejected(detail: "a stray escape")
            }
            scalars = scalars.dropFirst(2)
        }
        return String(out)
    }
}

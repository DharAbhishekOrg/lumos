/// Lumos - ios-app/shell / The shipped legal documents as blocks a reading screen can lay out.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-002, SRS-NFR-COM-004, SRS-UX-007
/// ADRs: -
/// Threading: any (pure)
/// Notes: The twin of the Android LegalText, rule for rule. The documents ship
/// as Markdown and the reading screen used to print the file verbatim, header
/// comment, hashes and asterisks included. This reads exactly the subset the
/// documents use: the leading HTML comment (dropped), "# " title, "## "/"### "
/// headings, hard-wrapped paragraphs (joined), "- "/"* " bullets, **bold**,
/// [text](target) links (text kept) and `code` (kept as text). The "Document
/// version" line becomes its own quiet block. The text itself is unchanged.

import Foundation

/// Parses a shipped legal document into blocks.
public enum LegalText {

    /// How a block is drawn.
    public enum Kind: Sendable, Equatable {
        /// The document's title.
        case title
        /// The "Document version" line.
        case version
        /// A section heading.
        case heading
        /// Running text.
        case paragraph
        /// One bulleted item.
        case bullet
    }

    /// A stretch of text, bold or not.
    public struct Run: Sendable, Equatable {
        /// The characters, with no Markdown left in them.
        public let text: String
        /// Whether it was **bold**.
        public let bold: Bool
    }

    /// One block of the document.
    public struct Block: Sendable, Equatable {
        /// How it is drawn.
        public let kind: Kind
        /// Its text, in order.
        public let runs: [Run]
        /// The text without styling.
        public var plain: String { runs.map(\.text).joined() }
    }

    /// Parses a document.
    /// - Parameter markdown: the shipped file's text
    /// - Returns: its blocks, in order
    public static func parse(_ markdown: String) -> [Block] {
        var text = markdown.replacingOccurrences(of: "\r\n", with: "\n")
        let trimmed = text.drop(while: { $0.isWhitespace })
        if trimmed.hasPrefix("<!--") {
            if let end = trimmed.range(of: "-->") {
                text = String(trimmed[end.upperBound...])
            } else {
                text = ""
            }
        }
        var blocks: [Block] = []
        var pending: Kind?
        var buffer = ""
        func flush() {
            defer {
                pending = nil
                buffer = ""
            }
            guard let kind = pending, !buffer.isEmpty else { return }
            let made = block(kind, buffer)
            if kind == .paragraph, made.plain.lowercased().hasPrefix("document version") {
                blocks.append(Block(kind: .version, runs: [Run(text: made.plain, bold: false)]))
            } else {
                blocks.append(made)
            }
        }
        for raw in text.components(separatedBy: "\n") {
            let line = raw.trimmingCharacters(in: .whitespaces)
            let kind = kindOf(line)
            if line.isEmpty || kind != .paragraph { flush() }
            if line.isEmpty { continue }
            switch kind {
            case .title:
                blocks.append(block(.title, String(line.dropFirst(2))))
            case .heading:
                blocks.append(block(.heading, String(line.drop(while: { $0 == "#" }).dropFirst())))
            case .bullet:
                pending = .bullet
                buffer = String(line.dropFirst(2))
            default:
                if pending == nil {
                    pending = .paragraph
                } else {
                    buffer += " "
                }
                buffer += line
            }
        }
        flush()
        return blocks
    }

    private static func kindOf(_ line: String) -> Kind {
        if line.hasPrefix("# ") { return .title }
        if line.hasPrefix("##"), line.drop(while: { $0 == "#" }).hasPrefix(" ") { return .heading }
        if line.hasPrefix("- ") || line.hasPrefix("* ") { return .bullet }
        return .paragraph
    }

    private static func block(_ kind: Kind, _ source: String) -> Block {
        let noLinks = source.replacingOccurrences(
            of: #"\[([^\]]+)\]\([^)]*\)"#, with: "$1", options: .regularExpression
        ).replacingOccurrences(of: "`", with: "")
        var runs: [Run] = []
        var bold = false
        for (index, piece) in noLinks.components(separatedBy: "**").enumerated() {
            if index > 0 { bold.toggle() }
            if !piece.isEmpty { runs.append(Run(text: piece, bold: bold)) }
        }
        return Block(kind: kind, runs: runs)
    }
}

/// Lumos - LumosProtocol / The safety number two matched people compare: 60 digits + 6 emoji.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-MAT-008
/// ADRs: ADR-005, ADR-009
/// Threading: any (stateless)
/// Notes: WP-06 S11d1, the Swift twin of the Go safety package and Java
/// SafetyNumber, moved out of the conformance test so the app shows the very
/// number the vectors pin. Symmetric by construction: both phones sort the two
/// Ed25519 identity keys, so either side derives the same value. It binds
/// identities only, not the match. Each side's 30 digits come from SHA-256
/// iterated SAFETY_NUMBER_ITERATIONS times over the register's KDF info and
/// the key, then six 5-byte chunks each reduced mod 100000; the six emoji come
/// from the combined digest and the frozen ADR-009 alphabet. Replayed against
/// test-vectors/crypto/safety_number.json.

import Foundation
import LumosProtocolGenerated

/// A derived safety number.
public struct SafetyNumber: Equatable, Sendable {

    /// An Ed25519 public key's length.
    public static let keyLen = LumosConstants.helloV2LayoutEdPublicLen
    /// Digits shown together as one group, as people read them aloud.
    public static let groupDigits = 5

    private static let chunksPerSide = 6
    private static let chunkBytes = 5
    /// 10^groupDigits: each 5-byte chunk becomes five decimal digits.
    private static let chunkModulus: UInt64 = 100_000

    /// The 60 digits: the smaller key's 30, then the larger's.
    public let digits: String
    /// The six emoji, from the frozen ADR-009 alphabet.
    public let emoji: [String]

    /// The digits in groups of `groupDigits`, as shown and read aloud (12 groups).
    public var groups: [String] {
        let all = Array(digits)
        return stride(from: 0, to: all.count, by: Self.groupDigits).map {
            String(all[$0..<min($0 + Self.groupDigits, all.count)])
        }
    }

    /// Derives the number for a pair of identity keys; the order does not matter.
    /// - Returns: nil when a key is not `keyLen` bytes
    public static func derive(_ a: Data, _ b: Data) -> SafetyNumber? {
        guard a.count == keyLen, b.count == keyLen else { return nil }
        let (lo, hi) = a.lexicographicallyPrecedes(b) || a == b ? (a, b) : (b, a)
        let info = Data(LumosConstants.safetyNumberKdfInfoValue.utf8)
        let combined = Array(combinedDigest(lo, hi, info: info))
        let alphabet = LumosConstants.safetyNumberEmojiAlphabetGlyphs
        let emoji = (0..<LumosConstants.safetyNumberFormatEmojiCount).map {
            alphabet[Int(combined[$0]) % alphabet.count]
        }
        return SafetyNumber(digits: half(lo, info: info) + half(hi, info: info), emoji: emoji)
    }

    /// The pair's combined safety digest: SHA-256 over SAFETY_NUMBER_KDF_INFO and
    /// the two keys in sorted order. The six emoji are read from it, and it keys
    /// the safety code's tag (CR-020). The order of the arguments does not matter.
    /// - Returns: 32 bytes, or nil when a key is not `keyLen` bytes
    public static func combined(_ a: Data, _ b: Data) -> Data? {
        guard a.count == keyLen, b.count == keyLen else { return nil }
        let (lo, hi) = a.lexicographicallyPrecedes(b) || a == b ? (a, b) : (b, a)
        return combinedDigest(lo, hi, info: Data(LumosConstants.safetyNumberKdfInfoValue.utf8))
    }

    private static func combinedDigest(_ lo: Data, _ hi: Data, info: Data) -> Data {
        LumosCrypto.sha256(info + lo + hi)
    }

    /// One identity's 30 digits.
    private static func half(_ key: Data, info: Data) -> String {
        var digest = LumosCrypto.sha256(info + key)
        for _ in 1..<LumosConstants.safetyNumberIterationsDefault {
            digest = LumosCrypto.sha256(digest + key)
        }
        let bytes = Array(digest)
        var out = ""
        for chunk in 0..<chunksPerSide {
            var value: UInt64 = 0
            for k in 0..<chunkBytes {
                value = (value << 8) | UInt64(bytes[chunk * chunkBytes + k])
            }
            let five = String(value % chunkModulus)
            out += String(repeating: "0", count: groupDigits - five.count) + five
        }
        return out
    }
}

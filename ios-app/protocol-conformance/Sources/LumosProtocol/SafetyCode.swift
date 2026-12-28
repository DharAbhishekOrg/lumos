/// Lumos - LumosProtocol / The safety code (CR-020): a QR that proves two phones hold the same pair of identities.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
/// ADRs: ADR-005, ADR-019
/// Threading: any (a value)
/// Notes: WP-06 S11d2a, the Swift twin of Go protocol/qr/safetycode.go and Java
/// SafetyCode. Kind 2 of the QR payload, 42 bytes, binary, no wrapper:
/// version (1), kind (2), a fresh 16-byte nonce, a SAFETY_CODE_TAG_BYTES tag,
/// and the expiry as 8-byte big-endian Unix seconds. The tag is HMAC-SHA256
/// keyed by the pair's combined safety digest (SafetyNumber.combined) over
/// SAFETY_CODE_TAG_INFO, the nonce and the expiry, truncated. The scanning
/// phone recomputes it from its own two keys for that chat and compares in
/// constant time. The code holds no EID, no alias and no key. Replayed
/// against test-vectors/transport/safety_code.json.

import Foundation
import LumosProtocolGenerated

/// A decoded or freshly made safety code.
public struct SafetyCode: Equatable, Sendable {

    /// The kind byte of a safety code (CR-020).
    public static let kindSafety: UInt8 = 2
    /// The fresh random nonce's length.
    public static let nonceLen = 16
    /// The truncated tag's length (SAFETY_CODE_TAG_BYTES).
    public static let tagLen = LumosConstants.safetyCodeTagBytesDefault
    /// The whole payload: version, kind, nonce, tag, expiry.
    public static let payloadLen = 2 + nonceLen + tagLen + 8

    /// What a scanned safety code says about this chat.
    public enum Check: String, Sendable {
        /// The other phone holds the same pair of identities.
        case match
        /// It does not, or the code is for another chat.
        case mismatch
        /// The code has run out; ask for a fresh one.
        case expired
    }

    /// The nonce.
    public let nonce: Data
    /// The truncated tag.
    public let tag: Data
    /// The expiry, Unix seconds.
    public let expiresAt: UInt64

    /// Builds the code a phone shows.
    /// - Parameters:
    ///   - combined: the pair's combined safety digest
    ///   - nonce: `nonceLen` fresh random bytes
    ///   - expiresAt: absolute Unix seconds
    public static func make(combined: Data, nonce: Data, expiresAt: UInt64) -> SafetyCode {
        SafetyCode(nonce: nonce, tag: tag(combined: combined, nonce: nonce, expiresAt: expiresAt), expiresAt: expiresAt)
    }

    /// The tag for a pair's combined digest, a nonce and an expiry.
    public static func tag(combined: Data, nonce: Data, expiresAt: UInt64) -> Data {
        let mac = LumosCrypto.hmacSHA256(
            key: combined,
            data: Data(LumosConstants.safetyCodeTagInfoValue.utf8) + nonce + LumosCrypto.be64(expiresAt))
        return mac.prefix(tagLen)
    }

    /// The `payloadLen` bytes to draw.
    public func encode() -> Data {
        Data([QrBootstrap.version, Self.kindSafety]) + nonce + tag + LumosCrypto.be64(expiresAt)
    }

    /// Reads a safety code: length first, then version, then kind.
    public static func decode(_ b: Data) -> (QrBootstrap.Result, SafetyCode?) {
        let bytes = [UInt8](b)
        guard bytes.count == payloadLen else { return (.wrongLength, nil) }
        guard bytes[0] == QrBootstrap.version else { return (.unsupportedVersion, nil) }
        guard bytes[1] == kindSafety else { return (.unsupportedKind, nil) }
        let nonce = Data(bytes[2..<(2 + nonceLen)])
        let tag = Data(bytes[(2 + nonceLen)..<(2 + nonceLen + tagLen)])
        let expiresAt = bytes[(payloadLen - 8)...].reduce(UInt64(0)) { ($0 << 8) | UInt64($1) }
        return (.ok, SafetyCode(nonce: nonce, tag: tag, expiresAt: expiresAt))
    }

    /// Whether this code matches this phone's pair for the chat. An expired code
    /// is reported first, so the person is told to ask for a fresh one.
    /// - Parameters:
    ///   - combined: this phone's combined safety digest for the chat
    ///   - nowSec: now, Unix seconds
    public func check(combined: Data, nowSec: UInt64) -> Check {
        let (limit, overflow) = expiresAt.addingReportingOverflow(UInt64(LumosConstants.meshClockSkewSecDefault))
        if !overflow && nowSec > limit { return .expired }
        let want = Self.tag(combined: combined, nonce: nonce, expiresAt: expiresAt)
        return Self.constantTimeEqual(want, tag) ? .match : .mismatch
    }

    /// Compares two byte strings without stopping at the first difference.
    private static func constantTimeEqual(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        return zip(a, b).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }
}

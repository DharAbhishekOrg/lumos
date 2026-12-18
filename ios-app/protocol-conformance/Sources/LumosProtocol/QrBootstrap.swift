/// Lumos - LumosProtocol / The meet-by-code QR: what the code carries, and the shown phone's one-use token.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-002
/// Threading: QrBootstrap is stateless; QrTokenBook is not thread-safe (the caller's queue)
/// Notes: WP-06 S11a, the Swift twin of the Go qr package, decision for
/// decision (ADR-019 decisions 2 and 3). A code is a pointer, never an
/// identity: version, kind, the current rotating EID, a fresh one-use token
/// and an absolute expiry in Unix seconds - 34 bytes, written as "LUMOS:" then
/// base64url without padding. Decoding accepts exactly that shape: the text
/// must re-encode to itself, so Foundation's lenient decoder cannot accept a
/// text the Go reference refuses. The shown phone is the authority on its
/// token: accepted once, before it expires on its own clock, forgotten when a
/// new code is shown or Visible Nearby turns off; a wrong token does not use
/// the code up. Replayed against test-vectors/transport/qr_bootstrap.json.

import Foundation
import LumosProtocolGenerated

/// The meet-by-code QR codec.
public enum QrBootstrap {

    /// The only payload version this build writes and reads.
    public static let version: UInt8 = 1
    /// The meet-by-code kind (venue codes are WP-08's).
    public static let kindMeet: UInt8 = 1
    /// Every Lumos QR text starts with this.
    public static let prefix = "LUMOS:"
    /// The rendezvous token width (QR_TOKEN_BYTES).
    public static let tokenLen = LumosConstants.qrTokenBytesDefault
    /// Version, kind, EID, token and a 4-byte expiry.
    public static let payloadLen = 2 + Hello.eidLen + tokenLen + 4

    /// What decoding made of a text; the raw value is the vectors' word for it.
    public enum Result: String, Sendable {
        /// A well-formed meet-by-code payload of this version.
        case ok
        /// Anything that is not exactly the prefix and the base64url of payloadLen bytes.
        case malformed
        /// A well-shaped payload of another version.
        case unsupportedVersion = "unsupported_version"
        /// A well-shaped payload of another kind (a venue code, say).
        case unsupportedKind = "unsupported_kind"
    }

    /// What a meet-by-code QR carries.
    public struct Meet: Equatable, Sendable {
        /// The shown phone's current rotating EID.
        public let eid: Data
        /// The fresh one-use token.
        public let token: Data
        /// The expiry, Unix seconds.
        public let expiresAt: UInt32

        /// - Parameters:
        ///   - eid: the rotating EID (Hello.eidLen bytes)
        ///   - token: the token (tokenLen bytes)
        ///   - expiresAt: the expiry, Unix seconds
        public init(eid: Data, token: Data, expiresAt: UInt32) {
            precondition(eid.count == Hello.eidLen && token.count == QrBootstrap.tokenLen)
            self.eid = eid
            self.token = token
            self.expiresAt = expiresAt
        }
    }

    /// - Parameter meet: the payload
    /// - Returns: the QR text
    public static func encode(_ meet: Meet) -> String {
        var b = Data([version, kindMeet])
        b.append(meet.eid)
        b.append(meet.token)
        withUnsafeBytes(of: meet.expiresAt.bigEndian) { b.append(contentsOf: $0) }
        return prefix + base64URL(b)
    }

    /// - Parameter text: a scanned text
    /// - Returns: what it is, with the payload only when ok
    public static func decode(_ text: String) -> (Result, Meet?) {
        guard text.hasPrefix(prefix) else { return (.malformed, nil) }
        let body = String(text.dropFirst(prefix.count))
        guard body.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-" || $0 == "_") }) else {
            return (.malformed, nil)
        }
        var standard = body.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        standard += String(repeating: "=", count: (4 - standard.count % 4) % 4)
        // One text per code: it must be exactly what encoding writes (no padding, no stray bits).
        guard let b = Data(base64Encoded: standard), b.count == payloadLen, base64URL(b) == body else {
            return (.malformed, nil)
        }
        guard b[b.startIndex] == version else { return (.unsupportedVersion, nil) }
        guard b[b.startIndex + 1] == kindMeet else { return (.unsupportedKind, nil) }
        let start = b.startIndex + 2
        let eid = b.subdata(in: start..<start + Hello.eidLen)
        let token = b.subdata(in: start + Hello.eidLen..<start + Hello.eidLen + tokenLen)
        let expiry = b.suffix(4).reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        return (.ok, Meet(eid: eid, token: token, expiresAt: expiry))
    }

    private static func base64URL(_ b: Data) -> String {
        b.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}

/// The one code a phone is showing.
public struct QrTokenBook {

    private let ttlSec: UInt32
    private var token = Data()
    private var expiresAt: UInt32 = 0
    private var live = false

    /// - Parameter ttlSec: how long a code lasts (QR_BOOTSTRAP_TTL_SEC)
    public init(ttlSec: UInt32) {
        self.ttlSec = ttlSec
    }

    /// Starts showing a new code; any earlier one is forgotten.
    /// - Returns: the code's expiry, for the payload
    public mutating func show(_ fresh: Data, nowSec: UInt32) -> UInt32 {
        token = fresh
        expiresAt = nowSec &+ ttlSec
        live = true
        return expiresAt
    }

    /// Whether this is the code being shown and still valid; a token is accepted at most once.
    public mutating func accept(_ offered: Data, nowSec: UInt32) -> Bool {
        guard live, nowSec < expiresAt, Self.equalInConstantTime(token, offered) else { return false }
        live = false
        return true
    }

    /// Forgets the code: Visible Nearby turned off, or the person closed it.
    public mutating func clear() {
        live = false
        token = Data()
    }

    private static func equalInConstantTime(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        return zip(a, b).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0
    }
}

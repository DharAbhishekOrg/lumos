/// Lumos - LumosProtocol / The meet-by-code QR payload (CR-018), and the shown phone's one-use token.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-002
/// Threading: QrBootstrap is stateless; QrTokenBook is not thread-safe (the caller's queue)
/// Notes: WP-06 S11a, the Swift twin of the Go qr package, exactly as CR-018
/// (accepted 2026-12-18) lays it out: version (1), kind (1 = meet by code; 2
/// reserved for the safety-code scan and refused like any other), the shower's
/// current rotating EID (12), a fresh one-use token (QR_TOKEN_BYTES) and the
/// expiry, absolute Unix seconds, 8 bytes big-endian - 38 bytes, carried in
/// the QR as binary with no text wrapper. Decoding checks length, then
/// version, then kind, before anything connects; the scanner refuses a code
/// when now > expiry + MESH_CLOCK_SKEW_SEC. No lasting identifier is ever in it
/// (SRS-NFR-PRI-002). The shown phone is the authority on its token: accepted
/// once, before the expiry on its own clock, forgotten when a new code is
/// shown or Visible Nearby turns off; a wrong token does not use the code up.
/// Replayed against test-vectors/transport/qr_bootstrap.json.

import Foundation
import LumosProtocolGenerated

/// The meet-by-code QR codec.
public enum QrBootstrap {

    /// The only payload version this build writes and reads.
    public static let version: UInt8 = 1
    /// The meet-by-code kind (CR-018; 2 is reserved for the safety-code scan).
    public static let kindMeet: UInt8 = 1
    /// The rendezvous token width (QR_TOKEN_BYTES).
    public static let tokenLen = LumosConstants.qrTokenBytesDefault
    /// Version, kind, EID, token and an 8-byte expiry (38).
    public static let payloadLen = 2 + Hello.eidLen + tokenLen + 8

    /// What decoding made of the scanned bytes; the raw value is the vectors' word for it.
    public enum Result: String, Sendable {
        /// A well-formed meet-by-code payload of this version.
        case ok
        /// Any payload that is not exactly payloadLen bytes.
        case wrongLength = "wrong_length"
        /// A payload of another version.
        case unsupportedVersion = "unsupported_version"
        /// A payload of another kind (the reserved safety-code scan, say).
        case unsupportedKind = "unsupported_kind"
    }

    /// What a meet-by-code QR carries.
    public struct Meet: Equatable, Sendable {
        /// The shown phone's current rotating EID.
        public let eid: Data
        /// The fresh one-use token.
        public let token: Data
        /// The expiry, Unix seconds.
        public let expiresAt: UInt64

        /// - Parameters:
        ///   - eid: the rotating EID (Hello.eidLen bytes)
        ///   - token: the token (tokenLen bytes)
        ///   - expiresAt: the expiry, Unix seconds
        public init(eid: Data, token: Data, expiresAt: UInt64) {
            precondition(eid.count == Hello.eidLen && token.count == QrBootstrap.tokenLen)
            self.eid = eid
            self.token = token
            self.expiresAt = expiresAt
        }
    }

    /// - Parameter meet: the payload
    /// - Returns: the 38 bytes the QR carries
    public static func encode(_ meet: Meet) -> Data {
        var b = Data([version, kindMeet])
        b.append(meet.eid)
        b.append(meet.token)
        withUnsafeBytes(of: meet.expiresAt.bigEndian) { b.append(contentsOf: $0) }
        return b
    }

    /// - Parameter b: the scanned bytes
    /// - Returns: what they are, with the payload only when ok
    public static func decode(_ b: Data) -> (Result, Meet?) {
        guard b.count == payloadLen else { return (.wrongLength, nil) }
        let bytes = [UInt8](b)
        guard bytes[0] == version else { return (.unsupportedVersion, nil) }
        guard bytes[1] == kindMeet else { return (.unsupportedKind, nil) }
        let eid = Data(bytes[2..<2 + Hello.eidLen])
        let token = Data(bytes[2 + Hello.eidLen..<2 + Hello.eidLen + tokenLen])
        let expiry = bytes[(payloadLen - 8)...].reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        return (.ok, Meet(eid: eid, token: token, expiresAt: expiry))
    }

    /// The scanner's check: refused when now is past the expiry by more than
    /// the allowed clock skew (MESH_CLOCK_SKEW_SEC).
    public static func expired(_ meet: Meet, nowSec: UInt64) -> Bool {
        let (limit, overflow) = meet.expiresAt.addingReportingOverflow(UInt64(LumosConstants.meshClockSkewSecDefault))
        return !overflow && nowSec > limit
    }
}

/// The one code a phone is showing.
public struct QrTokenBook {

    private let ttlSec: UInt64
    private var token = Data()
    private var expiresAt: UInt64 = 0
    private var live = false

    /// - Parameter ttlSec: how long a code lasts (QR_BOOTSTRAP_TTL_SEC)
    public init(ttlSec: UInt64) {
        self.ttlSec = ttlSec
    }

    /// Starts showing a new code; any earlier one is forgotten.
    /// - Returns: the code's expiry, for the payload
    public mutating func show(_ fresh: Data, nowSec: UInt64) -> UInt64 {
        token = fresh
        expiresAt = nowSec &+ ttlSec
        live = true
        return expiresAt
    }

    /// Whether this is the code being shown and still valid; a token is accepted at most once.
    public mutating func accept(_ offered: Data, nowSec: UInt64) -> Bool {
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

/// Lumos - ios-app/shell / Showing and checking a chat's safety code (CR-020), and the Verified mark it sets.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
/// ADRs: ADR-005, ADR-019
/// Threading: the chat lane (reads and writes the store)
/// Notes: WP-06 S11d2b, the twin of Android's SafetyCodes. show() makes a fresh
/// code for one chat: a new random nonce each time and an expiry
/// QR_BOOTSTRAP_TTL_SEC ahead, tagged with the pair's combined digest. scan()
/// reads bytes from the camera for the same chat: a QR that is not a safety
/// code, an expired code, a match or a mismatch. Only a match writes anything:
/// the chat's Verified mark, kept sealed in its conversation record and cleared
/// if the identity is re-pinned. A mismatch changes nothing.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// A chat's safety codes.
public final class SafetyCodes {

    /// What a scanned code says.
    public enum Outcome: Equatable, Sendable {
        /// The other phone holds the same pair: the chat is now Verified.
        case match
        /// It does not: someone may be in between, or it is another chat's code.
        case mismatch
        /// The code has run out: ask for a fresh one.
        case expired
        /// The bytes are not a safety code (another QR, or a meet-by-code QR).
        case notASafetyCode
        /// This phone has no conversation for the chat.
        case noConversation
    }

    /// A code to show.
    public struct Shown: Equatable, Sendable {
        /// The bytes to draw.
        public let payload: Data
        /// When it runs out, in milliseconds.
        public let expiresAtMillis: Int64

        /// - Parameters: see the properties
        public init(payload: Data, expiresAtMillis: Int64) {
            self.payload = payload
            self.expiresAtMillis = expiresAtMillis
        }
    }

    private let chat: ChatStore
    private let nonce: () -> Data
    private let now: () -> Int64

    /// - Parameters:
    ///   - chat: the chat store
    ///   - nonce: the nonce source (16 random bytes each call)
    ///   - clock: the millisecond clock
    public init(
        chat: ChatStore,
        nonce: @escaping () -> Data = {
            SymmetricKey(size: .init(bitCount: SafetyCode.nonceLen * 8)).withUnsafeBytes { Data($0) }
        },
        clock: @escaping () -> Int64
    ) {
        self.chat = chat
        self.nonce = nonce
        self.now = clock
    }

    /// A fresh code for a chat; nil for a conversation this device never accepted.
    public func show(matchID: Data) throws -> Shown? {
        guard let digest = try chat.safetyDigest(matchID: matchID) else { return nil }
        let expiresAt = UInt64(max(0, now() / 1000)) + UInt64(LumosConstants.qrBootstrapTTLSecDefault)
        let payload = SafetyCode.make(combined: digest, nonce: nonce(), expiresAt: expiresAt).encode()
        return Shown(payload: payload, expiresAtMillis: Int64(expiresAt) * 1000)
    }

    /// Checks a scanned code against a chat; a match marks the chat Verified.
    public func scan(matchID: Data, payload: Data) throws -> Outcome {
        let (result, decoded) = SafetyCode.decode(payload)
        guard result == .ok, let code = decoded else { return .notASafetyCode }
        guard let digest = try chat.safetyDigest(matchID: matchID) else { return .noConversation }
        switch code.check(combined: digest, nowSec: UInt64(max(0, now() / 1000))) {
        case .match: return try chat.markVerified(matchID: matchID) ? .match : .noConversation
        case .mismatch: return .mismatch
        case .expired: return .expired
        }
    }
}

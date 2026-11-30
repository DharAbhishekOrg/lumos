/// Lumos - ios-app/shell / One link's secrets for HELLO v2: the ephemeral key, and the ciphers it becomes.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-CRY-001, TRS-CRY-011, TRS-CRY-014, SRS-NFR-PRI-002
/// ADRs: ADR-015
/// Threading: serial-executor (the link's)
/// Notes: The Swift twin of Android's LinkKeyring. Made fresh for every link
/// (CR-011): a random CryptoKit X25519 ephemeral key whose public half goes
/// into this side's HELLO and ACK, the identity DH agreement (the long-term
/// private key stays behind the caller's closure), and this side's peer
/// identifier. derive() turns the four handshake payloads into a sealer and
/// an opener (LumosProtocol's LinkKeys and LinkCipher, held to the Go
/// vectors) and then drops the ephemeral key; a failed link drops it too.
/// CryptoKit key storage is zeroed when the last reference goes, so dropping
/// the reference is the wipe. Never stored, never logged.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// One link's ephemeral secret and, once derived, its ciphers.
public final class LinkKeyring {

    /// A link's two ciphers.
    public struct Ciphers {
        /// Seals what this side sends.
        public let sealer: LinkCipher.Sealer
        /// Opens what this side receives.
        public let opener: LinkCipher.Opener
    }

    private let identityDH: LinkKeys.Agreement
    private let ownPeerId: Data
    private var ephemeral: Curve25519.KeyAgreement.PrivateKey?
    /// The ephemeral public key for this side's HELLO.
    public let ephemeralPublic: Data

    /// - Parameters:
    ///   - identityDH: the identity DH agreement
    ///   - ownPeerId: this side's peer identifier
    ///   - ephemeral: a fresh key (tests pass one; devices let it default to random)
    public init(
        identityDH: @escaping LinkKeys.Agreement, ownPeerId: Data,
        ephemeral: Curve25519.KeyAgreement.PrivateKey = Curve25519.KeyAgreement.PrivateKey()
    ) {
        self.identityDH = identityDH
        self.ownPeerId = ownPeerId
        self.ephemeral = ephemeral
        self.ephemeralPublic = ephemeral.publicKey.rawRepresentation
    }

    /// Whether the ephemeral key is gone (keyed or failed).
    public var spent: Bool { ephemeral == nil }

    /// Derives the link's ciphers and drops the ephemeral key.
    /// - Throws: ``LumosCrypto/WireError`` with the exact stable code when the link must not be keyed
    public func derive(exchange: HelloExchange, peer: HelloExchange.Peer) throws -> Ciphers {
        defer { wipe() }
        guard let ephemeral, let answered = exchange.answeredHello, let sentAck = exchange.sentAck else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "keyring spent")
        }
        let keys = try LinkKeys.derive(
            own: LinkKeys.Side(hello: peer.helloBytes, ack: sentAck, peerId: ownPeerId),
            peer: LinkKeys.Side(hello: answered, ack: peer.ackBytes, peerId: peer.id),
            peerHelloAnswered: answered,
            secrets: LinkKeys.Secrets(
                identityDH: identityDH,
                ephemeral: { theirs in
                    let pub = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: theirs)
                    return try ephemeral.sharedSecretFromKeyAgreement(with: pub).withUnsafeBytes { Data($0) }
                }, ephemeralPublic: ephemeralPublic))
        return Ciphers(sealer: LinkCipher.Sealer(key: keys.send), opener: LinkCipher.Opener(key: keys.recv))
    }

    /// Drops the ephemeral key; a failed or keyed link calls this.
    public func wipe() {
        ephemeral = nil
    }
}

/// A link's exchange and the keyring its ephemeral key came from.
public struct LinkHandshake {
    /// The HELLO exchange.
    public let exchange: HelloExchange
    /// The link's secrets, or nil for a v1-only link.
    public let keyring: LinkKeyring?

    /// Creates a handshake.
    public init(exchange: HelloExchange, keyring: LinkKeyring?) {
        self.exchange = exchange
        self.keyring = keyring
    }
}

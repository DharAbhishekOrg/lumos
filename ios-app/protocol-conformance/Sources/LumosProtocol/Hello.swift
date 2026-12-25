/// Lumos - protocol-conformance / The canonical trust point: HELLO and HELLO_ACK.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-PROTO-017, TRS-PROTO-018, TRS-ENV-002, SRS-IDN-002
/// ADRs: ADR-002, ADR-008
/// Threading: serial-per-link
/// Notes: The Swift port of protocol/hello, held to
/// test-vectors/session/hello_exchange.json beside the Go reference and the
/// Java port. Everything the advertisement hinted is re-established HERE,
/// authenticated, before any presence card exists (TRS-PROTO-017); a hintless
/// peer - which is every iOS peer - walks the same path with a zero EID
/// (TRS-PROTO-018). Verification is CryptoKit's; SIGNING goes through a seam
/// closure because CryptoKit randomises Ed25519 signatures: an ACK built here
/// verifies everywhere but cannot byte-match the committed one, the
/// identity_binding precedent. Presence is granted only to a peer whose ACK
/// answers one's OWN outstanding HELLO; the bare replay fails with the nonce
/// code before any cryptography runs (TRS-ENV-002).

import CryptoKit
import Foundation
import LumosProtocolGenerated

/// The HELLO codec, v1 and v2: build, parse and authenticate (TRS-PROTO-017).
///
/// v2 (CR-011, ADR-015 option C) adds a per-link ephemeral X25519 public key
/// between the binding signature and the nonce, covered by the sender's ACK
/// signature. An ACK must be the same version as the HELLO it answers.
public enum Hello {

    /// The hello_v1 payload length.
    public static let helloLen = LumosConstants.helloV1LayoutTotalLen

    /// The hello_ack_v1 payload length.
    public static let ackLen = LumosConstants.helloAckV1LayoutTotalLen

    /// The rotating EID width inside the payload.
    public static let eidLen = LumosConstants.helloV1LayoutEIDLen

    /// The freshness nonce width.
    public static let nonceLen = LumosConstants.helloV1LayoutNonceLen

    /// The derived peer identifier width.
    public static let peerIdLen = LumosConstants.peerIDLenDefault

    static let helloV1 = 1

    /// The hello_v2 payload length.
    public static let helloV2Len = LumosConstants.helloV2LayoutTotalLen
    /// The hello_ack_v2 payload length.
    public static let ackV2Len = LumosConstants.helloAckV2LayoutTotalLen
    /// The ephemeral key width in a v2 payload.
    public static let ephLen = LumosConstants.helloV2LayoutEphPublicLen
    /// Hello version 1.
    public static let v1 = 1
    /// Hello version 2 (CR-011).
    public static let v2 = LumosConstants.helloV2LayoutHelloVersion
    /// Where the ephemeral key sits in a v2 payload: right after the binding signature.
    public static let ephOffset = 148
    static let authSigLen = LumosConstants.helloAckV1LayoutAuthSigLen

    /// The HELLO payload length of a version.
    public static func helloLen(for version: Int) -> Int {
        version == v2 ? helloV2Len : helloLen
    }

    /// The content HELLO and HELLO_ACK share, in either version.
    public struct Fields: Equatable, Sendable {
        /// The hello version these fields encode as (1 or 2).
        public let helloVersion: Int
        /// The ephemeral X25519 public key (zeros in v1).
        public let ephemeral: Data
        /// The encoded protocol version byte.
        public let protocolVersion: Int
        /// The capability bits.
        public let capabilityBits: Int
        /// The venue hint.
        public let venueHint: Int64
        /// The current rotating EID; zeros when hintless.
        public let eid: Data
        /// The raw Ed25519 identity public key.
        public let ed25519Public: Data
        /// The raw X25519 identity-DH public key.
        public let x25519Public: Data
        /// The ADR-008 binding signature.
        public let bindingSignature: Data
        /// The freshness nonce.
        public let nonce: Data

        /// Creates the field set.
        /// - Parameters:
        ///   - protocolVersion: the encoded protocol version byte
        ///   - capabilityBits: the capability bits
        ///   - venueHint: the venue hint
        ///   - eid: the current rotating EID; zeros when hintless
        ///   - ed25519Public: the raw Ed25519 identity public key
        ///   - x25519Public: the raw X25519 identity-DH public key
        ///   - bindingSignature: the ADR-008 binding signature
        ///   - nonce: the freshness nonce
        ///   - helloVersion: 1 (the default) or 2
        ///   - ephemeral: the v2 ephemeral public key; ignored for v1
        public init(
            protocolVersion: Int, capabilityBits: Int, venueHint: Int64,
            eid: Data, ed25519Public: Data, x25519Public: Data,
            bindingSignature: Data, nonce: Data,
            helloVersion: Int = Hello.v1, ephemeral: Data = Data(count: Hello.ephLen)
        ) {
            self.helloVersion = helloVersion
            self.ephemeral = helloVersion == Hello.v2 ? ephemeral : Data(count: Hello.ephLen)
            self.protocolVersion = protocolVersion
            self.capabilityBits = capabilityBits
            self.venueHint = venueHint
            self.eid = eid
            self.ed25519Public = ed25519Public
            self.x25519Public = x25519Public
            self.bindingSignature = bindingSignature
            self.nonce = nonce
        }

        /// This content with a different nonce.
        /// - Parameter freshNonce: the fresh nonce
        /// - Returns: a copy carrying freshNonce
        public func withNonce(_ freshNonce: Data) -> Fields {
            Fields(
                protocolVersion: protocolVersion, capabilityBits: capabilityBits,
                venueHint: venueHint, eid: eid, ed25519Public: ed25519Public,
                x25519Public: x25519Public, bindingSignature: bindingSignature,
                nonce: freshNonce, helloVersion: helloVersion, ephemeral: ephemeral)
        }

        /// These fields as v2 with a per-link ephemeral key.
        public func asV2(ephemeral: Data) -> Fields {
            Fields(
                protocolVersion: protocolVersion, capabilityBits: capabilityBits,
                venueHint: venueHint, eid: eid, ed25519Public: ed25519Public,
                x25519Public: x25519Public, bindingSignature: bindingSignature,
                nonce: nonce, helloVersion: Hello.v2, ephemeral: ephemeral)
        }

        /// These fields carrying the phone's current rotating EID (ADR-020), everything else unchanged.
        public func withEID(_ currentEID: Data) -> Fields {
            Fields(
                protocolVersion: protocolVersion, capabilityBits: capabilityBits,
                venueHint: venueHint, eid: currentEID, ed25519Public: ed25519Public,
                x25519Public: x25519Public, bindingSignature: bindingSignature,
                nonce: nonce, helloVersion: helloVersion, ephemeral: ephemeral)
        }

        /// These fields as v1, without an ephemeral key.
        public func asV1() -> Fields {
            Fields(
                protocolVersion: protocolVersion, capabilityBits: capabilityBits,
                venueHint: venueHint, eid: eid, ed25519Public: ed25519Public,
                x25519Public: x25519Public, bindingSignature: bindingSignature, nonce: nonce)
        }

        /// Serialises the fields in register layout order.
        /// - Returns: the payload bytes of this version
        public func encode() -> Data {
            var out = Data(capacity: Hello.helloLen(for: helloVersion))
            out.append(UInt8(protocolVersion & 0xFF))
            out.append(UInt8(helloVersion))
            out.append(UInt8((capabilityBits >> 8) & 0xFF))
            out.append(UInt8(capabilityBits & 0xFF))
            out.append(UInt8((venueHint >> 24) & 0xFF))
            out.append(UInt8((venueHint >> 16) & 0xFF))
            out.append(UInt8((venueHint >> 8) & 0xFF))
            out.append(UInt8(venueHint & 0xFF))
            out.append(eid)
            out.append(ed25519Public)
            out.append(x25519Public)
            out.append(bindingSignature)
            if helloVersion == Hello.v2 {
                out.append(ephemeral)
            }
            out.append(nonce)
            return out
        }
    }

    /// Derives the public peer identifier from identity material alone
    /// (SRS-IDN-002): peerIdLen bytes of SHA-256(PEER_ID_KDF_INFO | edPublic).
    /// - Parameter ed25519Public: the raw Ed25519 identity public key
    /// - Returns: the identifier, stable across EID rotations (SRS-NBY-006)
    public static func peerId(_ ed25519Public: Data) -> Data {
        LumosCrypto.sha256(Data(LumosConstants.peerIDKdfInfoValue.utf8) + ed25519Public)
            .prefix(peerIdLen)
    }

    /// Decodes and authenticates a received HELLO: structure, version and the
    /// ADR-008 binding. A valid HELLO proves an identity EXISTS, never that it
    /// is live on this link.
    /// - Parameter data: the payload bytes
    /// - Returns: the decoded fields
    /// - Throws: ``LumosCrypto/WireError`` with the exact stable code
    public static func parseHello(_ data: Data) throws -> Fields {
        guard data.count >= 2 else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "hello length")
        }
        let f = try parseFields(data)
        try verifyBinding(f)
        return f
    }

    /// The exact byte string the ACK signature covers.
    /// - Parameters:
    ///   - helloBytes: the initiator's exact HELLO payload bytes
    ///   - ackFields: the ACK's field bytes, before the signature
    /// - Returns: the message to sign or verify
    public static func ackAuthMessage(helloBytes: Data, ackFields: Data) -> Data {
        Data(LumosConstants.helloAuthInfoValue.utf8)
            + LumosCrypto.sha256(helloBytes) + ackFields
    }

    /// Answers a received HELLO with this side's fields, signed by its identity.
    /// - Parameters:
    ///   - responder: this side's fields
    ///   - helloBytes: the initiator's exact HELLO payload bytes
    ///   - signer: the Ed25519 identity signer seam
    /// - Returns: the hello_ack_v1 bytes
    /// - Throws: whatever the signing seam throws
    public static func buildAck(
        responder: Fields, helloBytes: Data,
        signer: (Data) throws -> Data
    ) rethrows -> Data {
        let fields = responder.encode()
        return fields + (try signer(ackAuthMessage(helloBytes: helloBytes, ackFields: fields)))
    }

    /// Authenticates a received HELLO_ACK against one's OWN sent HELLO bytes.
    /// On success the returned fields are an authenticated, LIVE peer - the
    /// only thing presence may be built from (TRS-ENV-002).
    /// - Parameters:
    ///   - ownHelloBytes: the HELLO this side actually sent
    ///   - ackBytes: the received ACK
    /// - Returns: the authenticated fields
    /// - Throws: ``LumosCrypto/WireError`` with the exact stable code
    public static func verifyAck(ownHelloBytes: Data, ackBytes: Data) throws -> Fields {
        guard ownHelloBytes.count >= 2 else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "own hello")
        }
        let version = Int([UInt8](ownHelloBytes)[1])
        let fieldsLen = helloLen(for: version)
        guard ackBytes.count == fieldsLen + authSigLen else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "ack length")
        }
        let bytes = [UInt8](ackBytes)
        guard Int(bytes[1]) == version else {
            // An ACK answers in the version of the HELLO it answers.
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "ack version differs from the hello")
        }
        let fieldBytes = Data(bytes[0..<fieldsLen])
        let f = try parseFields(fieldBytes)
        try verifyBinding(f)
        guard
            LumosCrypto.ed25519Verify(
                publicKeyRaw: f.ed25519Public,
                message: ackAuthMessage(helloBytes: ownHelloBytes, ackFields: fieldBytes),
                signature: Data(bytes[fieldsLen..<bytes.count]))
        else {
            throw LumosCrypto.WireError(LumosErrors.errHelloSignatureInvalid, "ack auth signature")
        }
        return f
    }

    private static func parseFields(_ data: Data) throws -> Fields {
        let bytes = [UInt8](data)
        let version = Int(bytes[1])
        guard version == helloV1 || version == v2 else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "unsupported hello version")
        }
        guard bytes.count == helloLen(for: version) else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "hello length")
        }
        let protocolVersion = Int(bytes[0])
        guard protocolVersion >> 4 == LumosConstants.protocolVersionMajor else {
            // The TRS-PROTO-017 in-band re-confirmation, same rule as the
            // frame header (ADR-007): a differing MAJOR nibble fails closed.
            throw LumosCrypto.WireError(LumosErrors.errHelloVersionUnsupported, "major version")
        }
        let venue =
            Int64(bytes[4]) << 24 | Int64(bytes[5]) << 16
            | Int64(bytes[6]) << 8 | Int64(bytes[7])
        return Fields(
            protocolVersion: protocolVersion,
            capabilityBits: Int(bytes[2]) << 8 | Int(bytes[3]),
            venueHint: venue,
            eid: Data(bytes[8..<20]),
            ed25519Public: Data(bytes[20..<52]),
            x25519Public: Data(bytes[52..<84]),
            bindingSignature: Data(bytes[84..<148]),
            nonce: Data(bytes[(bytes.count - nonceLen)..<bytes.count]),
            helloVersion: version,
            ephemeral: version == v2 ? Data(bytes[ephOffset..<(ephOffset + ephLen)]) : Data(count: ephLen))
    }

    private static func verifyBinding(_ f: Fields) throws {
        let message = Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + f.x25519Public
        guard
            LumosCrypto.ed25519Verify(
                publicKeyRaw: f.ed25519Public, message: message,
                signature: f.bindingSignature)
        else {
            throw LumosCrypto.WireError(LumosErrors.errHelloBindingInvalid, "identity binding")
        }
    }
}

/// Runs one link direction's HELLO/HELLO_ACK (TRS-PROTO-017).
public final class HelloExchange {

    /// An authenticated, live peer: the only product of a completed exchange.
    public struct Peer: Sendable {
        /// The authenticated hello fields.
        public let fields: Hello.Fields
        /// The SRS-IDN-002 identifier, stable across EID rotations.
        public let id: Data
        /// The peer's exact ACK, for the v2 link transcript.
        public let ackBytes: Data
        /// This side's HELLO that ACK answered.
        public let helloBytes: Data
    }

    private let signer: (Data) throws -> Data
    private var own: Hello.Fields
    private var outstanding: Data?
    private var restartPending = false
    /// The peer's HELLO this side answered, once onHello succeeded.
    public private(set) var answeredHello: Data?
    /// The ACK this side sent, once onHello succeeded.
    public private(set) var sentAck: Data?

    /// The hello version this side now speaks on the link.
    public var version: Int { own.helloVersion }

    /// Creates an exchange for one link direction.
    /// - Parameters:
    ///   - signer: this device's Ed25519 identity signer seam
    ///   - own: this device's hello fields template
    public init(signer: @escaping (Data) throws -> Data, own: Hello.Fields) {
        self.signer = signer
        self.own = own
    }

    /// Emits this side's HELLO with a fresh nonce and remembers it.
    /// - Parameter nonce: the fresh nonce; the source is the caller's
    /// - Returns: the HELLO payload bytes
    public func start(nonce: Data) -> Data {
        let hello = own.withNonce(nonce).encode()
        outstanding = hello
        return hello
    }

    /// Answers the peer's HELLO as the responder; the ACK grants nothing here.
    /// - Parameter helloBytes: the received HELLO payload
    /// - Returns: the ACK payload bytes
    /// - Throws: ``LumosCrypto/WireError`` or whatever the signer throws
    ///
    /// A v1 HELLO to a v2 side steps the link down: answered in v1, and
    /// ``restart()`` reports that this side's HELLO must be sent again (now
    /// v1). Such a link can grant a card, never keys.
    public func onHello(_ helloBytes: Data) throws -> Data {
        let peer = try Hello.parseHello(helloBytes)
        if peer.helloVersion == Hello.v1 && own.helloVersion == Hello.v2 {
            own = own.asV1()
            restartPending = outstanding != nil
            outstanding = nil
        }
        if peer.helloVersion == Hello.v2 && own.helloVersion == Hello.v1 {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "this side speaks hello v1 only")
        }
        let ack = try Hello.buildAck(responder: own, helloBytes: helloBytes, signer: signer)
        answeredHello = helloBytes
        sentAck = ack
        return ack
    }

    /// Reports, once, that a v1 peer stepped this exchange down after this
    /// side's v2 HELLO went out: the link must call start again.
    public func restart() -> Bool {
        let r = restartPending
        restartPending = false
        return r
    }

    /// Completes this side's exchange: the ACK must answer the HELLO this
    /// side actually has outstanding (TRS-ENV-002).
    /// - Parameter ackBytes: the received ACK payload
    /// - Returns: the authenticated, live peer
    /// - Throws: ``LumosCrypto/WireError`` with the exact stable code
    public func onAck(_ ackBytes: Data) throws -> Peer {
        guard let own = outstanding else {
            throw LumosCrypto.WireError(LumosErrors.errHelloNonceMismatch, "no outstanding hello")
        }
        let f = try Hello.verifyAck(ownHelloBytes: own, ackBytes: ackBytes)
        guard f.ed25519Public != self.own.ed25519Public else {
            // A mirror of our own identity is not a peer.
            throw LumosCrypto.WireError(LumosErrors.errHelloSignatureInvalid, "own identity echoed")
        }
        outstanding = nil
        return Peer(fields: f, id: Hello.peerId(f.ed25519Public), ackBytes: ackBytes, helloBytes: own)
    }
}

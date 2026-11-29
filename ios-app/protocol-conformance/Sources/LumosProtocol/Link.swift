/// Lumos - ios-app/protocol / The local link key and its sealed frames (HELLO v2, CR-011).
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-PROTO-003, TRS-CRY-001, TRS-CRY-011, TRS-CRY-013, TRS-CRY-014, SRS-NFR-PRI-002
/// ADRs: ADR-015
/// Threading: serial-per-link
/// Notes: The Swift port of protocol/link, rule for rule, held to
/// test-vectors/session/link_v2.json. Lower and higher are the two phones
/// ordered by peer identifier; DH1 = eph_lower x eph_higher, DH2 = id_lower x
/// eph_higher, DH3 = eph_lower x id_higher; salt = SHA-256(
/// LINK_TRANSCRIPT_INFO | hello_lower | ack_lower | hello_higher |
/// ack_higher); HKDF-SHA-256 to 64 bytes, lower-to-higher first. The identity
/// DH private key never enters here: the caller's agreement closure does that
/// one operation. Frames: ChaCha20-Poly1305, the full encoded header as AAD,
/// nonce = 8 zero bytes | sequence; the sealer counts from 0 and closes rather
/// than wrap; the opener takes only rising sequences and closes for good on
/// the first AEAD failure.

import Foundation
import LumosProtocolGenerated

/// The two direction keys of one HELLO v2 link, from this side's point of view.
public struct LinkKeys: Sendable {

    /// One direction's key width.
    public static let keyLen = 32

    /// One X25519 agreement with a private key the caller holds.
    public typealias Agreement = (Data) throws -> Data

    /// One side's sent payloads and identifier.
    public struct Side: Sendable {
        /// This side's HELLO exactly as sent (the one the peer's ACK answered).
        public let hello: Data
        /// This side's ACK exactly as sent.
        public let ack: Data
        /// This side's peer identifier.
        public let peerId: Data

        /// Creates a side.
        public init(hello: Data, ack: Data, peerId: Data) {
            self.hello = hello
            self.ack = ack
            self.peerId = peerId
        }
    }

    /// This side's secrets for one link: its two agreements and its ephemeral public key.
    public struct Secrets {
        /// The identity DH agreement.
        public let identityDH: Agreement
        /// The ephemeral agreement.
        public let ephemeral: Agreement
        /// The ephemeral public key carried in this side's payloads.
        public let ephemeralPublic: Data

        /// Creates the secrets.
        public init(identityDH: @escaping Agreement, ephemeral: @escaping Agreement, ephemeralPublic: Data) {
            self.identityDH = identityDH
            self.ephemeral = ephemeral
            self.ephemeralPublic = ephemeralPublic
        }
    }

    /// The key for frames this side sends.
    public let send: Data
    /// The key for frames this side receives.
    public let recv: Data

    /// The HKDF salt.
    public static func transcript(lower: Side, higher: Side) -> Data {
        LumosCrypto.sha256(Data(LumosConstants.linkTranscriptInfoValue.utf8)
            + lower.hello + lower.ack + higher.hello + higher.ack)
    }

    /// Derives this side's keys for a finished v2 link.
    /// - Throws: ``LumosCrypto/WireError`` with the exact stable code
    public static func derive(own: Side, peer: Side, peerHelloAnswered: Data, secrets: Secrets) throws -> LinkKeys {
        try check(own: own, peer: peer, answered: peerHelloAnswered, ownEphemeralPublic: secrets.ephemeralPublic)
        let ownIdentityDH = secrets.identityDH
        let ownEphemeral = secrets.ephemeral
        let order = compare(own.peerId, peer.peerId)
        guard order != 0 else {
            throw LumosCrypto.WireError(LumosErrors.errHelloSignatureInvalid, "a link to oneself")
        }
        let ownIsLower = order < 0
        let peerEph = eph(peer.ack)
        let peerIdDH = Data([UInt8](peer.ack)[52..<84])
        var ikm = Data(repeating: UInt8(LumosConstants.x3dhFPrefixFillByte), count: LumosConstants.x3dhFPrefixLen)
        ikm.append(try dh(ownEphemeral, peerEph))
        if ownIsLower {
            ikm.append(try dh(ownIdentityDH, peerEph))
            ikm.append(try dh(ownEphemeral, peerIdDH))
        } else {
            ikm.append(try dh(ownEphemeral, peerIdDH))
            ikm.append(try dh(ownIdentityDH, peerEph))
        }
        let salt = ownIsLower ? transcript(lower: own, higher: peer) : transcript(lower: peer, higher: own)
        let okm = LumosCrypto.hkdf(ikm: ikm, salt: salt,
                                   info: Data(LumosConstants.linkKeyKdfInfoValue.utf8), length: 2 * keyLen)
        ikm.resetBytes(in: 0..<ikm.count)
        let lowToHigh = Data(okm.prefix(keyLen))
        let highToLow = Data(okm.suffix(keyLen))
        return ownIsLower ? LinkKeys(send: lowToHigh, recv: highToLow) : LinkKeys(send: highToLow, recv: lowToHigh)
    }

    private static func check(own: Side, peer: Side, answered: Data, ownEphemeralPublic: Data) throws {
        for payload in [own.hello, own.ack, peer.hello, peer.ack, answered]
        where payload.count < 2 || Int([UInt8](payload)[1]) != Hello.v2 {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "not a hello v2 link")
        }
        guard own.hello.count == Hello.helloV2Len, peer.hello.count == Hello.helloV2Len,
              answered.count == Hello.helloV2Len,
              own.ack.count == Hello.ackV2Len, peer.ack.count == Hello.ackV2Len else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "hello v2 lengths")
        }
        guard eph(peer.ack) == eph(answered) else {
            throw LumosCrypto.WireError(LumosErrors.errHelloSignatureInvalid, "ephemeral differs between hello and ack")
        }
        guard peer.hello == answered else {
            throw LumosCrypto.WireError(LumosErrors.errHelloSignatureInvalid,
                                        "transcript hello differs from the answered one")
        }
        guard eph(own.ack) == ownEphemeralPublic, eph(own.hello) == ownEphemeralPublic else {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "own ephemeral not in own payloads")
        }
    }

    private static func eph(_ payload: Data) -> Data {
        Data([UInt8](payload)[Hello.ephOffset..<(Hello.ephOffset + Hello.ephLen)])
    }

    private static func compare(_ a: Data, _ b: Data) -> Int {
        for (x, y) in zip(a, b) where x != y {
            return x < y ? -1 : 1
        }
        return a.count == b.count ? 0 : (a.count < b.count ? -1 : 1)
    }

    private static func dh(_ agree: Agreement, _ pub: Data) throws -> Data {
        let out: Data
        do {
            out = try agree(pub)
        } catch {
            throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "low-order point")
        }
        var acc: UInt8 = 0
        for byte in out { acc |= byte }
        guard acc != 0 else { throw LumosCrypto.WireError(LumosErrors.errHelloMalformed, "low-order point") }
        return out
    }
}

/// Seals and opens one link's frames.
public enum LinkCipher {

    /// What sealing adds to a payload.
    public static let tagLen = 16

    /// The 12-byte nonce for a sequence: 8 zero bytes then the sequence.
    public static func nonce(_ sequence: UInt32) -> Data {
        var out = Data(count: LumosConstants.linkAeadNonceLayoutZeroPrefixLen)
        withUnsafeBytes(of: sequence.bigEndian) { out.append(contentsOf: $0) }
        return out
    }

    /// Seals the frames this side sends.
    public final class Sealer {
        private var key: Data
        private var next: UInt64 = 0
        private var closed = false

        /// - Parameter key: this direction's key
        public init(key: Data) {
            self.key = key
        }

        /// Seals one frame; the header's sequence is set here.
        /// - Throws: ``LumosCrypto/WireError`` on a bound breach or a closed link
        public func seal(header: FrameHeader, plaintext: Data) throws -> Data {
            guard !closed, next < UInt64(UInt32.max) else {
                closed = true
                throw LumosCrypto.WireError(LumosErrors.errCryptoAeadAuthFailed, "link sequence exhausted")
            }
            var header = header
            header.sequence = UInt32(next)
            let encoded = try FrameCodec.encode(header: header, payload: Data(count: plaintext.count + tagLen))
            let aad = encoded.prefix(LumosConstants.frameHeaderLenBytesDefault)
            let sealed = try LumosCrypto.aeadSeal(key: key, nonce: nonce(header.sequence),
                                                  plaintext: plaintext, aad: Data(aad))
            next += 1
            return Data(aad) + sealed
        }

        /// Zeroes the key; the sealer is closed afterwards.
        public func wipe() {
            key.resetBytes(in: 0..<key.count)
            closed = true
        }

        /// For tests: jump the counter.
        func skip(to sequence: UInt64) {
            next = sequence
        }
    }

    /// Opens the frames this side receives.
    public final class Opener {
        private var key: Data
        private var last: UInt32?
        private var closed = false

        /// - Parameter key: the other direction's key
        public init(key: Data) {
            self.key = key
        }

        /// Decodes and authenticates one frame.
        /// - Returns: the frame with its plaintext payload
        /// - Throws: errCryptoReplay, errCryptoAeadAuthFailed or a framing code
        public func open(_ encoded: Data) throws -> Frame {
            guard !closed else { throw LumosCrypto.WireError(LumosErrors.errCryptoAeadAuthFailed, "aead rejected") }
            let frame = try FrameCodec.decode(encoded)
            if let last, frame.header.sequence <= last {
                throw LumosCrypto.WireError(LumosErrors.errCryptoReplay, "sequence not above the last accepted")
            }
            let plaintext: Data
            do {
                plaintext = try LumosCrypto.aeadOpen(
                    key: key, nonce: nonce(frame.header.sequence), ciphertext: frame.payload,
                    aad: Data(encoded.prefix(LumosConstants.frameHeaderLenBytesDefault)))
            } catch {
                closed = true
                throw LumosCrypto.WireError(LumosErrors.errCryptoAeadAuthFailed, "aead rejected")
            }
            last = frame.header.sequence
            return Frame(header: frame.header, payload: plaintext)
        }

        /// Zeroes the key; the opener is closed afterwards.
        public func wipe() {
            key.resetBytes(in: 0..<key.count)
            closed = true
        }
    }
}

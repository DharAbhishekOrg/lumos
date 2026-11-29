/// Lumos - ios-app/shell / A HELLO v2 link on iPhone: keyed between v2 phones, a card and nothing more for an old one.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-PROTO-003, TRS-PROTO-017, TRS-CRY-011, TRS-CRY-013, SRS-NFR-PRI-002, TRS-TST-001
/// ADRs: ADR-015
/// Threading: test-only
/// Notes: The same three cases as Android's LinkSessionKeyedTest, over two
/// real LinkSessions with real keyrings (CryptoKit), frames carried between
/// them directly. The protocol vectors prove the bytes; this proves the
/// session uses them.

import Foundation
import CryptoKit
import XCTest
import LumosProtocol
import LumosProtocolGenerated
@testable import LumosAppShell

/// One identity that keys its links.
private struct KeyedParty {
    let fields: Hello.Fields
    let signing: Curve25519.Signing.PrivateKey
    let agreement: Curve25519.KeyAgreement.PrivateKey

    init(index: Int) throws {
        let signing = Curve25519.Signing.PrivateKey()
        let agreement = Curve25519.KeyAgreement.PrivateKey()
        let xPublic = agreement.publicKey.rawRepresentation
        let binding = try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic)
        self.signing = signing
        self.agreement = agreement
        self.fields = Hello.Fields(protocolVersion: LumosConstants.protocolVersionEncoded, capabilityBits: index,
                                   venueHint: 0, eid: Data(count: Hello.eidLen),
                                   ed25519Public: signing.publicKey.rawRepresentation,
                                   x25519Public: xPublic, bindingSignature: binding,
                                   nonce: Data(count: Hello.nonceLen))
    }

    func v1Exchange() -> HelloExchange {
        let key = signing
        return HelloExchange(signer: { try key.signature(for: $0) }, own: fields)
    }

    func freshHandshake() -> LinkHandshake {
        let key = signing
        let dh = agreement
        let keyring = LinkKeyring(identityDH: { peer in
            try dh.sharedSecretFromKeyAgreement(with: try Curve25519.KeyAgreement.PublicKey(rawRepresentation: peer))
                .withUnsafeBytes { Data($0) }
        }, ownPeerId: Hello.peerId(fields.ed25519Public))
        return LinkHandshake(exchange: HelloExchange(signer: { try key.signature(for: $0) },
                                                     own: fields.asV2(ephemeral: keyring.ephemeralPublic)),
                             keyring: keyring)
    }
}

final class LinkSessionKeyedTests: XCTestCase {

    private let timeout: Int64 = 10_000
    private let t0: Int64 = 1_000_000
    private var toPeripheral: [Data] = []
    private var toCentral: [Data] = []

    private static func nonce() -> Data {
        Data((0..<Hello.nonceLen).map { _ in UInt8.random(in: 0...255) })
    }

    private func keyed(_ role: LinkSession.Role, _ handshake: LinkHandshake) -> LinkSession {
        LinkSession(role: role, exchange: handshake.exchange,
                    outbox: { [unowned self] frame in
                        if role == .central { toPeripheral.append(frame) } else { toCentral.append(frame) }
                    },
                    nonces: Self.nonce, timeoutMillis: timeout, keyring: handshake.keyring)
    }

    private func pump(_ c: LinkSession, _ p: LinkSession) {
        while !toPeripheral.isEmpty || !toCentral.isEmpty {
            if !toPeripheral.isEmpty { p.onFrame(toPeripheral.removeFirst(), nowMillis: t0) }
            if !toCentral.isEmpty { c.onFrame(toCentral.removeFirst(), nowMillis: t0) }
        }
    }

    private static func header() -> FrameHeader {
        FrameHeader(type: MessageClass.interestRequest.rawValue,
                    flags: UInt16(LumosConstants.frameFlagLocalOnlyDefault), sessionID: Data(count: 16),
                    messageID: Data(count: 16), expirySeconds: UInt32(LumosConstants.meshFrameTTLSecDefault))
    }

    private func code(_ body: () throws -> Any) -> String? {
        do {
            _ = try body()
            return nil
        } catch let error as LumosCrypto.WireError {
            return error.code
        } catch {
            return "other"
        }
    }

    func testTwoV2PhonesKeyTheLinkAndASealedFrameCrossesEachWayOnce() throws {
        let c = keyed(.central, try KeyedParty(index: 1).freshHandshake())
        let p = keyed(.peripheral, try KeyedParty(index: 3).freshHandshake())
        c.open(nowMillis: t0)
        pump(c, p)

        XCTAssertEqual(c.state, .done)
        XCTAssertEqual(p.state, .done)
        XCTAssertTrue(c.encrypted && p.encrypted)
        let preview = Data("lumos-profile/1\nfield\tALIAS\tSTATED\tAsha\n".utf8)
        let sealed = try c.seal(header: Self.header(), plaintext: preview)
        XCTAssertNil(sealed.range(of: Data("Asha".utf8)), "nothing readable on the radio")
        XCTAssertEqual(try p.open(sealed).payload, preview)
        XCTAssertEqual(code { try p.open(sealed) }, LumosErrors.errCryptoReplay)
        let back = try p.seal(header: Self.header(), plaintext: Data("hi".utf8))
        XCTAssertEqual(try c.open(back).payload, Data("hi".utf8))
        let second = try p.seal(header: Self.header(), plaintext: Data("again".utf8))
        XCTAssertEqual(code { try p.open(second) }, LumosErrors.errCryptoAeadAuthFailed, "the other direction's key")
    }

    func testAnOldV1PhoneIsACardButNothingCanBeSealedToIt() throws {
        let c = keyed(.central, try KeyedParty(index: 1).freshHandshake())
        let old = try KeyedParty(index: 2).v1Exchange()
        c.open(nowMillis: t0)
        toPeripheral.removeAll() // the old phone cannot read our v2 HELLO; it says its own v1 HELLO
        c.onFrame(try FrameCodec.encode(header: FrameHeader(type: MessageClass.hello.rawValue,
                                                            sessionID: Data(count: 16), messageID: Data(count: 16)),
                                        payload: old.start(nonce: Self.nonce())), nowMillis: t0)

        let ack = try FrameCodec.decode(toPeripheral.removeFirst()).payload
        XCTAssertEqual(ack.count, Hello.ackLen, "answered in v1")
        let ourV1Hello = try FrameCodec.decode(toPeripheral.removeFirst()).payload
        XCTAssertEqual(ourV1Hello.count, Hello.helloLen, "and our HELLO said again in v1")
        c.onFrame(try FrameCodec.encode(header: FrameHeader(type: MessageClass.helloAck.rawValue,
                                                            sessionID: Data(count: 16), messageID: Data(count: 16)),
                                        payload: try old.onHello(ourV1Hello)), nowMillis: t0)

        XCTAssertEqual(c.state, .done, "a card")
        XCTAssertFalse(c.encrypted)
        XCTAssertEqual(code { try c.seal(header: Self.header(), plaintext: Data([1])) },
                       LumosErrors.errCryptoAeadAuthFailed)
    }

    func testTheEphemeralKeyIsGoneOnceKeyedAndWhenALinkFails() throws {
        let a = try KeyedParty(index: 1).freshHandshake()
        let b = try KeyedParty(index: 3).freshHandshake()
        let c = keyed(.central, a)
        let p = keyed(.peripheral, b)
        c.open(nowMillis: t0)
        pump(c, p)
        XCTAssertTrue(c.encrypted)
        XCTAssertTrue(a.keyring?.spent == true)

        let lonely = try KeyedParty(index: 5).freshHandshake()
        let timedOut = LinkSession(role: .central, exchange: lonely.exchange, outbox: { _ in },
                                   nonces: Self.nonce, timeoutMillis: timeout, keyring: lonely.keyring)
        timedOut.open(nowMillis: t0)
        timedOut.tick(nowMillis: t0 + timeout)
        XCTAssertEqual(timedOut.state, .failed)
        XCTAssertTrue(lonely.keyring?.spent == true)
    }
}

/// Lumos - ios-app/protocol-conformance / Holds the Swift link key and sealed frames to the committed vectors (CR-011).
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-PROTO-003, TRS-PROTO-017, TRS-CRY-011, TRS-CRY-013, TRS-CRY-014, TRS-TST-001, TRS-CONST-005
/// ADRs: ADR-015
/// Threading: test-only
/// Notes: CryptoKit randomises Ed25519 signatures, so (the hello_exchange
/// precedent) the iPhone reproduces the HELLOs byte for byte, VERIFIES the
/// committed ACKs, and derives the keys from the committed handshake bytes:
/// both sides must reach the committed keys and transcript, the committed
/// frames must open to their plaintexts and reseal byte for byte, the v1
/// step-down must replay (its ACK is checked by verification, not bytes), and
/// every negative must fail with its exact code.

import XCTest
import Foundation
import CryptoKit
import LumosProtocolGenerated
@testable import LumosProtocol

final class LinkConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/session/link_v2.json"

    private struct Party {
        let exchange: HelloExchange
        let idScalar: Data
        let ephScalar: Data
        let ephPublic: Data
        let peerId: Data

        init(_ p: [String: Any]) throws {
            let signing = try Curve25519.Signing.PrivateKey(rawRepresentation: try Vectors.hex(p, "testonly_ed_seed_hex"))
            idScalar = try Vectors.hex(p, "testonly_x_scalar_hex")
            ephScalar = try Vectors.hex(p, "testonly_eph_scalar_hex")
            ephPublic = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: ephScalar).publicKey.rawRepresentation
            peerId = try Vectors.hex(p, "peer_id_hex")
            let fields = Hello.Fields(
                protocolVersion: LumosConstants.protocolVersionEncoded,
                capabilityBits: try Vectors.int(p, "capability_bits"),
                venueHint: Int64(try Vectors.int(p, "venue_hint")),
                eid: try Vectors.hex(p, "eid_hex"), ed25519Public: try Vectors.hex(p, "ed_public_hex"),
                x25519Public: try Vectors.hex(p, "x_public_hex"),
                bindingSignature: try Vectors.hex(p, "binding_sig_hex"),
                nonce: Data(count: Hello.nonceLen)
            ).asV2(ephemeral: ephPublic)
            exchange = HelloExchange(signer: { message in try signing.signature(for: message) }, own: fields)
        }

        var identity: LinkKeys.Agreement {
            { [idScalar] peer in try LumosCrypto.x25519(privateKeyRaw: idScalar, publicKeyRaw: peer) }
        }

        var ephemeral: LinkKeys.Agreement {
            { [ephScalar] peer in try LumosCrypto.x25519(privateKeyRaw: ephScalar, publicKeyRaw: peer) }
        }

        var secrets: LinkKeys.Secrets {
            LinkKeys.Secrets(identityDH: identity, ephemeral: ephemeral, ephemeralPublic: ephPublic)
        }
    }

    private struct Link {
        let ini: Party
        let res: Party
        let iSide: LinkKeys.Side
        let rSide: LinkKeys.Side
        let iHello: Data
        let rHello: Data

        func initiatorKeys() throws -> LinkKeys {
            try LinkKeys.derive(own: iSide, peer: rSide, peerHelloAnswered: rHello, secrets: ini.secrets)
        }

        func responderKeys() throws -> LinkKeys {
            try LinkKeys.derive(own: rSide, peer: iSide, peerHelloAnswered: iHello, secrets: res.secrets)
        }
    }

    private func replay(_ file: [String: Any]) throws -> Link {
        let ini = try Party(try Vectors.object(file, "initiator"))
        let res = try Party(try Vectors.object(file, "responder"))
        let ex = try Vectors.object(file, "exchange")
        let iHello = ini.exchange.start(nonce: try Vectors.hex(ex, "initiator_nonce_hex"))
        XCTAssertEqual(try Vectors.string(ex, "initiator_hello_hex"), Hex.encode(iHello))
        let rHello = res.exchange.start(nonce: try Vectors.hex(ex, "responder_nonce_hex"))
        XCTAssertEqual(try Vectors.string(ex, "responder_hello_hex"), Hex.encode(rHello))
        let rAck = try Vectors.hex(ex, "responder_ack_hex")
        let iAck = try Vectors.hex(ex, "initiator_ack_hex")
        let iPeer = try ini.exchange.onAck(rAck)
        let rPeer = try res.exchange.onAck(iAck)
        XCTAssertEqual(iPeer.id, res.peerId)
        XCTAssertEqual(rPeer.id, ini.peerId)
        // CryptoKit's own ACKs differ in their signatures but must verify the other way.
        _ = try Hello.verifyAck(ownHelloBytes: rHello, ackBytes: try ini.exchange.onHello(rHello))
        return Link(
            ini: ini, res: res, iSide: LinkKeys.Side(hello: iHello, ack: iAck, peerId: ini.peerId),
            rSide: LinkKeys.Side(hello: rHello, ack: rAck, peerId: res.peerId), iHello: iHello, rHello: rHello)
    }

    func testTheKeysAndFramesReplayByteForByte() throws {
        let file = try Vectors.load(path, root: root)
        let link = try replay(file)
        let iKeys = try link.initiatorKeys()
        let rKeys = try link.responderKeys()
        let keys = try Vectors.object(file, "keys")
        let initiatorLower = try Vectors.string(keys, "lower") == "initiator"
        let lowToHigh = try Vectors.string(keys, "key_lower_to_higher_hex")
        let highToLow = try Vectors.string(keys, "key_higher_to_lower_hex")
        XCTAssertEqual(Hex.encode(iKeys.send), initiatorLower ? lowToHigh : highToLow)
        XCTAssertEqual(Hex.encode(iKeys.recv), initiatorLower ? highToLow : lowToHigh)
        XCTAssertEqual(iKeys.send, rKeys.recv)
        XCTAssertEqual(iKeys.recv, rKeys.send)
        XCTAssertEqual(
            try Vectors.string(keys, "transcript_hex"),
            Hex.encode(
                initiatorLower
                    ? LinkKeys.transcript(lower: link.iSide, higher: link.rSide)
                    : LinkKeys.transcript(lower: link.rSide, higher: link.iSide)))

        let iSeal = LinkCipher.Sealer(key: iKeys.send)
        let rSeal = LinkCipher.Sealer(key: rKeys.send)
        let rOpen = LinkCipher.Opener(key: rKeys.recv)
        let iOpen = LinkCipher.Opener(key: iKeys.recv)
        for fr in try Vectors.array(file, "frames") {
            let fromInitiator = try Vectors.string(fr, "from") == "initiator"
            let committed = try Vectors.hex(fr, "frame_hex")
            let opened = try (fromInitiator ? rOpen : iOpen).open(committed)
            XCTAssertEqual(Hex.encode(opened.payload), try Vectors.string(fr, "plaintext_hex"))
            XCTAssertEqual(Int(opened.header.sequence), try Vectors.int(fr, "sequence"))
            let resealed = try (fromInitiator ? iSeal : rSeal).seal(header: opened.header, plaintext: opened.payload)
            XCTAssertEqual(Hex.encode(resealed), Hex.encode(committed), "frame reseals byte for byte")
        }
    }

    func testEveryNegativeFailsWithItsCode() throws {
        let file = try Vectors.load(path, root: root)
        let link = try replay(file)
        let rKeys = try link.responderKeys()
        let negatives = try Vectors.array(file, "negatives")
        XCTAssertFalse(negatives.isEmpty, "a family without negatives proves nothing")
        for n in negatives {
            let name = try Vectors.string(n, "name")
            let expected = try Vectors.string(n, "expected_error")
            do {
                switch try Vectors.string(n, "mode") {
                case "derive":
                    let answered =
                        n["peer_hello_answered_hex"] != nil
                        ? try Vectors.hex(n, "peer_hello_answered_hex") : link.rHello
                    let own = LinkKeys.Side(
                        hello: n["own_hello_hex"] != nil ? try Vectors.hex(n, "own_hello_hex") : link.iSide.hello,
                        ack: n["own_ack_hex"] != nil ? try Vectors.hex(n, "own_ack_hex") : link.iSide.ack,
                        peerId: link.iSide.peerId)
                    let peer = LinkKeys.Side(
                        hello: answered,
                        ack: n["peer_ack_hex"] != nil ? try Vectors.hex(n, "peer_ack_hex") : link.rSide.ack,
                        peerId: link.rSide.peerId)
                    _ = try LinkKeys.derive(
                        own: own, peer: peer, peerHelloAnswered: answered,
                        secrets: link.ini.secrets)
                case "open":
                    _ = try LinkCipher.Opener(key: rKeys.recv).open(try Vectors.hex(n, "frame_hex"))
                case "open_after":
                    let opener = LinkCipher.Opener(key: rKeys.recv)
                    for before in try Vectors.stringArray(n, "before_hex") {
                        _ = try opener.open(Hex.decode(before) ?? Data())
                    }
                    _ = try opener.open(try Vectors.hex(n, "frame_hex"))
                case "verify_ack":
                    _ = try Hello.verifyAck(
                        ownHelloBytes: try Vectors.hex(n, "own_hello_hex"),
                        ackBytes: try Vectors.hex(n, "payload_hex"))
                default:
                    XCTFail("\(name): unknown mode")
                }
                XCTFail("\(name): accepted")
            } catch let error as LumosCrypto.WireError {
                XCTAssertEqual(error.code, expected, name)
            }
        }
    }

    func testAV1PeerStepsTheLinkDown() throws {
        let file = try Vectors.load(path, root: root)
        let ini = try Party(try Vectors.object(file, "initiator"))
        let sd = try Vectors.object(file, "v1_step_down")
        _ = ini.exchange.start(nonce: try Vectors.hex(try Vectors.object(file, "exchange"), "initiator_nonce_hex"))
        let v1Hello = try Vectors.hex(sd, "v1_peer_hello_hex")
        let ack = try ini.exchange.onHello(v1Hello)
        XCTAssertEqual(ack.count, Hello.ackLen, "answered in v1")
        _ = try Hello.verifyAck(ownHelloBytes: v1Hello, ackBytes: ack)
        XCTAssertTrue(ini.exchange.restart())
        XCTAssertFalse(ini.exchange.restart(), "reported once")
        XCTAssertEqual(
            Hex.encode(ini.exchange.start(nonce: try Vectors.hex(sd, "restart_nonce_hex"))),
            try Vectors.string(sd, "restart_hello_hex"))
        XCTAssertEqual(ini.exchange.version, Hello.v1)
    }
}

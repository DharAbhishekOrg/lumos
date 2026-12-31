/// Lumos - ios-app/shell / ADR-016's consent link on iPhone: a sealed request reaches exactly the person it was for.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005, SRS-NFR-PRI-002, TRS-TST-001
/// ADRs: ADR-016, ADR-015
/// Threading: test-only
/// Notes: The same cases as Android's ConsentLinkTest and ConsentQueueTest,
/// over real engines with keyed identities and a scripted radio.

import Foundation
import CryptoKit
import XCTest
import LumosProtocol
import LumosProtocolGenerated
@testable import LumosAppShell

/// The radio between phones.
private final class Air {
    var byToken: [String: ConsentPhone] = [:]
    var peerHandle: [String: String] = [:]
    var owner: [String: ConsentPhone] = [:]
    var pending: [() -> Void] = []
    var onAir: [Data] = []
    var serverHandles = 0
    var now: Int64 = 1_000_000

    func flush() {
        while !pending.isEmpty { pending.removeFirst()() }
    }
}

/// One phone, with a log of what its consent listener heard.
private final class ConsentPhone: DiscoveryRadio, ConsentListener, RendezvousListener {
    let token: String
    let air: Air
    var engine: DiscoveryEngine!
    let peerId: Data
    var heard: [String] = []
    var received: [Data] = []
    var receivedIDs: [Data] = []
    var silent = false
    /// A phone that cannot see this one's advertisement, though this one sees it.
    weak var unseenBy: ConsentPhone?
    let kAdv = Data((0..<32).map { _ in UInt8.random(in: 0...255) })

    /// Each phone's own rotating EID: its token's first letter, then zeros.
    let eid: Data

    init(_ air: Air, token: String, keyed: Bool) throws {
        self.token = token
        self.air = air
        self.eid = Data([token.utf8.first ?? 0]) + Data(count: Hello.eidLen - 1)
        let signing = Curve25519.Signing.PrivateKey()
        let agreement = Curve25519.KeyAgreement.PrivateKey()
        let xPublic = agreement.publicKey.rawRepresentation
        let fields = Hello.Fields(
            protocolVersion: LumosConstants.protocolVersionEncoded, capabilityBits: 0, venueHint: 0,
            eid: eid, ed25519Public: signing.publicKey.rawRepresentation,
            x25519Public: xPublic,
            bindingSignature: try signing.signature(for: Data(LumosConstants.x3dhIdentityBindingInfoValue.utf8) + xPublic),
            nonce: Data(count: Hello.nonceLen))
        peerId = Hello.peerId(fields.ed25519Public)
        let ownPeerId = peerId
        let exchange = { HelloExchange(signer: { try signing.signature(for: $0) }, own: fields) }
        let handshake: () -> LinkHandshake = {
            guard keyed else { return LinkHandshake(exchange: exchange(), keyring: nil) }
            let keyring = LinkKeyring(
                identityDH: { peer in
                    try agreement.sharedSecretFromKeyAgreement(
                        with: try Curve25519.KeyAgreement.PublicKey(rawRepresentation: peer)
                    ).withUnsafeBytes { Data($0) }
                }, ownPeerId: ownPeerId)
            return LinkHandshake(
                exchange: HelloExchange(
                    signer: { try signing.signature(for: $0) },
                    own: fields.asV2(ephemeral: keyring.ephemeralPublic)),
                keyring: keyring)
        }
        engine = DiscoveryEngine(
            radio: self, freshExchange: exchange,
            nonces: { Data((0..<Hello.nonceLen).map { _ in UInt8.random(in: 0...255) }) },
            handshakeTimeoutMillis: 10_000, freshHandshake: handshake)
        engine.onConsent = self
        engine.rendezvous.listener = self
        air.byToken[token] = self
        engine.start()
    }

    var key: String { PresenceTable.keyFor(peerId: peerId) }

    func connect(handle: String, linkToken: String) {
        guard let target = air.byToken[linkToken] else { return }
        air.serverHandles += 1
        let server = "s\(air.serverHandles)"
        air.peerHandle["\(token)/\(handle)"] = "\(linkToken)/\(server)"
        air.peerHandle["\(linkToken)/\(server)"] = "\(token)/\(handle)"
        air.owner["\(token)/\(handle)"] = self
        air.owner["\(linkToken)/\(server)"] = target
        let now = air.now
        air.pending.append { [unowned self] in
            if target.silent {
                engine.onLinkClosed(handle: handle)  // a connect that never completes is reported closed
            } else {
                target.engine.onCentralSubscribed(handle: server, nowMillis: now)
                engine.onLinkReady(handle: handle, nowMillis: now)
            }
        }
    }

    func send(handle: String, frame: Data) {
        guard let to = air.peerHandle["\(token)/\(handle)"], let receiver = air.owner[to] else { return }
        let theirs = String(to.split(separator: "/")[1])
        let now = air.now
        air.onAir.append(frame)
        air.pending.append {
            if !receiver.silent { receiver.engine.onFrame(handle: theirs, frame: frame, nowMillis: now) }
        }
    }

    func disconnect(handle: String) {
        guard let to = air.peerHandle.removeValue(forKey: "\(token)/\(handle)") else { return }
        air.peerHandle[to] = nil
        guard let other = air.owner[to] else { return }
        let theirs = String(to.split(separator: "/")[1])
        air.pending.append { other.engine.onLinkClosed(handle: theirs) }
    }

    func met(peer: HelloExchange.Peer) { heard.append("met \(PresenceTable.keyFor(peerId: peer.id))") }
    func notConfirmed() { heard.append("not confirmed") }
    func shownTo(peer: HelloExchange.Peer) { heard.append("shown to \(PresenceTable.keyFor(peerId: peer.id))") }

    /// This phone's code: a fresh token, shown now.
    func showCode(_ fill: UInt8) -> QrBootstrap.Meet {
        let token = Data(repeating: fill, count: QrBootstrap.tokenLen)
        return QrBootstrap.Meet(eid: eid, token: token, expiresAt: engine.rendezvous.show(token, nowMillis: air.now))
    }

    func delivered(peerKey: String, messageClass: UInt8) { heard.append("delivered \(peerKey)") }
    func unreachable(peerKey: String, messageClass: UInt8) { heard.append("unreachable \(peerKey)") }
    func received(peer: HelloExchange.Peer, messageClass: UInt8, plaintext: Data) {
        heard.append("received \(PresenceTable.keyFor(peerId: peer.id)) \(messageClass)")
        received.append(plaintext)
    }

    func received(peer: HelloExchange.Peer, messageClass: UInt8, messageID: Data, plaintext: Data) {
        receivedIDs.append(messageID)
        received(peer: peer, messageClass: messageClass, plaintext: plaintext)
    }
}

final class ConsentLinkTests: XCTestCase {

    private let request = MessageClass.interestRequest.rawValue
    private let preview = Data("lumos-profile/1\nfield\tALIAS\tSTATED\tAsha\n".utf8)

    private func rounds(_ air: Air, _ count: Int, hinted: Bool = false) throws {
        for _ in 0..<count {
            for scanner in air.byToken.values {
                for other in air.byToken.values where scanner !== other && !other.silent && other.unseenBy !== scanner {
                    // Android phones broadcast a rotating EID: their triage key is the EID, not the address.
                    let hint = hinted ? try Adv.build(kAdv: other.kAdv, modeFlags: 0, epoch: 1) : nil
                    scanner.engine.onSighting(
                        BleSighting(
                            linkToken: other.token, serviceData: hint, rssiDbm: -50,
                            atMillis: air.now))
                }
            }
            for phone in air.byToken.values { phone.engine.tick(nowMillis: air.now) }
            air.flush()
            air.now += 1000
        }
    }

    func testARelayRouteCrossesTheSealedLinkAndOnlyTheCarriedClassesDo() throws {  // CR-005
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let route = Data("route".utf8)
        let relayRoute = MessageClass.relayRoute.rawValue

        XCTAssertTrue(
            asha.engine.sendConsent(peerKey: ravi.key, messageClass: relayRoute, plaintext: route, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(asha.heard, ["delivered \(ravi.key)"])
        XCTAssertEqual(ravi.heard, ["received \(asha.key) \(relayRoute)"])
        XCTAssertEqual(ravi.received, [route])

        for other in MessageClass.allCases {
            let carried = [
                MessageClass.interestRequest, .interestResponse, .relayRoute, .textMessage, .deliveryReceipt,
                .readReceipt
            ].contains(other)
            XCTAssertEqual(LinkSession.carries(other.rawValue), carried, "\(other)")
            if !carried {
                XCTAssertFalse(
                    asha.engine.sendConsent(
                        peerKey: ravi.key, messageClass: other.rawValue, plaintext: route, nowMillis: air.now),
                    "\(other) must not ride the consent link")
            }
        }
    }

    func testATextCarriesItsOwnMessageIDInTheSealedHeader() throws {  // TRS-TRN-010
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let id = Data(repeating: 0x5A, count: 16)
        let text = MessageClass.textMessage.rawValue
        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: text, messageID: id, plaintext: Data("envelope".utf8),
                nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(asha.heard, ["delivered \(ravi.key)"])
        XCTAssertEqual(ravi.receivedIDs.first, id, "the receiver sees the sender's message id")
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: text, messageID: Data(count: 15), plaintext: id, nowMillis: air.now),
            "a message id must be 16 bytes")
    }

    func testASealedRequestReachesExactlyThePersonItWasFor() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        let meera = try ConsentPhone(air, token: "M", keyed: true)
        try rounds(air, 4)

        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now))
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now), "one item per person at a time")
        try rounds(air, 3)

        XCTAssertEqual(asha.heard, ["delivered \(ravi.key)"])
        XCTAssertEqual(ravi.heard, ["received \(asha.key) \(request)"])
        XCTAssertEqual(ravi.received, [preview])
        XCTAssertTrue(meera.heard.isEmpty, "nobody else hears anything")
    }

    func testPhonesThatBroadcastAnEidAreDialledAtTheirRadioAddress() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4, hinted: true)
        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now))
        try rounds(air, 3, hinted: true)
        XCTAssertEqual(asha.heard, ["delivered \(ravi.key)"])
        XCTAssertEqual(ravi.heard, ["received \(asha.key) \(request)"])
    }

    func testOnlySomeoneOnACardNowCanBeSentARequest() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        ravi.silent = true
        try rounds(air, LumosConstants.presenceAgeoutSecDefault + 2)
        XCTAssertTrue(asha.engine.cards.isEmpty, "Ravi's card aged out")
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now), "SRS-MAT-001: only a currently or recently discovered peer")
        XCTAssertTrue(asha.heard.isEmpty)
    }

    func testSomeoneWhoLeftIsUnreachableAndHearsNothing() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        ravi.silent = true
        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now))
        try rounds(air, 2)
        XCTAssertEqual(asha.heard, ["unreachable \(ravi.key)"])
        XCTAssertTrue(ravi.heard.isEmpty)
    }

    func testSomeoneWhoDialledFirstIsSentTheRequestOnceThisPhoneReachesThem() throws {
        // The two-person journey's finding (2026-12-31): Ravi's phone dialled
        // first, so Asha has his card but no address. Her Interested must not
        // say "couldn't reach them" while he is right there.
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        ravi.unseenBy = asha
        try rounds(air, 4)
        XCTAssertTrue(
            asha.engine.cards.contains { $0.peerKey == ravi.key }, "his phone dialled hers, so she has his card")
        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now), "queued, not refused")
        try rounds(air, 3)
        XCTAssertTrue(asha.heard.isEmpty, "it waits for his address: neither delivered nor unreachable")
        XCTAssertTrue(ravi.heard.isEmpty, "and nothing was sent anywhere")
        ravi.unseenBy = nil
        try rounds(air, 4)
        XCTAssertEqual(asha.heard, ["delivered \(ravi.key)"])
        XCTAssertEqual(ravi.heard, ["received \(asha.key) \(request)"])
    }

    func testSomeoneWhoDialledFirstAndIsNeverReachedIsUnreachableAtTheDeadline() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        ravi.unseenBy = asha
        try rounds(air, 4)
        XCTAssertTrue(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now))
        try rounds(air, LumosConstants.presenceAgeoutSecDefault + 2)
        XCTAssertEqual(asha.heard, ["unreachable \(ravi.key)"], "once, at the deadline")
        XCTAssertTrue(ravi.heard.isEmpty, "nothing was ever sent")
    }

    func testAnOldPhoneIsNeverACardSoNothingCanBeQueuedForIt() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let old = try ConsentPhone(air, token: "O", keyed: false)
        try rounds(air, 4)
        XCTAssertTrue(asha.engine.cards.isEmpty)
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: old.key, messageClass: request, plaintext: preview,
                nowMillis: air.now))
        XCTAssertTrue(old.heard.isEmpty)
    }

    func testUnknownPeopleWrongClassesAndAStoppedEngineQueueNothing() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: "not-a-card", messageClass: request, plaintext: preview,
                nowMillis: air.now))
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: MessageClass.profileFull.rawValue,
                plaintext: preview, nowMillis: air.now),
            "only the classes a consent link carries travel this way")
        asha.engine.stop()
        asha.engine.start()
        XCTAssertFalse(
            asha.engine.sendConsent(
                peerKey: ravi.key, messageClass: request, plaintext: preview,
                nowMillis: air.now), "stop forgot where Ravi was")
    }

    func testTheQueueGivesUpAtTheDeadline() {
        let queue = ConsentQueue()
        let item = ConsentQueue.Item(peerKey: "ravi", messageClass: 3, plaintext: Data([1]), deadlineMillis: 100)
        XCTAssertTrue(queue.offer(item), "not reached yet: it waits for the address")
        XCTAssertNil(queue.token("ravi"), "and has none to dial")
        queue.remember(peerKey: "ravi", linkToken: "addr")
        XCTAssertEqual(queue.token("ravi"), "addr")
        XCTAssertFalse(queue.offer(item), "one waiting per person")
        XCTAssertTrue(queue.expire(nowMillis: 99).isEmpty)
        XCTAssertEqual(queue.expire(nowMillis: 100), [item])
        XCTAssertTrue(queue.offer(item))
        queue.dialled(handle: "k1", item: item)
        XCTAssertFalse(queue.offer(item), "nor while one is on a link")
        XCTAssertEqual(queue.finish("k1"), item)
        queue.clear()
        XCTAssertNil(queue.token("ravi"))
    }

    // MARK: - WP-06 S11b: meet by code (ADR-019 decision 3), twins of Android's

    func testAScannedCodeMeetsItsPersonOnceEvenWhenAlreadyOnACard() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        let meera = try ConsentPhone(air, token: "M", keyed: true)
        try rounds(air, 4)
        XCTAssertEqual(ravi.engine.cards.count, 2, "Asha is already on Ravi's screen")

        let code = asha.showCode(0x42)
        XCTAssertTrue(ravi.engine.rendezvous.scan(code, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(ravi.heard, ["met \(asha.key)"], "Asha's phone confirmed her own code")
        XCTAssertEqual(asha.heard, ["shown to \(ravi.key)"])

        XCTAssertTrue(meera.engine.rendezvous.scan(code, nowMillis: air.now), "the same code, photographed by someone else")
        try rounds(air, 3)
        XCTAssertEqual(meera.heard, ["not confirmed"], "a token is used once")
        XCTAssertEqual(asha.heard, ["shown to \(ravi.key)"], "and Asha hears nothing new")
    }

    func testAWrongTokenIsRefusedAndTheRealCodeStillWorks() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let real = asha.showCode(0x42)
        let wrong = QrBootstrap.Meet(
            eid: asha.eid, token: Data(repeating: 0x24, count: QrBootstrap.tokenLen), expiresAt: real.expiresAt)

        XCTAssertTrue(ravi.engine.rendezvous.scan(wrong, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(ravi.heard, ["not confirmed"])
        XCTAssertTrue(asha.heard.isEmpty, "a wrong token is refused with nothing kept")

        XCTAssertTrue(ravi.engine.rendezvous.scan(real, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(ravi.heard, ["not confirmed", "met \(asha.key)"], "a wrong try does not use the code up")
    }

    func testAnExpiredCodeIsRefusedBeforeAnythingConnects() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let code = asha.showCode(0x42)
        let later = Int64(code.expiresAt + UInt64(LumosConstants.meshClockSkewSecDefault) + 1) * 1000
        let before = air.onAir.count

        XCTAssertFalse(ravi.engine.rendezvous.scan(code, nowMillis: later), "past expiry plus the clock skew")
        XCTAssertEqual(air.onAir.count, before, "nothing was sent")
        XCTAssertTrue(ravi.heard.isEmpty)
    }

    func testAPhoneShowingNoCodeAcceptsNoToken() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let code = asha.showCode(0x42)
        asha.engine.rendezvous.clearShown()

        XCTAssertTrue(ravi.engine.rendezvous.scan(code, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(ravi.heard, ["not confirmed"])
        XCTAssertTrue(asha.heard.isEmpty)
    }

    func testTheTokenNeverCrossesTheRadioInClear() throws {
        let air = Air()
        let asha = try ConsentPhone(air, token: "A", keyed: true)
        let ravi = try ConsentPhone(air, token: "R", keyed: true)
        try rounds(air, 4)
        let code = asha.showCode(0x42)
        air.onAir.removeAll()

        XCTAssertTrue(ravi.engine.rendezvous.scan(code, nowMillis: air.now))
        try rounds(air, 3)
        XCTAssertEqual(ravi.heard, ["met \(asha.key)"])
        for frame in air.onAir {
            XCTAssertNil(frame.range(of: code.token), "ADR-019 decision 3.3: only sealed, never in clear")
        }
    }
}

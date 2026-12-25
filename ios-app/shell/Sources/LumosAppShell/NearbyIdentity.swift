/// Lumos - ios-app/shell / This install's own HELLO, from its stored identity.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-PROTO-017, SRS-IDN-002, SRS-IDN-004, SRS-NBY-005
/// ADRs: ADR-002, ADR-008, ADR-013, ADR-020
/// Threading: any
/// Notes: The Swift twin of the Android NearbyIdentity: every link gets a
/// fresh HelloExchange over the install's real keys - the Ed25519 identity
/// key, the X25519 identity-DH key and its ADR-008 binding signature, all from
/// the stored IdentityKeyRecord - signed through the unlocked identity. Given
/// a NearbyEid, every exchange carries this phone's current rotating EID, built
/// at link time for that moment's epoch (ADR-020, TRS-PROTO-017), so a HELLO
/// always carries the EID the meet-by-code QR shows; without one it is all
/// zeros ("zeros when hintless"). The venue hint is 0 and the capability bits
/// 0 until those features exist; the nonce is set per link by HelloExchange.start.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// This install as discovery's identity.
public struct NearbyIdentity {

    /// No capability claims until the profile composes them.
    static let noCapabilities = 0
    /// No venue context before the venue slices.
    static let noVenue: Int64 = 0

    private let own: Hello.Fields
    private let signer: (Data) throws -> Data
    private let identityDH: LinkKeys.Agreement?
    private let eid: NearbyEid?
    private let clock: @Sendable () -> Int64

    /// - Parameters:
    ///   - record: the stored identity (public halves and the binding signature)
    ///   - signer: signs with the identity's Ed25519 key
    ///   - identityDH: one X25519 agreement with the identity DH private key; given, every link is keyed (CR-011)
    ///   - eid: the session EID (ADR-020); nil sends zeros
    ///   - clock: the millisecond clock the EID's epoch is read from
    public init(
        record: IdentityKeyRecord, signer: @escaping (Data) throws -> Data,
        identityDH: LinkKeys.Agreement? = nil, eid: NearbyEid? = nil,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.identityDH = identityDH
        self.eid = eid
        self.clock = clock
        self.own = Hello.Fields(
            protocolVersion: LumosConstants.protocolVersionEncoded,
            capabilityBits: Self.noCapabilities, venueHint: Self.noVenue,
            eid: Data(count: Hello.eidLen), ed25519Public: record.ed25519Public,
            x25519Public: record.x25519Public, bindingSignature: record.bindingSignature,
            nonce: Data(count: Hello.nonceLen))
        self.signer = signer
    }

    /// Visible Nearby turned on: a fresh EID secret for this session (ADR-020).
    public func sessionStarted() { eid?.start() }

    /// Visible Nearby turned off: the session's EID secret is wiped.
    public func sessionEnded() { eid?.stop() }

    /// - Parameter nowMillis: now
    /// - Returns: the EID every HELLO carries now; all zeros without a session EID
    public func currentEID(nowMillis: Int64) -> Data {
        eid?.current(nowMillis: nowMillis) ?? Data(count: Hello.eidLen)
    }

    /// This link's fields: the identity, with the EID of this moment's epoch.
    private func fields() -> Hello.Fields {
        guard let eid else { return own }
        return own.withEID(eid.current(nowMillis: clock()))
    }

    /// - Returns: a fresh HELLO exchange for one link
    public func freshExchange() -> HelloExchange {
        HelloExchange(signer: signer, own: fields())
    }

    /// - Returns: a keyed (HELLO v2) handshake for one link, with a fresh
    ///   random ephemeral key; v1 when no identity DH agreement was given
    public func freshHandshake() -> LinkHandshake {
        guard let identityDH else { return LinkHandshake(exchange: freshExchange(), keyring: nil) }
        let keyring = LinkKeyring(identityDH: identityDH, ownPeerId: Hello.peerId(own.ed25519Public))
        return LinkHandshake(
            exchange: HelloExchange(signer: signer, own: fields().asV2(ephemeral: keyring.ephemeralPublic)),
            keyring: keyring)
    }
}

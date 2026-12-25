/// Lumos - ios-app/shell / This phone's rotating Nearby ID (EID), from a secret that lives one session.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-004, TRS-PROTO-017, SRS-NFR-PRI-002
/// ADRs: ADR-020, ADR-002, ADR-019
/// Threading: any (a lock guards the key; the engines call it on the link queue)
/// Notes: The Swift twin of Android's NearbyEid. ADR-020 (owner ruling
/// 2026-12-25): the advertisement secret behind K_adv is made fresh each time
/// Visible Nearby turns on, held only in memory, and wiped when it turns off.
/// The EID is the shared derivation pinned by adv/ble_advertisement.json:
/// K_adv = HKDF(secret), and each EID_ROTATION_SEC epoch's EID = HKDF(K_adv,
/// epoch). The iPhone puts no EID on air (ADR-002), but every HELLO carries it
/// (TRS-PROTO-017) and so does the meet-by-code QR (ADR-019 decision 2), which
/// is how a scanner knows it reached the phone it scanned. Outside a session
/// the EID is all zeros. Nothing is stored, backed up, or left to wipe.

import CryptoKit
import Foundation
import LumosProtocol
import LumosProtocolGenerated

/// The current rotating EID, from a per-session secret (ADR-020).
public final class NearbyEid: @unchecked Sendable {

    private let lock = NSLock()
    private let fill: (inout Data) -> Void
    private var kAdv: Data?

    /// - Parameter fill: fills each session's secret with random bytes (the system's secure generator by default)
    public init(fill: @escaping (inout Data) -> Void = NearbyEid.secureRandom) {
        self.fill = fill
    }

    /// The system's secure random generator, as the rest of the shell draws it (CryptoKit).
    public static func secureRandom(_ bytes: inout Data) {
        bytes = SymmetricKey(size: SymmetricKeySize(bitCount: bytes.count * 8)).withUnsafeBytes { Data($0) }
    }

    /// Visible Nearby turned on: a fresh secret, so this session's EIDs share nothing with the last.
    public func start() {
        var secret = Data(count: LinkKeys.keyLen)
        fill(&secret)
        defer { secret.resetBytes(in: 0..<secret.count) }
        lock.lock()
        defer { lock.unlock() }
        kAdv = Adv.deriveKAdv(advSecret: secret)
    }

    /// Visible Nearby turned off: the key is wiped and the EID is zeros again.
    public func stop() {
        lock.lock()
        defer { lock.unlock() }
        if var key = kAdv { key.resetBytes(in: 0..<key.count) }
        kAdv = nil
    }

    /// Whether a session is running.
    public var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return kAdv != nil
    }

    /// - Parameter nowMillis: now
    /// - Returns: the EID for now's epoch, or all zeros outside a session
    public func current(nowMillis: Int64) -> Data {
        lock.lock()
        defer { lock.unlock() }
        guard let kAdv else { return Data(count: Hello.eidLen) }
        return Adv.deriveEid(kAdv: kAdv, epoch: Self.epoch(nowMillis))
    }

    /// - Parameter nowMillis: now
    /// - Returns: when now's epoch ends and the EID changes, epoch milliseconds
    public static func epochEndsAt(nowMillis: Int64) -> Int64 {
        (epoch(nowMillis) + 1) * Int64(LumosConstants.eidRotationSecDefault) * 1000
    }

    private static func epoch(_ nowMillis: Int64) -> Int64 {
        let seconds = nowMillis >= 0 ? nowMillis / 1000 : (nowMillis - 999) / 1000
        return Adv.epoch(unixSeconds: seconds, rotationSec: LumosConstants.eidRotationSecDefault)
    }
}

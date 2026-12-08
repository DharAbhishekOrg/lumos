/// Lumos - ios-app/shell / App Lock: the UI gate above the always-usable keys.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-003, SRS-NFR-SEC-013
/// ADRs: ADR-010
/// Threading: the store's queue
/// Notes: The twin of the Android AppLock, rule for rule and byte for byte in
/// its record. ADR-010's first layer: the keys stay usable by the process
/// (the radio decrypts with the device locked), and the PERSON-facing
/// protection is this lock on the UI. The enabled choice persists in the
/// version-3 app_lock record - the choice and nothing else; there is no PIN,
/// no secret, and unlocking defers entirely to the platform prompt through
/// the DeviceAuth seam, so this can never become a second credential store.
/// Leaving the app locks it; only a CONFIRMED prompt unlocks it; a device
/// with no passcode reports rather than pretends. No record reads as not
/// enabled: a protection the person adds.

import Foundation

/// The application-level lock of ADR-010.
public final class AppLock {

    /// The one row's identifier.
    public static let appLockID = "self"

    private static let versionLine = "lumos-app-lock/1"

    private let store: LocalStore
    private let deviceAuth: DeviceAuth
    private var locked = false

    /// - Parameters:
    ///   - store: the opened local store
    ///   - deviceAuth: the platform prompt
    public init(store: LocalStore, deviceAuth: DeviceAuth) {
        self.store = store
        self.deviceAuth = deviceAuth
    }

    /// Whether the person turned App Lock on. An unreadable record is off.
    public func isEnabled() throws -> Bool {
        guard let raw = try store.get(kind: .appLock, id: Self.appLockID),
            let text = String(bytes: raw, encoding: .utf8)
        else { return false }
        let lines = text.components(separatedBy: "\n")
        return lines.count >= 2 && lines[0] == Self.versionLine && lines[1] == "on"
    }

    /// Turns the lock on; only ever after the person asked. It does not lock the open app.
    public func enableAfterExplicitUserRequest(atUtcMillis: Int64) throws {
        try write("on", atUtcMillis)
    }

    /// Turns the lock off, only after the same proof that passes it.
    /// - Returns: false when the prompt did not confirm; nothing changed
    public func disableAfterDeviceAuth(atUtcMillis: Int64) throws -> Bool {
        guard deviceAuth.confirm(.appUnlock) == .confirmed else { return false }
        try write("off", atUtcMillis)
        locked = false
        return true
    }

    /// The app left the screen: an enabled lock shuts.
    public func onAppBackgrounded() throws {
        if try isEnabled() { locked = true }
    }

    /// Whether the app must ask before showing anything.
    public var requiresUnlock: Bool { locked }

    /// Asks the platform prompt; only a confirmation opens the lock.
    public func unlock() -> DeviceAuthResult {
        let result = deviceAuth.confirm(.appUnlock)
        if result == .confirmed { locked = false }
        return result
    }

    private func write(_ state: String, _ atUtcMillis: Int64) throws {
        let payload = "\(Self.versionLine)\n\(state)\n\(atUtcMillis)\n"
        try store.put(kind: .appLock, id: Self.appLockID, plaintext: Data(payload.utf8))
    }
}

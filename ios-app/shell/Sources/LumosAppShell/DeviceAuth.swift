/// Lumos - ios-app/shell / The device-authentication seam and what must use it.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-SAF-009, SRS-ONB-007, SRS-IDN-003, SRS-NFR-SEC-003
/// ADRs: ADR-010
/// Threading: any
/// Notes: The twin of the Android DeviceAuth, case for case. ADR-010's layered
/// design in one seam: keys are NOT auth-gated (the radio must decrypt with
/// the device locked), so the person-present check lives at the moments that
/// deserve it - unlocking the app, and the three irreversible actions the
/// owner ruling names: emergency wipe, RecoveryRecord export and identity
/// reset. The platform prompt (LocalAuthentication, in the app target) sits
/// behind this protocol so every policy above it runs in tests, and
/// requiresDeviceAuth is the policy TABLE: a new purpose gets a row by
/// construction.

import Foundation

/// Presents the platform device-authentication prompt (ADR-010).
public protocol DeviceAuth: AnyObject {
    /// Presents the prompt and reports what happened.
    func confirm(_ purpose: DeviceAuthPurpose) -> DeviceAuthResult
}

/// Why authentication is being asked for.
public enum DeviceAuthPurpose: String, CaseIterable, Sendable {
    /// Unlocking the app past App Lock.
    case appUnlock
    /// Destroying everything on the device (SRS-SAF-009).
    case emergencyWipe
    /// Exporting the content-only RecoveryRecord (SRS-ONB-007).
    case recoveryExport
    /// Discarding this identity for a new one (SRS-IDN-003).
    case identityReset

    /// Whether this purpose requires the prompt at the moment of the action:
    /// every listed purpose does. Being listed IS the ruling, so a flow that
    /// wants to skip the prompt has no purpose to pass.
    public var requiresDeviceAuth: Bool { true }
}

/// What the prompt came back with.
public enum DeviceAuthResult: Sendable, Equatable {
    /// The person proved presence with biometrics or the device passcode.
    case confirmed
    /// The person dismissed or failed the prompt.
    case notConfirmed
    /// The device has no passcode at all. ADR-010's residual-risk note: the
    /// protection a device cannot offer is reported, never silently skipped.
    case unavailable
}

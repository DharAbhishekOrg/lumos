/// Lumos - ios-app/shell / Why the app could not start or finish setting up, as a short code for the screen.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-013, TRS-OBS-002
/// ADRs: ADR-012
/// Threading: any
/// Notes: The failure screen used to say only "Something went wrong", and the
/// app logs nothing (TRS-OBS-002), so a failure on a real phone could not be
/// told apart from any other. This names the STAGE that failed in two
/// characters the person can read out - no message text, no identifier, no
/// path, nothing from the error itself - so it stays on the screen and is
/// never stored, logged or sent. Error types in Apple-only files classify
/// themselves through BootFailureClassified, so this file compiles on every
/// host. A nearly full phone gets its own words, because the person can fix
/// that.

import Foundation

/// The stage that failed, as a code the person can read out.
public enum BootFailure: String, Sendable, Equatable, CaseIterable {
    /// The key root could not be read or made (Keychain, Secure Enclave).
    case keys = "K1"
    /// The database could not be opened or written.
    case store = "S1"
    /// The phone is too full to write.
    case storage = "S2"
    /// The data on the phone is from a newer build than this one.
    case newerData = "S3"
    /// A stored record could not be opened.
    case unreadable = "S4"
    /// The identity could not be made or read.
    case identity = "I1"
    /// The legal documents shipped in the app could not be read.
    case documents = "D1"
    /// Everything opened, but the app's parts could not be put together.
    case assembly = "A1"
    /// Anything else.
    case other = "X1"

    /// What the screen shows under the heading.
    public var code: String { rawValue }

    /// Whether the person can fix this themselves.
    public var personCanFix: Bool { self == .storage }

    /// The failure for an error thrown at a stage.
    /// - Parameters:
    ///   - error: what was thrown
    ///   - stage: the stage that threw, used when the error names no stage itself
    public static func of(_ error: Error, at stage: BootFailure = .other) -> BootFailure {
        if let classified = error as? BootFailureClassified { return classified.bootFailure }
        switch error {
        case StoreError.lowStorage: return .storage
        case StoreError.schemaFromTheFuture: return .newerData
        case StoreError.unreadable: return .unreadable
        case is StoreError: return .store
        case is IdentityError: return .identity
        case is LegalDocumentError: return .documents
        default: return stage
        }
    }
}

/// An error that names its own boot stage (the Apple-only Keychain and
/// Secure Enclave errors).
public protocol BootFailureClassified: Error {
    /// The stage this error belongs to.
    var bootFailure: BootFailure { get }
    /// A system status number worth showing beside the code (a Keychain
    /// OSStatus), or nil. A number Apple documents, never anything of the person's.
    var bootDetail: String? { get }
}

extension BootFailureClassified {
    /// No detail unless the error has a system status to show.
    public var bootDetail: String? { nil }
}

extension BootFailure {
    /// The code and, where the error carries one, its system status: what the screen shows.
    /// - Parameters:
    ///   - error: what was thrown
    ///   - stage: the stage that threw
    public static func line(for error: Error, at stage: BootFailure = .other) -> String {
        let failure = of(error, at: stage)
        guard let detail = (error as? BootFailureClassified)?.bootDetail else { return failure.code }
        return "\(failure.code) \(detail)"
    }
}

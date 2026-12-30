/// Lumos - ios-app/shell / Remembers, on this phone only, that the age gate said no.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-NFR-LEG-007
/// ADRs: ADR-004
/// Threading: any lane that may touch the disk (the bootstrap's desk lane in the app)
/// Notes: Owner ruling Q1 (2026-12-30), the twin of Android's AgeRefusal.
/// Someone stopped at the age gate stays stopped after closing and reopening
/// Lumos. What is kept is an empty file beside the store, excluded from
/// iCloud and device backups like everything else Lumos keeps: its existence
/// is the whole record, with no date of birth, age, time or anything else
/// about the person. It is written only when the gate refuses, and only
/// removing Lumos clears it; there is no in-app way back, because an in-app
/// way back would be a way round.

import Foundation

/// The age gate's remembered refusal.
public struct AgeRefusal: Sendable {

    /// The marker's file name.
    public static let name = "age-gate-refused"

    /// Where the marker lives.
    public let url: URL

    /// - Parameter directory: the folder that holds the marker (the store's folder in the app)
    public init(directory: URL) {
        self.url = directory.appendingPathComponent(Self.name)
    }

    /// Whether this phone has refused the age gate before.
    public var remembered: Bool {
        FileManager.default.fileExists(atPath: url.path)
    }

    /// Remembers the refusal: an empty file, kept out of backups.
    /// - Parameter excludeFromBackup: the app's backup exclusion (``BackupExclusion/exclude(url:)``)
    /// - Throws: when the marker cannot be written or excluded
    public func remember(excludeFromBackup: (URL) throws -> Void) throws {
        if !remembered {
            try FileManager.default.createDirectory(
                at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            guard FileManager.default.createFile(atPath: url.path, contents: Data()) else {
                throw CocoaError(.fileWriteUnknown)
            }
        }
        try excludeFromBackup(url)
    }
}

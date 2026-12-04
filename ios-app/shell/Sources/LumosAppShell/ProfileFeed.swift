/// Lumos - ios-app/shell / The Profile tab on the desk lane: the screen asks, the lane reads, re-draws, seals and saves.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-PRO-001, SRS-PRO-003, SRS-PRO-005, SRS-PRO-008, SRS-PRO-009, SRS-PRO-012
/// ADRs: ADR-003
/// Threading: any for the API; the editor, the photos and the media store are only touched on the desk lane
/// Notes: Quality slice Q2b (owner ruling 2026-12-02). The Profile tab used
/// to read the profile, open every photo (AES-GCM) and decode it on the main
/// actor, and to re-draw, sanitise, seal and save a picked picture there too.
/// Every one of those now runs on the desk lane, and each action answers with
/// one Snapshot read in the same hop. The snapshot carries small thumbnail
/// bytes (made on the lane by the PhotoThumbnailer, so the full-size decode
/// never runs on the main thread); the screen turns those few kilobytes into
/// an image when it draws. Thumbnails are kept by object id, so a reload
/// opens nothing already shown. The Android twin is ProfilePanel over the
/// relay executor.

import Foundation

/// Makes the small picture the Profile tab draws from a stored photo.
public protocol PhotoThumbnailer: Sendable {
    /// - Parameter photo: a stored, already sanitised photo
    /// - Returns: a small re-encoded picture of it
    /// - Throws: when the photo cannot be decoded
    func thumbnail(_ photo: Data) throws -> Data
}

/// The person's profile, as the Profile tab draws and edits it.
public final class ProfileFeed: @unchecked Sendable {

    /// What the Profile tab draws.
    public struct Snapshot: Sendable, Equatable {
        /// The profile as stored.
        public let profile: LocalProfile
        /// Who may see each field, as stored.
        public let policy: ProfileFieldPolicy
        /// True when the store could not be read.
        public let unreadable: Bool
        /// True when the last change was not stored.
        public let notSaved: Bool
        /// What the last photo change could not do, or nil.
        public let photoNotice: ProfileEditor.PhotoNotice?
        /// Whether the photo row is offered at all (the media store is open).
        public let photosAvailable: Bool
        /// One "Label: value" list per choosable audience (SRS-PRO-008).
        public let previews: [ProfileFieldPolicy.Audience: [String]]
        /// Small pictures by photo object id, for the photos that could be opened.
        public let thumbnails: [String: Data]

        /// Whether this profile may be shown at all (SRS-PRO-010).
        public var isShowable: Bool { profile.isShowable }

        /// Before the first read.
        public static let empty = Snapshot(
            profile: .empty, policy: .privateByDefault, unreadable: false, notSaved: false, photoNotice: nil,
            photosAvailable: false, previews: [:], thumbnails: [:])
    }

    /// Receives a snapshot on the main actor.
    public typealias Answer = @MainActor @Sendable (Snapshot) -> Void

    /// The desk lane.
    public let lane: SerialLane
    private let editor: ProfileEditor
    private let thumbnailer: PhotoThumbnailer
    // Desk-lane state: the small pictures already made, by object id.
    private var thumbnails: [String: Data] = [:]

    /// - Parameters:
    ///   - lane: the desk lane
    ///   - editor: the editor, made on the lane
    ///   - thumbnailer: makes the small pictures, on the lane
    public init(lane: SerialLane, editor: ProfileEditor, thumbnailer: PhotoThumbnailer) {
        self.lane = lane
        self.editor = editor
        self.thumbnailer = thumbnailer
    }

    /// Re-reads the stored profile and policy.
    public func refresh(_ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.reload()
                return self.snapshot()
            }, then: answer)
    }

    /// Stores one field's new value (Save or Prefer not to say).
    public func set(_ field: ProfileField, _ value: FieldValue, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.set(field, value)
                return self.snapshot()
            }, then: answer)
    }

    /// Stores who may see one field.
    public func setAudience(_ field: ProfileField, _ audience: ProfileFieldPolicy.Audience, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.setAudience(field, audience)
                return self.snapshot()
            }, then: answer)
    }

    /// Adds a picked picture: re-drawn, sanitised and encrypted on the lane.
    public func addPhoto(_ picked: Data, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.addPhoto(picked)
                return self.snapshot()
            }, then: answer)
    }

    /// Makes one photo the main one.
    public func makePrimaryPhoto(_ id: String, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.makePrimaryPhoto(id)
                return self.snapshot()
            }, then: answer)
    }

    /// Moves one photo to a new place in the order.
    public func movePhoto(_ id: String, to index: Int, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.movePhoto(id, to: index)
                return self.snapshot()
            }, then: answer)
    }

    /// Removes one photo and deletes its bytes from this phone.
    public func removePhoto(_ id: String, _ answer: @escaping Answer) {
        lane.run(
            {
                self.editor.removePhoto(id)
                return self.snapshot()
            }, then: answer)
    }

    /// Lane: what the screen draws now. Opens only the photos not yet made small.
    private func snapshot() -> Snapshot {
        var next: [String: Data] = [:]
        for item in editor.profile.media {
            if let have = thumbnails[item.objectId] {
                next[item.objectId] = have
            } else if let bytes = editor.photoBytes(item.objectId), let small = try? thumbnailer.thumbnail(bytes) {
                next[item.objectId] = small
            }
        }
        thumbnails = next
        var previews: [ProfileFieldPolicy.Audience: [String]] = [:]
        for audience in ProfileEditor.choosable {
            previews[audience] = editor.previewLines(for: audience)
        }
        return Snapshot(
            profile: editor.profile, policy: editor.policy, unreadable: editor.unreadable, notSaved: editor.notSaved,
            photoNotice: editor.photoNotice, photosAvailable: editor.photosAvailable, previews: previews,
            thumbnails: next)
    }
}

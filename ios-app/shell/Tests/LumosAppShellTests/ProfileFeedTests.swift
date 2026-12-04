/// Lumos - ios-app/shell / Tests: the Profile tab's reads, writes and photos run on the lane and answer on the main thread.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-PRO-001, SRS-PRO-003, SRS-PRO-005, SRS-PRO-008, SRS-PRO-009, TRS-TST-001
/// ADRs: ADR-003
/// Threading: test-only (tests start on the main thread, as XCTest runs them)
/// Notes: The feed over the real profile store, the real encrypted media
/// store in a temp directory, ProfilePhotos with a pass-through re-encoder
/// (so the planted metadata reaches the sanitiser, as ProfilePhotosTests
/// does) and a pass-through thumbnailer. Every action runs with the
/// main-thread watcher seeing nothing and answers on the main thread; the
/// snapshot carries the previews each audience gets and a picture for every
/// stored photo, keyed by object id; the sixth photo is the last.

import Foundation
import XCTest
@testable import LumosAppShell

/// Counts main-thread watched operations, from any thread.
private final class Counter: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    func bump() {
        lock.lock()
        n += 1
        lock.unlock()
    }
    var value: Int {
        lock.lock()
        defer { lock.unlock() }
        return n
    }
}

/// A box a main-actor callback writes into.
private final class Box<T>: @unchecked Sendable {
    var value: T?
    var onMain = false
}

/// Passes bytes through: the re-encoder and the thumbnailer of these tests.
private struct Passthrough: PhotoReencoder, PhotoThumbnailer {
    func reencode(_ picked: Data) throws -> Data { picked }
    func thumbnail(_ photo: Data) throws -> Data { photo }
}

private struct Roomy: StorageCapacity {
    var usableSpaceBytes: Int64 { Int64.max }
}

final class ProfileFeedTests: XCTestCase {

    private let watched = Counter()
    private var directory: URL!
    private var feed: ProfileFeed!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("lumos-feed-\(UUID().uuidString)")
        let database = try Sqlite3Database(path: ":memory:")
        let hierarchy = try DataKeyHierarchy.create(kek: SoftwareKekStore())
        let store = try LocalStore.open(
            database: database, databaseDomainKey: try hierarchy.deriveKey(for: .database), capacity: Roomy(),
            now: { 0 })
        let profiles = ProfileRepository(store: store)
        let media = try MediaObjectStore(
            directory: directory, mediaDomainKey: try hierarchy.deriveKey(for: .mediaStore),
            excludeFromBackup: { _ in })
        let photos = ProfilePhotos(reencoder: Passthrough(), vault: media, repository: profiles)
        feed = ProfileFeed(
            lane: SerialLane(label: "test.desk"), editor: ProfileEditor(repository: profiles, photos: photos),
            thumbnailer: Passthrough())
    }

    override func tearDown() {
        MainThreadWatch.onMain = nil
        try? FileManager.default.removeItem(at: directory)
    }

    private func watch() {
        let watched = self.watched
        MainThreadWatch.onMain = { watched.bump() }
    }

    /// Waits for a main-actor answer, spinning the main run loop.
    private func answer(_ what: String, _ start: (@escaping ProfileFeed.Answer) -> Void) -> ProfileFeed.Snapshot {
        let box = Box<ProfileFeed.Snapshot>()
        let done = expectation(description: what)
        start { value in
            box.value = value
            box.onMain = Thread.isMainThread
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        XCTAssertTrue(box.onMain, "\(what) answers on the main thread")
        return box.value ?? .empty
    }

    private func picture() -> Data {
        DirtyImages.jpegWithEverything(width: 640, height: 480)
    }

    func testTheFirstReadIsEmptyPrivateAndNotYetShowable() {
        watch()
        let shown = answer("refresh") { feed.refresh($0) }
        XCTAssertFalse(shown.unreadable)
        XCTAssertFalse(shown.isShowable)
        XCTAssertTrue(shown.photosAvailable)
        XCTAssertEqual(shown.profile.media, [])
        XCTAssertEqual(Set(shown.previews.keys), Set(ProfileEditor.choosable))
        XCTAssertEqual(shown.previews[.nearby], [])
        for field in ProfileEditor.edited {
            XCTAssertEqual(shown.policy.threshold(field), .match, "\(field) private by default")
        }
        XCTAssertEqual(watched.value, 0, "the store was read on the lane")
    }

    func testFieldsAndAudiencesAreStoredOnTheLaneAndThePreviewsFollow() {
        watch()
        _ = answer("name") { feed.set(.alias, .statement("Asha"), $0) }
        let aged = answer("age") { feed.set(.ageBand, .statement("25–34"), $0) }
        XCTAssertTrue(aged.isShowable, "name and age complete the profile")
        XCTAssertFalse(aged.notSaved)
        let shared = answer("audience") { feed.setAudience(.alias, .nearby, $0) }
        XCTAssertEqual(shared.previews[.nearby], ["Name: Asha"])
        XCTAssertEqual(shared.previews[.match]?.contains("Age: 25–34"), true)
        XCTAssertEqual(watched.value, 0, "every write and re-read ran on the lane")
    }

    func testAPhotoIsReDrawnSealedSavedAndPicturedOnTheLane() throws {
        watch()
        let added = answer("add") { feed.addPhoto(picture(), $0) }
        XCTAssertEqual(added.profile.media.count, 1)
        XCTAssertNil(added.photoNotice)
        let id = try XCTUnwrap(added.profile.media.first?.objectId)
        let small = try XCTUnwrap(added.thumbnails[id], "a picture for the stored photo, by its id")
        XCTAssertFalse(small.isEmpty)
        XCTAssertNil(small.range(of: Data(DirtyImages.plantedComment.utf8)), "the picture is the sanitised photo")
        XCTAssertEqual(added.previews[.match]?.last, "Your main photo")

        let again = answer("refresh") { feed.refresh($0) }
        XCTAssertEqual(again.thumbnails[id], small, "a reload keeps the picture it already made")

        let removed = answer("remove") { feed.removePhoto(id, $0) }
        XCTAssertEqual(removed.profile.media, [])
        XCTAssertEqual(removed.thumbnails, [:], "a removed photo's picture goes with it")
        XCTAssertEqual(watched.value, 0, "the decode, the seal, the save and the open all ran on the lane")
    }

    func testTheSixthPhotoIsTheLastAndTheSeventhSaysSo() {
        for _ in 0..<ProfilePhotos.maxPhotos {
            _ = answer("add") { feed.addPhoto(picture(), $0) }
        }
        let full = answer("one too many") { feed.addPhoto(picture(), $0) }
        XCTAssertEqual(full.profile.media.count, ProfilePhotos.maxPhotos)
        XCTAssertEqual(full.photoNotice, .full)
        XCTAssertEqual(full.thumbnails.count, ProfilePhotos.maxPhotos)
    }
}

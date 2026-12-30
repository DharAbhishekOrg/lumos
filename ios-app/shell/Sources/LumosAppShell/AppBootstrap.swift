/// Lumos - ios-app/shell / Boot, identity creation and the wipe on the lanes: the main actor receives handles, never keys.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-ONB-006, SRS-SAF-009, SRS-SAF-010, TRS-LOC-002, TRS-LOC-007, SRS-DAT-012
/// ADRs: ADR-003, ADR-010, ADR-012, ADR-016
/// Threading: any for the API; every key, store and desk object is built and kept on the desk lane
/// Notes: Quality slice Q2b (owner ruling 2026-12-02). Before it, one cold
/// launch opened the key root four times, unlocked the identity twice and
/// opened the store three times, all on the main actor, then swept the photo
/// files and read the profile there. The bootstrap does ADR-012's order once,
/// on the desk lane: key root, the desk lane's store, the identity record,
/// one unlock, the chat runtime (only when this build has a relay, on its own
/// store connection for the chat lane), the consent desk, discovery with its
/// store side on the desk lane, Visible Nearby's controller, the media store
/// and the photo sweep, the profile editor. The main actor gets a Ready
/// bundle of handles whose work all runs on a lane. Identity creation (the
/// Secure Enclave key, the store, the identity keys) and the emergency wipe
/// run the same way. The one unlocked identity signs HELLOs on the link queue
/// and seals chat on the chat lane: its keys are immutable and nothing in the
/// app closes it, which is the @unchecked Sendable contract. The Android twin
/// is AppBoot on the relay executor.

import Foundation
import LumosProtocol

/// Makes the radios: CoreBluetooth on a phone, scripted doubles in tests.
public struct Radios {
    /// The GATT link radio on the link queue.
    public let link: @Sendable (DispatchQueue, @escaping @Sendable () -> Int64) -> LinkRadio
    /// The advertisement scanner on the link queue.
    public let scanner: @Sendable (DispatchQueue, @escaping @Sendable () -> Int64) -> BleScanning
    /// The advertiser.
    public let advertiser: @Sendable () -> BleAdvertising
    /// The Wi-Fi local link on the link queue (WP-06 S9b), or nil for Bluetooth alone.
    public let wifi: WifiMaker

    /// Makes the Wi-Fi local link on the link queue, or nil.
    public typealias WifiMaker = @Sendable (DispatchQueue, @escaping @Sendable () -> Int64) -> NearbyDiscovery.WifiSide?

    /// No Wi-Fi local link: Bluetooth alone (tests, and the default).
    public static let bluetoothOnly: WifiMaker = { _, _ in nil }

    /// - Parameters:
    ///   - link: makes the link radio
    ///   - scanner: makes the scanner
    ///   - advertiser: makes the advertiser
    ///   - wifi: makes the Wi-Fi local link; nothing by default (tests, and Bluetooth alone)
    public init(
        link: @escaping @Sendable (DispatchQueue, @escaping @Sendable () -> Int64) -> LinkRadio,
        scanner: @escaping @Sendable (DispatchQueue, @escaping @Sendable () -> Int64) -> BleScanning,
        advertiser: @escaping @Sendable () -> BleAdvertising,
        wifi: @escaping WifiMaker = Radios.bluetoothOnly
    ) {
        self.link = link
        self.scanner = scanner
        self.advertiser = advertiser
        self.wifi = wifi
    }
}

/// Boots an install on the lanes.
public final class AppBootstrap: @unchecked Sendable {

    /// What the home tabs need: handles whose work runs on a lane.
    public struct Ready: @unchecked Sendable {
        /// The chat runtime, or nil when this build has no relay. Use only on the chat lane.
        public let runtime: ChatRuntime?
        /// Visible Nearby, the feed and the consent desk.
        public let nearby: NearbyDesk
        /// The profile.
        public let profile: ProfileFeed
    }

    /// What a launch found.
    public enum Outcome: Sendable {
        /// No key root or no identity: start at onboarding.
        case notOnboarded
        /// No install, and this phone refused the age gate before (owner ruling Q1).
        case refusedBefore
        /// Onboarded; the handles.
        case ready(Ready)
        /// A key root or store that exists but cannot be opened; the
        /// screen's code (``BootFailure/line(for:at:)``).
        case failed(String)
    }

    private let config: BootConfig
    private let chat: ChatLane
    private let desk: SerialLane
    private let links: DispatchQueue
    private let radios: Radios
    private let reencoder: PhotoReencoder
    private let thumbnailer: PhotoThumbnailer
    private let routes: RouteBook
    // Desk-lane state: what an open install holds, for the wipe.
    private var root: KeyRoot?
    private var deskStore: LocalStore?
    private var chatStore: LocalStore?
    private var media: MediaObjectStore?
    private var ready: Ready?
    private let kills: KillSwitchState

    /// - Parameters:
    ///   - config: this install's configuration
    ///   - chat: the chat lane
    ///   - desk: the desk lane
    ///   - links: the serial queue the radio and the discovery engine run on
    ///   - radios: makes the radios
    ///   - reencoder: re-draws a picked photo (on the desk lane)
    ///   - thumbnailer: makes the small pictures the Profile tab draws (on the desk lane)
    ///   - routes: the orchestrator's route book, for the conversation screen
    ///   - kills: the owner's kill switches (SRS-OPS-004)
    public init(
        config: BootConfig, chat: ChatLane, desk: SerialLane, links: DispatchQueue, radios: Radios,
        reencoder: PhotoReencoder, thumbnailer: PhotoThumbnailer, routes: RouteBook,
        kills: KillSwitchState = KillSwitchState()
    ) {
        self.kills = kills
        self.config = config
        self.chat = chat
        self.desk = desk
        self.links = links
        self.radios = radios
        self.reencoder = reencoder
        self.thumbnailer = thumbnailer
        self.routes = routes
    }

    /// Decides the first screen and, for an onboarded install, opens it: one hop on the desk lane.
    /// - Parameter done: receives the outcome on the main actor
    public func start(_ done: @escaping @MainActor @Sendable (Outcome) -> Void) {
        desk.run({ self.boot() }, then: done)
    }

    /// The age gate's remembered refusal, beside the store (owner ruling Q1).
    private var ageRefusal: AgeRefusal {
        AgeRefusal(directory: config.databaseURL.deletingLastPathComponent())
    }

    /// Remembers that the age gate refused, on the desk lane. A marker that
    /// cannot be written leaves the gate shut for this run; the next launch
    /// would ask again, which is the behaviour before the ruling.
    public func rememberAgeRefusal() {
        let refusal = ageRefusal
        let config = self.config
        desk.async { try? refusal.remember(excludeFromBackup: config.excludeFromBackup) }
    }

    /// Creates the key root, the store and the identity for the accepted consent, on the desk lane.
    /// - Parameters:
    ///   - consent: the consent held by onboarding
    ///   - done: on the main actor, nil when the install exists, otherwise the
    ///     failure screen's code; a failure leaves nothing behind
    public func createInstall(consent: ConsentRecord, _ done: @escaping @MainActor @Sendable (String?) -> Void) {
        desk.run(
            {
                let config = self.config
                do {
                    _ = try OnboardingService.createInstall(
                        consent: consent, vault: config.vault, openStore: { try AppBoot.openStore($0, config) })
                    return nil
                } catch {
                    return BootFailure.line(for: error, at: .identity)
                }
            }, then: done)
    }

    /// Erases this install (SRS-SAF-009, SRS-SAF-010): the radio off and
    /// nothing new started on the chat lane, then - after everything already
    /// queued on both lanes has run - the keys-first wipe through the open
    /// handles, so the live stores' derived keys go too. An install that
    /// never finished opening is wiped from its configuration instead.
    /// - Parameters:
    ///   - confirmation: the typed confirmation from the wipe screen
    ///   - cancelWork: cancels the scheduled background work
    ///   - done: true on the main actor when every key-material stage completed
    public func wipe(
        confirmation: DeliberateConfirmation.Confirmation, cancelWork: @escaping @Sendable () throws -> Void,
        _ done: @escaping @MainActor @Sendable (Bool) -> Void
    ) {
        desk.async {
            self.ready?.nearby.turnOffOnLane()
            self.chat.install(nil)
            // Drain the chat lane, then wipe on the desk lane behind anything it still had queued.
            self.chat.async {
                self.desk.async {
                    let erased = self.wipeOnLane(confirmation: confirmation, cancelWork: cancelWork)
                    // The chat store's keys go on the chat lane, the only lane that reads them (a
                    // conversation left open keeps ticking after the drain), and only once the wipe
                    // held, so a refused confirmation destroys nothing. The store was written on the
                    // desk lane before this hop; the lanes are serial, so the read is ordered after it.
                    self.chat.run(
                        {
                            if erased { self.chatStore?.destroyKeys() }
                            self.chatStore = nil
                            return erased
                        }, then: done)
                }
            }
        }
    }

    // MARK: desk lane

    private func boot() -> Outcome {
        // Each stage names itself, so the failure screen can say which one failed.
        var stage = BootFailure.keys
        do {
            guard let root = try KeyRoot.open(from: config.vault) else {
                return ageRefusal.remembered ? .refusedBefore : .notOnboarded
            }
            stage = .store
            let store = try AppBoot.openStore(root, config)
            stage = .identity
            guard let record = try IdentityRepository(store: store).load() else { return .notOnboarded }
            stage = .assembly
            let opened = try assemble(root: root, deskStore: store, record: record)
            self.root = root
            self.deskStore = store
            self.ready = opened
            chat.install(opened.runtime)
            return .ready(opened)
        } catch {
            return .failed(BootFailure.line(for: error, at: stage))
        }
    }

    private func assemble(root: KeyRoot, deskStore: LocalStore, record: IdentityKeyRecord) throws -> Ready {
        let identity = try? ChatIdentity.unlock(record: record, kek: root.kek)
        let runtime = try chatRuntime(root: root, identity: identity)
        let profiles = ProfileRepository(store: deskStore)
        let relay = DeskRelay()
        // WP-06 S8i: the scan runs the register's windows, slower while the phone
        // is hot or in Low Power Mode, and the Nearby screen is told (SRS-NFR-ENV-007).
        let scanPace = ScanPace()
        let discovery = identity.map { unlocked -> NearbyDiscovery in
            let scan = ScanDutyCycle(
                scanner: radios.scanner(links, config.clock), schedule: ScanDutyCycle.on(links),
                pace: ScanDutyCycle.osPace,
                onPace: { mode in
                    scanPace.record(mode)
                    relay.desk?.changed()
                })
            let live = NearbyDiscovery(
                link: radios.link(links, config.clock), scanner: scan,
                identity: AppBoot.nearbyIdentity(record: record, identity: unlocked), store: deskStore,
                linkQueue: links, storage: desk.queue, clock: config.clock, changed: { relay.desk?.changed() },
                wifi: radios.wifi(links, config.clock))
            // S9b: the Wi-Fi link's counts join the debug-only transport counts (S12a).
            live.countWifi(into: routes.metrics)
            // S8j: the scan cycle reports to, and takes its window from, the rescan ladder.
            scan.attachLadder(
                onMillis: { [weak live] mode in live?.ladderOnMillis(mode) ?? mode.onMillis },
                cycleCompleted: { [weak live] sightings in live?.ladderCycleCompleted(sightings) })
            return live
        }
        let consent = discovery.flatMap { live in
            ConsentDesk.forInstall(
                store: deskStore, profiles: profiles,
                courier: { key, messageClass, messageID, payload in
                    live.sendConsent(peerKey: key, messageClass: messageClass, messageID: messageID, payload: payload)
                },
                changed: { relay.desk?.changed() })
        }
        if let consent, let discovery {
            discovery.attachConsent(consent)
            if let runtime {
                Self.attachRoutes(desk: consent, runtime: runtime, chat: chat, deskQueue: desk.queue, routes: routes)
            }
        }
        let nearby = NearbyDesk(
            lane: desk, visibility: DiscoveryVisibility(store: deskStore),
            advertiser: DiscoveringAdvertiser(advertiser: radios.advertiser(), discovery: discovery),
            discovery: discovery, consent: consent, profiles: profiles, clock: config.clock, kills: kills,
            scanPace: scanPace)
        relay.desk = nearby
        // Photos: the encrypted media store beside the database. A crash
        // between a photo's two steps can leave an unreferenced object; the
        // sweep clears it before the tab shows.
        let media = try? AppBoot.openMediaStore(root, config)
        self.media = media
        let photos = media.map { vault -> ProfilePhotos in
            let opened = ProfilePhotos(reencoder: reencoder, vault: vault, repository: profiles)
            opened.sweep()
            return opened
        }
        let profile = ProfileFeed(
            lane: desk, editor: ProfileEditor(repository: profiles, photos: photos), thumbnailer: thumbnailer)
        return Ready(runtime: runtime, nearby: nearby, profile: profile)
    }

    /// The chat runtime on its own store connection, only when this build has
    /// a relay (ADR-012); an identity that cannot be unlocked then fails the boot.
    private func chatRuntime(root: KeyRoot, identity: ChatIdentity?) throws -> ChatRuntime? {
        guard !config.relayBaseURL.isEmpty else { return nil }
        guard let base = URL(string: config.relayBaseURL), URLSessionTransport.isAcceptableOrigin(base) else {
            throw AppBoot.BadRelayBase()
        }
        guard let identity else { throw KeyRoot.Unreadable() }
        let store = try AppBoot.openStore(root, config)
        chatStore = store
        return ChatRuntime.assemble(
            store: store, identity: identity, transport: try config.transport(base), clock: config.clock)
    }

    private func wipeOnLane(
        confirmation: DeliberateConfirmation.Confirmation, cancelWork: @escaping () throws -> Void
    ) -> Bool {
        let erased: Bool
        if let root, let deskStore {
            erased =
                (try? AppWipe.plan(kek: root.kek, store: deskStore, media: media, vault: config.vault, cancelWork: cancelWork)
                    .execute(confirmation: confirmation).cryptoErasureHolds) ?? false
        } else {
            erased = (try? AppWipe.execute(config, confirmation: confirmation, cancelWork: cancelWork)) ?? false
        }
        root = nil
        deskStore = nil
        media = nil
        ready = nil
        return erased
    }

    /// The RELAY_ROUTE swap (CR-005) and nearby text between matched phones on
    /// the consent link: the desk keeps the consent gate on the desk lane,
    /// where its store lives; the route exchange and the chat store run on
    /// the chat lane.
    private static func attachRoutes(
        desk: ConsentDesk, runtime: ChatRuntime, chat: ChatLane, deskQueue: DispatchQueue, routes: RouteBook
    ) {
        let onDesk: NearbyRoutes.Hop = { work in deskQueue.async(execute: work) }
        let onChat: NearbyRoutes.Hop = { work in chat.queue.async(execute: work) }
        desk.attachRoutes(
            NearbyRoutes(
                runtimeQueue: onChat, deskQueue: onDesk, exchange: { runtime.exchange },
                sender: { [weak desk] key, route in desk?.sendRoute(peerKey: key, route: route) ?? false }))
        // Nearby text (SRS-TRN-004): the outbox's oldest item for a matched
        // person in range goes over the consent link with its own message id.
        desk.attachChat(
            NearbyChat(
                runtimeQueue: onChat, deskQueue: onDesk, chat: { runtime.chat },
                clock: { Int64(Date().timeIntervalSince1970 * 1000) },
                draws: { UInt16.random(in: UInt16.min...UInt16.max) },
                sender: { [weak desk] key, cls, id, envelope in
                    desk?.sendChat(peerKey: key, messageClass: cls, messageID: id, envelope: envelope) ?? false
                }, routes: routes))
    }
}

/// Carries "something changed" from discovery and the consent desk, which are
/// made first, to the Nearby desk, which is made after them. Set once on the
/// desk lane and only read there, which is the @unchecked Sendable contract.
final class DeskRelay: @unchecked Sendable {
    weak var desk: NearbyDesk?
}

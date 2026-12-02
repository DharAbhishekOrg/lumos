/// Lumos - ios-app/app / What the app is showing, and the onboarding steps behind it.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-ONB-002, SRS-ONB-006, SRS-ONB-008, SRS-SAF-009, SRS-MAT-001
/// ADRs: ADR-008, ADR-012
/// Threading: main-actor
/// Notes: A thin bridge from SwiftUI to the shell's OnboardingService, which
/// owns the rules and is tested on every CI run. This file decides only what
/// is on screen. A failure is shown as one plain notice: no error text, path
/// or identifier is put on screen or in a log (TRS-OBS-002).

import BackgroundTasks
import Foundation
import LumosAppShell
import Network

/// The app's one source of what to show.
@MainActor
final class AppModel: ObservableObject {

    /// What the root view shows.
    enum Phase: Equatable {
        /// Working out whether this install has onboarded.
        case starting
        /// An onboarding step.
        case onboarding(OnboardingState)
        /// Onboarding is done.
        case ready
        /// Something went wrong that the person cannot fix from here.
        case failed
    }

    @Published private(set) var phase: Phase = .starting

    /// The home tabs' model, made once onboarding is done.
    private(set) var home: HomeModel?
    /// Visible Nearby, made with the home tabs.
    private(set) var nearby: VisibilityModel?
    /// The Profile tab, made with the home tabs.
    private(set) var profile: ProfileModel?

    private let config: BootConfig
    private var onboarding: OnboardingService
    private var documents: LegalDocuments?
    private var started = false
    /// Who NearbyChat saw near, for the conversation screen's "Here now".
    private let presence = NearbyPresence()
    /// Whether the phone is online, for the conversation screen's offline line.
    private let connectivity = Connectivity()
    /// The chat runtime's one serial queue (quality slice Q2): the store, the
    /// sealing, nearby chat and the relay passes run there, never here.
    private let lane: ChatLane
    /// Asks the relay job for a pass now (after a send, a read, an ending).
    private let kick: @Sendable () -> Void

    /// - Parameters:
    ///   - config: this install's configuration
    ///   - lane: the chat lane the relay job also runs on
    ///   - kick: asks the relay job for a pass now
    init(config: BootConfig, lane: ChatLane = ChatLane(), kick: @escaping @Sendable () -> Void = {}) {
        self.config = config
        self.onboarding = OnboardingService(clock: config.clock)
        self.lane = lane
        self.kick = kick
    }

    /// Decides the first screen, once per launch.
    func start() {
        guard !started else { return }
        started = true
        do {
            if try AppBoot.isOnboarded(config) {
                becomeReady()
            } else {
                phase = .onboarding(onboarding.machine.state)
            }
        } catch {
            phase = .failed
        }
    }

    /// The age gate's answer. The date is judged and dropped: nothing keeps it.
    func declareAge(dateOfBirth: Date) {
        phase = .onboarding(onboarding.declareAge(dateOfBirth: dateOfBirth, today: Date()))
    }

    /// The text of one shipped document, for reading before accepting.
    func text(of document: LegalDocument) -> String {
        (try? Self.read(document)) ?? ""
    }

    /// Accepts the documents exactly as shipped in this build.
    func acceptDocuments() {
        do {
            let shown = try documents ?? LegalDocuments.load(read: Self.read)
            documents = shown
            phase = .onboarding(onboarding.acceptDocuments(shown))
        } catch {
            phase = .failed
        }
    }

    /// Creates the key root, the store and the identity, on this phone.
    func createIdentity() {
        guard onboarding.machine.state == .identityCreation else { return }
        let config = self.config
        do {
            _ = try onboarding.createIdentity(vault: config.vault) { try AppBoot.openStore($0, config) }
            if onboarding.machine.state == .complete {
                becomeReady()
            } else {
                phase = .onboarding(onboarding.machine.state)
            }
        } catch {
            phase = .failed
        }
    }

    /// Opens the home tabs. The chat runtime boots only when this build has a
    /// relay (ADR-012); without one the tabs run with no runtime and say so.
    private func becomeReady() {
        let runtime: ChatRuntime?
        do {
            runtime = try AppBoot.boot(config)
        } catch {
            phase = .failed
            return
        }
        lane.install(runtime)
        let connectivity = self.connectivity
        home = HomeModel(
            runtime: runtime, lane: lane, presence: presence, online: { @Sendable in connectivity.online },
            kick: kick)
        kick()
        let root = try? KeyRoot.open(from: config.vault)
        let store = root.flatMap { try? AppBoot.openStore($0, config) }
        let profiles = store.map { ProfileRepository(store: $0) }
        let relay = FeedRelay()
        var discovery: NearbyDiscovery?
        if let root, let store, let identity = try? AppBoot.nearbyIdentity(root, store: store) {
            // Discovery runs only while Visible Nearby's radio runs (owner
            // ruling, 2026-11-28); its store side is this main queue, where
            // the store already lives.
            let links = DispatchQueue(label: "lumos.ble.link")
            discovery = NearbyDiscovery(
                link: CoreBluetoothGattLink(queue: links, clock: { Int64(Date().timeIntervalSince1970 * 1000) }),
                scanner: CoreBluetoothScanner(
                    queue: links, millisClock: { Int64(Date().timeIntervalSince1970 * 1000) },
                    onRestore: { _ in }),
                identity: identity, store: store, linkQueue: links, storage: .main,
                clock: { Int64(Date().timeIntervalSince1970 * 1000) },
                changed: { Task { @MainActor in relay.model?.feedChanged() } })
        }
        let desk = discovery.flatMap { live in
            Self.consentDesk(store: store, profiles: profiles, discovery: live, relay: relay)
        }
        if let desk, let runtime {
            Self.attachRoutes(desk: desk, runtime: runtime, lane: lane, presence: presence)
        }
        let model = VisibilityModel(
            visibility: store.map { DiscoveryVisibility(store: $0) },
            advertiser: DiscoveringAdvertiser(
                advertiser: CoreBluetoothAdvertiser(queue: DispatchQueue(label: "lumos.ble.advertise")),
                discovery: discovery),
            discovery: discovery, profiles: profiles)
        // Photos: the encrypted media store beside the database. A crash
        // between a photo's two steps can leave an unreferenced object; the
        // sweep clears it before the tab shows.
        let photos: ProfilePhotos? = { () -> ProfilePhotos? in
            guard let root, let profiles, let media = try? AppBoot.openMediaStore(root, config) else { return nil }
            let opened = ProfilePhotos(reencoder: ImageIOPhotoReencoder(), vault: media, repository: profiles)
            opened.sweep()
            return opened
        }()
        profile = ProfileModel(repository: profiles, photos: photos)
        profile?.wipe = { [weak self] in self?.emergencyWipe($0) ?? false }
        relay.model = model
        model.desk = desk
        nearby = model
        phase = .ready
    }

    /// The consent desk over this install's interest ledger (ADR-016), on the
    /// main queue where discovery's store side lives.
    private static func consentDesk(
        store: LocalStore?, profiles: ProfileRepository?,
        discovery: NearbyDiscovery, relay: FeedRelay
    ) -> ConsentDesk? {
        guard let store,
            let desk = ConsentDesk.forInstall(
                store: store, profiles: profiles,
                courier: { key, messageClass, messageID, payload in
                    discovery.sendConsent(
                        peerKey: key, messageClass: messageClass, messageID: messageID, payload: payload)
                },
                changed: { Task { @MainActor in relay.model?.consentChanged() } })
        else { return nil }
        discovery.attachConsent(desk)
        return desk
    }

    /// The RELAY_ROUTE swap (CR-005) and nearby text between matched phones on the consent
    /// link: the desk keeps the consent gate on the main queue, where its store
    /// lives; the route exchange and the chat store run on the chat lane.
    /// Nonisolated on purpose: the closures made here are called on the lane,
    /// so they must not inherit the main actor's isolation.
    private nonisolated static func attachRoutes(
        desk: ConsentDesk, runtime: ChatRuntime, lane: ChatLane, presence: NearbyPresence
    ) {
        let main: NearbyRoutes.Hop = { work in DispatchQueue.main.async(execute: work) }
        let onLane: NearbyRoutes.Hop = { work in lane.queue.async(execute: work) }
        desk.attachRoutes(
            NearbyRoutes(
                runtimeQueue: onLane, deskQueue: main, exchange: { runtime.exchange },
                sender: { [weak desk] key, route in desk?.sendRoute(peerKey: key, route: route) ?? false }))
        // Nearby text (SRS-TRN-004): the outbox's oldest item for a matched
        // person in range goes over the consent link with its own message id.
        desk.attachChat(
            NearbyChat(
                runtimeQueue: onLane, deskQueue: main, chat: { runtime.chat },
                clock: { Int64(Date().timeIntervalSince1970 * 1000) },
                draws: { UInt16.random(in: UInt16.min...UInt16.max) },
                sender: { [weak desk] key, cls, id, envelope in
                    desk?.sendChat(peerKey: key, messageClass: cls, messageID: id, envelope: envelope) ?? false
                }, presence: presence))
    }

    /// Erases this install (SRS-SAF-009, SRS-SAF-010): radios off, then the
    /// shell's keys-first wipe of the key root, the store, the photos and any
    /// scheduled background work. When every key went, the tabs and every
    /// unlocked object are dropped and the app starts again at onboarding.
    /// - Parameter confirmation: the typed confirmation from the wipe screen
    /// - Returns: true when every key-material stage completed
    func emergencyWipe(_ confirmation: DeliberateConfirmation.Confirmation) -> Bool {
        nearby?.turnOff()
        // Nothing new starts on the chat lane once the wipe begins.
        lane.install(nil)
        let erased =
            (try? AppWipe.execute(
                config, confirmation: confirmation,
                cancelWork: { BGTaskScheduler.shared.cancelAllTaskRequests() })) ?? false
        guard erased else { return false }
        home = nil
        nearby = nil
        profile = nil
        documents = nil
        onboarding = OnboardingService(clock: config.clock)
        phase = .onboarding(onboarding.machine.state)
        return true
    }

    /// Reads a document from the app bundle.
    private static func read(_ document: LegalDocument) throws -> String {
        let name = (document.assetName as NSString).deletingPathExtension
        guard let url = Bundle.main.url(forResource: name, withExtension: "md") else {
            throw LegalDocumentError.unreadable(document.assetName)
        }
        return try String(contentsOf: url, encoding: .utf8)
    }
}

/// Carries "the feed changed" from the store's queue to the Nearby model on
/// the main actor. Only ever read on the main actor, which is the
/// @unchecked Sendable contract.
final class FeedRelay: @unchecked Sendable {
    weak var model: VisibilityModel?
}

/// Whether the phone is online now, from the system's path monitor. Read
/// from the main actor, written on the monitor's own queue, under a lock.
/// It starts as online so the screen does not flash an offline line before
/// the first path arrives.
final class Connectivity: @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let lock = NSLock()
    private var satisfied = true

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            self.lock.lock()
            self.satisfied = path.status == .satisfied
            self.lock.unlock()
        }
        monitor.start(queue: DispatchQueue(label: "lumos.connectivity"))
    }

    deinit {
        monitor.cancel()
    }

    /// Whether the system reports a usable path.
    var online: Bool {
        lock.lock()
        defer { lock.unlock() }
        return satisfied
    }
}

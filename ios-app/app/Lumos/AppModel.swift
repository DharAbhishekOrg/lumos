/// Lumos - ios-app/app / What the app is showing, and the onboarding steps behind it.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-ONB-002, SRS-ONB-006, SRS-ONB-008, SRS-SAF-009, SRS-MAT-001, SRS-NFR-PERF-004
/// ADRs: ADR-008, ADR-012
/// Threading: main-actor
/// Notes: A thin bridge from SwiftUI to the shell's OnboardingService and
/// AppBootstrap, which own the rules and are tested on every CI run. This
/// file decides only what is on screen. Since quality slice Q2b nothing here
/// opens a key, a store or a photo: the bootstrap does that on the desk lane
/// and hands back handles, and every screen model draws snapshots those
/// handles deliver on the main actor. A failure is shown as one plain notice:
/// no error text, path or identifier is put on screen or in a log
/// (TRS-OBS-002).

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
        /// Something went wrong; the code names the stage (``BootFailure``).
        case failed(String)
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
    private var creating = false
    /// Whether the failure on screen is a set-up that can simply be tried again (J1d).
    @Published private(set) var canRetrySetUp = false
    /// The orchestrator's route book, for the conversation screen's "Here now".
    private let routes: RouteBook
    /// Whether the phone is online, for the conversation screen's offline line.
    private let connectivity = Connectivity()
    /// The chat runtime's one serial queue (quality slice Q2): the store, the
    /// sealing, nearby chat and the relay passes run there, never here.
    private let lane: ChatLane
    /// Asks the relay job for a pass now (after a send, a read, an ending).
    private let kick: @Sendable () -> Void
    /// Boot, identity creation and the wipe, on the lanes (quality slice Q2b).
    private let bootstrap: AppBootstrap

    /// - Parameters:
    ///   - config: this install's configuration
    ///   - lane: the chat lane the relay job also runs on
    ///   - desk: the desk lane: boot, the Nearby desk, the Profile tab and the wipe
    ///   - kick: asks the relay job for a pass now
    ///   - kills: the owner's kill switches (SRS-OPS-004), shared with the relay job
    ///   - routes: the route book (WP-06 S8f), shared with the relay job
    ///   - radios: the phone's radios; a Staging journey may hand in loopback ones (LoopbackRoom)
    init(
        config: BootConfig, lane: ChatLane = ChatLane(), desk: SerialLane = SerialLane(label: "lumos.desk"),
        kick: @escaping @Sendable () -> Void = {}, kills: KillSwitchState = KillSwitchState(),
        routes: RouteBook = RouteBook(), radios: Radios = AppModel.coreBluetooth
    ) {
        self.config = config
        self.onboarding = OnboardingService(clock: config.clock)
        self.lane = lane
        self.kick = kick
        self.routes = routes
        self.bootstrap = AppBootstrap(
            config: config, chat: lane, desk: desk, links: DispatchQueue(label: "lumos.ble.link"),
            radios: radios, reencoder: ImageIOPhotoReencoder(), thumbnailer: ImageIOPhotoThumbnailer(),
            routes: routes, kills: kills)
    }

    /// The phone's radios, each on its own serial queue.
    static let coreBluetooth = Radios(
        link: { queue, clock in CoreBluetoothGattLink(queue: queue, clock: { clock() }) },
        scanner: { queue, clock in CoreBluetoothScanner(queue: queue, millisClock: { clock() }, onRestore: { _ in }) },
        advertiser: { CoreBluetoothAdvertiser(queue: DispatchQueue(label: "lumos.ble.advertise")) },
        // WP-06 S9b (ADR-018): TCP on Wi-Fi only, and Bonjour for finding Lumos
        // phones on it, beside Bluetooth under the same Visible Nearby switch.
        wifi: { queue, clock in
            let links = LanLinks(parameters: LanLinks.wifiOnly(), queue: queue, clock: { clock() })
            return NearbyDiscovery.WifiSide(links: links, directory: BonjourDirectory(links: links, queue: queue))
        })

    /// Decides the first screen, once per launch.
    func start() {
        guard !started else { return }
        started = true
        bootstrap.start { [weak self] outcome in self?.booted(outcome) }
    }

    private func booted(_ outcome: AppBootstrap.Outcome) {
        switch outcome {
        case .notOnboarded:
            phase = .onboarding(onboarding.machine.state)
        case .refusedBefore:
            // Owner ruling Q1: the gate said no on an earlier launch.
            phase = .onboarding(onboarding.refusalRemembered())
        case .ready(let ready):
            becomeReady(ready)
        case .failed(let code):
            phase = .failed(code)
        }
    }

    /// The age gate's answer. The date is judged and dropped: nothing keeps it.
    func declareAge(dateOfBirth: Date) {
        let judged = onboarding.declareAge(dateOfBirth: dateOfBirth, today: Date())
        if judged == .blockedUnderAge {
            // Owner ruling Q1: kept on this phone, off the main actor.
            bootstrap.rememberAgeRefusal()
        }
        phase = .onboarding(judged)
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
            phase = .failed(BootFailure.line(for: error, at: .documents))
        }
    }

    /// Creates the key root, the store and the identity, on this phone - on
    /// the desk lane; the onboarding state moves here, before and after.
    func createIdentity() {
        guard !creating, let consent = try? onboarding.takeConsentForIdentityCreation() else { return }
        creating = true
        bootstrap.createInstall(consent: consent) { [weak self] failure in
            guard let self else { return }
            self.creating = false
            if let failure {
                // Nothing half-made is left (createInstall starts from an empty
                // store), so the person may simply try again, as on Android.
                self.canRetrySetUp = true
                self.phase = .failed(failure)
                return
            }
            self.canRetrySetUp = false
            self.onboarding.identityCreated()
            self.bootstrap.start { [weak self] outcome in self?.booted(outcome) }
        }
    }

    /// Try again after a failed set-up (J1d): back to the set-up step, which makes the install again.
    func retrySetUp() {
        guard canRetrySetUp else { return }
        canRetrySetUp = false
        phase = .onboarding(onboarding.machine.state)
    }

    /// Opens the home tabs over the handles the bootstrap made. The chat
    /// runtime exists only when this build has a relay (ADR-012); without one
    /// the tabs run with no runtime and say so.
    private func becomeReady(_ ready: AppBootstrap.Ready) {
        let connectivity = self.connectivity
        home = HomeModel(
            runtime: ready.runtime, lane: lane, routes: routes, online: { @Sendable in connectivity.online },
            kick: kick)
        kick()
        nearby = VisibilityModel(desk: ready.nearby)
        let profile = ProfileModel(feed: ready.profile)
        #if DEBUG
            // SRS-TRN-015: transport counts, in debug builds only (S12a).
            let routes = self.routes
            profile.diagnostics = { routes.metrics.snapshot.summary }
        #endif
        profile.wipe = { [weak self] confirmation, done in
            guard let self else {
                done(false)
                return
            }
            self.emergencyWipe(confirmation, done)
        }
        self.profile = profile
        phase = .ready
    }

    /// Erases this install (SRS-SAF-009, SRS-SAF-010): radios off, then the
    /// shell's keys-first wipe of the key root, the store, the photos and any
    /// scheduled background work, on the lanes. When every key went, the tabs
    /// and every unlocked object are dropped and the app starts again at
    /// onboarding.
    /// - Parameters:
    ///   - confirmation: the typed confirmation from the wipe screen
    ///   - done: true when every key-material stage completed
    func emergencyWipe(
        _ confirmation: DeliberateConfirmation.Confirmation, _ done: @escaping @MainActor (Bool) -> Void
    ) {
        let answer = MainActorBox(done)
        let finished: @MainActor @Sendable (Bool) -> Void = { [weak self] erased in
            if erased, let self {
                self.home = nil
                self.nearby = nil
                self.profile = nil
                self.documents = nil
                self.onboarding = OnboardingService(clock: self.config.clock)
                self.phase = .onboarding(self.onboarding.machine.state)
            }
            answer.value(erased)
        }
        bootstrap.wipe(
            confirmation: confirmation, cancelWork: { BGTaskScheduler.shared.cancelAllTaskRequests() }, finished)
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

/// Carries a main-actor closure through a Sendable callback that is itself
/// run on the main actor; the closure is only ever called there, which is the
/// @unchecked Sendable contract.
private final class MainActorBox<T>: @unchecked Sendable {
    let value: T
    init(_ value: T) { self.value = value }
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

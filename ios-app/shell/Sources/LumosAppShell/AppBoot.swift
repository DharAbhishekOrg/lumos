/// Lumos - LumosAppShell / ADR-012's iOS boot: key root, KEK, data keys, store, identity, chat runtime; and the relay job.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-LOC-002, SRS-DAT-012, SRS-RMT-003, SRS-RMT-017, TRS-TRN-012, SRS-NFR-BAT-001
/// ADRs: ADR-003, ADR-010, ADR-012
/// Threading: serial-executor
/// Notes: The Swift port of the Android AppBoot and RelaySyncJobService. The
/// key root names the KEK and holds the wrapped data root; the KEK unwraps the
/// root; the root derives the database key; the store yields the identity; the
/// identity is unlocked for the chat. Any missing step means "not onboarded on
/// this install" and the boot answers nil rather than inventing state. An
/// empty relay base URL means the relay is not configured for this build (until
/// the owner's staging deploy, WP-05 S8): the chat runs nearby only. The
/// database family is excluded from OS backups at every boot (SRS-DAT-012),
/// because SQLite creates its sidecars lazily.
///
/// RelayRunner carries out RelaySchedule's decisions for one background job:
/// it runs passes until the schedule says stop and returns what the platform
/// should do next. It must run on the app's one relay queue, so two jobs never
/// run passes at once and ChatStore's transactions stay the only concurrency
/// rule. A kill mid-pass is what the relay layer was built for (SRS-RMT-017).

import Foundation
import LumosProtocol

/// Everything the boot needs from the app target.
public struct BootConfig {
    /// The relay origin from the build's configuration; empty means not configured.
    public let relayBaseURL: String
    /// The database file, in Application Support.
    public let databaseURL: URL
    /// Where the key root lives (the Keychain in the app).
    public let vault: KeyRootVault
    /// Builds the transport for the origin.
    public let transport: (URL) throws -> HttpTransport
    /// Excludes the database family from OS backups.
    public let excludeFromBackup: (URL) throws -> Void
    /// The UTC-millisecond clock.
    public let clock: @Sendable () -> Int64

    public init(
        relayBaseURL: String, databaseURL: URL, vault: KeyRootVault,
        transport: @escaping (URL) throws -> HttpTransport = { try URLSessionTransport(base: $0) },
        excludeFromBackup: @escaping (URL) throws -> Void = BackupExclusion.excludeDatabaseFamily,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    ) {
        self.relayBaseURL = relayBaseURL
        self.databaseURL = databaseURL
        self.vault = vault
        self.transport = transport
        self.excludeFromBackup = excludeFromBackup
        self.clock = clock
    }
}

/// ADR-012's boot order.
public enum AppBoot {

    /// The relay base URL is not an acceptable origin.
    public struct BadRelayBase: Error, Equatable, Sendable {}

    /// Boots the chat runtime.
    /// - Returns: the runtime, or nil when the relay is not configured or this install has not onboarded
    /// - Throws: ``KeyRoot/Unreadable``, ``StoreError``, a KEK error or ``BadRelayBase``
    public static func boot(_ config: BootConfig) throws -> ChatRuntime? {
        guard !config.relayBaseURL.isEmpty else { return nil }
        guard let base = URL(string: config.relayBaseURL), URLSessionTransport.isAcceptableOrigin(base) else {
            throw BadRelayBase()
        }
        guard let root = try KeyRoot.open(from: config.vault) else { return nil }
        let store = try openStore(root, config)
        guard let record = try IdentityRepository(store: store).load() else { return nil }
        let identity = try ChatIdentity.unlock(record: record, kek: root.kek)
        return ChatRuntime.assemble(
            store: store, identity: identity, transport: try config.transport(base),
            clock: config.clock)
    }

    /// Unlocks this install's identity for nearby discovery, whatever the
    /// relay: the stored record, unwrapped under the key root's KEK. The
    /// unlocked identity lives as long as the discovery that signs with it.
    /// - Parameters:
    ///   - root: the install's key root
    ///   - store: the install's open store
    /// - Returns: the HELLO identity, or nil when no identity is stored
    /// - Throws: ``StoreError``, a KEK error or ``IdentityError``
    public static func nearbyIdentity(_ root: KeyRoot, store: LocalStore) throws -> NearbyIdentity? {
        guard let record = try IdentityRepository(store: store).load() else { return nil }
        return nearbyIdentity(record: record, identity: try ChatIdentity.unlock(record: record, kek: root.kek))
    }

    /// The HELLO identity over an identity already unlocked (Q2b: the boot
    /// unlocks once and shares it with the chat runtime).
    /// - Parameters:
    ///   - record: the stored identity record
    ///   - identity: the unlocked identity
    /// - Returns: the HELLO identity
    public static func nearbyIdentity(record: IdentityKeyRecord, identity: ChatIdentity) -> NearbyIdentity {
        // HELLO v2 (CR-011): every link is keyed; the identity DH private key
        // stays inside the unlocked identity and is used through this closure only.
        let identityDH = identity.identity.identityDHPriv
        return NearbyIdentity(
            record: record, signer: { try identity.sign($0) },
            identityDH: { peer in
                try LumosCrypto.x25519(privateKeyRaw: identityDH, publicKeyRaw: peer)
            },
            eid: NearbyEid())
    }

    /// Opens the store under a key root, and excludes the database family
    /// from OS backups (SRS-DAT-012). The one place the app's store is opened,
    /// so onboarding writes to the same file the boot later reads.
    /// - Parameters:
    ///   - root: the install's key root
    ///   - config: the database location, backup exclusion and clock
    /// - Returns: the opened store
    /// - Throws: ``StoreError``, a KEK error, or the exclusion's error
    public static func openStore(_ root: KeyRoot, _ config: BootConfig) throws -> LocalStore {
        let clock = config.clock
        // The folder, made here on the lane rather than at launch on the main actor (Q2b).
        try? FileManager.default.createDirectory(
            at: config.databaseURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        let store = try LocalStore.open(
            database: try Sqlite3Database(path: config.databaseURL.path),
            databaseDomainKey: try root.hierarchy.deriveKey(for: .database),
            capacity: FileSystemCapacity(
                path: config.databaseURL.deletingLastPathComponent().path),
            now: { clock() })
        try config.excludeFromBackup(config.databaseURL)
        return store
    }

    /// Opens the encrypted media store (profile photos) beside the database,
    /// under the key root's MEDIA_STORE key, excluded from OS backups like
    /// the database (SRS-PRO-004, SRS-DAT-012).
    /// - Parameters:
    ///   - root: the install's key root
    ///   - config: the database location (the media directory sits beside it)
    /// - Returns: the opened store
    /// - Throws: a KEK error or ``MediaObjectStore/Failure``
    public static func openMediaStore(_ root: KeyRoot, _ config: BootConfig) throws -> MediaObjectStore {
        try MediaObjectStore(
            directory: mediaDirectory(config),
            mediaDomainKey: try root.hierarchy.deriveKey(for: .mediaStore))
    }

    /// The media directory: "media" beside the database file.
    /// - Parameter config: the install's configuration
    /// - Returns: the directory URL
    public static func mediaDirectory(_ config: BootConfig) -> URL {
        config.databaseURL.deletingLastPathComponent().appendingPathComponent("media", isDirectory: true)
    }

    /// Whether this install has finished onboarding: a key root, and an
    /// identity in the store it opens. Asks nothing of the relay, so it
    /// answers the same with the relay unconfigured.
    /// - Parameter config: the install's configuration
    /// - Returns: true when onboarding has completed on this install
    /// - Throws: ``KeyRoot/Unreadable``, ``StoreError`` or a KEK error
    public static func isOnboarded(_ config: BootConfig) throws -> Bool {
        guard let root = try KeyRoot.open(from: config.vault) else { return false }
        return try IdentityRepository(store: try openStore(root, config)).exists()
    }
}

/// One background job's passes.
public enum RelayRunner {

    /// What the platform should do after the job.
    public enum After: Sendable, Equatable {
        /// Nothing pending: the next periodic refresh is enough.
        case idle
        /// Run again when the network returns (NWPathMonitor / the next refresh).
        case whenOnline
        /// Schedule the next job no earlier than this many milliseconds from now.
        case notBefore(millis: Int64)
        /// Back off: the platform's own spacing.
        case backoff
    }

    /// Default spacing for a back-off when the platform has none of its own.
    public static let backoffMillis: Int64 = 15 * 60 * 1000

    /// Runs passes until the schedule says stop.
    /// - Parameters:
    ///   - pass: one relay pass (``RelaySync/run()``)
    ///   - expired: true once the OS wants the job to end; checked between passes
    /// - Returns: what to schedule next and how many passes ran
    /// - Throws: a local failure (``StoreError``); the caller reschedules with back-off
    public static func run(
        pass: () throws -> RelaySync.Report,
        expired: () -> Bool = { false }
    ) throws -> (after: After, passes: Int) {
        var passes = 0
        while true {
            let report = try pass()
            passes += 1
            switch RelaySchedule.after(report, passesSoFar: passes) {
            case .again:
                if expired() { return (.notBefore(millis: 0), passes) }
                continue
            case .done: return (.idle, passes)
            case .whenOnline: return (.whenOnline, passes)
            case .afterDelay(let millis): return (.notBefore(millis: millis), passes)
            case .backoff: return (.backoff, passes)
            }
        }
    }
}

#if os(iOS) && canImport(BackgroundTasks)
    import BackgroundTasks
    import Network

    /// The iOS side of the relay job: a BGAppRefreshTask for when the app is
    /// suspended, and a path monitor that kicks a pass when the network returns
    /// while it runs. The app target must list ``taskIdentifier`` under
    /// BGTaskSchedulerPermittedIdentifiers in Info.plist and call ``register()``
    /// before the app finishes launching (Apple's rule).
    public final class RelayBackground: @unchecked Sendable {

        /// The refresh task identifier.
        public static let taskIdentifier = "in.dharabhishek.lumos.relay-sync"

        private let queue: DispatchQueue
        private let runtime: () -> ChatRuntime?
        private let kills: KillSwitchState
        private let routes: RouteBook
        private let monitor = NWPathMonitor()

        /// - Parameter runtime: the booted runtime, or nil when there is none
        public init(runtime: @escaping () -> ChatRuntime?) {
            self.runtime = runtime
            queue = DispatchQueue(label: "com.lumos.relay")
            kills = KillSwitchState()
            routes = RouteBook()
        }

        /// Passes run on the chat lane, the one queue every runtime use shares
        /// (quality slice Q2), so a pass never races the screens or nearby chat.
        /// - Parameters:
        ///   - lane: the app's chat lane
        ///   - kills: the owner's kill switches; no pass runs while the remote
        ///     relay is switched off (SRS-OPS-004), and messages stay queued
        ///   - routes: the orchestrator's route book, told after each job
        ///     whether the relay answered (WP-06 S8f)
        public init(lane: ChatLane, kills: KillSwitchState, routes: RouteBook = RouteBook()) {
            runtime = { lane.runtime }
            queue = lane.queue
            self.kills = kills
            self.routes = routes
        }

        /// Registers the refresh handler and starts watching the network.
        public func register() {
            BGTaskScheduler.shared.register(forTaskWithIdentifier: RelayBackground.taskIdentifier, using: nil) { task in
                self.handle(task)
            }
            monitor.pathUpdateHandler = { path in
                if path.status == .satisfied { self.kick() }
            }
            monitor.start(queue: queue)
        }

        /// Runs passes now, on the relay queue.
        public func kick() {
            queue.async { _ = self.runPasses(expired: { false }) }
        }

        /// Set by the OS's expiration handler, read between passes.
        private final class Flag: @unchecked Sendable {
            private let lock = NSLock()
            private var raised = false

            func raise() {
                lock.lock()
                raised = true
                lock.unlock()
            }

            var isRaised: Bool {
                lock.lock()
                defer { lock.unlock() }
                return raised
            }
        }

        /// Carries the task to the relay queue; the OS allows completing it from any thread.
        private struct TaskBox: @unchecked Sendable {
            let task: BGTask
        }

        private func handle(_ task: BGTask) {
            let expired = Flag()
            task.expirationHandler = { expired.raise() }
            let box = TaskBox(task: task)
            queue.async {
                let after = self.runPasses(expired: { expired.isRaised })
                box.task.setTaskCompleted(success: after != nil)
            }
        }

        @discardableResult
        private func runPasses(expired: @escaping () -> Bool) -> RelayRunner.After? {
            guard let rt = runtime(), kills.current.allows(.remoteRelay) else { return nil }
            let after: RelayRunner.After
            do {
                after = try RelayRunner.run(pass: { try rt.sync.run() }, expired: expired).after
            } catch {
                after = .backoff
            }
            // The relay is reachable unless the passes ended waiting for the
            // network or backing off (the Android RelaySyncJobService rule).
            routes.relay(up: after != .whenOnline && after != .backoff)
            schedule(after)
            return after
        }

        private func schedule(_ after: RelayRunner.After) {
            let request = BGAppRefreshTaskRequest(identifier: RelayBackground.taskIdentifier)
            switch after {
            case .notBefore(let millis): request.earliestBeginDate = Date(timeIntervalSinceNow: Double(millis) / 1000)
            case .backoff: request.earliestBeginDate = Date(timeIntervalSinceNow: Double(RelayRunner.backoffMillis) / 1000)
            case .idle, .whenOnline: request.earliestBeginDate = nil
            }
            try? BGTaskScheduler.shared.submit(request)
        }
    }
#endif

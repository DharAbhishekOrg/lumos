/// Lumos - ios-app/app / The app's entry point and its launch configuration.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-IOS-001, SRS-ONB-001, SRS-NFR-SEC-013
/// ADRs: ADR-012
/// Threading: main-actor
/// Notes: The app shows exactly one of three things: onboarding, the home
/// tabs, or a failure notice. Until onboarding completes nothing else is
/// reachable (SRS-ONB-001, threat model LT-30), because the root view has no
/// other branch to take. Nothing here touches Bluetooth or notifications at
/// launch (SRS-ONB-004). The relay job is registered here because iOS only
/// accepts background-task handlers before launch finishes; it does nothing
/// until a chat runtime exists, which needs onboarding and a configured relay
/// (ADR-012). It runs on the chat lane, as every runtime use does (Q2); boot,
/// the Nearby desk, the Profile tab and the wipe run on the desk lane (Q2b).

import LumosAppShell
import SwiftUI
import UIKit

@main
@MainActor
struct LumosApp: App {

    @StateObject private var model: AppModel
    /// The relay passes: when the network returns, after a send, and in the
    /// background (BGAppRefreshTask) - the iPhone twin of Android's RelayJobs.
    private let relay: RelayBackground
    /// The owner's kill switches; WP-08's config client will apply validated packages here.
    private let kills: KillSwitchState

    init() {
        // Screen titles in the display face (Fraunces, CR-016), before any screen draws.
        LumosDisplayFont.applyToNavigationBars()
        #if DEBUG
            // Q2b: the main-thread check is live in Staging even though the shell package is built Release.
            MainThreadWatch.assertsInThisProcess = true
        #endif
        let lane = ChatLane()
        // The owner's kill switches (SRS-OPS-004), at the safe baseline until
        // WP-08's config client applies a validated package. Lifting the
        // remote relay's switch kicks a pass at once.
        let kills = KillSwitchState()
        // The route toward each matched person (WP-06 S8f): nearby chat
        // reports links, the relay job reports whether the relay answered.
        let routes = RouteBook()
        let relay = RelayBackground(lane: lane, kills: kills, routes: routes)
        kills.whenLifted { lifted in
            if lifted.contains(.remoteRelay) { relay.kick() }
        }
        self.kills = kills
        relay.register()
        self.relay = relay
        let config = BootConfig.device()
        #if DEBUG
            // The person journeys start each test as a fresh phone, and the
            // simulator cannot uninstall between tests: a Staging build may
            // forget the age gate's remembered refusal (owner ruling Q1). The
            // App Store build has no such switch.
            if CommandLine.arguments.contains("-lumosForgetAgeRefusal") {
                let refusal = AgeRefusal(directory: config.databaseURL.deletingLastPathComponent())
                try? FileManager.default.removeItem(at: refusal.url)
            }
        #endif
        var radios = AppModel.coreBluetooth
        #if DEBUG
            // The two-person journeys (G1): a simulator has no Bluetooth, so a
            // Staging launch may put one other person in range over loopback
            // radios. The App Store build has no such switch.
            if let room = LoopbackRoom.fromLaunchArguments() { radios = room.radios }
        #endif
        _model = StateObject(
            wrappedValue: AppModel(
                config: config, lane: lane, desk: SerialLane(label: "lumos.desk"),
                kick: { relay.kick() }, kills: kills, routes: routes, radios: radios))
    }

    var body: some Scene {
        WindowGroup {
            #if DEBUG
                // The screens workflow's tour only (WP-06 S11d2b); never in the App Store build.
                if ScreenGallery.requested {
                    ScreenGalleryView()
                } else {
                    RootView(model: model)
                }
            #else
                RootView(model: model)
            #endif
        }
    }
}

/// Chooses the one screen the app's phase allows.
struct RootView: View {

    @ObservedObject var model: AppModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            switch model.phase {
            case .starting:
                ProgressView()
                    .accessibilityLabel(Text("Starting Lumos"))
            case .onboarding(let state):
                OnboardingFlow(model: model, state: state)
            case .ready:
                if let home = model.home, let nearby = model.nearby, let profile = model.profile {
                    HomeScreen(model: home, nearby: nearby, profile: profile)
                } else {
                    FailureScreen(code: BootFailure.assembly.code)
                }
            case .failed(let code):
                FailureScreen(code: code, retry: model.canRetrySetUp ? { model.retrySetUp() } : nil)
            }
        }
        .onAppear { model.start() }
        // Midnight is the default theme on both phones (Android: DEFAULT_NIGHT_MODE),
        // and champagne is the one accent: links, toggles, the selected tab.
        .preferredColorScheme(.dark)
        .tint(Color(LumosTokens.Color.accent))
        // ADR-011 ruling 1: the app-switcher snapshot iOS writes to disk shows
        // nothing. Screenshots the person takes are never blocked (ruling 3).
        .overlay {
            if ScreenPrivacyPolicy.covered(Self.activity(scenePhase)) {
                PrivacyCover()
            }
        }
    }

    private static func activity(_ phase: ScenePhase) -> ScreenPrivacyPolicy.Activity {
        switch phase {
        case .active: return .active
        case .inactive: return .inactive
        case .background: return .background
        @unknown default: return .background
        }
    }
}

/// What the app switcher shows: the app's name on a plain background, nothing else.
struct PrivacyCover: View {

    var body: some View {
        ZStack {
            Color(uiColor: .systemBackground).ignoresSafeArea()
            Text("Lumos").font(.title2).foregroundColor(.secondary)
        }
        .accessibilityHidden(true)
    }
}

extension BootConfig {

    /// The configuration of this install: the database in Application
    /// Support, the key root in the Keychain, and the relay origin this build
    /// was given (empty until the staging deploy).
    static func device() -> BootConfig {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        // The folder is made by AppBoot.openStore, on a lane (Q2b).
        let folder = support.appendingPathComponent("Lumos", isDirectory: true)
        let relay = Bundle.main.object(forInfoDictionaryKey: "LumosRelayBaseURL") as? String ?? ""
        var vault: KeyRootVault = KeychainKeyRootVault()
        #if DEBUG
            // J1d on a simulator: a Staging launch may make the Keychain refuse the
            // first save of the key root, so set-up really fails once and Try
            // again then really succeeds. The App Store build has no such switch.
            if CommandLine.arguments.contains("-lumosFailSetUpOnce") { vault = FailsFirstSave(vault) }
        #endif
        return BootConfig(
            relayBaseURL: relay,
            databaseURL: folder.appendingPathComponent("lumos.sqlite"),
            vault: vault)
    }
}

#if DEBUG
    /// Staging only: a key vault whose first save fails, as a full or locked Keychain would.
    private final class FailsFirstSave: KeyRootVault, @unchecked Sendable {
        private struct Refused: Error {}
        private let base: KeyRootVault
        private let lock = NSLock()
        private var refused = false

        init(_ base: KeyRootVault) { self.base = base }

        func load() throws -> Data? { try base.load() }

        func save(_ record: Data) throws {
            lock.lock()
            let first = !refused
            refused = true
            lock.unlock()
            if first { throw Refused() }
            try base.save(record)
        }

        func delete() throws { try base.delete() }
    }
#endif

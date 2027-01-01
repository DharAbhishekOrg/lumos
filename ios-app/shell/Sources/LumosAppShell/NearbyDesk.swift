/// Lumos - ios-app/shell / The Nearby desk on the desk lane: the screen asks, the lane reads and writes, a snapshot comes back.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-PERF-004, SRS-NBY-001, SRS-NBY-003, SRS-NBY-012, SRS-NBY-017, SRS-MAT-001, SRS-MAT-004, SRS-PRO-010
/// ADRs: ADR-002, ADR-016
/// Threading: any for the API; the controller, the consent desk and the profile store are only touched on the desk lane
/// Notes: Quality slice Q2b (owner ruling 2026-12-02). Visible Nearby's
/// controller, the consent desk and discovery's store side used to live on
/// the main actor: the 5 s indicator read, the 1 s feed refresh, Interested,
/// Not now and Hide all touched the store there. They now live on the desk
/// lane. Every action runs on the lane and answers with one Snapshot read in
/// the same hop, so the screen never sees a state between an action and its
/// result; a change that starts on the lane (a card found, a request
/// arriving, a window ending) is pushed through ``onChange(_:)``. The
/// snapshot is built from in-memory fields only - the store is read by the
/// actions, never by the push. Turning on checks the profile can be shown
/// (SRS-PRO-010) and turns on in one hop. The Android twin is NearbyPanel
/// over the relay executor.

import Foundation

/// Visible Nearby, the feed and the consent desk, for the Nearby screen.
public final class NearbyDesk: @unchecked Sendable {

    /// What the Nearby screen draws.
    public struct Snapshot: Sendable, Equatable {
        /// Visible or not, how, and until when.
        public let indicator: DiscoveryVisibility.Indicator
        /// Why the radio is not doing what the switch says, if anything.
        public let problem: VisibleNearbyController.RadioProblem?
        /// True after a window ran out on its own, until the person acts again.
        public let endedOnItsOwn: Bool
        /// Whether the radio is really advertising now (the every-tab bar).
        public let advertising: Bool
        /// True after a turn-on was refused because the profile cannot be shown.
        public let profileNeeded: Bool
        /// The people nearby.
        public let feed: FeedState
        /// Interest requests both ways.
        public let consent: ConsentDesk.Snapshot
        /// WP-06 S8i: the scan is slowed because the phone is hot or saving power.
        public let scanSaving: Bool

        /// Nothing: the store did not open.
        public static let unavailable = Snapshot(
            indicator: .off, problem: nil, endedOnItsOwn: false, advertising: false, profileNeeded: false,
            feed: .notVisible, consent: .empty, scanSaving: false)
    }

    /// Receives a snapshot on the main actor.
    public typealias Answer = @MainActor @Sendable (Snapshot) -> Void

    /// The desk lane.
    public let lane: SerialLane
    private let discovery: NearbyDiscovery?
    private let consent: ConsentDesk?
    private let profiles: ProfileRepository?
    private let clock: @Sendable () -> Int64
    private let scanPace: ScanPace?
    // Desk-lane state.
    private var controller: VisibleNearbyController?
    private var profileNeeded = false
    // Behind the lock: set from the main actor, read on the lane.
    private let lock = NSLock()
    private var onChangeHandler: Answer?

    /// - Parameters:
    ///   - lane: the desk lane
    ///   - visibility: the persisted state; nil when the store did not open
    ///   - advertiser: the radio (and discovery with it)
    ///   - discovery: live discovery, or nil when the identity could not be unlocked
    ///   - consent: the consent desk, or nil without discovery
    ///   - profiles: the profile store; a missing or unreadable profile keeps Visible Nearby off
    ///   - clock: UTC milliseconds
    ///   - kills: the owner's kill switches; while Nearby discovery is switched
    ///     off, Visible Nearby stays off and says Lumos has paused it (SRS-OPS-004)
    ///   - scanPace: whether the scan runs at the saving pace (S8i); nil when there is no scan
    public init(
        lane: SerialLane, visibility: DiscoveryVisibility?, advertiser: BleAdvertising,
        discovery: NearbyDiscovery?, consent: ConsentDesk?, profiles: ProfileRepository?,
        clock: @escaping @Sendable () -> Int64, kills: KillSwitchState? = nil, scanPace: ScanPace? = nil
    ) {
        self.lane = lane
        self.scanPace = scanPace
        self.discovery = discovery
        self.consent = consent
        self.profiles = profiles
        self.clock = clock
        guard let visibility else { return }
        // A radio failure arrives on the radio's queue and is judged on the lane.
        controller = VisibleNearbyController(
            visibility: visibility, advertiser: advertiser, clock: { clock() },
            failureHop: { [weak self] failure in self?.radioFailed(failure) })
        if let kills {
            controller?.pauseWhen { !kills.current.allows(.nearbyDiscovery) }
        }
        // ADR-016: waiting requests go when Visible Nearby goes off, not when it
        // only pauses (both run on this lane).
        controller?.whenOff { [weak consent] in consent?.clear() }
    }

    /// Whether the controls can work at all (the store opened).
    public var available: Bool { controller != nil }

    /// Meet by code over live discovery's engines (ADR-019), or nil without live discovery.
    public var meetByCode: MeetByCode? { discovery?.meetByCode }

    /// Where changes that start on the lane are delivered.
    public func onChange(_ handler: @escaping Answer) {
        lock.lock()
        onChangeHandler = handler
        lock.unlock()
    }

    /// Re-evaluates the window and the radio.
    public func refresh(_ answer: @escaping Answer) {
        lane.run(
            {
                self.controller?.refresh()
                return self.snapshot()
            }, then: answer)
    }

    /// Turns visibility on, only for a profile that can be shown (SRS-PRO-010),
    /// failing closed when it cannot be read.
    public func turnOn(_ selection: DiscoveryVisibility.Selection, _ answer: @escaping Answer) {
        lane.run(
            {
                self.profileNeeded = !(self.profiles?.isShowable ?? false)
                if !self.profileNeeded {
                    _ = self.controller?.turnOn(selection)
                }
                return self.snapshot()
            }, then: answer)
    }

    /// Off, at once.
    public func turnOff(_ answer: @escaping Answer) {
        lane.run(
            {
                self.controller?.turnOff()
                return self.snapshot()
            }, then: answer)
    }

    /// The app came on screen or left it.
    public func setForeground(_ active: Bool, _ answer: @escaping Answer) {
        lane.run(
            {
                self.controller?.setForeground(active)
                return self.snapshot()
            }, then: answer)
    }

    /// Hides one card, silently (SRS-NBY-012).
    public func hide(peerKey: String, _ answer: @escaping Answer) {
        lane.run(
            {
                self.discovery?.hideCardOnStorage(peerKey: peerKey)
                return self.snapshot()
            }, then: answer)
    }

    /// Interested in one person nearby (SRS-MAT-001).
    public func interested(peerKey: String, _ answer: @escaping Answer) {
        lane.run(
            {
                self.consent?.interested(peerKey: peerKey, nowMillis: self.clock())
                return self.snapshot()
            }, then: answer)
    }

    /// Not now: the request goes, nothing is sent (SRS-MAT-004).
    public func notNow(peerKey: String, _ answer: @escaping Answer) {
        lane.run(
            {
                self.consent?.notNow(peerKey: peerKey, nowMillis: self.clock())
                return self.snapshot()
            }, then: answer)
    }

    /// The match moment was shown.
    public func momentShown(_ answer: @escaping Answer) {
        lane.run(
            {
                self.consent?.momentShown()
                return self.snapshot()
            }, then: answer)
    }

    /// Lane only: the radio and discovery off now, before a wipe.
    func turnOffOnLane() {
        controller?.turnOff()
    }

    /// Lane only: discovery or the desk changed what the screen should show.
    func changed() {
        push()
    }

    private func radioFailed(_ failure: BleAdvertiseFailure) {
        lane.async {
            self.controller?.radioFailed(failure)
            self.push()
        }
    }

    /// Lane: hands the current snapshot to the screen.
    private func push() {
        let next = snapshot()
        lock.lock()
        let handler = onChangeHandler
        lock.unlock()
        guard let handler else { return }
        DispatchQueue.main.async { MainActor.assumeIsolated { handler(next) } }
    }

    /// Lane: what the screen draws now, from fields already in memory.
    private func snapshot() -> Snapshot {
        Snapshot(
            indicator: controller?.indicator ?? .off, problem: controller?.problem,
            endedOnItsOwn: controller?.endedOnItsOwn ?? false, advertising: controller?.advertising ?? false,
            profileNeeded: profileNeeded, feed: discovery?.state ?? .notVisible,
            consent: consent?.snapshot ?? .empty, scanSaving: scanPace?.saving ?? false)
    }
}

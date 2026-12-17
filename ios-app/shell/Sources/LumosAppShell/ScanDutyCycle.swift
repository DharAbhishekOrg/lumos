/// Lumos - ios-app/shell / Bounded scan duty cycling from the register windows, with a saving pace.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NBY-005, SRS-NFR-BAT-001, SRS-NFR-ENV-007, TRS-ENV-006
/// ADRs: ADR-002
/// Threading: one serial queue (the link queue): start, stop and every scheduled phase run on it
/// Notes: WP-06 S8i, the twin of the Android ScanDutyCycle case for case.
/// Before this slice the iPhone scanned continuously while Visible Nearby
/// was on. The cycle is itself a BleScanning, so it wraps the radio scanner
/// and NearbyDiscovery is unchanged. The windows come from the register:
/// foreground is SCAN_WINDOW_FG_MS (4 s on / 6 s off); saving, the first
/// stage of the staged degradation (SRS-NFR-ENV-007), keeps the on-window and
/// stretches the off-window to the register's own lower duty bound
/// (duty_min_pct), so no new value is introduced. The pace is asked at the
/// start of every on-window; a change is reported once; no answer counts as
/// saving (never faster). A scan failure stops the cycle before it is
/// delivered, so a refusing radio is never hot-looped.
/// WP-06 S8j (2026-12-17): each on-window's sightings are counted and the
/// finished cycle is reported to the rescan ladder (TRS-ENV-003), whose
/// on-window the next foreground window takes. The ladder never applies at
/// the saving pace, and a ladder window past the duty ceiling is refused for
/// the base one. Sightings arrive on the same queue (CoreBluetooth calls back
/// on the link queue it was given).

import Foundation
import LumosProtocolGenerated

/// Runs the on/off scan cycle around a radio scanner.
public final class ScanDutyCycle: BleScanning, @unchecked Sendable {

    /// The scan profiles.
    public enum Mode: Sendable, CaseIterable, Equatable {
        /// Everyday foreground discovery: SCAN_WINDOW_FG_MS.
        case foreground
        /// Hot or saving battery: the foreground on-window at the register's lower duty bound.
        case saving

        /// The scan-on window in milliseconds.
        public var onMillis: Int { LumosConstants.scanWindowFgMSOn }

        /// The scan-off window in milliseconds.
        public var offMillis: Int {
            switch self {
            case .foreground:
                return LumosConstants.scanWindowFgMSOff
            case .saving:
                // lumoslint:allow-literal - the percent scale, not a register value.
                return onMillis * (100 - LumosConstants.scanWindowFgMSDutyMinPCT)
                    / LumosConstants.scanWindowFgMSDutyMinPCT
            }
        }

        /// The duty percentage the windows imply.
        public var dutyPct: Int {
            // lumoslint:allow-literal - the percent scale, not a register value.
            100 * onMillis / (onMillis + offMillis)
        }

        /// Whether the windows sit inside the register's duty bounds.
        public var withinRegisterBounds: Bool {
            (LumosConstants.scanWindowFgMSDutyMinPCT...LumosConstants.scanWindowFgMSDutyMaxPCT).contains(dutyPct)
        }
    }

    /// Runs a task after a delay and returns a way to cancel it.
    public typealias Schedule = (_ delayMillis: Int, _ task: @escaping @Sendable () -> Void) -> () -> Void

    private let scanner: BleScanning
    private let schedule: Schedule
    private let pace: () -> Mode?
    private let onPace: (Mode) -> Void
    private var cancelPhase: (() -> Void)?
    private var onSighting: ((BleSighting) -> Void)?
    private var onFailure: ((BleScanFailure) -> Void)?
    private var running = false
    private var sightingsInWindow = 0
    private var ladderOnMillis: ((Mode) -> Int)?
    private var ladderCycleCompleted: ((Int) -> Void)?

    /// The profile the current (or next) window runs.
    public private(set) var mode: Mode
    /// Whether a scan-on window is open.
    public private(set) var scanning = false

    /// - Parameters:
    ///   - scanner: the radio scanner
    ///   - schedule: the deferred-execution seam the windows run on (the same queue)
    ///   - pace: the mode for the next on-window; nil counts as saving
    ///   - onPace: told whenever the mode changes from the last window's
    public init(
        scanner: BleScanning, schedule: @escaping Schedule, pace: @escaping () -> Mode?,
        onPace: @escaping (Mode) -> Void
    ) {
        precondition(Mode.allCases.allSatisfy(\.withinRegisterBounds), "scan windows outside the register bounds")
        self.scanner = scanner
        self.schedule = schedule
        self.pace = pace
        self.onPace = onPace
        self.mode = pace() ?? .saving
    }

    /// The pace from the OS, by the same staged rule as the mesh (MeshLoadPolicy):
    /// anything but a normal load (serious or critical heat, Low Power Mode) is
    /// the saving pace. Off Apple platforms (the test harness) it is foreground.
    public static func osPace() -> Mode? {
        #if canImport(Darwin)
            return MeshLoadPolicy.current(userAllowsMesh: true) == .normal ? .foreground : .saving
        #else
            return .foreground
        #endif
    }

    /// Attaches the rescan ladder (S8j); the next cycle uses it. Call on the cycle's queue or before start.
    /// - Parameters:
    ///   - onMillis: the next on-window at the ladder's current step
    ///   - cycleCompleted: told each finished cycle's sighting count
    public func attachLadder(onMillis: @escaping (Mode) -> Int, cycleCompleted: @escaping (Int) -> Void) {
        ladderOnMillis = onMillis
        ladderCycleCompleted = cycleCompleted
    }

    /// A schedule on a dispatch queue.
    public static func on(_ queue: DispatchQueue) -> Schedule {
        { delayMillis, task in
            let work = DispatchWorkItem(block: task)
            queue.asyncAfter(deadline: .now() + .milliseconds(delayMillis), execute: work)
            return { work.cancel() }
        }
    }

    /// Starts cycling. Idempotent while running.
    public func start(
        onSighting: @escaping (BleSighting) -> Void, onFailure: @escaping (BleScanFailure) -> Void
    ) {
        if running { return }
        running = true
        self.onSighting = onSighting
        self.onFailure = onFailure
        beginOnWindow()
    }

    /// Stops cycling and the radio scan; idempotent.
    public func stop() {
        running = false
        cancelPhase?()
        cancelPhase = nil
        if scanning {
            scanning = false
            scanner.stop()
        }
    }

    private func beginOnWindow() {
        guard running else { return }
        let next = pace() ?? .saving
        if next != mode {
            mode = next
            onPace(next)
        }
        scanning = true
        sightingsInWindow = 0
        scanner.start(
            onSighting: { [weak self] sighting in
                self?.sightingsInWindow += 1
                self?.onSighting?(sighting)
            },
            onFailure: { [weak self] failure in
                guard let self else { return }
                let deliver = self.onFailure
                self.stop()
                deliver?(failure)
            })
        cancelPhase = schedule(onWindowMillis()) { [weak self] in self?.beginOffWindow() }
    }

    /// The next on-window: the ladder's, at the foreground pace only, never past the ceiling.
    private func onWindowMillis() -> Int {
        guard mode == .foreground, let ladderOnMillis else { return mode.onMillis }
        let on = ladderOnMillis(mode)
        // lumoslint:allow-literal - the percent scale, not a register value.
        let withinCeiling = on > 0 && 100 * on / (on + mode.offMillis) <= LumosConstants.scanWindowFgMSDutyMaxPCT
        return withinCeiling ? on : mode.onMillis
    }

    private func beginOffWindow() {
        guard running else { return }
        scanning = false
        scanner.stop()
        let sightings = sightingsInWindow
        sightingsInWindow = 0
        ladderCycleCompleted?(sightings)
        cancelPhase = schedule(mode.offMillis) { [weak self] in self?.beginOnWindow() }
    }
}

/// Whether the last scan window ran at the saving pace, for the Nearby screen (S8i).
public final class ScanPace: @unchecked Sendable {
    private let lock = NSLock()
    private var savingNow = false

    public init() {}

    /// True while the last scan window ran at the saving pace.
    public var saving: Bool {
        lock.lock()
        defer { lock.unlock() }
        return savingNow
    }

    /// Records the pace a window ran at.
    public func record(_ mode: ScanDutyCycle.Mode) {
        lock.lock()
        savingNow = mode == .saving
        lock.unlock()
    }
}

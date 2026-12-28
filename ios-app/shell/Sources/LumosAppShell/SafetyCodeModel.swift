/// Lumos - ios-app/shell / The safety-code sheet's rules: show yours, scan theirs, Verified or not.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-UX-005
/// ADRs: ADR-005, ADR-019
/// Threading: main-actor callers only (answers from the chat lane come back on the main queue)
/// Notes: WP-06 S11d2b, the Swift twin of Android's SafetyCodePresenter, rule
/// for rule. One sheet, two tabs. Show: a fresh code from the store, a
/// countdown, and a new code when it runs out. Scan: the camera is asked for
/// only on the tap; a QR that is not a safety code, or an expired one, only
/// changes the hint; the first real code stops reading and is checked; a match
/// says Verified (the store has marked the chat), a mismatch says so plainly
/// with Try again, and never blocks anyone by itself.

import Foundation

/// The safety-code sheet's state machine.
public final class SafetyCodeModel {

    /// Which half of the sheet is showing.
    public enum Tab: Equatable, Sendable {
        /// This phone's code, for the other person to scan.
        case show
        /// The camera, to scan the other person's code.
        case scan
    }

    /// Where the sheet is.
    public enum Phase: Equatable, Sendable {
        /// A code is being made.
        case making
        /// A code is on screen.
        case showing
        /// No code can be made (this chat has no pinned identity).
        case unavailable
        /// The camera has not been allowed yet.
        case cameraNeeded
        /// The person said no to the camera.
        case cameraOff
        /// No camera can be used.
        case noCamera
        /// The camera is reading.
        case looking
        /// A code was read and is being checked.
        case checking
        /// It matched: the chat is Verified.
        case verified
        /// It did not match.
        case mismatch
    }

    /// A note under the viewfinder while looking.
    public enum Hint: Equatable, Sendable {
        /// How to point the camera.
        case point
        /// A QR was read, but it is not a safety code.
        case notASafetyCode
        /// A safety code was read, but it has run out.
        case ranOut
    }

    /// What the sheet shows now.
    public struct View: Equatable, Sendable {
        /// Which half.
        public let tab: Tab
        /// Where it is.
        public let phase: Phase
        /// The note under the viewfinder while looking.
        public let hint: Hint
        /// The code to draw while showing.
        public let payload: Data?
        /// Whole seconds until the shown code is replaced.
        public let secondsLeft: Int64

        /// - Parameters: see the properties
        public init(tab: Tab, phase: Phase, hint: Hint, payload: Data?, secondsLeft: Int64) {
            self.tab = tab
            self.phase = phase
            self.hint = hint
            self.payload = payload
            self.secondsLeft = secondsLeft
        }

        /// True while camera pictures should be read.
        public var reading: Bool { phase == .looking }
        /// True while the camera should run (reading or checking).
        public var cameraOn: Bool { phase == .looking || phase == .checking }
        /// The countdown as minutes and seconds, "2:41".
        public var countdown: String {
            "\(secondsLeft / 60):" + String(format: "%02d", secondsLeft % 60)
        }
    }

    private let make: (@escaping (SafetyCodes.Shown?) -> Void) -> Void
    private let check: (Data, @escaping (SafetyCodes.Outcome) -> Void) -> Void
    private let now: () -> Int64
    private let render: (View) -> Void
    private var tab = Tab.show
    private var showPhase = Phase.making
    private var scanPhase = Phase.cameraNeeded
    private var hint = Hint.point
    private var shown: SafetyCodes.Shown?
    private var lastRefused: Data?
    private var open = false
    private var making = false

    /// - Parameters:
    ///   - make: asks the store for a fresh code; nil when none can be made
    ///   - scan: asks the store what a scanned code says
    ///   - clock: the millisecond clock
    ///   - render: draws a view
    public init(
        make: @escaping (@escaping (SafetyCodes.Shown?) -> Void) -> Void,
        scan: @escaping (Data, @escaping (SafetyCodes.Outcome) -> Void) -> Void,
        clock: @escaping () -> Int64, render: @escaping (View) -> Void
    ) {
        self.make = make
        self.check = scan
        self.now = clock
        self.render = render
    }

    /// The sheet opened.
    public func opened(first: Tab, cameraAllowed: Bool) {
        open = true
        tab = first
        scanPhase = cameraAllowed ? .looking : .cameraNeeded
        hint = .point
        makeCode()
        draw()
    }

    /// The tab the person picked.
    public func switchTo(_ next: Tab) {
        guard open, next != tab else { return }
        tab = next
        draw()
    }

    /// Once a second while open: the countdown, and a new code when it runs out.
    public func tick() {
        guard open else { return }
        if showPhase == .showing && secondsLeft() <= 0 { makeCode() }
        if tab == .show { draw() }
    }

    /// The answer to the camera question.
    public func cameraAnswered(_ granted: Bool) {
        guard open, scanPhase == .cameraNeeded || scanPhase == .cameraOff else { return }
        scanPhase = granted ? .looking : .cameraOff
        draw()
    }

    /// The camera could not be started.
    public func cameraUnavailable() {
        guard open, scanPhase == .looking else { return }
        scanPhase = .noCamera
        draw()
    }

    /// One QR's bytes from the camera.
    public func read(_ payload: Data) {
        guard open, tab == .scan, scanPhase == .looking, !payload.isEmpty, payload != lastRefused else { return }
        scanPhase = .checking
        draw()
        check(payload) { [weak self] outcome in self?.scanned(payload, outcome) }
    }

    /// "Try again" after a mismatch: back to reading.
    public func retry() {
        guard open, scanPhase == .mismatch else { return }
        scanPhase = .looking
        hint = .point
        lastRefused = nil
        draw()
    }

    /// The sheet closed: late answers are ignored.
    public func closed() {
        open = false
    }

    private func scanned(_ payload: Data, _ outcome: SafetyCodes.Outcome) {
        guard open, scanPhase == .checking else { return }
        switch outcome {
        case .match: scanPhase = .verified
        case .mismatch:
            scanPhase = .mismatch
            lastRefused = payload
        case .expired: refuse(payload, .ranOut)
        case .notASafetyCode, .noConversation: refuse(payload, .notASafetyCode)
        }
        draw()
    }

    private func refuse(_ payload: Data, _ why: Hint) {
        scanPhase = .looking
        hint = why
        lastRefused = payload
    }

    private func makeCode() {
        guard !making else { return }
        making = true
        if shown == nil { showPhase = .making }
        make { [weak self] made in
            guard let self else { return }
            making = false
            guard open else { return }
            shown = made
            showPhase = made == nil ? .unavailable : .showing
            draw()
        }
    }

    private func secondsLeft() -> Int64 {
        guard let shown else { return 0 }
        let ms = shown.expiresAtMillis - now()
        return max(0, (ms + 999) / 1000)
    }

    private func draw() {
        let showing = tab == .show
        render(
            View(
                tab: tab, phase: showing ? showPhase : scanPhase, hint: hint,
                payload: showing && showPhase == .showing ? shown?.payload : nil,
                secondsLeft: showing ? secondsLeft() : 0))
    }
}

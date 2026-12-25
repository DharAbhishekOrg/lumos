/// Lumos - ios-app/shell / "Your code": what the show-code sheet says, second by second.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-020
/// Threading: main-actor callers only (codes arrive on the main queue too)
/// Notes: WP-06 S11c2, the Swift twin of Android's ShowCodePresenter, rule
/// for rule. The SwiftUI sheet only draws the View it is handed. Opening asks
/// for a code; the code is shown with a live countdown to its replacement
/// (its expiry, or the EID's epoch end) and a fresh one is fetched then, so
/// the QR on screen always carries the EID this phone's HELLO carries. When
/// someone's phone is accepted the sheet turns to "used" and the code comes
/// down. While Visible Nearby is off there is no EID, so the sheet says so.

import Foundation

/// The show-code sheet's state machine.
public final class ShowCodeModel {

    /// Where the sheet is.
    public enum Phase: Equatable, Sendable {
        /// Asking for the first code.
        case making
        /// A code is on screen.
        case showing
        /// Someone's phone accepted the code.
        case used
        /// Visible Nearby is off: no EID, so no code.
        case notVisible
    }

    /// What the sheet shows now.
    public struct View: Equatable, Sendable {
        /// Where the sheet is.
        public let phase: Phase
        /// The QR payload to draw, or nil when there is none.
        public let payload: Data?
        /// Whole seconds until the code is replaced (0 while it is being replaced).
        public let secondsLeft: Int64
        /// The countdown as minutes and seconds, "2:41".
        public var countdown: String { ShowCodeModel.clock(secondsLeft) }

        /// - Parameters:
        ///   - phase: where the sheet is
        ///   - payload: the QR payload to draw, or nil
        ///   - secondsLeft: whole seconds until the code is replaced
        public init(phase: Phase, payload: Data?, secondsLeft: Int64) {
            self.phase = phase
            self.payload = payload
            self.secondsLeft = secondsLeft
        }
    }

    private let make: (@escaping (MeetByCode.Shown?) -> Void) -> Void
    private let stop: () -> Void
    private let now: () -> Int64
    private let render: (View) -> Void
    private var phase = Phase.making
    private var current: MeetByCode.Shown?
    private var open = false
    private var asking = false

    /// - Parameters:
    ///   - make: asks MeetByCode for a code (nil while Visible Nearby is off), answering on the main queue
    ///   - stop: takes the code down
    ///   - clock: the millisecond clock
    ///   - render: draws a view
    public init(
        make: @escaping (@escaping (MeetByCode.Shown?) -> Void) -> Void, stop: @escaping () -> Void,
        clock: @escaping () -> Int64, render: @escaping (View) -> Void
    ) {
        self.make = make
        self.stop = stop
        self.now = clock
        self.render = render
    }

    /// The sheet opened: ask for a code.
    public func opened() {
        open = true
        phase = .making
        current = nil
        draw()
        ask()
    }

    /// Once a second while open: the countdown, and a fresh code when this one's time is up.
    public func tick() {
        guard open, phase == .showing, let current else { return }
        if now() >= current.replaceAtMillis { ask() }
        draw()
    }

    /// Someone's phone accepted the code.
    public func shownTo() {
        guard open, phase == .showing else { return }
        phase = .used
        current = nil
        stop()
        draw()
    }

    /// The sheet closed: the code comes down.
    public func closed() {
        guard open else { return }
        open = false
        stop()
    }

    /// Minutes and two-digit seconds, "2:41".
    public static func clock(_ seconds: Int64) -> String {
        let whole = max(0, seconds)
        return String(format: "%lld:%02lld", whole / 60, whole % 60)
    }

    private func ask() {
        guard !asking else { return }
        asking = true
        make { [weak self] code in
            guard let self else { return }
            self.asking = false
            guard self.open, self.phase != .used else {
                self.stop()
                return
            }
            self.current = code
            self.phase = code == nil ? .notVisible : .showing
            self.draw()
        }
    }

    private func draw() {
        var left: Int64 = 0
        if let current {
            let millis = current.replaceAtMillis - now()
            left = max(0, millis > 0 ? (millis + 999) / 1000 : 0)
        }
        render(View(phase: phase, payload: current?.payload, secondsLeft: left))
    }
}

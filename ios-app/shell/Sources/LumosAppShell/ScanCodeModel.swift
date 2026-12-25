/// Lumos - ios-app/shell / "Scan their code": what the scan sheet says, from camera to connected.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
/// ADRs: ADR-019
/// Threading: main-actor callers only (answers arrive on the main queue too)
/// Notes: WP-06 S11c2c, the Swift twin of Android's ScanCodePresenter, rule
/// for rule. The SwiftUI sheet only draws the View it is handed. The camera is
/// asked for only here, after the tap (ADR-019 decision 4). Each read code's
/// bytes are checked by QrBootstrap before anything connects: bytes that are
/// not a Lumos code, or a code that has run out, only change the hint under
/// the viewfinder. The first good code stops reading and goes to MeetByCode;
/// the sheet then says "Connected" or "Not confirmed". A refused code is not
/// tried again by itself: the person asks for a fresh one, or taps "Try again".

import Foundation
import LumosProtocol

/// The scan sheet's state machine.
public final class ScanCodeModel {

    /// Where the sheet is.
    public enum Phase: Equatable, Sendable {
        /// The camera has not been allowed yet: a short reason and "Allow camera".
        case cameraNeeded
        /// The person said no to the camera: how to allow it in Settings.
        case cameraOff
        /// The phone has no camera this app can use (none, or it is in use).
        case noCamera
        /// Visible Nearby is off, so there is nobody to meet.
        case notVisible
        /// The camera is reading.
        case looking
        /// A good code was read; its phone is being reached.
        case connecting
        /// The other phone confirmed the code.
        case met
        /// The code was refused, or ran out before its phone was reached.
        case notConfirmed
    }

    /// A note under the viewfinder while looking.
    public enum Hint: Equatable, Sendable {
        /// Nothing read yet: how to point the camera.
        case point
        /// A QR was read, but it is not a Lumos code.
        case notLumos
        /// A Lumos code was read, but it has run out.
        case ranOut
    }

    /// What the sheet shows now.
    public struct View: Equatable, Sendable {
        /// Where the sheet is.
        public let phase: Phase
        /// The note under the viewfinder while looking.
        public let hint: Hint
        /// True while camera pictures should be read.
        public var reading: Bool { phase == .looking }

        /// - Parameters:
        ///   - phase: where the sheet is
        ///   - hint: the note under the viewfinder while looking
        public init(phase: Phase, hint: Hint) {
            self.phase = phase
            self.hint = hint
        }
    }

    private let scan: (QrBootstrap.Meet, @escaping (Bool) -> Void) -> Void
    private let cancel: () -> Void
    private let now: () -> Int64
    private let render: (View) -> Void
    private var phase = Phase.cameraNeeded
    private var hint = Hint.point
    private var lastRefused: Data?
    private var open = false

    /// - Parameters:
    ///   - scan: hands a decoded code to MeetByCode; false when no engine took it, answered on the main queue
    ///   - cancel: stops trying to meet the scanned code
    ///   - clock: the millisecond clock
    ///   - render: draws a view
    public init(
        scan: @escaping (QrBootstrap.Meet, @escaping (Bool) -> Void) -> Void, cancel: @escaping () -> Void,
        clock: @escaping () -> Int64, render: @escaping (View) -> Void
    ) {
        self.scan = scan
        self.cancel = cancel
        self.now = clock
        self.render = render
    }

    /// The sheet opened.
    /// - Parameters:
    ///   - visible: whether Visible Nearby is on
    ///   - cameraAllowed: whether the camera is already allowed
    public func opened(visible: Bool, cameraAllowed: Bool) {
        open = true
        phase = !visible ? .notVisible : (cameraAllowed ? .looking : .cameraNeeded)
        hint = .point
        lastRefused = nil
        draw()
    }

    /// The answer to the camera question.
    public func cameraAnswered(_ granted: Bool) {
        guard open, phase == .cameraNeeded || phase == .cameraOff else { return }
        phase = granted ? .looking : .cameraOff
        hint = .point
        draw()
    }

    /// The camera could not be started: no camera, or another app holds it.
    public func cameraUnavailable() {
        guard open, phase == .looking else { return }
        phase = .noCamera
        draw()
    }

    /// What the camera read: one QR's bytes.
    public func read(_ payload: Data) {
        guard open, phase == .looking, !payload.isEmpty, payload != lastRefused else { return }
        let (result, decoded) = QrBootstrap.decode(payload)
        guard result == .ok, let meet = decoded else {
            refuse(payload, .notLumos)
            return
        }
        if QrBootstrap.expired(meet, nowSec: UInt64(max(0, now() / 1000))) {
            refuse(payload, .ranOut)
            return
        }
        phase = .connecting
        draw()
        scan(meet) { [weak self] accepted in
            guard let self, self.open, self.phase == .connecting, !accepted else { return }
            self.phase = .notConfirmed
            self.draw()
        }
    }

    /// The other phone confirmed the code.
    public func met() {
        guard open, phase == .connecting else { return }
        phase = .met
        draw()
    }

    /// The code was refused, or ran out before its phone was reached.
    public func notConfirmed() {
        guard open, phase == .connecting else { return }
        phase = .notConfirmed
        draw()
    }

    /// "Try again" after a code was not confirmed: back to reading, the refused code forgotten.
    public func retry() {
        guard open, phase == .notConfirmed else { return }
        phase = .looking
        hint = .point
        lastRefused = nil
        draw()
    }

    /// The sheet closed: a code still being met is let go.
    public func closed() {
        guard open else { return }
        open = false
        if phase == .connecting { cancel() }
    }

    private func refuse(_ payload: Data, _ why: Hint) {
        lastRefused = payload
        guard hint != why else { return }
        hint = why
        draw()
    }

    private func draw() {
        render(View(phase: phase, hint: hint))
    }
}

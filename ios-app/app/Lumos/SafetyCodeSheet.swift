/// Lumos - ios-app/app / The safety-code sheet: show your code, or scan theirs, and see Verified.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, SRS-NFR-A11Y-003, TRS-UX-005
/// ADRs: ADR-005, ADR-019
/// Threading: main-actor (the store work runs on the chat lane)
/// Notes: WP-06 S11d2b, the twin of Android's SafetyCodeSheet. It draws the
/// shell's SafetyCodeModel views and holds no rules of its own. The code is
/// CodePicture's square on Daylight paper, with full brightness while it
/// shows; the camera is the CameraReader the scan sheet uses, asked for only
/// on the tap and running only on the scan tab while reading. A match is
/// written by the store before "Verified" shows, and onVerified tells the
/// chat to show its tick.

import AVFoundation
import LumosAppShell
import SwiftUI
import UIKit

/// Publishes SafetyCodeModel to SwiftUI.
@MainActor
final class SafetyCodeController: ObservableObject {

    @Published private(set) var view = SafetyCodeModel.View(
        tab: .show, phase: .making, hint: .point, payload: nil, secondsLeft: 0)

    private var model: SafetyCodeModel?
    private var reader: CameraReader?
    private var running = false
    private var timer: Timer?
    private var savedBrightness: CGFloat?
    private let onVerified: @MainActor () -> Void

    init(feed: ConversationFeed, onVerified: @escaping @MainActor () -> Void) {
        self.onVerified = onVerified
        model = SafetyCodeModel(
            make: { done in
                let box = CallbackBox(call: done)
                feed.showSafetyCode { shown in box.call(shown) }
            },
            scan: { payload, done in
                let box = CallbackBox(call: done)
                feed.scanSafetyCode(payload) { outcome in box.call(outcome) }
            },
            clock: { Int64(Date().timeIntervalSince1970 * 1000) },
            render: { [weak self] next in self?.show(next) })
        reader = CameraReader { [weak self] bytes in
            Task { @MainActor [weak self] in self?.model?.read(bytes) }
        }
    }

    /// The camera picture, for the preview layer.
    var session: AVCaptureSession? { reader?.session }

    func opened(first: SafetyCodeModel.Tab) {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        model?.opened(first: first, cameraAllowed: status == .authorized)
        if status == .denied || status == .restricted { model?.cameraAnswered(false) }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.model?.tick() }
        }
    }

    func closed() {
        timer?.invalidate()
        timer = nil
        model?.closed()
        camera(on: false)
        brightness(full: false)
    }

    func switchTo(_ tab: SafetyCodeModel.Tab) { model?.switchTo(tab) }

    /// The primary action; returns true when the sheet should close.
    func act() -> Bool {
        switch view.phase {
        case .cameraNeeded:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                Task { @MainActor [weak self] in self?.model?.cameraAnswered(granted) }
            }
            return false
        case .cameraOff:
            if let settings = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(settings) }
            return true
        case .mismatch:
            model?.retry()
            return false
        default:
            return true
        }
    }

    private func show(_ next: SafetyCodeModel.View) {
        let was = view.phase
        view = next
        camera(on: next.cameraOn)
        brightness(full: next.phase == .showing)
        if next.phase == .verified && was != .verified { onVerified() }
    }

    /// The camera runs only while reading or checking: never behind a code or a result.
    private func camera(on: Bool) {
        guard on != running, let reader else { return }
        running = on
        if on {
            reader.start { [weak self] in self?.model?.cameraUnavailable() }
        } else {
            reader.stop()
        }
    }

    private func brightness(full: Bool) {
        guard let screen = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.screen }).first
        else { return }
        if full, savedBrightness == nil {
            savedBrightness = screen.brightness
            screen.brightness = 1
        } else if !full, let saved = savedBrightness {
            screen.brightness = saved
            savedBrightness = nil
        }
    }
}

/// Carries a non-Sendable callback to the main queue, where it is only ever called.
private struct CallbackBox<T>: @unchecked Sendable {
    let call: (T) -> Void
}

/// The safety-code sheet.
struct SafetyCodeSheet: View {

    @StateObject private var controller: SafetyCodeController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.displayScale) private var displayScale
    @State private var tab: SafetyCodeModel.Tab
    private let first: SafetyCodeModel.Tab

    init(feed: ConversationFeed, first: SafetyCodeModel.Tab, onVerified: @escaping @MainActor () -> Void) {
        _controller = StateObject(wrappedValue: SafetyCodeController(feed: feed, onVerified: onVerified))
        _tab = State(initialValue: first)
        self.first = first
    }

    var body: some View {
        GeometryReader { space in
            ScrollView {
                VStack(spacing: 0) {
                    Text("Safety code")
                        .font(.lumosTitle)
                        .foregroundColor(Color(LumosTokens.Color.ink))
                    Picker("Safety code", selection: $tab) {
                        // Short, so the segments stay whole at large text sizes.
                        Text("My code").tag(SafetyCodeModel.Tab.show)
                        Text("Their code").tag(SafetyCodeModel.Tab.scan)
                    }
                    .pickerStyle(.segmented)
                    .padding(.top, 16)
                    Text(
                        tab == .show
                            ? "Let your match scan this with Lumos on their phone."
                            : "Scan the safety code on your match's phone."
                    )
                    .font(.body)
                    .foregroundColor(Color(LumosTokens.Color.inkMuted))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16)
                    content(side: CodePicture.side(in: space.size))
                    if let action = actionTitle {
                        Button(action) { if controller.act() { dismiss() } }
                            .buttonStyle(LumosPrimaryButtonStyle())
                            .padding(.top, 24)
                    }
                    // Verified has one way out: "Done" already closes the sheet.
                    if controller.view.phase != .verified {
                        Button("Close") { dismiss() }
                            .font(.body.weight(.semibold))
                            .foregroundColor(Color(LumosTokens.Color.accent))
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .padding(.top, 8)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.top, 32)
                .padding(.bottom, 24)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
        .onAppear { controller.opened(first: first) }
        .onDisappear { controller.closed() }
        .onChange(of: tab) { controller.switchTo($0) }
    }

    @ViewBuilder private func content(side: CGFloat) -> some View {
        switch controller.view.phase {
        case .making, .showing:
            codeCard(side: side)
            status(
                controller.view.phase == .making
                    ? "Making your code…" : "New code in \(controller.view.countdown)")
        case .looking, .checking:
            viewfinder(side: side)
            status(hint)
        case .unavailable:
            state(
                "checkmark.shield", LumosTokens.Color.inkSubtle, "No safety code yet",
                "This chat isn't ready to check yet. Try again in a moment.")
        case .cameraNeeded:
            state(
                "qrcode.viewfinder", LumosTokens.Color.accent, "Allow the camera",
                "Lumos uses the camera only while this screen is open, to read the other person's code. "
                    + "Nothing is recorded or kept.")
        case .cameraOff:
            state(
                "qrcode.viewfinder", LumosTokens.Color.inkSubtle, "The camera is off for Lumos",
                "To scan a code, allow the camera for Lumos in Settings. You can still show your own code.")
        case .noCamera:
            state(
                "qrcode.viewfinder", LumosTokens.Color.inkSubtle, "No camera available",
                "This phone's camera can't be used right now. You can still show your own code.")
        case .verified:
            state(
                "checkmark.shield.fill", LumosTokens.Color.live, "Verified",
                "Your safety numbers match. Your chat is with your match and nobody in between.")
        case .mismatch:
            state(
                "exclamationmark.shield.fill", LumosTokens.Color.amber, "Safety numbers don't match",
                "Don't share anything private until you check again in person. "
                    + "If it happens again, you can block them from the shield menu.")
        }
    }

    private var hint: String {
        switch controller.view.hint {
        case .point: return "Fit the whole code inside the frame and hold steady."
        case .notASafetyCode:
            return "That isn't a safety code. Ask your match to tap \u{201C}Show my code\u{201D} on their Safety number screen."
        case .ranOut: return "That code has run out. Ask them for a fresh one."
        }
    }

    private var actionTitle: String? {
        switch controller.view.phase {
        case .cameraNeeded: return "Allow camera"
        case .cameraOff: return "Open Settings"
        case .verified: return "Done"
        case .mismatch: return "Try again"
        default: return nil
        }
    }

    private func status(_ text: String) -> some View {
        Text(text)
            .font(.callout.monospacedDigit())
            .foregroundColor(Color(LumosTokens.Color.inkMuted))
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .frame(minHeight: 24)
            .padding(.top, 16)
            .accessibilityAddTraits(.updatesFrequently)
    }

    private func state(_ symbol: String, _ tint: LumosTokens.ThemedColor, _ title: String, _ body: String) -> some View {
        VStack(spacing: 8) {
            Image(systemName: symbol)
                .font(.system(size: 44, weight: .semibold))
                .foregroundColor(Color(tint))
                .accessibilityHidden(true)
            Text(title)
                .font(.title2.weight(.semibold))
                .foregroundColor(Color(LumosTokens.Color.ink))
                .multilineTextAlignment(.center)
            Text(body)
                .font(.body)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
        .padding(.top, 24)
    }

    /// The paper card: Daylight paper and ink in both themes, the extra-large corner, a soft lift.
    private func codeCard(side: CGFloat) -> some View {
        ZStack {
            if let payload = controller.view.payload,
                let image = CodePicture.image(payload, side: side, scale: displayScale)
            {
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: side, height: side)
                    .accessibilityLabel(Text("Your safety code, for your match to scan."))
            } else {
                ProgressView().tint(Color(LumosTokens.Color.accent)).frame(width: side, height: side)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: LumosTokens.Radius.xl, style: .continuous)
                .fill(Color(uiColor: UIColor(rgba: LumosTokens.Color.canvas.daylight)))
                .shadow(color: Color.black.opacity(0.18), radius: 18, x: 0, y: 8)
        )
        .padding(.top, 24)
    }

    /// The camera picture in its rounded square, the corner marks over it, and a veil while checking.
    private func viewfinder(side: CGFloat) -> some View {
        ZStack {
            Color.black
            if let session = controller.session { CameraPreview(session: session) }
            CornerMarks()
                .stroke(Color.white, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                .accessibilityHidden(true)
            if controller.view.phase == .checking {
                Color.black.opacity(0.4)
                VStack(spacing: 12) {
                    ProgressView().tint(.white)
                    Text("Checking…").font(.callout).foregroundColor(.white)
                }
            }
        }
        .frame(width: side, height: side)
        .clipShape(RoundedRectangle(cornerRadius: LumosTokens.Radius.xl, style: .continuous))
        .padding(.top, 24)
    }
}

/// Lumos - ios-app/app / "Scan their code": the sheet that reads a meet-by-code QR with the camera.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
/// ADRs: ADR-019
/// Threading: main-actor (the camera runs on its own queue and hands back only a read code's bytes)
/// Notes: WP-06 S11c2c, the twin of Android's ScanCodeSheet. It draws the
/// shell's ScanCodeModel views and holds no rules of its own. Apple frameworks
/// only, no dependency (ADR-019 decision 4): AVFoundation finds the QR and
/// describes it as a CIQRCodeDescriptor, and QrImage reads its bytes. The
/// camera is asked for only after the tap; the session runs only while the
/// sheet is open, nothing is recorded, saved or sent, and only a read code's
/// bytes leave the camera's queue. The viewfinder is the same square "Your
/// code" draws (the width less the margins, at most 45% of the height), the
/// picture clipped to the extra-large corner with white corner marks over it.

import AVFoundation
import CoreImage
import LumosAppShell
import SwiftUI
import UIKit

/// Runs the camera and reports each QR's bytes; lives on its own queue. Shared with the
/// safety-code sheet (WP-06 S11d2b).
final class CameraReader: NSObject, AVCaptureMetadataOutputObjectsDelegate, @unchecked Sendable {

    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "in.dharabhishek.lumos.scan-camera")
    private var configured = false
    private let found: @Sendable (Data) -> Void

    init(found: @escaping @Sendable (Data) -> Void) {
        self.found = found
    }

    /// Starts the camera; `failed` runs on the main queue when there is no camera it can use.
    func start(failed: @escaping @MainActor @Sendable () -> Void) {
        queue.async {
            if !self.configured {
                guard self.configure() else {
                    Task { @MainActor in failed() }
                    return
                }
                self.configured = true
            }
            self.session.startRunning()
        }
    }

    /// Stops the camera; the picture is gone the moment this runs.
    func stop() {
        queue.async { self.session.stopRunning() }
    }

    private func configure() -> Bool {
        let device =
            AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
            ?? AVCaptureDevice.default(for: .video)
        guard let device, let input = try? AVCaptureDeviceInput(device: device) else { return false }
        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.sessionPreset = .high
        let output = AVCaptureMetadataOutput()
        guard session.canAddInput(input), session.canAddOutput(output) else { return false }
        session.addInput(input)
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: queue)
        guard output.availableMetadataObjectTypes.contains(.qr) else { return false }
        output.metadataObjectTypes = [.qr]
        return true
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        for object in metadataObjects {
            guard let code = object as? AVMetadataMachineReadableCodeObject,
                let descriptor = code.descriptor as? CIQRCodeDescriptor,
                let bytes = QrImage.read(descriptor)
            else { continue }
            found(bytes)
        }
    }
}

/// Publishes ScanCodeModel to SwiftUI and hears how the meet went.
@MainActor
final class ScanCodeController: ObservableObject, MeetByCodeListener {

    @Published private(set) var view = ScanCodeModel.View(phase: .cameraNeeded, hint: .point)

    private let meet: MeetByCode
    private let visible: Bool
    private var model: ScanCodeModel?
    private var reader: CameraReader?
    private var running = false

    init(meet: MeetByCode, visible: Bool) {
        self.meet = meet
        self.visible = visible
        model = ScanCodeModel(
            scan: { code, accepted in
                let callback = MainCallbackBox(call: accepted)
                meet.scan(code, on: .main) { taken in callback.call(taken) }
            },
            cancel: { meet.cancelScan() },
            clock: { Int64(Date().timeIntervalSince1970 * 1000) },
            render: { [weak self] next in self?.show(next) })
        reader = CameraReader { [weak self] bytes in
            Task { @MainActor [weak self] in self?.model?.read(bytes) }
        }
    }

    /// The camera picture, for the preview layer.
    var session: AVCaptureSession? { reader?.session }

    func opened() {
        meet.setListener(self, on: .main)
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        model?.opened(visible: visible, cameraAllowed: status == .authorized)
        if visible, status == .denied || status == .restricted { model?.cameraAnswered(false) }
    }

    func closed() {
        meet.setListener(nil, on: .main)
        model?.closed()
        camera(on: false)
    }

    /// The primary action, which depends on where the sheet is; returns true when the sheet should close.
    func act() -> Bool {
        switch view.phase {
        case .cameraNeeded:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                Task { @MainActor [weak self] in self?.model?.cameraAnswered(granted) }
            }
            return false
        case .cameraOff:
            if let settings = URL(string: UIApplication.openSettingsURLString) {
                UIApplication.shared.open(settings)
            }
            return true
        case .notConfirmed:
            model?.retry()
            return false
        default:
            return true
        }
    }

    private func show(_ next: ScanCodeModel.View) {
        view = next
        camera(on: next.phase == .looking || next.phase == .connecting)
    }

    private func camera(on: Bool) {
        guard on != running, let reader else { return }
        running = on
        if on {
            reader.start { [weak self] in self?.model?.cameraUnavailable() }
        } else {
            reader.stop()
        }
    }

    nonisolated func met(peerKey: String) {
        Task { @MainActor [weak self] in self?.model?.met() }
    }
    nonisolated func notConfirmed() {
        Task { @MainActor [weak self] in self?.model?.notConfirmed() }
    }
    nonisolated func shownTo(peerKey: String) {}
}

/// Carries a non-Sendable callback across to the main queue, where it is only ever called.
private struct MainCallbackBox<T>: @unchecked Sendable {
    let call: (T) -> Void
}

/// The camera picture, filling its square.
struct CameraPreview: UIViewRepresentable {

    let session: AVCaptureSession

    final class PreviewView: UIView {
        override static var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var preview: AVCaptureVideoPreviewLayer? { layer as? AVCaptureVideoPreviewLayer }
    }

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        view.preview?.session = session
        view.preview?.videoGravity = .resizeAspectFill
        view.backgroundColor = .black
        view.isAccessibilityElement = true
        view.accessibilityLabel = "What your camera sees. Fit their code inside the frame."
        return view
    }

    func updateUIView(_ view: PreviewView, context: Context) {}
}

/// The viewfinder's four rounded corner marks.
struct CornerMarks: Shape {
    func path(in rect: CGRect) -> Path {
        let inset = rect.width * 0.075
        let arm = rect.width * 0.17
        let bend = rect.width * 0.09
        var path = Path()
        let r = rect.insetBy(dx: inset, dy: inset)
        path.move(to: CGPoint(x: r.minX, y: r.minY + arm))
        path.addLine(to: CGPoint(x: r.minX, y: r.minY + bend))
        path.addQuadCurve(to: CGPoint(x: r.minX + bend, y: r.minY), control: CGPoint(x: r.minX, y: r.minY))
        path.addLine(to: CGPoint(x: r.minX + arm, y: r.minY))
        path.move(to: CGPoint(x: r.maxX - arm, y: r.minY))
        path.addLine(to: CGPoint(x: r.maxX - bend, y: r.minY))
        path.addQuadCurve(to: CGPoint(x: r.maxX, y: r.minY + bend), control: CGPoint(x: r.maxX, y: r.minY))
        path.addLine(to: CGPoint(x: r.maxX, y: r.minY + arm))
        path.move(to: CGPoint(x: r.maxX, y: r.maxY - arm))
        path.addLine(to: CGPoint(x: r.maxX, y: r.maxY - bend))
        path.addQuadCurve(to: CGPoint(x: r.maxX - bend, y: r.maxY), control: CGPoint(x: r.maxX, y: r.maxY))
        path.addLine(to: CGPoint(x: r.maxX - arm, y: r.maxY))
        path.move(to: CGPoint(x: r.minX + arm, y: r.maxY))
        path.addLine(to: CGPoint(x: r.minX + bend, y: r.maxY))
        path.addQuadCurve(to: CGPoint(x: r.minX, y: r.maxY - bend), control: CGPoint(x: r.minX, y: r.maxY))
        path.addLine(to: CGPoint(x: r.minX, y: r.maxY - arm))
        return path
    }
}

/// The scan sheet.
struct ScanCodeSheet: View {

    @StateObject private var controller: ScanCodeController
    @Environment(\.dismiss) private var dismiss

    init(meet: MeetByCode, visible: Bool) {
        _controller = StateObject(wrappedValue: ScanCodeController(meet: meet, visible: visible))
    }

    var body: some View {
        GeometryReader { space in
            ScrollView {
                VStack(spacing: 0) {
                    Text("Scan their code")
                        .font(.lumosTitle)
                        .foregroundColor(Color(LumosTokens.Color.ink))
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("Point your camera at the code on the other person's phone.")
                        .font(.body)
                        .foregroundColor(Color(LumosTokens.Color.inkMuted))
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 8)
                    content(side: side(in: space.size))
                    if let action = actionTitle {
                        Button(action) { if controller.act() { dismiss() } }
                            .buttonStyle(LumosPrimaryButtonStyle())
                            .padding(.top, 24)
                    }
                    if controller.view.phase != .met {
                        Button("Cancel") { dismiss() }
                            .font(.body.weight(.semibold))
                            .foregroundColor(Color(LumosTokens.Color.accent))
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .padding(.top, 8)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.top, 32)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
        .onAppear { controller.opened() }
        .onDisappear { controller.closed() }
    }

    @ViewBuilder private func content(side: CGFloat) -> some View {
        switch controller.view.phase {
        case .looking, .connecting:
            viewfinder(side: side)
            Text(hint)
                .font(.callout)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(minHeight: 24)
                .padding(.top, 16)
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
        case .notVisible:
            state(
                "dot.radiowaves.left.and.right", LumosTokens.Color.inkSubtle, "Visible Nearby is off",
                "Turn on Visible Nearby to scan a code.")
        case .met:
            state(
                "checkmark.circle.fill", LumosTokens.Color.live, "Connected",
                "You found each other. Look for them in Nearby.")
        case .notConfirmed:
            state(
                "exclamationmark.circle.fill", LumosTokens.Color.amber, "Not confirmed",
                "Their phone didn't confirm that code. Ask them for a fresh one, then try again.")
        }
    }

    private var hint: String {
        switch controller.view.hint {
        case .point: return "Fit the whole code inside the frame and hold steady."
        case .notLumos: return "That isn't a Lumos code. Ask them to tap \u{201C}Show my code\u{201D}."
        case .ranOut: return "That code has run out. Ask them for a fresh one."
        }
    }

    private var actionTitle: String? {
        switch controller.view.phase {
        case .cameraNeeded: return "Allow camera"
        case .cameraOff: return "Open Settings"
        case .met: return "Done"
        case .notConfirmed: return "Try again"
        default: return nil
        }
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

    /// The camera picture in its rounded square, the corner marks over it, and a veil while connecting.
    private func viewfinder(side: CGFloat) -> some View {
        ZStack {
            Color.black
            if let session = controller.session {
                CameraPreview(session: session)
            }
            CornerMarks()
                .stroke(Color.white, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                .accessibilityHidden(true)
            if controller.view.phase == .connecting {
                Color.black.opacity(0.4)
                VStack(spacing: 12) {
                    ProgressView().tint(.white)
                    Text("Connecting…").font(.callout).foregroundColor(.white)
                }
            }
        }
        .frame(width: side, height: side)
        .clipShape(RoundedRectangle(cornerRadius: LumosTokens.Radius.xl, style: .continuous))
        .padding(.top, 24)
    }

    /// The viewfinder's side in points: the width less the margins, at most 45% of the height.
    private func side(in size: CGSize) -> CGFloat {
        max(0, min(size.width - 2 * (24 + 16), size.height * 0.45))
    }
}

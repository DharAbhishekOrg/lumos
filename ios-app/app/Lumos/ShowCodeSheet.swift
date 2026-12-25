/// Lumos - ios-app/app / "Your code": the sheet that shows the meet-by-code QR.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
/// ADRs: ADR-019, ADR-020
/// Threading: main-actor
/// Notes: WP-06 S11c2, the twin of Android's ShowCodeSheet. It draws the
/// shell's ShowCodeModel views and holds no rules of its own. The code is
/// sized from the space the sheet actually gets (GeometryReader): the width
/// less the margins, and at most 45% of the height, so a small phone, an iPad
/// form sheet or a landscape phone all show the whole code with Done in reach.
/// It is drawn at a whole number of pixels per module, so every module is a
/// crisp square, in the Daylight paper and ink tokens whatever the theme, so
/// cameras always get dark-on-light. While a code is on screen the screen
/// goes to full brightness, the way boarding passes do, and is given back
/// when the sheet closes. The words never mention EIDs, tokens or radios.

import CoreImage
import LumosAppShell
import SwiftUI
import UIKit

/// Carries a non-Sendable callback across to the main queue, where it is only ever called.
private struct MainCallback<T>: @unchecked Sendable {
    let call: (T) -> Void
}

/// Publishes ShowCodeModel to SwiftUI and hears when the code was accepted.
@MainActor
final class ShowCodeController: ObservableObject, MeetByCodeListener {

    @Published private(set) var view = ShowCodeModel.View(phase: .making, payload: nil, secondsLeft: 0)

    private let meet: MeetByCode
    private var model: ShowCodeModel?
    private var timer: Timer?
    private var savedBrightness: CGFloat?

    init(meet: MeetByCode) {
        self.meet = meet
        model = ShowCodeModel(
            make: { done in
                let callback = MainCallback(call: done)
                meet.show(on: .main) { code in callback.call(code) }
            },
            stop: { meet.stopShowing() },
            clock: { Int64(Date().timeIntervalSince1970 * 1000) },
            render: { [weak self] next in self?.show(next) })
    }

    func opened() {
        meet.setListener(self, on: .main)
        model?.opened()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.model?.tick() }
        }
    }

    func closed() {
        timer?.invalidate()
        timer = nil
        meet.setListener(nil, on: .main)
        model?.closed()
        brightness(full: false)
    }

    private func show(_ next: ShowCodeModel.View) {
        view = next
        brightness(full: next.phase == .showing)
    }

    private var screen: UIScreen? {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.screen }.first
    }

    private func brightness(full: Bool) {
        guard let screen else { return }
        if full, savedBrightness == nil {
            savedBrightness = screen.brightness
            screen.brightness = 1
        } else if !full, let saved = savedBrightness {
            screen.brightness = saved
            savedBrightness = nil
        }
    }

    nonisolated func met(peerKey: String) {}
    nonisolated func notConfirmed() {}
    nonisolated func shownTo(peerKey: String) {
        Task { @MainActor [weak self] in self?.model?.shownTo() }
    }
}

/// The show-code sheet.
struct ShowCodeSheet: View {

    @StateObject private var controller: ShowCodeController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.displayScale) private var displayScale

    init(meet: MeetByCode) {
        _controller = StateObject(wrappedValue: ShowCodeController(meet: meet))
    }

    var body: some View {
        GeometryReader { space in
            ScrollView {
                VStack(spacing: 0) {
                    Text("Your code")
                        .font(.lumosTitle)
                        .foregroundColor(Color(LumosTokens.Color.ink))
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(
                        """
                        Can't find each other? Let the person you're with scan this. It works once and changes \
                        every few minutes.
                        """
                    )
                    .font(.body)
                    .foregroundColor(Color(LumosTokens.Color.inkMuted))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 8)
                    content(side: side(in: space.size))
                    Button("Done") { dismiss() }
                        .buttonStyle(LumosPrimaryButtonStyle())
                        .padding(.top, 24)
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
        case .making, .showing:
            card(side: side)
            Text(status)
                .font(.callout.monospacedDigit())
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .frame(minHeight: 24)
                .padding(.top, 16)
        case .used:
            VStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 44, weight: .semibold))
                    .foregroundColor(Color(LumosTokens.Color.live))
                    .accessibilityHidden(true)
                Text("Connected").font(.title2.weight(.semibold)).foregroundColor(Color(LumosTokens.Color.ink))
                Text("Their phone found yours. Look for them in Nearby.")
                    .font(.body)
                    .foregroundColor(Color(LumosTokens.Color.inkMuted))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.top, 24)
        case .notVisible:
            Text("Turn on Visible Nearby to show your code.")
                .font(.callout)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .multilineTextAlignment(.center)
                .padding(.top, 24)
        }
    }

    private var status: String {
        controller.view.phase == .making ? "Making your code…" : "New code in \(controller.view.countdown)"
    }

    /// The paper card: Daylight paper and ink in both themes, the extra-large corner, a soft lift.
    private func card(side: CGFloat) -> some View {
        ZStack {
            if let payload = controller.view.payload, let image = qrImage(payload, side: side) {
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: side, height: side)
                    .accessibilityLabel(Text("Your code. Hold it up for the other person's camera."))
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

    /// The code's side in points: the width less the margins, at most 45% of the height.
    private func side(in size: CGSize) -> CGFloat {
        max(0, min(size.width - 2 * (24 + 16), size.height * 0.45))
    }

    /// The modules at a whole number of pixels each, in Daylight ink on Daylight paper.
    private func qrImage(_ payload: Data, side: CGFloat) -> UIImage? {
        guard let code = QrImage.draw(payload), code.extent.width > 0,
            let colored = CIFilter(
                name: "CIFalseColor",
                parameters: [
                    kCIInputImageKey: code,
                    "inputColor0": CIColor(color: UIColor(rgba: LumosTokens.Color.ink.daylight)),
                    "inputColor1": CIColor(color: UIColor(rgba: LumosTokens.Color.canvas.daylight))
                ])?.outputImage
        else { return nil }
        let factor = max(1, floor(side * displayScale / code.extent.width))
        let scaled = colored.samplingNearest().transformed(by: CGAffineTransform(scaleX: factor, y: factor))
        guard let image = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: image, scale: displayScale, orientation: .up)
    }
}

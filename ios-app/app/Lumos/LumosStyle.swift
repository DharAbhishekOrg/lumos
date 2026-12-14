/// Lumos - ios-app/app / The Lumos tokens (Champagne) as SwiftUI colours and button styles.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-UX-001, TRS-UX-002, SRS-UX-003
/// ADRs: -
/// Threading: main-actor
/// Notes: Premium pass (2026-12-09). The token values come from the
/// generated LumosTokens (tools/tokensgen), so both phones draw the same
/// colours. One primary action per screen: a tall pill in the saturated
/// accent-fill (champagne) with a near-black label (11:1, token gate). Secondary actions are
/// quiet outlined pills in ink, so the primary action always leads.

import CoreText
import LumosAppShell
import SwiftUI
import UIKit

extension Color {

    /// A token colour that follows the theme: Daylight in light mode, Midnight otherwise.
    init(_ token: LumosTokens.ThemedColor) {
        self.init(
            uiColor: UIColor { traits in
                UIColor(rgba: traits.userInterfaceStyle == .light ? token.daylight : token.midnight)
            })
    }
}

extension UIColor {

    /// A colour from a 0xRRGGBBAA token value.
    convenience init(rgba: UInt32) {
        self.init(
            red: CGFloat((rgba >> 24) & 0xFF) / 255,
            green: CGFloat((rgba >> 16) & 0xFF) / 255,
            blue: CGFloat((rgba >> 8) & 0xFF) / 255,
            alpha: CGFloat(rgba & 0xFF) / 255)
    }
}

/// The one primary action on a screen.
struct LumosPrimaryButtonStyle: ButtonStyle {

    /// False for a button that sits in a row beside another; true fills the width.
    var fullWidth = true
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundColor(
                isEnabled ? Color(LumosTokens.Color.onAccentFill) : Color(LumosTokens.Color.ink).opacity(0.38)
            )
            .multilineTextAlignment(.center)
            .padding(.horizontal, 22)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: fullWidth ? 56 : 44)
            .background(
                Capsule().fill(
                    isEnabled ? Color(LumosTokens.Color.accentFill) : Color(LumosTokens.Color.ink).opacity(0.12))
            )
            .contentShape(Capsule())
            .scaleEffect(configuration.isPressed ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.9 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.8), value: configuration.isPressed)
    }
}

/// A secondary action: an outlined pill in ink.
struct LumosSecondaryButtonStyle: ButtonStyle {

    /// False for a button that sits in a row beside another; true fills the width.
    var fullWidth = true
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundColor(Color(LumosTokens.Color.ink).opacity(isEnabled ? 1 : 0.38))
            .multilineTextAlignment(.center)
            .padding(.horizontal, 22)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: fullWidth ? 52 : 44)
            .overlay(Capsule().strokeBorder(Color(LumosTokens.Color.outline), lineWidth: 1))
            .contentShape(Capsule())
            .opacity(configuration.isPressed ? 0.6 : 1)
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

/// The one text field (design v2, 2026-12-10). The label sits above the field and never moves; the
/// field is 52 pt tall with a 16 pt continuous corner, a 1 pt outline at rest (the outline token, 3:1
/// against the field) and a 2 pt accent ring with a soft glow while focused. A clear button shows while
/// there is text, the counter and helper sit under it in ink-subtle, and an error replaces the helper
/// in danger with an icon, so the state is never colour alone.
struct LumosTextField: View {

    let label: String
    @Binding var text: String
    var placeholder = ""
    var helper: String?
    var error: String?
    var limit: Int?
    @FocusState private var focused: Bool
    @Environment(\.isEnabled) private var isEnabled

    private var ring: Color {
        if error != nil { return Color(LumosTokens.Color.danger) }
        if focused { return Color(LumosTokens.Color.accent) }
        return Color(LumosTokens.Color.outline).opacity(isEnabled ? 1 : 0.38)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(label)
                .font(.footnote.weight(.medium))
                .foregroundColor(focused ? Color(LumosTokens.Color.accent) : Color(LumosTokens.Color.inkMuted))
                .accessibilityHidden(true)
            HStack(spacing: 10) {
                TextField(placeholder, text: $text)
                    .focused($focused)
                    .font(.body)
                    .foregroundColor(Color(LumosTokens.Color.ink))
                    .accessibilityLabel(Text(label))
                    .accessibilityHint(Text(error ?? helper ?? ""))
                if focused && !text.isEmpty {
                    Button {
                        text = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill").foregroundColor(Color(LumosTokens.Color.inkSubtle))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Clear"))
                }
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 52)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(LumosTokens.Color.surfaceRaised))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(ring, lineWidth: focused || error != nil ? 2 : 1)
            )
            .background(
                RoundedRectangle(cornerRadius: 19, style: .continuous)
                    .stroke(Color(LumosTokens.Color.accent).opacity(focused && error == nil ? 0.18 : 0), lineWidth: 4)
                    .padding(-2)
            )
            .contentShape(Rectangle())
            .onTapGesture { focused = true }
            .animation(.easeOut(duration: 0.15), value: focused)
            footer
        }
    }

    @ViewBuilder private var footer: some View {
        if error != nil || helper != nil || limit != nil {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                if let error {
                    Label(error, systemImage: "exclamationmark.circle")
                        .foregroundColor(Color(LumosTokens.Color.danger))
                } else if let helper {
                    Text(helper).foregroundColor(Color(LumosTokens.Color.inkSubtle))
                }
                Spacer(minLength: 0)
                if let limit {
                    Text("\(text.count)/\(limit)")
                        .monospacedDigit()
                        .foregroundColor(Color(LumosTokens.Color.inkSubtle))
                        .accessibilityLabel(Text("\(text.count) of \(limit) characters"))
                }
            }
            .font(.footnote)
        }
    }
}

/// The display face: Fraunces (SIL OFL 1.1, owner-approved 2026-12-11 in CR-016), bundled unmodified as
/// one variable font and registered through UIAppFonts. Its default instance is "9pt Black", so every use
/// names its optical size and weight. If the font ever fails to register, the system serif stands in, so
/// a heading is never missing. Body text stays the platform face, which scales natively.
enum LumosDisplayFont {

    /// The variable font's PostScript name (its default instance).
    static let postScriptName = "Fraunces-9ptBlack"

    private static let opticalSizeAxis: UInt32 = 0x6F70_737A  // 'opsz'
    private static let weightAxis: UInt32 = 0x7767_6874  // 'wght'

    /// A Fraunces instance at `size` points, scaled for Dynamic Type like `textStyle`.
    static func uiFont(
        size: CGFloat, opticalSize: Double, weight: Double = 500, textStyle: UIFont.TextStyle
    ) -> UIFont {
        let variation: [NSNumber: NSNumber] = [
            NSNumber(value: opticalSizeAxis): NSNumber(value: opticalSize), NSNumber(value: weightAxis): NSNumber(value: weight)
        ]
        let descriptor = UIFontDescriptor(fontAttributes: [
            .name: postScriptName,
            UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): variation
        ])
        var font = UIFont(descriptor: descriptor, size: size)
        if !font.familyName.hasPrefix("Fraunces") {
            let serif = UIFont.systemFont(ofSize: size, weight: .semibold).fontDescriptor.withDesign(.serif)
            font = serif.map { UIFont(descriptor: $0, size: size) } ?? UIFont.systemFont(ofSize: size, weight: .bold)
        }
        return UIFontMetrics(forTextStyle: textStyle).scaledFont(for: font)
    }

    /// Screen titles (the token display size, 34 pt), for large navigation titles and onboarding headings.
    static var largeTitle: UIFont { uiFont(size: 34, opticalSize: 72, textStyle: .largeTitle) }

    /// Moments and document titles (28 pt).
    static var title: UIFont { uiFont(size: 28, opticalSize: 48, textStyle: .title1) }

    /// Large navigation titles in Fraunces, in the theme's ink, for every screen in the app.
    @MainActor static func applyToNavigationBars() {
        let ink = UIColor { traits in
            UIColor(rgba: traits.userInterfaceStyle == .light ? LumosTokens.Color.ink.daylight : LumosTokens.Color.ink.midnight)
        }
        UINavigationBar.appearance().largeTitleTextAttributes = [.font: largeTitle, .foregroundColor: ink]
    }
}

extension Font {

    /// The display face at the screen-title size.
    static var lumosLargeTitle: Font { Font(LumosDisplayFont.largeTitle as CTFont) }

    /// The display face at the moment/title size.
    static var lumosTitle: Font { Font(LumosDisplayFont.title as CTFont) }
}

extension View {

    /// A list or form on the Champagne canvas instead of the system's grouped black (iOS 16 and later,
    /// where SwiftUI lets the scroll background be replaced). Rows keep their own background until the
    /// screens are rebuilt from the Design v2 components.
    @ViewBuilder func lumosCanvasBackground() -> some View {
        if #available(iOS 16.0, *) {
            self.scrollContentBackground(.hidden)
                .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
        } else {
            self
        }
    }
}

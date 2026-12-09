/// Lumos - ios-app/app / The Midnight Aurora tokens as SwiftUI colours and button styles.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-UX-001, TRS-UX-002, SRS-UX-003
/// ADRs: -
/// Threading: main-actor
/// Notes: Premium pass (2026-12-09). The token values come from the
/// generated LumosTokens (tools/tokensgen), so both phones draw the same
/// colours. One primary action per screen: a tall pill in the saturated
/// violet-fill with a white label (5.1:1, token gate). Secondary actions are
/// quiet outlined pills in ink, so the primary action always leads.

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
                isEnabled ? Color(LumosTokens.Color.onVioletFill) : Color(LumosTokens.Color.ink).opacity(0.38)
            )
            .multilineTextAlignment(.center)
            .padding(.horizontal, 22)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: fullWidth ? 56 : 44)
            .background(
                Capsule().fill(
                    isEnabled ? Color(LumosTokens.Color.violetFill) : Color(LumosTokens.Color.ink).opacity(0.12))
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

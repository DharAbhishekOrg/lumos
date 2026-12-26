/// Lumos - ios-app/app / The safety-number sheet: the number two matched people compare.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-IDN-005, SRS-MAT-008, SRS-NFR-A11Y-003, TRS-UX-005
/// ADRs: ADR-005, ADR-009
/// Threading: main-actor
/// Notes: WP-06 S11d1, the twin of Android's SafetyNumberSheet. It draws the
/// shell's SafetyNumberText and holds no rules of its own. One card holds the
/// whole number: the six emoji large on top, then the sixty digits in four
/// rows of three groups in tabular figures, so every column lines up. Each row
/// is one line that scales down only when it would not fit, so it is whole on
/// any phone at any text size. The card is one accessibility element that
/// reads the number in order. The words never say "key" or "fingerprint".

import LumosAppShell
import SwiftUI

/// The safety-number sheet.
struct SafetyNumberSheet: View {

    let number: SafetyNumberText
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                Text("Safety number")
                    .font(.lumosTitle)
                    .foregroundColor(Color(LumosTokens.Color.ink))
                    .multilineTextAlignment(.center)
                Text(
                    "Compare these with the safety number on your match's phone. "
                        + "If they match, your chat is with them and nobody in between."
                )
                .font(.body)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 8)
                card.padding(.top, 24)
                Text("It changes only if one of you sets up Lumos again, for example on a new phone.")
                    .font(.footnote)
                    .foregroundColor(Color(LumosTokens.Color.inkSubtle))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16)
                Button("Done") { dismiss() }
                    .buttonStyle(LumosPrimaryButtonStyle())
                    .padding(.top, 24)
            }
            .padding(.horizontal, 24)
            .padding(.top, 32)
            .padding(.bottom, 24)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
    }

    /// The raised card: the emoji, a hairline, then four rows of digits.
    private var card: some View {
        VStack(spacing: 0) {
            Text(number.emoji)
                .font(.system(size: 32))
                .lineLimit(1)
                .minimumScaleFactor(0.5)
            Rectangle()
                .fill(Color(LumosTokens.Color.divider))
                .frame(height: 1)
                .padding(.vertical, 16)
            VStack(spacing: 8) {
                ForEach(Array(number.rows.enumerated()), id: \.offset) { _, row in
                    HStack(spacing: 0) {
                        ForEach(row, id: \.self) { group in
                            Text(group)
                                .font(.title3.monospacedDigit())
                                .tracking(1.2)
                                .foregroundColor(Color(LumosTokens.Color.ink))
                                .lineLimit(1)
                                .minimumScaleFactor(0.5)
                                .frame(maxWidth: .infinity)
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 24)
        .background(
            RoundedRectangle(cornerRadius: LumosTokens.Radius.xl, style: .continuous)
                .fill(Color(LumosTokens.Color.surfaceRaised))
        )
        .overlay(
            RoundedRectangle(cornerRadius: LumosTokens.Radius.xl, style: .continuous)
                .stroke(Color(LumosTokens.Color.divider), lineWidth: 1)
        )
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(number.spoken("Safety number")))
    }
}

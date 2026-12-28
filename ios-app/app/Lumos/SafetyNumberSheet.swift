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
/// WP-06 S11d2b adds "Verified" once a scanned code matched, and "Scan their
/// code" / "Show my code", which open SafetyCodeSheet over this sheet.

import LumosAppShell
import SwiftUI

/// The safety-number sheet.
struct SafetyNumberSheet: View {

    let number: SafetyNumberText
    /// Whether the chat is Verified (WP-06 S11d2b).
    var verified = false
    /// The chat's lane, to show and scan safety codes; nil leaves the actions out.
    var feed: ConversationFeed?
    /// Called once a scanned code matched.
    var onVerified: @MainActor () -> Void = {}
    @Environment(\.dismiss) private var dismiss
    @State private var codes: SafetyCodeModel.Tab?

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
                if verified {
                    Label("Verified", systemImage: "checkmark.shield.fill")
                        .font(.callout.weight(.semibold))
                        .foregroundColor(Color(LumosTokens.Color.live))
                        .padding(.top, 16)
                }
                card.padding(.top, 24)
                Text("It changes only if one of you sets up Lumos again, for example on a new phone.")
                    .font(.footnote)
                    .foregroundColor(Color(LumosTokens.Color.inkSubtle))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16)
                if feed != nil {
                    // Stacked, full width: whole at any text size on any phone.
                    Button {
                        codes = .scan
                    } label: {
                        Label("Scan their code", systemImage: "qrcode.viewfinder")
                    }
                    .buttonStyle(LumosPrimaryButtonStyle())
                    .padding(.top, 24)
                    Button {
                        codes = .show
                    } label: {
                        Label("Show my code", systemImage: "qrcode")
                            .font(.body.weight(.semibold))
                            .frame(maxWidth: .infinity, minHeight: 48)
                    }
                    .foregroundColor(Color(LumosTokens.Color.accent))
                    .overlay(
                        RoundedRectangle(cornerRadius: LumosTokens.Radius.md, style: .continuous)
                            .stroke(Color(LumosTokens.Color.accent), lineWidth: 1)
                    )
                    .padding(.top, 8)
                }
                Button("Done") { dismiss() }
                    .font(.body.weight(.semibold))
                    .foregroundColor(Color(LumosTokens.Color.accent))
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .padding(.top, 8)
            }
            .padding(.horizontal, 24)
            .padding(.top, 32)
            .padding(.bottom, 24)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
        .sheet(isPresented: Binding(get: { codes != nil }, set: { if !$0 { codes = nil } })) {
            if let feed, let tab = codes { SafetyCodeSheet(feed: feed, first: tab, onVerified: onVerified) }
        }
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

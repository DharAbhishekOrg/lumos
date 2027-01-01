/// Lumos - ios-app/app / The onboarding screens: age, documents, identity.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-001, SRS-ONB-002, SRS-ONB-006, SRS-ONB-008, TRS-IOS-010
/// ADRs: ADR-008
/// Threading: main-actor
/// Notes: The words are the Android strings, so both apps say the same thing.
/// Text uses the system text styles so it follows Dynamic Type, and each
/// screen scrolls so the largest sizes still reach the button (TRS-IOS-010).
///
/// The age gate starts on today's date, which does not pass, and Continue
/// stays off until a date has been chosen: the default is never an answer
/// somebody can tap through without reading the question.

import LumosAppShell
import SwiftUI
import UIKit

/// The step the onboarding machine is on.
struct OnboardingFlow: View {

    @ObservedObject var model: AppModel
    let state: OnboardingState

    var body: some View {
        NavigationView {
            switch state {
            case .ageGate:
                AgeGateScreen(model: model)
            case .blockedUnderAge:
                BlockedScreen()
            case .legalConsent:
                ConsentScreen(model: model)
            case .identityCreation, .complete:
                IdentityScreen(model: model)
            }
        }
        .navigationViewStyle(.stack)
        // The Champagne canvas behind every onboarding step (screens that scroll set it themselves).
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
    }
}

/// A screen's title, marked as a heading for VoiceOver.
private struct Heading: View {
    let text: LocalizedStringKey
    var body: some View {
        Text(text)
            .font(.lumosLargeTitle)
            .accessibilityAddTraits(.isHeader)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A scrolling column with the action pinned under it.
private struct StepLayout<Content: View, Action: View>: View {
    @ViewBuilder let content: Content
    @ViewBuilder let action: Action
    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) { content }
                    .padding()
            }
            action
                .padding()
        }
        // The canvas on the step itself: the NavigationView paints over anything behind it.
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
    }
}

/// SRS-ONB-001: adults only.
struct AgeGateScreen: View {

    @ObservedObject var model: AppModel
    @State private var dateOfBirth = Date()
    @State private var chosen = false

    var body: some View {
        StepLayout {
            Heading(text: "How old are you?")
            Text(
                """
                Lumos is for adults only. Enter your date of birth so we can check. We do not keep it — we \
                check it and throw it away, and all that stays on your phone is that you passed.
                """
            )
            .font(.body)
            // The wheel's own label was squeezed into three lines beside it
            // ("Date / of / birth"); it sits above the wheel instead.
            Text("Date of birth").font(.subheadline.weight(.semibold)).padding(.top, 8)
            DatePicker("Date of birth", selection: $dateOfBirth, in: ...Date(), displayedComponents: .date)
                .datePickerStyle(.wheel)
                .labelsHidden()
                .frame(maxWidth: .infinity)
                .onChange(of: dateOfBirth) { _ in chosen = true }
        } action: {
            Button {
                model.declareAge(dateOfBirth: dateOfBirth)
            } label: {
                Text("Continue").frame(maxWidth: .infinity)
            }
            .buttonStyle(LumosPrimaryButtonStyle())
            .disabled(!chosen)
        }
        .navigationBarHidden(true)
    }
}

/// Where someone under 18 stops. There is no way forward from here.
struct BlockedScreen: View {
    var body: some View {
        StepLayout {
            Heading(text: "You need to be 18 to use Lumos")
            Text(
                """
                That is the rule everywhere Lumos works, and there is no way around it. Come back on your \
                eighteenth birthday.
                """
            )
            .font(.body)
        } action: {
            EmptyView()
        }
        .navigationBarHidden(true)
    }
}

/// SRS-ONB-002: the four documents, each readable in full, then acceptance.
struct ConsentScreen: View {

    @ObservedObject var model: AppModel

    var body: some View {
        StepLayout {
            Heading(text: "Before you start")
            Text("Please read these. They are short, and they are written to be read rather than skipped.")
                .font(.body)
            VStack(spacing: 0) {
                ForEach(LegalDocument.allCases, id: \.self) { document in
                    NavigationLink(
                        destination: DocumentScreen(
                            title: Self.title(of: document),
                            text: model.text(of: document))
                    ) {
                        HStack {
                            Text(Self.title(of: document)).font(.body.weight(.semibold))
                            Spacer()
                            Image(systemName: "chevron.right")
                                .foregroundColor(.secondary)
                                .accessibilityHidden(true)
                        }
                        .padding(.vertical, 16)
                        .padding(.horizontal, 16)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    if document != LegalDocument.allCases.last {
                        Divider().padding(.leading, 16)
                    }
                }
            }
            .background(Color(LumosTokens.Color.surfaceRaised))
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.top, 8)
        } action: {
            Button {
                model.acceptDocuments()
            } label: {
                Text("I have read these and I accept them").frame(maxWidth: .infinity)
            }
            .buttonStyle(LumosPrimaryButtonStyle())
        }
        .navigationBarHidden(true)
    }

    /// The name each document goes by on screen.
    static func title(of document: LegalDocument) -> LocalizedStringKey {
        switch document {
        case .termsOfUse: return "Terms of Use"
        case .privacyNotice: return "Privacy Notice"
        case .communityRules: return "Community Rules"
        case .localRadioDisclosure: return "How Lumos uses your phone's radio"
        }
    }
}

/// One document, in full, laid out like an article (LegalText): a large
/// title, the version small under it, headings with room above, body text at
/// a comfortable line height, accent-coloured bullets with a hanging indent. The text
/// is the shipped file's, unchanged.
struct DocumentScreen: View {
    let title: LocalizedStringKey
    let text: String

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(LegalText.parse(text).enumerated()), id: \.offset) { _, block in
                    Self.view(of: block)
                }
            }
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 24)
            .padding(.bottom, 48)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            // A long title ("How Lumos uses your phone's radio") shrinks a little to
            // fit the bar instead of being cut off; the page repeats it in full.
            ToolbarItem(placement: .principal) {
                Text(title).font(.headline).lineLimit(1).minimumScaleFactor(0.7)
                    .accessibilityAddTraits(.isHeader)
            }
        }
    }

    private static func styled(_ block: LegalText.Block) -> Text {
        block.runs.reduce(Text(verbatim: "")) { sum, run in
            sum + (run.bold ? Text(verbatim: run.text).bold().foregroundColor(.primary) : Text(verbatim: run.text))
        }
    }

    @ViewBuilder
    private static func view(of block: LegalText.Block) -> some View {
        switch block.kind {
        case .title:
            styled(block).font(.lumosTitle).foregroundColor(.primary)
                .accessibilityAddTraits(.isHeader)
                .padding(.top, 8)
        case .version:
            styled(block).font(.footnote).foregroundColor(.secondary)
                .padding(.top, 6).padding(.bottom, 16)
        case .heading:
            styled(block).font(.title3.bold()).foregroundColor(.primary)
                .accessibilityAddTraits(.isHeader)
                .padding(.top, 28).padding(.bottom, 10)
        case .bullet:
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Circle().fill(Color.accentColor).frame(width: 6, height: 6)
                    .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 1 }
                    .accessibilityHidden(true)
                styled(block).font(.body).foregroundColor(.secondary).lineSpacing(4)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.leading, 4).padding(.bottom, 10)
        case .paragraph:
            styled(block).font(.body).foregroundColor(.secondary).lineSpacing(4)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.bottom, 16)
        }
    }
}

/// SRS-ONB-006: a local identity, with no sign-up of any kind.
struct IdentityScreen: View {

    @ObservedObject var model: AppModel

    var body: some View {
        StepLayout {
            Heading(text: "Setting up your phone")
            Text("Lumos is making your account. It happens on this phone and takes a moment.")
                .font(.body)
            Text(
                """
                There is no sign-up. Lumos never asks for your phone number, your email address or a login \
                from anywhere else, and nothing about you is sent to us.
                """
            )
            .font(.body)
            Text("This works with no internet connection.")
                .font(.callout)
                .foregroundColor(.secondary)
        } action: {
            ProgressView()
                .accessibilityLabel(Text("Setting up"))
        }
        .navigationBarHidden(true)
        .onAppear { model.createIdentity() }
    }
}

/// A failure, with a short code naming the stage that failed (``BootFailure``):
/// two characters the person can read out, never a message or anything of theirs.
struct FailureScreen: View {
    let code: String
    /// Set when the failure is a set-up that can simply be tried again (J1d).
    var retry: (() -> Void)?

    var body: some View {
        StepLayout {
            Heading(text: "Something went wrong")
            if code.hasPrefix(BootFailure.storage.code) {
                Text("Your iPhone is almost full. Free up some space, then close Lumos and open it again.")
                    .font(.body)
            } else if retry != nil {
                Text("Lumos could not finish setting up on this phone. Nothing was sent anywhere. Try again.")
                    .font(.body)
            } else {
                Text("Lumos could not finish setting up on this phone. Close the app and open it again.")
                    .font(.body)
            }
            Text("Code: \(code)")
                .font(.footnote.monospaced())
                .foregroundColor(.secondary)
                .textSelection(.enabled)
        } action: {
            if let retry {
                Button("Try again", action: retry)
                    .buttonStyle(LumosPrimaryButtonStyle())
            } else {
                EmptyView()
            }
        }
    }
}

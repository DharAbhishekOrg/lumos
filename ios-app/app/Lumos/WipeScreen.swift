/// Lumos - ios-app/app / The emergency wipe screen: what is lost, then typed words, then erase.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-SAF-009, SRS-SAF-010
/// ADRs: ADR-003
/// Threading: main actor
/// Notes: The iPhone twin of Android's WipeActivity. Every consequence is on
/// screen before the button can do anything (SRS-SAF-009): what goes, that it
/// cannot be undone, that keys go first, and the honest platform limit.
/// Opening the screen issues the challenge; the button acts only when the
/// typed words match inside the window, and a miss issues a fresh one. The
/// shell's AppWipe does the erasing on the lanes (tested on every CI run),
/// behind whatever they still had queued, while the screen says so;
/// afterwards the app returns to the start of onboarding.

import LumosAppShell
import SwiftUI

/// Emergency wipe.
struct WipeScreen: View {
    /// Runs the wipe on the lanes and answers true when every key was destroyed.
    let erase: @MainActor (DeliberateConfirmation.Confirmation, @escaping @MainActor (Bool) -> Void) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var typed = ""
    @State private var challenge: DeliberateConfirmation.Challenge?
    @State private var note: String?
    @State private var running = false

    private static let phrase = "erase everything"

    init(erase: @escaping @MainActor (DeliberateConfirmation.Confirmation, @escaping @MainActor (Bool) -> Void) -> Void) {
        self.erase = erase
    }

    var body: some View {
        NavigationView {
            Form {
                Section {
                    Text(
                        "This erases everything Lumos holds on this phone. That is your profile, your photos, "
                            + "your matches and your messages. It also erases messages still waiting to send, your "
                            + "block list, your settings and your account keys.")
                    Text(
                        "This cannot be undone, there is no confirmation email, and there is nothing to restore "
                            + "from unless you already saved a recovery file."
                    )
                    .bold()
                    .foregroundColor(.red)
                    Text(
                        "Your keys are destroyed first. If the wipe is interrupted, whatever is left behind is "
                            + "unreadable."
                    )
                    .foregroundColor(.secondary)
                    Text(
                        "Small traces may sit in unused parts of your phone's storage until it reuses them. They "
                            + "are locked and the key is already gone, so they cannot be read."
                    )
                    .foregroundColor(.secondary)
                }
                Section {
                    LumosTextField(label: "Type the words: \(Self.phrase)", text: $typed)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                        .disabled(running)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
                    if let note {
                        Text(note)
                    }
                }
                Section {
                    Button("Erase everything now", role: .destructive) { confirmAndErase() }
                        .disabled(running)
                        .frame(minHeight: 44)
                }
            }
            .lumosCanvasBackground()
            .navigationTitle("Emergency wipe")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Keep everything") { dismiss() }.disabled(running)
                }
            }
            .onAppear { challenge = issue() }
        }
    }

    private func issue() -> DeliberateConfirmation.Challenge? {
        try? DeliberateConfirmation.issue(
            action: .emergencyWipe, requiredPhrase: Self.phrase,
            nowUtcMillis: Self.now())
    }

    private static func now() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    private func confirmAndErase() {
        guard !running else { return }
        guard let challenge,
            let confirmation = try? challenge.confirm(typed: typed, nowUtcMillis: Self.now())
        else {
            self.challenge = issue()
            note = "Those words don't match, or it took too long. Type them again to erase."
            return
        }
        running = true
        note = "Erasing…"
        erase(confirmation) { erased in
            guard !erased else { return }
            running = false
            self.challenge = issue()
            note =
                "Your keys could not all be destroyed. What could be deleted is gone. Restart your phone "
                + "and try again."
        }
    }
}

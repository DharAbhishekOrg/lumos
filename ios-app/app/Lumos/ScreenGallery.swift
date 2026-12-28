/// Lumos - ios-app/app / A debug-only gallery of a chat's safety screens, for the screens workflow's tour.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-UX-005
/// ADRs: ADR-005
/// Threading: main-actor (the scripted source runs on the chat lane)
/// Notes: WP-06 S11d2b. Compiled only into debug builds (Staging), and shown
/// only when the app is launched with -lumosGallery, which only the screen
/// tour passes. It opens the real conversation screen over a scripted chat
/// with "Aanya" (no store, no network, no real person), so the tour can
/// photograph the shield menu, the safety number and the safety-code sheet as
/// people will see them. The App Store build never contains it.

#if DEBUG
    import Foundation
    import LumosAppShell
    import LumosProtocol
    import SwiftUI

    /// The launch argument that opens the gallery.
    enum ScreenGallery {
        static let argument = "-lumosGallery"

        /// True when this debug build was launched for the tour's gallery.
        static var requested: Bool { ProcessInfo.processInfo.arguments.contains(argument) }
    }

    /// Aanya's chat, scripted: a fixed safety number and code.
    final class GallerySource: ConversationSource, @unchecked Sendable {
        private let code = Data((0..<42).map { UInt8(truncatingIfNeeded: $0 * 11 + 3) })
        private var isVerified = false

        func entryAllowed(_ matchID: Data) -> Bool { true }
        func messages(_ matchID: Data) -> [ChatRecords.Message] { [] }
        func send(_ matchID: Data, _ event: RemoteText.TextEvent) -> ConversationPresenter.SendResult { .sent }
        func deleteForMe(_ messageID: Data) -> Bool { true }
        func markRead(_ matchID: Data) {}
        func end(_ matchID: Data, how: ConversationSafety.Ending) -> Bool { true }
        func reach(_ matchID: Data) -> ConversationReach { .remote }
        func online() -> Bool { true }

        func safetyNumber(_ matchID: Data) -> SafetyNumber? {
            SafetyNumber.derive(Data(repeating: 0x2A, count: 32), Data(repeating: 0xC3, count: 32))
        }

        func showSafetyCode(_ matchID: Data) -> SafetyCodes.Shown? {
            SafetyCodes.Shown(payload: code, expiresAtMillis: Int64(Date().timeIntervalSince1970 * 1000) + 161_000)
        }

        func scanSafetyCode(_ matchID: Data, payload: Data) -> SafetyCodes.Outcome {
            isVerified = isVerified || payload == code
            return payload == code ? .match : .mismatch
        }

        func verified(_ matchID: Data) -> Bool { isVerified }
    }

    /// The gallery: the real conversation screen over the scripted chat.
    struct ScreenGalleryView: View {
        private let lane = ChatLane()

        var body: some View {
            NavigationView {
                ConversationScreen(makeModel: {
                    ConversationModel(
                        feed: ConversationFeed(
                            presenter: ConversationPresenter(source: GallerySource(), matchID: Data(count: 16)),
                            lane: lane, zone: .current, locale: .current))
                })
            }
            .navigationViewStyle(.stack)
        }
    }
#endif

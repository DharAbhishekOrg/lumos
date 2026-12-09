/// Lumos - ios-app/app / Interest requests on the Nearby tab, and the match moment.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-008, SRS-NBY-009
/// ADRs: ADR-016
/// Threading: main actor
/// Notes: The iPhone twin of Android's ConsentViews, in the same words. A
/// waiting request shows the asker's preview exactly as they chose to show
/// it (the shell's ConsentDesk.previewLines, tested on Linux). Interested
/// answers yes; Not now sends nothing. The match moment is one alert with the
/// token both phones show (SRS-MAT-008).

import LumosAppShell
import SwiftUI

/// Requests waiting for an answer.
struct IncomingRequests: View {
    let incoming: [ConsentDesk.Incoming]
    let answer: (String, Bool) -> Void

    var body: some View {
        ForEach(incoming, id: \.peerKey) { request in
            VStack(alignment: .leading, spacing: 6) {
                Text("Someone nearby is interested").font(.headline)
                Text(ConsentDesk.previewLines(request.fields).joined(separator: "\n"))
                Text("Not now tells them nothing.").font(.footnote).foregroundColor(.secondary)
                HStack {
                    Spacer()
                    Button("Not now") { answer(request.peerKey, false) }
                        .buttonStyle(LumosSecondaryButtonStyle(fullWidth: false))
                    Button("Interested") { answer(request.peerKey, true) }
                        .buttonStyle(LumosPrimaryButtonStyle(fullWidth: false))
                }
                .frame(minHeight: 44)
            }
            .padding(.vertical, 4)
        }
    }
}

/// What a sent request's line says, in Android's words.
enum SentLine {
    static func text(_ sent: ConsentDesk.Sent) -> String {
        switch sent {
        case .sending: return "Sending your request…"
        case .delivered: return "Request sent. If they are interested too, you will both know."
        case .unreachable: return "Couldn't reach them. They may have left."
        case .limited: return "You have sent a lot of requests. Try again in a while."
        }
    }
}

/// The match moment's words.
enum MatchMomentText {
    static func body(_ moment: ConsentDesk.Moment) -> String {
        let name = moment.name.isEmpty ? "this person" : moment.name
        return "You and \(name) both said yes. Before you meet, check you both see \(moment.tokenEmoji) on "
            + "\(moment.tokenColor)."
    }
}

/// Lumos - ios-app/app / One conversation: bubbles, replies, reactions, deletes, and the safety menu.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-RMT-003, SRS-RMT-005, SRS-RMT-010, SRS-RMT-011, SRS-SAF-001, SRS-UX-011, TRS-IOS-010, SRS-TRN-008, SRS-IDN-005
/// ADRs: ADR-005
/// Threading: main-actor
/// Notes: The SwiftUI half of the Android ConversationActivity. Every rule
/// lives in the shell's ConversationPresenter and ConversationRows, tested on
/// Linux and macOS; this file only draws them. Words are the Android strings.
///
/// A long press offers what the presenter allows: reply, a fixed set of
/// reactions, copy, delete for me, delete for everyone (after a
/// confirmation). The shield menu offers the safety number first (WP-06
/// S11d1, SafetyNumberSheet), then Unmatch and Block, each confirmed
/// with the same plain words as Android - the other person is not told, and
/// it cannot be undone - and the screen closes after. A reply's quote is
/// drawn from this phone's copy; only the answered message's id is sent
/// (CR-009). The conversation is marked read while it is on screen.

import Combine
import LumosAppShell
import SwiftUI
import UIKit

/// The conversation screen's state. Every read, seal and write runs on the
/// chat lane (ConversationFeed, quality slice Q2); this model only shows the
/// snapshot that comes back.
@MainActor
final class ConversationModel: ObservableObject {

    @Published private(set) var rows: [ConversationRows.Row] = []
    @Published var draft = ""
    @Published var replyingTo: ConversationRows.Bubble?
    @Published private(set) var notice: LocalizedStringKey?
    @Published private(set) var closed = false
    /// How a message reaches them now, in words (SRS-UX-002).
    @Published private(set) var reachLine = ""
    /// The offline line, or nil while online (SRS-TRN-008).
    @Published private(set) var offlineLine: String?
    /// True while a send is on the lane, so a second tap cannot send twice.
    @Published private(set) var sending = false

    private let feed: ConversationFeed

    init(feed: ConversationFeed) {
        self.feed = feed
    }

    /// Re-reads the conversation, and marks what is now on screen read.
    func refresh() {
        feed.refresh { [weak self] snapshot in self?.show(snapshot) }
    }

    private func show(_ snapshot: ConversationFeed.Snapshot) {
        guard snapshot.open else {
            closed = true
            return
        }
        // Only what changed: this runs every three seconds (2027-01-01).
        if rows != snapshot.rows { rows = snapshot.rows }
        if reachLine != snapshot.reachLine { reachLine = snapshot.reachLine }
        if offlineLine != snapshot.offlineLine { offlineLine = snapshot.offlineLine }
    }

    var canSend: Bool { !sending && ConversationPresenter.canSend(draft) }

    func send() {
        guard !sending else { return }
        sending = true
        let sentDraft = draft
        feed.send(draft, replyingTo: replyingTo) { [weak self] result, snapshot in
            self?.sent(result, sentDraft)
            self?.show(snapshot)
        }
    }

    private func sent(_ result: ConversationPresenter.SendResult, _ sentDraft: String) {
        sending = false
        switch result {
        case .sent:
            // Only clear what was sent: anything typed meanwhile stays.
            if draft == sentDraft { draft = "" }
            replyingTo = nil
            notice = nil
        case .empty:
            notice = nil
        case .tooLong:
            notice = "This message is too long. Try splitting it in two."
        case .notReady:
            notice = "This chat is still being set up. Your message is kept. Try again soon."
        case .identityChanged:
            // SRS-IDN-006: calm, and before anything sensitive is sent.
            notice = """
                This person's phone is no longer the one you matched with. That often happens after they \
                reinstall Lumos. Nothing was sent. To keep chatting, meet again and match nearby.
                """
        case .failed:
            notice = "That did not send. Your message is kept. Try again."
        }
    }

    func react(_ b: ConversationRows.Bubble, _ reaction: String) {
        feed.react(b, reaction) { [weak self] snapshot in self?.show(snapshot) }
    }

    func deleteForMe(_ b: ConversationRows.Bubble) {
        feed.deleteForMe(b) { [weak self] snapshot in self?.show(snapshot) }
    }

    func deleteForEveryone(_ b: ConversationRows.Bubble) {
        feed.deleteForEveryone(b) { [weak self] snapshot in self?.show(snapshot) }
    }

    /// The safety number, once derived on the lane; nil while not shown.
    @Published var safetyNumber: SafetyNumberText?
    /// Whether the chat is Verified (a scanned safety code matched), read on the lane.
    @Published private(set) var verified = false

    /// The chat's lane, for the safety-code sheet.
    var lane: ConversationFeed { feed }

    /// Reads the Verified mark on the lane.
    func refreshVerified() {
        feed.verified { [weak self] now in self?.verified = now }
    }

    /// Derives the safety number on the lane, then shows it (ADR-005).
    func showSafetyNumber() {
        feed.safetyNumber { [weak self] number in
            guard let number else {
                self?.notice = "The safety number isn't ready yet. Try again in a moment."
                return
            }
            self?.safetyNumber = number
        }
    }

    func end(_ how: ConversationSafety.Ending) {
        feed.end(how) { [weak self] finished in
            if finished {
                self?.closed = true
            } else {
                self?.notice = "That did not finish. Nothing changed. Try again."
            }
        }
    }
}

/// The screen.
struct ConversationScreen: View {

    @StateObject private var model: ConversationModel
    @Environment(\.dismiss) private var dismiss
    @State private var confirmDelete: ConversationRows.Bubble?
    @State private var confirmEnding: ConversationSafety.Ending?
    private let ticks = Timer.publish(every: 3, on: .main, in: .common).autoconnect()

    init(makeModel: @escaping () -> ConversationModel) {
        _model = StateObject(wrappedValue: makeModel())
    }

    var body: some View {
        VStack(spacing: 0) {
            Text(model.reachLine)
                .font(.footnote)
                .foregroundColor(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 4)
            if let offline = model.offlineLine {
                Text(offline)
                    .font(.footnote)
                    .padding(10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.secondary.opacity(0.15))
                    .accessibilityAddTraits(.updatesFrequently)
            }
            messages
            if let notice = model.notice {
                Text(notice)
                    .font(.footnote)
                    .foregroundColor(.secondary)
                    .padding(.horizontal)
                    .padding(.top, 6)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            Composer(model: model)
        }
        .navigationTitle("Your match")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            // WP-06 S11d2b: the Verified tick beside the name once a scanned safety code matched.
            ToolbarItem(placement: .principal) {
                HStack(spacing: 6) {
                    Text("Your match").font(.headline)
                    if model.verified {
                        Image(systemName: "checkmark.shield.fill")
                            .foregroundColor(Color(LumosTokens.Color.live))
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(Text(model.verified ? "Your match, Verified" : "Your match"))
                .accessibilityAddTraits(.isHeader)
            }
            ToolbarItem(placement: .navigationBarTrailing) {
                Menu {
                    // WP-06 S11d1: the calm check first, then the two endings.
                    Button {
                        model.showSafetyNumber()
                    } label: {
                        Label("Safety number", systemImage: "checkmark.shield")
                    }
                    Divider()
                    Button {
                        confirmEnding = .unmatch
                    } label: {
                        Label("Unmatch", systemImage: "heart.slash")
                    }
                    Button(role: .destructive) {
                        confirmEnding = .block
                    } label: {
                        Label("Block", systemImage: "hand.raised")
                    }
                } label: {
                    Image(systemName: "shield.lefthalf.filled")
                        .accessibilityLabel(Text("Safety options"))
                }
            }
        }
        .sheet(isPresented: safetyNumberShown) {
            if let number = model.safetyNumber {
                SafetyNumberSheet(
                    number: number, verified: model.verified, feed: model.lane,
                    onVerified: { model.refreshVerified() })
            }
        }
        .confirmationDialog(endingTitle, isPresented: endingShown, titleVisibility: .visible) {
            Button(confirmEnding == .block ? "Block" : "Unmatch", role: .destructive) {
                if let how = confirmEnding { model.end(how) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(endingBody)
        }
        .confirmationDialog("Delete for everyone?", isPresented: deleteShown, titleVisibility: .visible) {
            Button("Delete for everyone", role: .destructive) {
                if let b = confirmDelete { model.deleteForEveryone(b) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("It is removed for both of you. They may already have read it.")
        }
        .onAppear {
            model.refresh()
            model.refreshVerified()
        }
        .onReceive(ticks) { _ in model.refresh() }
        .onChange(of: model.closed) { closed in
            if closed { dismiss() }
        }
    }

    private var messages: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 2) {
                    if model.rows.isEmpty {
                        Text("Say hi. Only the two of you can read this chat.")
                            .font(.body)
                            .foregroundColor(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(32)
                    }
                    ForEach(model.rows) { row in
                        switch row {
                        case .divider(let d):
                            DayDividerView(divider: d)
                        case .bubble(let b):
                            BubbleView(bubble: b)
                                .contextMenu { actions(for: b) }
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
            }
            .onChange(of: model.rows.count) { _ in
                if let last = model.rows.last { proxy.scrollTo(last.id, anchor: .bottom) }
            }
        }
    }

    @ViewBuilder
    private func actions(for b: ConversationRows.Bubble) -> some View {
        let allowed = ConversationPresenter.actions(for: b)
        if allowed.contains(.reply) {
            Button {
                model.replyingTo = b
            } label: {
                Label("Reply", systemImage: "arrowshape.turn.up.left")
            }
        }
        if allowed.contains(.react) {
            Menu {
                ForEach(ConversationPresenter.reactions, id: \.self) { r in
                    Button(r) { model.react(b, r) }
                }
            } label: {
                Label("React", systemImage: "face.smiling")
            }
        }
        if allowed.contains(.copy) {
            Button {
                UIPasteboard.general.string = b.text
            } label: {
                Label("Copy text", systemImage: "doc.on.doc")
            }
        }
        if allowed.contains(.deleteForMe) {
            Button {
                model.deleteForMe(b)
            } label: {
                Label("Delete for me", systemImage: "trash")
            }
        }
        if allowed.contains(.deleteForEveryone) {
            Button(role: .destructive) {
                confirmDelete = b
            } label: {
                Label("Delete for everyone", systemImage: "trash.slash")
            }
        }
    }

    private var endingShown: Binding<Bool> {
        Binding(get: { confirmEnding != nil }, set: { if !$0 { confirmEnding = nil } })
    }

    private var safetyNumberShown: Binding<Bool> {
        Binding(get: { model.safetyNumber != nil }, set: { if !$0 { model.safetyNumber = nil } })
    }

    private var deleteShown: Binding<Bool> {
        Binding(get: { confirmDelete != nil }, set: { if !$0 { confirmDelete = nil } })
    }

    private var endingTitle: Text {
        confirmEnding == .block ? Text("Block your match?") : Text("Unmatch your match?")
    }

    private var endingBody: LocalizedStringKey {
        if confirmEnding == .block {
            return """
                This chat is deleted from this phone. They can no longer message you or appear in your Nearby. \
                They are not told. This cannot be undone.
                """
        }
        return """
            This chat is deleted from this phone. Their messages stop reaching you. They are not told. This \
            cannot be undone.
            """
    }
}

/// Today, Yesterday or the date, centred between messages.
struct DayDividerView: View {
    let divider: ConversationRows.DayDivider
    var body: some View {
        Group {
            switch divider.day {
            case .today: Text("Today")
            case .yesterday: Text("Yesterday")
            case .date: Text(verbatim: divider.dateLabel)
            }
        }
        .font(.caption.weight(.semibold))
        .foregroundColor(.secondary)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity)
        .accessibilityAddTraits(.isHeader)
    }
}

/// One message.
struct BubbleView: View {
    let bubble: ConversationRows.Bubble

    var body: some View {
        HStack {
            if bubble.outgoing { Spacer(minLength: 48) }
            VStack(alignment: bubble.outgoing ? .trailing : .leading, spacing: 2) {
                VStack(alignment: .leading, spacing: 4) {
                    if let quote = bubble.quote { QuoteView(quote: quote, outgoing: bubble.outgoing) }
                    words
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(fill))
                .foregroundColor(bubble.deleted ? .secondary : Color(LumosTokens.Color.ink))
                if !bubble.myReaction.isEmpty || !bubble.peerReaction.isEmpty {
                    Text(verbatim: bubble.peerReaction + bubble.myReaction).font(.callout)
                }
                if bubble.showsMeta { meta }
            }
            if !bubble.outgoing { Spacer(minLength: 48) }
        }
        .padding(.top, bubble.position == .single || bubble.position == .first ? 6 : 0)
        .accessibilityElement(children: .combine)
    }

    private var fill: Color {
        if bubble.deleted { return Color(.secondarySystemBackground) }
        // My bubbles sit on bubble-out and theirs on bubble-in, with ink text on both (token gate pairs).
        return Color(bubble.outgoing ? LumosTokens.Color.bubbleOut : LumosTokens.Color.bubbleIn)
    }

    @ViewBuilder private var words: some View {
        if bubble.deleted {
            Text(bubble.outgoing ? "You deleted this message." : "This message was deleted.")
                .italic()
                .foregroundColor(.secondary)
        } else {
            Text(verbatim: bubble.text).font(.body)
        }
    }

    private var meta: some View {
        HStack(spacing: 4) {
            if bubble.edited { Text("Edited ·") }
            Text(verbatim: bubble.timeLabel)
            if bubble.outgoing { TickView(tick: bubble.tick) }
        }
        .font(.caption2)
        .foregroundColor(.secondary)
    }
}

/// The quoted line above a reply, drawn from this phone's copy.
struct QuoteView: View {
    let quote: ConversationRows.Quote
    let outgoing: Bool

    var body: some View {
        HStack(spacing: 6) {
            Rectangle().frame(width: 3).opacity(0.6)
            VStack(alignment: .leading, spacing: 1) {
                switch quote.kind {
                case .text:
                    Text(quote.fromMe ? "You" : "Your match").font(.caption.bold())
                    Text(verbatim: quote.text).font(.caption).lineLimit(2)
                case .deleted:
                    Text("Original message deleted").font(.caption).italic()
                case .unavailable:
                    Text("Original message not available").font(.caption).italic()
                }
            }
        }
        .opacity(0.85)
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The delivery tick under your own messages.
struct TickView: View {
    let tick: ConversationRows.Tick

    var body: some View {
        switch tick {
        case .waiting:
            Image(systemName: "clock").accessibilityLabel(Text("Waiting to send"))
        case .sent:
            Image(systemName: "checkmark").accessibilityLabel(Text("Sent"))
        case .delivered:
            Image(systemName: "checkmark.circle").accessibilityLabel(Text("Delivered"))
        case .read:
            Image(systemName: "checkmark.circle.fill").accessibilityLabel(Text("Read"))
        case .failed:
            Image(systemName: "exclamationmark.circle").accessibilityLabel(Text("Not sent"))
        }
    }
}

/// The reply bar and the text field.
struct Composer: View {
    @ObservedObject var model: ConversationModel

    var body: some View {
        VStack(spacing: 6) {
            if let answering = model.replyingTo {
                HStack {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(answering.outgoing ? "You" : "Your match").font(.caption.bold())
                        Text(verbatim: answering.text).font(.caption).lineLimit(1).foregroundColor(.secondary)
                    }
                    Spacer()
                    Button {
                        model.replyingTo = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill").foregroundColor(.secondary)
                    }
                    .accessibilityLabel(Text("Cancel"))
                }
            }
            HStack(spacing: 8) {
                TextField("Message", text: $model.draft)
                    .textFieldStyle(.roundedBorder)
                    .submitLabel(.send)
                    .onSubmit { if model.canSend { model.send() } }
                Button {
                    model.send()
                } label: {
                    Image(systemName: "arrow.up.circle.fill").font(.title2)
                }
                .disabled(!model.canSend)
                .accessibilityLabel(Text("Send"))
            }
        }
        .padding(.horizontal)
        .padding(.vertical, 8)
        .background(Color(.systemBackground))
    }
}

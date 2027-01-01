/// Lumos - ios-app/app / The home shell: Nearby, Matches and Chats under one tab bar.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-UX-008, SRS-UX-012, SRS-RMT-001, SRS-RMT-005, SRS-RMT-014, TRS-IOS-010
/// ADRs: ADR-012
/// Threading: main-actor
/// Notes: The SwiftUI half of the Android HomeActivity. Matches and Chats are
/// built by the shell's HomeLists from ConversationList, so both apps file and
/// label rows by the same tested rules; this file only draws them. The lists
/// are re-read when the tab bar appears and every few seconds while it shows,
/// so a new message moves its chat to the top. The Chats tab carries a badge
/// with the total unread.
///
/// Names are not stored before CS4, so every row says "Your match". The chat
/// runtime exists only once the relay is configured (ADR-012); until the
/// staging deploy there is none, and both lists are honestly empty. The
/// Nearby tab (NearbyTab.swift) holds Visible Nearby. A row opens its
/// conversation. Until a settings place exists, the Chats tab starts with
/// the read-receipt switch (SRS-RMT-014), as on Android: shown only once the
/// stored choice is read (so not at all without a runtime), and a save that
/// fails shows the stored choice again.

import Combine
import LumosAppShell
import SwiftUI

/// What the home tabs show.
@MainActor
final class HomeModel: ObservableObject {

    @Published private(set) var lists = HomeLists.Lists.empty
    /// Whether there is a stored read-receipt choice to show (not without a runtime).
    @Published private(set) var readReceiptsKnown = false
    /// The read-receipt switch. Set by the person through the switch, it is
    /// stored at once; set from the store, it is only shown.
    @Published var readReceiptsOn = false {
        didSet {
            if !showingStored && readReceiptsOn != oldValue {
                save(readReceipts: readReceiptsOn)
            }
        }
    }
    private var showingStored = false
    /// The lists and the switch, read and written on the chat lane.
    private let feed: HomeFeed
    private let lane: ChatLane
    /// The conversation screens' source; nil without a runtime, and then
    /// there are no rows to open either. Used only on the lane.
    let conversations: RuntimeConversationSource?

    /// - Parameters:
    ///   - runtime: the chat runtime, or nil when this build has no relay
    ///   - lane: the chat lane every runtime use runs on (quality slice Q2)
    ///   - routes: the orchestrator's route book, for "Here now"
    ///   - online: whether the phone is online, for the offline line; called on the lane
    ///   - kick: asks the relay job for a pass now; called on the lane
    init(
        runtime: ChatRuntime?, lane: ChatLane, routes: RouteBook? = nil,
        online: @escaping @Sendable () -> Bool = { true }, kick: @escaping @Sendable () -> Void = {}
    ) {
        self.lane = lane
        self.feed = HomeFeed(lane: lane, zone: .current, locale: .current)
        self.conversations = runtime.map {
            RuntimeConversationSource(runtime: $0, kick: kick, routes: routes, online: online)
        }
    }

    /// The model for one conversation screen.
    func conversation(_ matchID: Data, source: RuntimeConversationSource) -> ConversationModel {
        ConversationModel(
            feed: ConversationFeed(
                presenter: ConversationPresenter(source: source, matchID: matchID), lane: lane, zone: .current,
                locale: .current))
    }

    /// The total unread across chats, for the tab badge.
    var unreadTotal: Int { lists.chats.reduce(0) { $0 + $1.unread } }

    /// Re-reads the conversations on the lane. A read that fails leaves the last lists.
    func refresh() {
        feed.refresh { [weak self] snapshot in self?.show(snapshot) }
    }

    /// Shows what the lane read, without storing the switch again.
    private func show(_ snapshot: HomeFeed.Snapshot?) {
        guard let snapshot else { return }
        // Only what changed: this runs every five seconds, and an unchanged
        // assignment still redraws every tab (2027-01-01).
        if lists != snapshot.lists { lists = snapshot.lists }
        showingStored = true
        if readReceiptsKnown != (snapshot.readReceipts != nil) { readReceiptsKnown = snapshot.readReceipts != nil }
        if readReceiptsOn != (snapshot.readReceipts ?? false) { readReceiptsOn = snapshot.readReceipts ?? false }
        showingStored = false
    }

    /// Stores the person's choice on the lane; afterwards the switch shows
    /// what is stored, so a save that failed puts it back.
    private func save(readReceipts enabled: Bool) {
        feed.setReadReceipts(enabled) { [weak self] snapshot in self?.show(snapshot) }
    }
}

/// The tab bar.
struct HomeScreen: View {

    @ObservedObject var model: HomeModel
    @ObservedObject var nearby: VisibilityModel
    let profile: ProfileModel
    @Environment(\.scenePhase) private var scenePhase
    private let ticks = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    var body: some View {
        TabView {
            NavigationView { NearbyTab(model: nearby).visibleBar(nearby) }
                .navigationViewStyle(.stack)
                .tabItem { Label("Nearby", systemImage: "dot.radiowaves.left.and.right") }
            NavigationView { MatchesTab(rows: model.lists.matches, home: model).visibleBar(nearby) }
                .navigationViewStyle(.stack)
                .tabItem { Label("Matches", systemImage: "heart") }
            NavigationView { ChatsTab(rows: model.lists.chats, home: model).visibleBar(nearby) }
                .navigationViewStyle(.stack)
                .tabItem { Label("Chats", systemImage: "bubble.left.and.bubble.right") }
                .badge(model.unreadTotal)
            NavigationView { ProfileTab(model: profile).visibleBar(nearby) }
                .navigationViewStyle(.stack)
                .tabItem { Label("Profile", systemImage: "person.crop.circle") }
        }
        .onAppear { model.refresh() }
        .onReceive(ticks) { _ in model.refresh() }
        // The radio follows Lumos on screen, whichever tab is showing: it lived on
        // the Nearby tab, so leaving from another tab kept it running, and coming
        // back to another tab left it paused (2027-01-02). Only the background
        // pauses it; Control Center or a banner (inactive) do not, as on Android.
        .onChange(of: scenePhase) { phase in nearby.setForeground(phase != .background) }
    }
}

/// While the radio is really advertising, a bar above the tab's content says
/// so and offers the one-action stop (SRS-NBY-003, SRS-NBY-017), on every tab,
/// Nearby included: the one way to stop, in the same place everywhere, as on
/// Android (2027-01-01; the Nearby card's own Turn off was a second way).
private struct VisibleBar: ViewModifier {
    @ObservedObject var nearby: VisibilityModel

    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .top) {
            if nearby.advertising {
                HStack {
                    Label("You are visible to people nearby", systemImage: "dot.radiowaves.left.and.right")
                        .font(.subheadline)
                    Spacer()
                    Button("Stop Nearby") { nearby.turnOff() }
                        .buttonStyle(.bordered)
                        .frame(minHeight: 44)
                }
                .padding(.horizontal)
                .padding(.vertical, 6)
                .background(.thinMaterial)
                .accessibilityElement(children: .contain)
            }
        }
    }
}

private extension View {
    func visibleBar(_ nearby: VisibilityModel) -> some View {
        modifier(VisibleBar(nearby: nearby))
    }
}

/// An empty list's one line, centred where the rows would be, under its tab's symbol in the accent colour.
private struct EmptyListNote: View {
    let symbol: String
    let text: LocalizedStringKey
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: symbol)
                .font(.system(size: 48, weight: .light))
                .foregroundColor(.accentColor)
                .accessibilityHidden(true)
            Text(text)
                .font(.body)
                .foregroundColor(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(.horizontal, 32)
        .padding(.bottom, 48)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(LumosTokens.Color.canvas).ignoresSafeArea())
    }
}

/// Matches: new matches, nothing said yet.
struct MatchesTab: View {
    let rows: [HomeLists.MatchRow]
    let home: HomeModel

    var body: some View {
        Group {
            if rows.isEmpty {
                EmptyListNote(
                    symbol: "heart",
                    text: """
                        No matches yet. When you and someone nearby are both interested, they show here.
                        """)
            } else {
                List(rows) { row in
                    OpensConversation(home: home, matchID: row.matchID) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Your match").font(.headline)
                            Text("New match. Say hi.").font(.subheadline).foregroundColor(.secondary)
                        }
                        .padding(.vertical, 4)
                        .accessibilityElement(children: .combine)
                    }
                }
                .lumosCanvasBackground()
            }
        }
        .navigationTitle("Matches")
    }
}

/// Chats: newest first, each with its last message, time and unread badge.
struct ChatsTab: View {
    let rows: [HomeLists.ChatRow]
    @ObservedObject var home: HomeModel

    var body: some View {
        VStack(spacing: 0) {
            if home.readReceiptsKnown {
                ReadReceiptsSwitch(isOn: $home.readReceiptsOn)
            }
            if rows.isEmpty {
                EmptyListNote(
                    symbol: "bubble.left", text: "No chats yet. Say hi to a match and the chat shows here.")
            } else {
                List(rows) { row in
                    OpensConversation(home: home, matchID: row.matchID) { ChatRowView(row: row) }
                }
                .lumosCanvasBackground()
            }
        }
        .navigationTitle("Chats")
    }
}

/// The read-receipt switch and its one line (SRS-RMT-014), the Android copy.
struct ReadReceiptsSwitch: View {
    @Binding var isOn: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Toggle("Read receipts", isOn: $isOn)
                .font(.body)
                .frame(minHeight: 44)
            Text(
                """
                When this is on, people you chat with can see when you have read their messages. \
                Delivered ticks are always sent.
                """
            )
            .font(.footnote)
            .foregroundColor(.secondary)
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

/// A row that opens its conversation.
struct OpensConversation<Content: View>: View {
    let home: HomeModel
    let matchID: Data
    @ViewBuilder let label: Content

    var body: some View {
        if let source = home.conversations {
            NavigationLink(destination: ConversationScreen(makeModel: { home.conversation(matchID, source: source) })) {
                label
            }
        } else {
            label
        }
    }
}

/// One chat row.
struct ChatRowView: View {
    let row: HomeLists.ChatRow

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Your match").font(.headline)
                preview
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .lineLimit(2)
            }
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 6) {
                time.font(.caption).foregroundColor(.secondary)
                if row.unread > 0 {
                    Text(row.unreadCapped ? "99+" : "\(row.unread)")
                        .font(.caption.bold())
                        .foregroundColor(Color(LumosTokens.Color.onAccentFill))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        // on-accent-fill on accent-fill: a promised pair in the token gate.
                        .background(Capsule().fill(Color(LumosTokens.Color.accentFill)))
                        .accessibilityLabel(Text("\(row.unread) unread"))
                }
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    private var preview: Text {
        switch row.preview {
        case .theirs: return Text(verbatim: row.text)
        case .mine: return Text("You: \(row.text)")
        case .deleted: return Text("Message deleted").italic()
        }
    }

    private var time: Text {
        row.when == .yesterday ? Text("Yesterday") : Text(verbatim: row.timeLabel)
    }
}

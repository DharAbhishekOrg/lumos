/// Lumos - ios-app/app / The Nearby tab: Visible Nearby, chosen for a while, and the radio behind it.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-ONB-004, SRS-ONB-008, SRS-NBY-001, SRS-NBY-002, SRS-NBY-003, SRS-NBY-005, SRS-NBY-010,
///             SRS-NBY-012, TRS-IOS-003
/// ADRs: ADR-002
/// Threading: main-actor
/// Notes: The shell's DiscoveryVisibility and VisibleNearbyController own the
/// rules (tested on Linux and macOS); this file only draws them. The screen
/// and the radio come from the same one evaluation, so they never disagree.
///
/// - Off until the person turns it on, for an hour or a time they choose
///   (the register's 15 minutes to 8 hours). "Until you leave the venue" is
///   not offered on iPhone yet: there is no venue-exit detection here, and
///   offering it would mean visible with no end.
/// - The Bluetooth permission is asked the first time the person turns it on
///   (SRS-ONB-004), never at launch.
/// - While visible and the app is open, the phone advertises the Lumos
///   service identifier alone (ADR-002): nothing about the person. It stops
///   the moment the window ends, the person turns it off, or the app leaves
///   the screen; background advertising waits for a slice that can also stop
///   it on time while suspended (SRS-NBY-002).
/// - If Bluetooth is not allowed or not supported, visibility turns off and
///   the tab says why; if Bluetooth is merely off, the window keeps running
///   and the tab says nobody can see you until it is on.
/// - People nearby (NB-1): while visible and open, the phone also looks for
///   and connects to other Lumos phones (owner ruling, 2026-11-28: you see
///   others only while they can see you). Each card is a person whose HELLO
///   verified, after the hide and block vetoes; Hide removes one silently.
///   The copy matches Android's word for word.

import Combine
import LumosAppShell
import SwiftUI

/// Publishes the shell's NearbyDesk to SwiftUI: every action runs on the desk
/// lane and answers with a snapshot; changes that start on the lane arrive the
/// same way (quality slice Q2b).
@MainActor
final class VisibilityModel: ObservableObject {

    @Published private(set) var indicator = DiscoveryVisibility.Indicator.off
    @Published private(set) var problem: VisibleNearbyController.RadioProblem?
    @Published private(set) var endedOnItsOwn = false
    /// Whether the radio is really advertising now: the every-tab bar's state (SRS-NBY-003).
    @Published private(set) var advertising = false
    /// Interest requests both ways (ADR-016).
    @Published private(set) var consent = ConsentDesk.Snapshot.empty
    @Published private(set) var feed = FeedState.notVisible
    /// True after a turn-on was refused because the profile cannot be shown (SRS-PRO-010).
    @Published private(set) var profileNeeded = false
    /// WP-06 S8i: the scan is slowed because the phone is hot or saving power.
    @Published private(set) var scanSaving = false

    private let desk: NearbyDesk

    /// - Parameter desk: the Nearby desk the bootstrap made
    init(desk: NearbyDesk) {
        self.desk = desk
        desk.onChange { [weak self] next in self?.show(next) }
    }

    /// Whether the controls can work at all (the store opened).
    var available: Bool { desk.available }

    /// Meet by code over live discovery (ADR-019), or nil without it.
    var meetByCode: MeetByCode? { desk.meetByCode }

    func refresh() { desk.refresh { [weak self] next in self?.show(next) } }
    /// Turns visibility on - only for a profile that can be shown (SRS-PRO-010),
    /// failing closed when it cannot be read; both judged on the lane in one hop.
    func turnOn(_ selection: DiscoveryVisibility.Selection) {
        desk.turnOn(selection) { [weak self] next in self?.show(next) }
    }
    func turnOff() { desk.turnOff { [weak self] next in self?.show(next) } }
    func setForeground(_ active: Bool) { desk.setForeground(active) { [weak self] next in self?.show(next) } }
    func hide(_ peerKey: String) { desk.hide(peerKey: peerKey) { [weak self] next in self?.show(next) } }
    func interested(_ peerKey: String) { desk.interested(peerKey: peerKey) { [weak self] next in self?.show(next) } }
    func notNow(_ peerKey: String) { desk.notNow(peerKey: peerKey) { [weak self] next in self?.show(next) } }
    func momentShown() { desk.momentShown { [weak self] next in self?.show(next) } }

    /// Publishes only what changed. Discovery reports every second, and each
    /// assignment redrew every screen watching this model, the other tabs'
    /// bars included, even when nothing had changed; under XCTest the app then
    /// never went idle (2027-01-01).
    private func show(_ next: NearbyDesk.Snapshot) {
        if indicator != next.indicator { indicator = next.indicator }
        if problem != next.problem { problem = next.problem }
        if endedOnItsOwn != next.endedOnItsOwn { endedOnItsOwn = next.endedOnItsOwn }
        if advertising != next.advertising { advertising = next.advertising }
        if consent != next.consent { consent = next.consent }
        if feed != next.feed { feed = next.feed }
        if profileNeeded != next.profileNeeded { profileNeeded = next.profileNeeded }
        if scanSaving != next.scanSaving { scanSaving = next.scanSaving }
    }
}

/// The Nearby tab.
struct NearbyTab: View {

    @ObservedObject var model: VisibilityModel
    @Environment(\.scenePhase) private var scenePhase
    @State private var choosingTime = false
    @State private var showingHow = false
    @State private var showingCode = false
    @State private var scanningCode = false
    private let ticks = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    var body: some View {
        List {
            // Someone interested in you first (2027-01-01, as on Android): below the
            // controls it could sit out of sight at a large text size.
            if !model.consent.incoming.isEmpty {
                Section {
                    IncomingRequests(incoming: model.consent.incoming) { key, yes in
                        if yes { model.interested(key) } else { model.notNow(key) }
                    }
                } header: {
                    Text("Interested in you")
                }
            }
            // Design v2 (2026-12-15): not visible is a quiet hero with one main action; visible is a
            // tonal card with the end time. The full wording lives in the "How this works" sheet.
            Section {
                if model.indicator.visible {
                    onControls
                        .listRowBackground(Color(LumosTokens.Color.accentSoft))
                } else {
                    offControls
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
                }
            }
            if let problem = model.problem {
                Section { Text(problemText(problem)).foregroundColor(.red) }
            }
            Section {
                PeopleNearby(
                    feed: model.feed, sent: model.consent.sent,
                    hide: { model.hide($0) }, interested: { model.interested($0) })
            } header: {
                Text("People nearby")
            }
        }
        .lumosCanvasBackground()
        .navigationTitle("Nearby")
        .alert(
            item: Binding(
                get: { model.consent.moment.map(MomentItem.init) },
                set: { if $0 == nil { model.momentShown() } })
        ) { item in
            Alert(
                title: Text("It's a match"), message: Text(MatchMomentText.body(item.moment)),
                dismissButton: .default(Text("OK")) { model.momentShown() })
        }
        .sheet(isPresented: $choosingTime) { ChooseTimeSheet(model: model) }
        .sheet(isPresented: $showingHow) { NearbyHowSheet() }
        .sheet(isPresented: $showingCode) {
            if let meet = model.meetByCode { ShowCodeSheet(meet: meet) }
        }
        .sheet(isPresented: $scanningCode) {
            // Offered only while Visible Nearby is on (the actions below).
            if let meet = model.meetByCode { ScanCodeSheet(meet: meet, visible: true) }
        }
        .onAppear { model.refresh() }
        .onReceive(ticks) { _ in model.refresh() }
        .onChange(of: scenePhase) { phase in model.setForeground(phase == .active) }
    }

    @ViewBuilder private var onControls: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Circle().fill(Color(LumosTokens.Color.live)).frame(width: 10, height: 10)
                Text("Visible to people here").font(.headline).foregroundColor(Color(LumosTokens.Color.ink))
            }
            Text(until).font(.body).foregroundColor(Color(LumosTokens.Color.ink))
            if model.scanSaving {
                // WP-06 S8i (SRS-NFR-ENV-007): the honest state, the same words as Android.
                Text("Your phone is saving power, so Lumos looks for people less often.")
                    .font(.callout)
                    .foregroundColor(Color(LumosTokens.Color.ink))
            }
            // One way to stop, in one place on every tab (2027-01-01, as on Android):
            // Stop Nearby in the bar at the top, which stays put while the list scrolls.
            Text("Stop Nearby, at the top, turns this off at once.")
                .font(.callout)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
            if model.meetByCode != nil {
                // WP-06 S11c2 (ADR-019): for two people whose phones cannot find each other.
                Button {
                    showingCode = true
                } label: {
                    Label("Show my code", systemImage: "qrcode")
                        .font(.callout.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .buttonStyle(.plain)
                .foregroundColor(Color(LumosTokens.Color.accent))
                .accessibilityIdentifier("show-my-code")
                // WP-06 S11c2c: the other half, reading their code with the camera (asked only on this tap).
                Button {
                    scanningCode = true
                } label: {
                    Label("Scan a code", systemImage: "qrcode.viewfinder")
                        .font(.callout.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .buttonStyle(.plain)
                .foregroundColor(Color(LumosTokens.Color.accent))
                .accessibilityIdentifier("scan-a-code")
            }
        }
        .padding(.vertical, 8)
    }

    @ViewBuilder private var offControls: some View {
        VStack(spacing: 0) {
            NearbyHero()
            Text("You're not visible")
                .font(.footnote.weight(.semibold))
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .padding(.horizontal, 14)
                .frame(height: 32)
                .background(Capsule().fill(Color(LumosTokens.Color.surfaceRaised)))
                .padding(.top, 18)
            Text("See who's here with you")
                .font(.lumosTitle)
                .multilineTextAlignment(.center)
                // Wraps at large text sizes instead of ending in "..." (the stack would squeeze it).
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 16)
            Text("You are not visible to anyone right now. Nothing is being broadcast from your phone.")
                .font(.body)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .multilineTextAlignment(.center)
                .padding(.top, 8)
            if model.profileNeeded {
                Text("Add your name and age in Profile first, so people nearby can see who you are.")
                    .font(.callout)
                    .multilineTextAlignment(.center)
                    .padding(.top, 8)
            }
            if model.endedOnItsOwn {
                Text("Visible Nearby turned itself off. Turn it on again any time.")
                    .font(.callout)
                    .foregroundColor(Color(LumosTokens.Color.inkMuted))
                    .multilineTextAlignment(.center)
                    .padding(.top, 8)
            }
            Button {
                model.turnOn(.defaultSession)
            } label: {
                Text("Be visible for an hour")
            }
            .buttonStyle(LumosPrimaryButtonStyle())
            .disabled(!model.available)
            .padding(.top, 24)
            Button {
                choosingTime = true
            } label: {
                Text("Choose how long")
            }
            .buttonStyle(LumosSecondaryButtonStyle())
            .disabled(!model.available)
            .padding(.top, 10)
            Button {
                showingHow = true
            } label: {
                Text("How this works").font(.callout.weight(.semibold)).frame(minHeight: 44)
            }
            .buttonStyle(.plain)
            .foregroundColor(Color(LumosTokens.Color.accent))
            .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 4)
    }

    private var until: String {
        let end = Date(timeIntervalSince1970: TimeInterval(model.indicator.expiresAtMillis) / 1000)
        let time = DateFormatter.localizedString(from: end, dateStyle: .none, timeStyle: .short)
        return String(format: NSLocalizedString("Visible until %@", comment: "Visible Nearby end time"), time)
    }

    private func problemText(_ problem: VisibleNearbyController.RadioProblem) -> LocalizedStringKey {
        switch problem {
        case .bluetoothOff:
            return "Bluetooth is off. Nobody can see you until you turn it on in Control Centre or Settings."
        case .notAllowed:
            return "Lumos is not allowed to use Bluetooth, so Visible Nearby is off. You can allow it in Settings → Lumos."
        case .unsupported:
            return "This phone cannot be visible over Bluetooth, so Visible Nearby is off."
        case .refused:
            return "Bluetooth did not start, so Visible Nearby is off. Try again in a moment."
        case .pausedByLumos:
            return "Lumos has paused Nearby for now, so nobody can see you and you cannot see anyone. Try again later."
        }
    }
}

/// Chooses a custom while, inside the register's bounds.
struct ChooseTimeSheet: View {

    @ObservedObject var model: VisibilityModel
    @Environment(\.dismiss) private var dismiss
    /// Starts on the default session's length, the register's one hour.
    @State private var minutes = DiscoveryVisibility.Selection.defaultSession.durationSeconds / 60

    private let stepMinutes = 15

    var body: some View {
        NavigationView {
            Form {
                Section {
                    Stepper(value: $minutes, in: minMinutes...maxMinutes, step: stepMinutes) {
                        Text(label).font(.title3.monospacedDigit())
                    }
                } footer: {
                    Text("It turns itself off when this time is up.")
                }
            }
            .lumosCanvasBackground()
            .navigationTitle("For a time you choose")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Turn on") {
                        if let selection = DiscoveryVisibility.Selection.custom(seconds: minutes * secondsPerMinute) {
                            model.turnOn(selection)
                        }
                        dismiss()
                    }
                }
            }
        }
    }

    private let secondsPerMinute = 60
    private var minMinutes: Int { DiscoveryVisibility.Selection.minimumSeconds / secondsPerMinute }
    private var maxMinutes: Int { DiscoveryVisibility.Selection.maximumSeconds / secondsPerMinute }

    private var label: String {
        let formatter = DateComponentsFormatter()
        formatter.allowedUnits = [.hour, .minute]
        formatter.unitsStyle = .full
        return formatter.string(from: TimeInterval(minutes * secondsPerMinute)) ?? ""
    }
}

/// The people-nearby section: one message or the cards, never a spinner
/// (SRS-NBY-014), in Android's words.
struct PeopleNearby: View {
    let feed: FeedState
    var sent: [String: ConsentDesk.Sent] = [:]
    let hide: (String) -> Void
    var interested: (String) -> Void = { _ in }

    var body: some View {
        switch feed {
        case .cards(let cards):
            ForEach(cards, id: \.peerKey) { card in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Someone nearby").font(.headline)
                        // WP-06 S9b: "Here right now" only when Bluetooth vouches for them; a
                        // person known only over Wi-Fi may be anywhere on the network.
                        Text(card.onlyOnWifi ? "On the same Wi-Fi" : "Here right now")
                            .font(.callout).foregroundColor(.secondary)
                        if let status = sent[card.peerKey] {
                            Text(SentLine.text(status)).font(.footnote)
                        }
                    }
                    Spacer()
                    if sent[card.peerKey] == nil || sent[card.peerKey] == .unreachable {
                        Button("Interested") { interested(card.peerKey) }
                            .buttonStyle(LumosPrimaryButtonStyle(fullWidth: false))
                    }
                    Button("Hide") { hide(card.peerKey) }
                        .buttonStyle(LumosSecondaryButtonStyle(fullWidth: false))
                }
                .frame(minHeight: 44)
            }
        case .notVisible:
            note("You see people nearby only while they can see you too. Turn on Visible Nearby above to start.")
        case .scanningEmpty:
            note("Looking around. No one nearby yet — people appear here the moment Lumos is sure they are real.")
        case .radioOff:
            note("Bluetooth is off. Turn it on to see people nearby.")
        case .permissionNeeded:
            note("Lumos needs Bluetooth permission to find people near you. You can grant it in Settings.")
        case .radioUnavailable:
            note("Nearby is not available on this phone right now.")
        case .radioBusy:
            note("The radio is catching its breath. Nearby will continue in a moment.")
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.callout).foregroundColor(.secondary)
    }
}

/// The match moment as an alert item (a wrapper, so no shell type needs a retroactive conformance).
private struct MomentItem: Identifiable {
    let moment: ConsentDesk.Moment
    var id: String { moment.matchIDHex }
}

/// The not-visible hero: two quiet dashed rings around the Nearby symbol (decoration only).
private struct NearbyHero: View {
    var body: some View {
        ZStack {
            Circle()
                .strokeBorder(Color(LumosTokens.Color.divider), style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
                .frame(width: 208, height: 208)
            Circle()
                .strokeBorder(Color(LumosTokens.Color.divider), style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
                .frame(width: 144, height: 144)
            Circle()
                .fill(Color(LumosTokens.Color.surface))
                .overlay(Circle().strokeBorder(Color(LumosTokens.Color.divider), lineWidth: 1))
                .frame(width: 84, height: 84)
            Image(systemName: "dot.radiowaves.left.and.right")
                .font(.system(size: 30))
                .foregroundColor(Color(LumosTokens.Color.inkSubtle))
        }
        .accessibilityHidden(true)
    }
}

/// "How this works": the Visible Nearby rules, word for word, one idea per row (Design v2).
private struct NearbyHowSheet: View {

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    row(
                        "dot.radiowaves.left.and.right", Color(LumosTokens.Color.live),
                        """
                        While this is on, people near you can see your preview. You choose for how long — an hour, \
                        a custom time, or until you leave the venue — and it turns itself off when that ends. It \
                        never turns itself on.
                        """)
                    row(
                        "lock", Color(LumosTokens.Color.accent),
                        """
                        Lumos never turns this on by itself — not when you install it, not when it updates, not \
                        when you restart your phone, and not when you allow Bluetooth. Only you turn it on.
                        """)
                    row(
                        "person.2", Color(LumosTokens.Color.amber),
                        "You see people nearby only while they can see you too.")
                }
                .padding(24)
            }
            .lumosCanvasBackground()
            .navigationTitle("Visible Nearby")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Got it") { dismiss() }
                }
            }
        }
    }

    private func row(_ symbol: String, _ tint: Color, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: symbol)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(tint)
                .frame(width: 34, height: 34)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color(LumosTokens.Color.surfaceRaised)))
                .accessibilityHidden(true)
            Text(text)
                .font(.body)
                .foregroundColor(Color(LumosTokens.Color.inkMuted))
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Lumos - ios-app/app / The Profile tab: edit each field, choose who sees it, see what others see.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-PRO-001, SRS-PRO-002, SRS-PRO-003, SRS-PRO-005, SRS-PRO-008, SRS-PRO-009, SRS-PRO-010,
///             SRS-PRO-012, SRS-NFR-A11Y-001, SRS-SAF-009, SRS-TRN-015
/// ADRs: ADR-003
/// Threading: main actor
/// Notes: The iPhone twin of Android's Profile tab, over the shell's
/// ProfileEditor (which holds the logic and the copy and is tested on
/// Linux). Photos first: thumbnails in order (the first is the main one),
/// "Add a photo" through the system photo picker (iOS 16 and later; it
/// needs no photo-library permission and hands over one picture), and a tap
/// on a thumbnail for make main, move or remove (remove asks first). Every
/// picked picture is re-drawn, sanitised and encrypted by the shell before a
/// thumbnail exists. Then one row per field; tapping it opens an editor sheet with Save,
/// Cancel and, for every optional field, Prefer not to say. Age is a band.
/// Each row's "Who can see this" is a menu of the three audiences; every
/// field starts as "Only your matches". "See what others see" shows exactly
/// what each audience would get. While name or age is missing a note says
/// the profile cannot be seen yet. Last, under Safety, the emergency wipe.

import Combine
import LumosAppShell
import PhotosUI
import SwiftUI
import UIKit

/// Publishes the shell's ProfileFeed to SwiftUI: every action runs on the desk
/// lane and answers with a snapshot; the small pictures it carries become
/// images here (quality slice Q2b).
@MainActor
final class ProfileModel: ObservableObject {
    @Published private(set) var shown = ProfileFeed.Snapshot.empty
    /// Decoded thumbnails by photo identifier, rebuilt when the photos change.
    @Published private(set) var thumbnails: [String: UIImage] = [:]
    /// True while a picked picture is being re-drawn, sanitised, encrypted and saved.
    @Published private(set) var busy = false
    /// The emergency wipe, set by the app once the install is open (SRS-SAF-009).
    var wipe: (@MainActor (DeliberateConfirmation.Confirmation, @escaping @MainActor (Bool) -> Void) -> Void)?

    private let feed: ProfileFeed
    /// Debug builds only (SRS-TRN-015): the transport counts, read each time the tab is shown.
    var diagnostics: (() -> String)?

    /// - Parameter feed: the profile feed the bootstrap made
    init(feed: ProfileFeed) {
        self.feed = feed
        reload()
    }

    func reload() { feed.refresh { [weak self] next in self?.show(next) } }
    func addPhoto(_ picked: Data) {
        guard !busy else { return }
        busy = true
        feed.addPhoto(picked) { [weak self] next in
            self?.busy = false
            self?.show(next)
        }
    }
    func makePrimaryPhoto(_ id: String) { feed.makePrimaryPhoto(id) { [weak self] next in self?.show(next) } }
    func movePhoto(_ id: String, to index: Int) {
        feed.movePhoto(id, to: index) { [weak self] next in self?.show(next) }
    }
    func removePhoto(_ id: String) { feed.removePhoto(id) { [weak self] next in self?.show(next) } }
    func set(_ field: ProfileField, _ value: FieldValue) {
        feed.set(field, value) { [weak self] next in self?.show(next) }
    }
    func setAudience(_ field: ProfileField, _ audience: ProfileFieldPolicy.Audience) {
        feed.setAudience(field, audience) { [weak self] next in self?.show(next) }
    }

    private func show(_ next: ProfileFeed.Snapshot) {
        shown = next
        var images: [String: UIImage] = [:]
        for (id, bytes) in next.thumbnails {
            images[id] = thumbnails[id] ?? UIImage(data: bytes)
        }
        thumbnails = images
    }
}

/// The Profile tab.
struct ProfileTab: View {
    @ObservedObject var model: ProfileModel
    @State private var editing: Editing?
    @State private var previewing: Previewing?
    @State private var choosing: PhotoChoice?
    @State private var removing: PhotoChoice?
    @State private var wiping = false

    /// Sheet and alert items (wrappers, so no shell type needs a retroactive conformance).
    private struct Editing: Identifiable {
        let field: ProfileField
        var id: String { field.rawValue }
    }

    private struct Previewing: Identifiable {
        let audience: ProfileFieldPolicy.Audience
        var id: Int { audience.rawValue }
    }

    private struct PhotoChoice: Identifiable {
        let id: String
        let place: Int
        let count: Int
    }

    /// TRS-REP-007: which build this is, readable by whoever holds the phone (Android's words).
    private static let buildLine: String = {
        let info = Bundle.main.infoDictionary ?? [:]
        let version = info["CFBundleShortVersionString"] as? String ?? "0.0.0"
        let revision = (info["LumosRevision"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "local"
        return LumosBuildInfo(version: version, revision: revision, environment: .production).provenance
    }()

    var body: some View {
        List {
            cardSection
            Section {
                Text("Only you see this page. Each line says who else can see it, and you choose.")
                    .font(.callout).foregroundColor(.secondary)
                if model.shown.unreadable {
                    Text("Your profile could not be opened just now. Nothing was changed.")
                } else if model.shown.notSaved {
                    Text("That change was not saved. Please try again.")
                } else if !model.shown.isShowable {
                    // A nudge on the tonal accent card, as on Android (ink on accent-soft passes AA).
                    Label("Add your name and age so people nearby can see you.", systemImage: "sparkles")
                        .listRowBackground(Color(LumosTokens.Color.accentSoft))
                }
            }
            if model.shown.photosAvailable {
                photosSection
            }
            // Design v2: the eight answers as one grouped card, rows on the raised surface.
            Section {
                ForEach(ProfileEditor.edited, id: \.self) { field in
                    row(field).listRowBackground(Color(LumosTokens.Color.surfaceRaised))
                }
            } header: {
                Text("About you")
            }
            Section {
                ForEach([ProfileFieldPolicy.Audience.nearby, .requester, .match], id: \.self) { audience in
                    Button {
                        previewing = Previewing(audience: audience)
                    } label: {
                        HStack {
                            Text(previewTitle(audience)).foregroundColor(Color(LumosTokens.Color.ink))
                            Spacer()
                            Image(systemName: "chevron.right").font(.footnote.weight(.semibold))
                                .foregroundColor(Color(LumosTokens.Color.inkSubtle))
                        }
                        .frame(minHeight: 44)
                    }
                    .listRowBackground(Color(LumosTokens.Color.surfaceRaised))
                }
            } header: {
                Text("See what others see")
            }
            if model.wipe != nil {
                Section {
                    Button("Emergency wipe", role: .destructive) { wiping = true }
                        .frame(minHeight: 44)
                } header: {
                    Text("Safety")
                }
            }
            Section {
                Text(Self.buildLine).font(.footnote).foregroundColor(.secondary)
                if let diagnostics = model.diagnostics {
                    Text(diagnostics()).font(.footnote).foregroundColor(.secondary)
                }
            }
        }
        .lumosCanvasBackground()
        .navigationTitle("Profile")
        .sheet(isPresented: $wiping) {
            WipeScreen { confirmation, done in
                if let wipe = model.wipe { wipe(confirmation, done) } else { done(false) }
            }
        }
        .onAppear { model.reload() }
        .sheet(item: $editing) { item in
            FieldEditor(field: item.field, value: model.shown.profile.value(item.field)) { model.set(item.field, $0) }
        }
        .alert(item: $previewing) { item in
            let lines = model.shown.previews[item.audience] ?? []
            return Alert(
                title: Text(previewTitle(item.audience)),
                message: Text(
                    lines.isEmpty
                        ? "They see nothing from your profile yet."
                        : lines.joined(separator: "\n")),
                dismissButton: .default(Text("Close")))
        }
    }

    /// Design v2: your card first - name and age in the display face, how
    /// complete the profile is, and the one next step (ProfileEditor.card).
    private var cardSection: some View {
        let card = ProfileEditor.card(model.shown.profile)
        return Section {
            HStack(spacing: 16) {
                Group {
                    if let first = model.shown.profile.media.first, let image = model.thumbnails[first.objectId] {
                        Image(uiImage: image).resizable().scaledToFill()
                    } else {
                        ZStack {
                            Color(LumosTokens.Color.surfaceHigh)
                            Image(systemName: "person.fill").font(.title2)
                                .foregroundColor(Color(LumosTokens.Color.inkSubtle))
                        }
                    }
                }
                .frame(width: 72, height: 90)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text(card.name).font(.lumosTitle).foregroundColor(Color(LumosTokens.Color.ink))
                    Text(card.line).font(.callout).foregroundColor(Color(LumosTokens.Color.inkMuted))
                    ProgressView(value: Double(card.answered), total: Double(card.total))
                        .tint(Color(LumosTokens.Color.accent))
                        .accessibilityLabel(Text("Profile answers: \(card.answered) of \(card.total)"))
                        .padding(.top, 6)
                    Text(card.next).font(.footnote).foregroundColor(Color(LumosTokens.Color.accent))
                }
            }
            .padding(.vertical, 8)
            .listRowBackground(Color(LumosTokens.Color.surfaceRaised))
        }
    }

    private var photosSection: some View {
        Section {
            let media = model.shown.profile.media
            // The photos, then the dashed slot that adds one (gone when full), as on Android.
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(media.enumerated()), id: \.element.objectId) { place, photo in
                        thumbnail(photo.objectId, place: place, count: media.count)
                    }
                    if media.count < ProfilePhotos.maxPhotos {
                        if #available(iOS 16.0, *) {
                            PhotoAddButton { model.addPhoto($0) }.disabled(model.busy)
                        }
                    }
                }
                .padding(.vertical, 4)
            }
            Text(
                media.isEmpty
                    ? "No photos yet. Your first photo is your main one."
                    : "Your first photo is your main one. Tap a photo to change the order or remove it."
            )
            .font(.footnote).foregroundColor(.secondary)
            if let notice = model.shown.photoNotice {
                Text(notice.text)
            }
            if #available(iOS 16.0, *) {
                EmptyView()
            } else {
                Text("Adding photos needs iOS 16 or later.").font(.footnote)
            }
            Menu {
                ForEach(ProfileEditor.choosable, id: \.self) { audience in
                    Button(ProfileEditor.audienceName(audience)) { model.setAudience(.media, audience) }
                }
            } label: {
                // The same quiet lock line as every answer below (Design v2).
                AudienceLine(audience: model.shown.policy.threshold(.media))
            }
            .accessibilityHint(Text("Change who can see your photos"))
        } header: {
            Text("Photos")
        }
        .confirmationDialog(
            choosing.map { ProfileEditor.photoDescription(place: $0.place, count: $0.count) } ?? "",
            isPresented: Binding(get: { choosing != nil }, set: { if !$0 { choosing = nil } }),
            titleVisibility: .visible, presenting: choosing
        ) { choice in
            if choice.place > 0 {
                Button("Make this my main photo") { model.makePrimaryPhoto(choice.id) }
                Button("Move earlier") { model.movePhoto(choice.id, to: choice.place - 1) }
            }
            if choice.place < choice.count - 1 {
                Button("Move later") { model.movePhoto(choice.id, to: choice.place + 1) }
            }
            Button("Remove photo", role: .destructive) { removing = choice }
        }
        .alert(item: $removing) { choice in
            Alert(
                title: Text("Remove this photo?"), message: Text("It is deleted from this phone."),
                primaryButton: .destructive(Text("Remove photo")) { model.removePhoto(choice.id) },
                secondaryButton: .cancel())
        }
    }

    private func thumbnail(_ id: String, place: Int, count: Int) -> some View {
        Button {
            choosing = PhotoChoice(id: id, place: place, count: count)
        } label: {
            Group {
                if let image = model.thumbnails[id] {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    Color(LumosTokens.Color.surfaceHigh)
                }
            }
            // Portrait 3:4, rounded like the add slot (premium pass, 2026-12-09).
            .frame(width: 96, height: 128)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(ProfileEditor.photoDescription(place: place, count: count)))
    }

    private func row(_ field: ProfileField) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                editing = Editing(field: field)
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(ProfileEditor.label(field)).font(.subheadline.weight(.semibold))
                    Text(ProfileEditor.shown(model.shown.profile.value(field))).font(.body)
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            }
            .foregroundColor(.primary)
            Menu {
                ForEach(ProfileEditor.choosable, id: \.self) { audience in
                    Button(ProfileEditor.audienceName(audience)) { model.setAudience(field, audience) }
                }
            } label: {
                // A quiet line with a lock, not a pill, so the answer leads (Design v2).
                AudienceLine(audience: model.shown.policy.threshold(field))
            }
            .accessibilityHint(Text("Change who can see your \(ProfileEditor.label(field).lowercased())"))
        }
    }

    private func previewTitle(_ audience: ProfileFieldPolicy.Audience) -> String {
        switch audience {
        case .nearby: return "As someone nearby"
        case .requester: return "As someone you show interest in"
        default: return "As a match"
        }
    }
}

/// "Add a photo": the system photo picker. It needs no photo-library
/// permission; the person hands over one picture, which the shell re-draws,
/// sanitises and encrypts before anything is shown.
@available(iOS 16.0, *)
private struct PhotoAddButton: View {
    let add: (Data) -> Void
    @State private var item: PhotosPickerItem?

    var body: some View {
        PhotosPicker(selection: $item, matching: .images) {
            // A raised tile with a dashed outline: the dating-app "put a photo here" slot.
            VStack(spacing: 8) {
                Image(systemName: "plus").font(.title2.weight(.medium)).foregroundColor(.accentColor)
                Text("Add a photo").font(.footnote).foregroundColor(.secondary)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.8)
            }
            .padding(.horizontal, 8)
            .frame(width: 96, height: 128)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(LumosTokens.Color.surfaceRaised))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(Color(LumosTokens.Color.outline), style: StrokeStyle(lineWidth: 1.5, dash: [6, 4]))
            )
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("Add a photo"))
        .onChange(of: item) { next in
            guard let next else { return }
            item = nil
            Task { @MainActor in
                if let data = try? await next.loadTransferable(type: Data.self) {
                    add(data)
                }
            }
        }
    }
}

/// One field's editor sheet: a Settings-style list of the answers Lumos
/// offers (ProfileChoices) with "Self-describe" for the person's own words,
/// or a labelled field for a typed answer; age keeps its band list. Labels sit
/// above fields as section headers, never as vanishing placeholder text.
private struct FieldEditor: View {
    let field: ProfileField
    let value: FieldValue
    let save: (FieldValue) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var chosen = Set<String>()
    @State private var selfDescribing = false

    private var limit: Int {
        field == .bio || field == .interests ? ProfileEditor.longMaxCharacters : ProfileEditor.shortMaxCharacters
    }

    var body: some View {
        NavigationView {
            Form {
                if field == .ageBand {
                    ageBands
                } else if let options = ProfileChoices.of(field) {
                    choices(options)
                } else {
                    Section {
                        ownWords(label: ProfileEditor.label(field), helper: ProfileEditor.hint(field))
                    }
                }
                if field != .ageBand && !field.isRequiredForCompleteness {
                    Section {
                        Button("Prefer not to say") {
                            save(.preferNotToSay); dismiss()
                        }
                    }
                }
            }
            .lumosCanvasBackground()
            .navigationTitle(ProfileEditor.label(field))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                // The condition sits inside the item: a conditional toolbar
                // item itself needs iOS 16, and the floor is iOS 15.
                ToolbarItem(placement: .confirmationAction) {
                    if field != .ageBand {
                        Button("Save") {
                            save(.statement(answer)); dismiss()
                        }
                        .font(.body.weight(.semibold))
                    }
                }
            }
            .onAppear(perform: load)
        }
    }

    private var answer: String {
        guard ProfileChoices.of(field) != nil else { return text }
        return ProfileChoices.write(field, chosen, selfDescribing ? text : "")
    }

    private func load() {
        guard ProfileChoices.of(field) != nil else {
            text = value.text
            return
        }
        let picked = ProfileChoices.read(field, value.text)
        chosen = picked.chosen
        text = picked.selfDescribed
        selfDescribing = !picked.selfDescribed.isEmpty
    }

    private var ageBands: some View {
        ForEach(ProfileEditor.ageBands, id: \.self) { band in
            Button {
                save(.statement(band)); dismiss()
            } label: {
                row(band, picked: value == .stated(band))
            }
            .foregroundColor(.primary)
        }
    }

    private func choices(_ options: [String]) -> some View {
        let max = ProfileChoices.maxPicks(field)
        let count = chosen.count + (selfDescribing ? 1 : 0)
        return Group {
            Section(footer: Text(max == 1 ? "Pick one." : "Pick up to \(max).")) {
                ForEach(options, id: \.self) { option in
                    let picked = chosen.contains(option)
                    Button {
                        toggle(option, max: max)
                    } label: {
                        row(option, picked: picked)
                    }
                    .foregroundColor(.primary)
                    .disabled(!picked && max > 1 && count >= max)
                }
                Button {
                    if max == 1 { chosen.removeAll() }
                    selfDescribing.toggle()
                } label: {
                    row("Self-describe…", picked: selfDescribing)
                }
                .foregroundColor(.primary)
                .disabled(!selfDescribing && max > 1 && count >= max)
            }
            if selfDescribing {
                Section {
                    ownWords(label: "In your own words", helper: nil)
                }
            }
        }
    }

    private func toggle(_ option: String, max: Int) {
        if chosen.contains(option) {
            chosen.remove(option)
        } else if max == 1 {
            chosen = [option]
            selfDescribing = false
        } else {
            chosen.insert(option)
        }
    }

    private func row(_ label: String, picked: Bool) -> some View {
        HStack {
            Text(label)
            Spacer()
            if picked {
                Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundColor(.accentColor)
            }
        }
        .contentShape(Rectangle())
        .accessibilityAddTraits(picked ? .isSelected : [])
    }

    private func ownWords(label: String, helper: String?) -> some View {
        LumosTextField(label: label, text: $text, helper: helper, limit: limit)
            .onChange(of: text) { next in
                if next.count > limit { text = String(next.prefix(limit)) }
            }
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
    }
}

/// "Who can see this: …" with a small lock beside it (Design v2). A menu
/// button shows one line unless told otherwise, so the longest audiences
/// ("Anyone near you on Lumos") were cut off; this line wraps instead, at any
/// text size, and the lock sits next to the words (owner report 2026-12-18).
private struct AudienceLine: View {
    let audience: ProfileFieldPolicy.Audience

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Image(systemName: "lock.fill").font(.caption2)
            Text("Who can see this: \(ProfileEditor.audienceName(audience))")
                .lineLimit(nil)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .font(.footnote)
        .foregroundColor(Color(LumosTokens.Color.inkSubtle))
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

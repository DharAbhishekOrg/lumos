<!--
  Lumos - docs/plans / The chat surface: execution plan.
  Author: dhar.abhishek.email@gmail.com
  Implements: TRS-AI-001, TRS-AI-013 (planning discipline)
  ADRs: ADR-012
  Threading: n/a
  Notes: Planned on 2026-11-23 under the owner's standing delegation, after the
  WP-05 closeout named "no chat screen on either app" as its largest gap and
  the owner accepted CR-008 (the design language). It runs before CR-006 and
  CR-007, whose reports are filed from these screens. Android and iOS
  alternate slice by slice (owner ruling, 2026-11-23).
-->

# The chat surface

**Baseline:** SRS v1.1 / TRS v1.1 / EDP v1.0, plus CR-008 (accepted 2026-11-23).
**Toolkits, fixed by the TRS:**
- **iOS:** SwiftUI, with UIKit bridges only where needed (TRS-IOS-001).
- **Android:** native Views/XML with Material 3 (TRS-AND-003). Material 3
  Expressive therefore arrives through Material Components themes, shapes and
  motion, not Compose.

**Design source:** the CR-008 design system, whose tokens are committed at
`docs/design/midnight-aurora.tokens.json`.

## Slices

### CS1: the design tokens on both platforms
- **`tools/tokensgen`** generates, from the one token file:
  - Android `values/` and `values-night/` colours, dimensions and the
    Material 3 theme;
  - a Swift `LumosTheme`.

  It has a `-check` mode, so CI fails if a platform drifts from the source
  (TRS-UX-001).
- **Sora,** shipped unmodified under SIL OFL 1.1, with its licence verbatim
  in `docs/legal/third-party-notices.md` (CR-008 ruling 3).
- **Contrast tests in code:** every text and icon pair the token file's
  `usage` notes promise is recomputed against WCAG 2.2 AA in both themes, so
  a later token edit cannot quietly break accessibility.
- **Done (2026-11-23):**
  - `tools/tokensgen` writes the Android colours (Daylight in `values/`,
    Midnight in `values-night/`) and dimensions, and Swift `LumosTokens`. Its
    `-check` runs as the token gate in CI, with 41 promised pairs held to
    WCAG AA in both themes.
  - The Material 3 theme maps every colour role and corner to the tokens.
  - Midnight is the default appearance.
  - The ticks take their token colours on both apps.
  - Sora 2.000 ships unmodified in `res/font/sora.ttf`, with its licence
    verbatim in the notices. Android 9+ draws display text in Sora at the
    token weights. Android 8.x uses the platform face in bold, because
    choosing a variable-font weight from XML needs API 28.
  - **iOS** has the tokens as plain values (the shell never imports SwiftUI).
    The font joins the iOS app target when that exists, from the same file.
  - **Not yet in the token source:** motion, elevation and breakpoints
    (TRS-UX-001 stays `implemented` until they are).

### CS2 (Android) and CS3 (iOS): Matches and Chat
- **The Matches list and the conversation screen,** bound to ChatStore:
  - the bubble family (TRS-UX-004);
  - ticks with spoken labels (SRS-RMT-005's UI half);
  - nearby-only media marked (SRS-RMT-013);
  - the composer;
  - inline recovery instead of spinners (SRS-UX-012).
- **Reply, react, copy, local delete and timestamps** (SRS-RMT-010).
- **The safety sheet** from the chat header: mute, unmatch, block, report
  entry. The report flow itself is CR-007's.
- **The dedup cache's id cap,** enforced (SRS-NFR-SEC-006).

- **CS2a done (2026-11-24): the Android conversation screen.**
  - **Logic:** a plain-Java presenter and row builder (JVM-tested) decide
    every layout and action.
  - **Bubbles:** they run in groups from one sender, with day dividers in
    the person's zone and a deleted message keeping its place.
  - **Ticks:** they draw from the shared style, and each bubble is one
    spoken sentence with its actions offered to accessibility services.
  - **Actions:** react (six quick reactions), copy, delete for me (refused
    while the message is still waiting to go, because its sealed envelope
    would still be sent), and delete for everyone (your own messages only).
  - **Composer:** it sends only real content that fits one envelope; a
    maximum-length first message is proven to fit. A failed send keeps the
    text.
  - **Offline:** an inline banner, never a spinner.
  - **The dedup cache's id cap** is enforced on Android.
  - **Found:** the wire has no reply event (AMD-005 defines text, edit,
    delete and reaction), so a quoted reply needs a change request before it
    can be built.
  - **Moved to CS2b:** the safety sheet, the Matches list and the tab shell.
    The peer's name stays "Your match" until previews are stored (CS4).
- **CS2b done (2026-11-24): the safety sheet, unmatch and block, end to end.**
  Safety came before the list, so CS2b was re-scoped to this alone.
  - **Sheet:** a shield in the chat header (spoken as "Safety options for"
    the person) opens "Safety with" the person, saying first that they are
    not told. It offers Unmatch and Block (danger colour plus its own icon),
    each explained in one sentence, and acts only after a confirmation that
    says the chat is deleted from this phone and it cannot be undone.
  - **One local transaction, no network needed:** the conversation, its
    messages, its ratchet session and its unsent queue are deleted; the
    relay route is marked ending; a block also writes the identity to the
    block list the Nearby feed already reads (SRS-NBY-013).
  - **The relay half is durable:** routes now carry an ending mark (route
    format 2; format 1 rows still read, as open). An ending route accepts
    nothing, cannot be re-allowed, and every relay pass revokes and then
    forgets it, retrying while offline and across a process kill. A message
    already waiting in the mailbox is dropped unread and deleted from the
    relay. `RelaySync.forget` now marks first too.
  - **Not offered yet, by design:** mute (needs notifications), report
    (CR-007; evidence retention per SRS-MAT-010 comes with it), and the
    other contexts SRS-SAF-001 lists (profile, request, venue room).
  - **Still to land elsewhere:** the match ledger is not composed in
    production, so ending the match record joins CS4. The nearby Hello
    refusal of a blocked identity is built (NB-1 step 2e, both apps), so a
    blocked person gets no card; but under ADR-014's option A (owner,
    2026-11-28) they could still tell the person is near, so the block copy
    must NOT say "and you won't appear in theirs".
- **CS2c done (2026-11-24): the Android home shell.**
  - **`HomeActivity`:** Nearby, Matches and Chats under one Material tab bar.
    It is gated exactly like Nearby (no onboarding, nothing opens). The
    selected tab survives rotation, and the Chats tab carries the unread
    total as a badge (capped at 99+).
  - **Three tabs, not five:** Discover (venues) and Profile join when they
    exist. A tab that opens onto nothing would be a placeholder.
  - **Matches:** conversations with nothing said yet. They are created at
    match time, so this is real data.
  - **Chats:** newest first. Each row previews the last message ("You: "
    for your own, "Message deleted", never the deleted words), with the
    time as time of day, Yesterday, weekday or date in the person's zone,
    and the unread count. Each row is one spoken sentence, and a tap opens
    the conversation.
  - **Nearby** is now `NearbyPanel`, shared by the tab and `NearbyActivity`.
  - **Found and fixed:** the CS2a conversation screen never applied
    ADR-011's recents redaction. `RecentsRedaction` now applies it on
    Nearby, home and conversation, with device tests that the thumbnail is
    blanked on the way out.
  - **Known limit until CS4:** names are not stored, so every row says
    "Your match", and new matches are in a stable but arbitrary order (the
    match time lives in the ledger, composed in CS4).
- **CS3a done (2026-11-24): iOS logic parity for CS2a and CS2b,** in the
  SwiftPM shell (no screens).
  - **Chat store:** `peerIdentity`, delete-for-me (refused while the message
    still waits to go), and the dedup cache held to its 10,000-id cap after
    every write (SRS-NFR-SEC-006).
  - **Safety:** `ConversationSafety` (unmatch, block) and
    `ConversationRemoval`, one transaction each, exposed as
    `ChatRuntime.safety`; `BlockedPeers.block`.
  - **Routes:** the same format-2 ending mark; every relay pass revokes and
    forgets ending routes; `forget` marks first.
  - **Tests:** the Android scenarios ported one for one (11 new Swift tests),
    with the same mutation check.
- **CS3b (iOS):** the conversation screen and safety sheet in SwiftUI. These
  wait on the owner's app-target decision: the shell is a library and never
  imports SwiftUI.

### CS2d (Android): the app opens on a phone
- **Part 1 done (2026-11-26, #89):** `OnboardingService` in the production
  order, as on iOS: consent held in memory, then KEK, key root file, store,
  and consent with identity in one transaction.
- **Part 2 (2026-11-26):** `OnboardingActivity` is the launcher (the app had
  no icon or entry before): age gate, the four documents, identity, then the
  home tabs; an onboarded install goes straight home. `DeviceInstallation`
  and `AppBoot.openStore` / `openOnboarded` share one store path;
  `AppHost` is the composition root's `NearbyHost` (entry only after
  onboarding; the feed says live discovery is not wired yet, NB-1). An
  adaptive launcher icon carries the iPhone mark. Visible Nearby's control
  on Android is the next Android slice.

### CS3c (iOS): Visible Nearby on iPhone
- **Done (2026-11-26):** `DiscoveryVisibility` ported to the Android format
  (lumos-visibility/2: an hour or a custom 15 minutes to 8 hours, ending by
  evaluation; a version-1 record reads as off). `VisibleNearbyController`
  drives the CoreBluetooth advertiser from the same evaluation: on only by
  the person's tap (which is when Bluetooth permission is asked), off the
  moment the window ends, they turn it off or the app leaves the screen;
  Bluetooth not allowed or unsupported turns visibility off and says why.
  The Nearby tab draws it. "Until you leave the venue" is not offered on
  iPhone until there is venue-exit detection, so no window can be endless.
- **Honest limit, both apps:** the HELLO exchange over a live GATT link is
  not wired on either platform yet (the advertisers, scanners, presence
  table, feed and interest machines exist and are tested, but nothing
  connects them on real radios). Until that slice (**NB-1**, Android then
  iOS), two phones cannot find each other; the Nearby tab says so. Real-radio
  behaviour is the owner's G-01 field campaign.

### NB-1: two phones find each other (owner: "start NB-1", 2026-11-26)
| Step | What | State |
|---|---|---|
| 1 | Visible Nearby on Android: `VisibleNearbyController` (the iOS rules in Java), the panel's choice of a while, permission asked on the tap, UUID-only advertising | Done (2026-11-26) |
| 2 | Android: scan, connect over GATT, run HELLO, presence cards; advertising moves to the rotating hint | In progress: the radio-free half is done on both apps and CR-010 is applied (below); the GATT adapters are next |
| 3 | iOS: the same | — |
| 4 | Owner's two-phone test (OnePlus 9 and iPhone side by side); radio truth stays G-01 | — |

**Step 2, radio-free half (2026-11-27), both apps:**
- ADR-013 (proposed) and CR-010 (awaiting the owner) name the GATT link
  layout: LINK_IN (write) and LINK_OUT (notify) and a HELLO timeout.
- `LinkSession`: one link's two HELLOs, bounded by the timeout; replays,
  forgeries, mirrors and non-handshake frames end it with nothing granted.
- `DiscoveryEngine`: sightings to cards over budgeted links (one slot kept
  for inbound), writing into the presence table the Nearby feed reads, so
  hide and block apply to what discovery finds. Known peers do not spend
  the budget (a starvation bug the iOS port exposed, fixed on both).
- Blocking applies to discovery (SRS-SAF-002): a blocked identity's HELLO
  or ACK is never answered or recorded, so they get no card of the person,
  and their sighting is not dialled again until the age-out bound passes.
- **Owner ruling (2026-11-28), was an open point:** each side sends its own HELLO (which
  carries its identity key) when the link opens, before it knows who the
  other side is. A blocked person running modified software could still
  see that key and so tell that the person is near, though they never get
  a card. ADR-014 set out the options; the owner chose option A (keep
  both sides speaking on open), so this residual risk is accepted and
  recorded. The block copy keeps saying only what is true ("They can no
  longer message you or appear in your Nearby.").
- **CR-010 accepted (owner, 2026-11-28)** and applied (step 2f).
- **Owner ruling (2026-11-28): you see others only while you are visible
  yourself and the app is open.** Scanning, connecting and answering run
  only while Visible Nearby's radio runs, because connecting sends your
  HELLO and a HELLO is what puts your card on someone else's screen. This
  keeps "Nobody can see you nearby until you turn on Visible Nearby
  yourself" true both ways.
- **Step 3, Android (2026-11-28):** 3a the phone's own HELLO from its
  stored identity; 3b the GATT client and server (`AndroidGattLink`);
  3c the wiring: `NearbyDiscovery` starts and stops with the Visible
  Nearby radio, the feed shows real cards through the hide and block
  vetoes, the block list is the engine's refusals (checked on the store's
  thread, failing closed), and when not visible the tab says so. Turning
  Visible Nearby on now asks for every Bluetooth permission discovery
  needs. Evidence on real radios: the owner's two-phone test.
- **Step 4, iPhone (2026-11-28):** 4a the core (HELLO identity,
  NearbyDiscovery, the same tests as Android); 4b the CoreBluetooth
  central and peripheral; 4c the wiring: discovery rides on Visible
  Nearby's radio, Bluetooth is asked for only when the person turns it
  on, and the Nearby tab shows "People nearby" with a silent Hide.
- **Still to do:** the owner's two-phone test (OnePlus 9 + iPhone); the
  rotating-hint advertisement after that.

### CS4 (Android) and CS5 (iOS): from Nearby to a match
- **Before any preview crosses a radio:** the local link must be encrypted
  after HELLO. ADR-015 accepted, option C (owner, 2026-11-28); its
  register values are CR-011, accepted 2026-11-29 (version kept at 1.0).
  Go reference and vectors, Android and iPhone all done (2026-11-29):
  every link is HELLO v2 with a fresh ephemeral key, keyed when both phones
  speak v2, a card only for an old v1 phone. G-07 (cryptographic review)
  is the owner's, before previews go beyond the owner's own phones. Until
  the preview and interest screens exist, CS4
  screens run against a test link only.
- **Reaching someone after discovery:** discovery links close right after
  HELLO, so an interest request needs its own link. ADR-016 accepted,
  option B (owner, 2026-11-29): a fresh keyed consent link per request.
  Android and iPhone engines done (2026-11-29); next the screens. Fixed on
  both on the way: a person is re-dialled at the radio address this phone
  used, not the scan key (for an Android phone broadcasting its rotating EID
  the two differ, so the first Android build would have dialled nothing).
- **First, the profile itself:** a Profile tab to create and edit the
  SRS-PRO-001 fields with per-field visibility (SRS-PRO-003) and "see what
  others see" (SRS-PRO-008); Visible Nearby stays off for an incomplete
  profile (SRS-PRO-010).
  - Done (2026-11-28), iPhone: the same Profile tab (copy word for word),
    the profile store byte-compatible with Android (a golden payload
    pinned in both test suites), and Visible Nearby refusing an
    incomplete profile.
  - Done (2026-11-28), the Profile tab on Android: the eight SRS-PRO-001
    fields except photos (media needs metadata stripping and image checks
    first, SRS-PRO-005/006), free words for gender and sexuality with
    inclusive examples, "Prefer not to say" on every optional field, "Who
    can see this" per field (private to matches by default), "See what
    others see" for three audiences, and a note while name or age is
    missing.
  - Done (2026-11-28), photos on Android: up to six, through the system
    photo picker (no storage permission). Each picture is drawn again as a
    fresh JPEG (long edge 1600 px, upright), checked and stripped by the
    sanitiser, and kept encrypted in the no-backup media store before the
    profile references it. First photo is the main one; make main, move,
    remove (asks first). Private to matches by default. The emergency wipe
    deletes the photo files after the keys.
  - Done (2026-11-29), photos on iPhone: the same rules and words. The
    system photo picker (iOS 16 and later, no photo-library permission);
    ImageIO draws each picture again upright (HEIC included) at 1600 px;
    the sanitiser strips it; a Swift twin of the media store (same file
    format) keeps it encrypted and out of backups. The wipe covers photos.
  - Done (2026-11-28), Android: Visible Nearby refuses to turn on for an
    empty, incomplete or paused profile, says "Add your name and age in
    Profile first", and fails closed if the profile cannot be read
    (SRS-PRO-010). Next: both on iPhone.
- **Profile preview, Interested / Not now, and the match moment,** with the
  verification code (SRS-MAT-008) and the three-moment motion and haptics
  (SRS-UX-009).
  - Done (2026-11-29), Android: the preview an interest request carries
    (PreviewBlob). The register already fixes its format (the profile
    codec's bytes for the REQUESTER audience), so no CR. Only fields shown
    to that audience; "Prefer not to say" and photos never go; whole
    fields are left out (long ones first, name and age never) so it always
    fits the request; a peer's blob is read by a strict, bounded reader
    that refuses anything odd as a whole. A golden blob is pinned for the
    iPhone twin.
  - Done (2026-11-29), iPhone: the same PreviewBlob, rule for rule; the
    Android golden blob reads and writes identically. Next: the screens
    (test link only until CR-011 is built).
- **The re-verification notice** when a match's identity key changes
  (SRS-IDN-006).

### CS6 (Android) and CS7 (iOS): settings and the last gaps
- **Read receipts and typing indicators,** opt-in and ephemeral
  (SRS-RMT-012, SRS-RMT-014's settings half).
  - Done (2026-11-27), storage half, both apps: `ChatSettings` in a new
    sealed `chat_settings` row (schema version 8); markRead now follows the
    stored choice. No row means the default (on, as before; an owner
    question below); a row that cannot be read means off. Typing
    indicators do not exist yet, so there is nothing to switch off for them.
  - Done (2026-11-27), the switch on Android: at the top of the Chats tab
    until a settings place exists (Profile joins the tab bar later). Shown
    only once the choice is read; a save that fails puts the switch back.
  - Done (2026-11-27), the switch on iPhone: the same place, copy and
    behaviour. It shows only once a chat runtime exists, which on iPhone
    is after the relay is configured (ADR-012, the staging deploy).
  - **Owner ruling (2026-11-28):** read receipts stay on by default; the
    person turns them off with the switch.
- **An untrusted-certificate test** on both transports (SRS-NFR-SEC-009).
  Done (2026-11-27): a loopback TLS server with a per-run self-signed
  certificate; both transports fail before any request byte or credential
  reaches it, and a control client that trusts exactly that certificate
  gets through.
- **Onboarding's last step writes the ADR-012 key root,** so a real install
  turns the relay on.

## Owner rulings, 2026-11-24 ("yes to all")
Put to the owner as one plain table; all accepted.
- **iOS app target:** an Xcode project generated by XcodeGen (2.46.0
  exact, MIT, build-time only, never shipped) from a text spec in the
  repository. CI builds it unsigned on GitHub's macOS runners; no Mac is
  needed. Staging bundle `in.dharabhishek.lumos.staging`, production
  `in.dharabhishek.lumos` (`com.lumos.app` was taken on Apple; see
  `docs/ops/environments.md`), iOS 15 floor (the frozen baseline).
- **On-device iOS testing:** through TestFlight from CI, once Apple approves
  the developer enrolment (still pending). The App Store Connect API key is
  created by the owner and held only in GitHub's encrypted secrets; that
  pipeline is its own later change.
- **Staging deploy: deferred** until the app can be tested end to end on
  phones, to avoid a monthly bill for an idle server. Then the runbook is
  rewritten for the low-cost layout (one small VM running the CI-tested
  compose file for Postgres and Redis; Cloud Run with zero minimum
  instances) and handed over as copy-paste steps.
- **Push:** Firebase Cloud Messaging on Android (`firebase-messaging` via the
  Firebase BoM, Apache-2.0, with Google Play services under the Android SDK
  terms) and APNs on iOS (no SDK) are approved. Analytics off; wake-only
  payloads with no content. The FCM API and role are enabled with the
  deploy. The APNs `.p8` key is created by the owner after Apple approves,
  stored straight into Secret Manager, and never passes through the agent.
- **Store identifiers:** check that `com.lumos.app` is free with Apple and
  Google once the Apple enrolment is approved; rename before launch if not.
- **CR-009 accepted;** it runs straight after CS2c.
- **Order from here:** CS2c (Android chats list and tab bar), CR-009 (reply,
  both apps), CS3b (the iOS app target and SwiftUI screens).

## Every slice
- **Screen tests:** golden screenshots in both themes and at the largest
  text size, and screen-reader labels asserted (SRS-NFR-A11Y-001/004/007).
- **A "Safety, privacy and legal impact" section** in the PR.
- **Usability:** a test with real users and screen-reader passes on devices
  are the owner's (WP-10's audit and G-01). They are listed in each PR,
  never claimed.

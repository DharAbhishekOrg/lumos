# Lumos person journeys (BDD)

What a person does with Lumos, written as Given / When / Then. Each scenario names the
tests that prove it today, and says plainly where proof is still missing.

Written 2026-12-30. Keep it current: a new screen or flow adds its scenario here in
the same pull request.

## How to read the proof column

| Mark | Meaning |
|---|---|
| **Device** | Runs on CI's Android emulator or iPhone simulator on every pull request, driving the real screens. |
| **Screen** | Runs on the emulator against the real screen, but with a scripted source behind it. |
| **Logic** | Runs on every pull request, below the screens (JVM, or the iPhone shell library). |
| **Owner** | Needs real phones, real radios or the cloud. It is ready to run, and stays unproven until the owner runs it (EDP §8). |
| **Gap** | Nothing proves it yet. |

Android tests are named by class. iPhone tests are named by class too, and
`PersonJourneyUITests` is the iPhone device journey.

**Where each phone's journeys run.**
- **Android:** every pull request, in the required `android instrumented tests` job.
- **iPhone:** `.github/workflows/journeys.yml`, every night and by hand. They are not in a required check: on 2026-12-30 four Mac runs in a row ended with no result, and they blocked every iPhone pull request while they did.
- **iPhone status:** until a journeys run passes, the iPhone "Device" entries below are written and compiled, but **not yet proven**.

---

## Feature 1: First launch

### J1. An adult gets in, offline, with no account
- **Given** a phone that has never had Lumos
- **When** they open it, give an adult date of birth, read a document, accept the four documents and set up
- **Then** home opens on Nearby, they are visible to nobody, and nothing asked for a phone number, email or login

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.aPersonsFirstDay`, `OnboardingActivityInstrumentedTest`, `OnboardingInstrumentedTest` (AT-002) | Device: `PersonJourneyUITests.testAPersonsFirstDay` | — |

### J1b. Someone under 18 is stopped, and stays stopped
- **Given** a phone that has never had Lumos
- **When** they give a date of birth under 18
- **Then** they are told they must be 18, and there is no button forward
- **And** the phone keeps only an empty marker: no date of birth, no key, no store
- **When** they close Lumos and open it again
- **Then** it opens on the same refusal, not the age gate (owner ruling Q1, 2026-12-30)

| Android | iPhone | Owner |
|---|---|---|
| Device: `OnboardingEdgesJourneyInstrumentedTest.aPersonUnderEighteenIsStoppedAndStaysStopped`; Logic: `AgeRefusalTest`, `OnboardingMachineTest`, `OnboardingServiceTest` | Device: `PersonJourneyUITests.testAPersonUnderEighteenIsStoppedAtTheDoor`; Logic: `AgeRefusalTests`, `AppBootstrapTests.testARememberedAgeRefusalIsTheFirstScreenOfAFreshInstall`, `OnboardingTests` | — |

### J1c. Nothing opens before consent
- **Given** a fresh install
- **When** any part of Lumos is opened directly
- **Then** it refuses until the age is affirmed and the current documents are accepted

| Android | iPhone | Owner |
|---|---|---|
| Device: `ProductEntryInstrumentedTest` (AT-001, every surface) | Logic: `OnboardingTests`, `AppBootstrapTests` | — |

### J1d. Set-up fails
- **Given** a phone that is full, or that refuses to make keys
- **When** they set up
- **Then** they see a plain sentence and a way to try again, and nothing half-made is left behind

| Android | iPhone | Owner |
|---|---|---|
| Device: `OnboardingEdgesJourneyInstrumentedTest.aSetUpThatFailsSaysSoAndTryAgainWorks` (the phone's key folder made read-only: the sentence and Try again show, no key root or store is left, and once it works again Try again reaches home) | Logic: `BootFailureTests`, `AppBootstrapTests.testASecondSetupOverLeftoversStartsCleanSoTheNextStartIsNotS4`. Gap on device (the Keychain cannot be made to refuse from a UI test) | — |

## Feature 2: Home

### J2. An empty home explains itself
- **Given** a new account
- **When** they open Matches and Chats
- **Then** each says in one sentence what will appear there, with no spinner

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest`; Screen: `HomeInstrumentedTest` | Device: `PersonJourneyUITests.testAPersonsFirstDay`; Logic: `HomeListsTests` | — |

## Feature 3: Profile

### J3. Name and age make the profile showable
- **Given** an empty profile, with the note that it cannot be seen yet
- **When** they type a name and choose an age band
- **Then** the card shows "Asha, 25–34" and the note goes

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest`; Screen: `ProfilePanelInstrumentedTest` | Device: `PersonJourneyUITests.testAPersonsFirstDay`; Logic: `ProfileEditorTests` | — |

### J4. People see only what the person chose
- **Given** a complete profile
- **When** they look "As someone nearby"
- **Then** they see nothing, because every answer is for matches only by default
- **When** they let anyone nearby see their name
- **Then** "As someone nearby" shows the name and nothing else

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest`; Screen: `ProfilePanelInstrumentedTest.eachAudienceSeesExactlyWhatThePersonChose` | Device: `PersonJourneyUITests.testAPersonsFirstDay`; Logic: `ProfileTests` | — |

### J4b. "Prefer not to say" is kept as itself
- **Given** an optional question
- **When** they choose "Prefer not to say"
- **Then** it counts as answered, and nobody is ever shown it as a value

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.anotherDayAPersonLearnsHowNearbyWorksAndShapesTheirProfile` (pronouns and "Looking for" picked, sexuality declined; a match sees every answer and never the declined one); Screen: `ProfilePanelInstrumentedTest.nameAndAgeCompleteTheProfileAndDeclineIsKeptAsItself` | Device: `PersonJourneyUITests.testAPersonLearnsHowNearbyWorksAndShapesTheirProfile`; Logic: `ProfileEditorTests` | — |

### J4c. Photos
- **Given** a profile
- **When** they add photos, choose the main one and remove one
- **Then** the order and main photo are kept, and photos are for matches only by default

| Android | iPhone | Owner |
|---|---|---|
| Screen: `ProfilePhotoStripInstrumentedTest`; Device: `BitmapReencoderInstrumentedTest` | Logic: `ProfilePhotosTests`, `MediaSanitizerTests`. Gap on device (needs the system photo picker) | — |

## Feature 4: Being visible

### J5. An unfinished profile cannot be visible
- **Given** no name or age yet
- **When** they ask to be visible for an hour
- **Then** Lumos says to add a name and age first, and they stay invisible

| Android | iPhone | Owner |
|---|---|---|
| Screen: `VisibleNearbyInstrumentedTest.anIncompleteProfileCannotBecomeVisibleAndTheScreenSaysWhy` | Device: `PersonJourneyUITests.testAPersonsFirstDay` | — |

### J6. Saying no to the permission
- **Given** a complete profile
- **When** they ask to be visible, and say no to the phone's own permission prompt
- **Then** they are never visible, and the screen says in words what is missing (SRS-ONB-004, SRS-ONB-005)

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.aPersonsFirstDay` (Android's prompt, answered Deny) | Device: `PersonJourneyUITests.testAPersonsFirstDay` (iOS's alert, answered Don't Allow, or the simulator's no-Bluetooth sentence) | — |

### J6b. Visible for a time, then off
- **Given** they are visible for an hour
- **When** the time is up, or they tap Stop on any tab
- **Then** they are invisible at once, and the screen says so

| Android | iPhone | Owner |
|---|---|---|
| Screen: `VisibleNearbyInstrumentedTest.forAnHourTurnsItOnWithItsEndAndBothStopsTurnItOffAtOnce`, `HomeInstrumentedTest.whileVisibleEveryTabSaysSoAndOneTapAnywhereStopsIt` | Logic: `DiscoveryVisibilityTests`, `NearbyDeskTests` | Owner: AT-003, on real radios |

### J6d. Learning how it works, and changing one's mind
- **When** they open "How this works"
- **Then** it says Lumos never turns visible by itself, and that you see people only while they can see you
- **When** they open "Choose how long" and cancel
- **Then** nothing changed: they are still not visible

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.anotherDayAPersonLearnsHowNearbyWorksAndShapesTheirProfile` | Device: `PersonJourneyUITests.testAPersonLearnsHowNearbyWorksAndShapesTheirProfile` | — |

### J6c. Bluetooth off, busy or missing
- **Given** each radio situation
- **When** they open Nearby
- **Then** each has its own sentence, never a spinner

| Android | iPhone | Owner |
|---|---|---|
| Screen: `NearbyStatesInstrumentedTest.everyRadioSituationShowsItsOwnSentenceAndEmptyIsASentenceNotASpinner` | Logic: `NearbyFeedTests` | Owner: AT-012 |

## Feature 5: Meeting someone

### J7a. Only real people appear
- **Given** they are visible
- **When** someone nearby finishes the authenticated hello
- **Then** a card appears; hiding it takes it away and tells nobody

| Android | iPhone | Owner |
|---|---|---|
| Journey, two people on one device (G1): `TwoPeopleJourneyInstrumentedTest.twoPeopleInOneRoomFindEachOther`; Screen: `NearbyStatesInstrumentedTest`, with real HELLO peers (`DevicePeers`) | Logic: `PresenceTableTests`, `DiscoveryFeedTests` | Owner: AT-004, a crowd of phones |

### J7b. Showing interest, and "Not now"
- **Given** a card
- **When** they tap Interested
- **Then** the other person sees exactly what the asker chose to show
- **And** "Not now" tells the asker nothing

| Android | iPhone | Owner |
|---|---|---|
| Journey (G1): `TwoPeopleJourneyInstrumentedTest.theyAskAanyaSaysYesAndBothSeeTheSameCode` and `aanyaAsksAndNotNowTellsHerNothing`; Screen: `NearbyStatesInstrumentedTest.interestedGoesFromTheCardAndARequestShowsOnlyWhatTheAskerChose`; Logic, two stores over one loopback link: `MutualConsentFlowTest` | Logic: `ConsentDeskTests`, `ConsentLinkTests` | Owner: AT-005 on two phones |

### J7c. Both interested: it's a match
- **Given** two people interested in each other
- **When** the second says yes
- **Then** both see the match moment once, and the match is in Matches

| Android | iPhone | Owner |
|---|---|---|
| Journey (G1): `TwoPeopleJourneyInstrumentedTest.theyAskAanyaSaysYesAndBothSeeTheSameCode` (both phones show the match and the same code). The match in Matches waits on chat (G5); Logic: `MutualConsentFlowTest`; Screen: `HomeInstrumentedTest` | Logic: `MatchSessionTests`, `MatchIsolationTests` | Owner: AT-005 |

### J7d. Meeting by code
- **Given** two people side by side whose phones cannot find each other
- **When** one shows a code and the other scans it
- **Then** they connect

| Android | iPhone | Owner |
|---|---|---|
| Screen: `ShowCodeSheetInstrumentedTest`, `ScanCodeSheetInstrumentedTest` | Logic: `ShowCodeModelTests`, `ScanCodeModelTests`, `MeetByCodeTests` | Owner: two phones with cameras |

## Feature 6: Chat

### J8a. Sending, ticks and replies
- **Given** a match
- **When** they send a message, reply to one, and the other reads it
- **Then** each delivery state shows without reopening, and the read tick follows the read-receipts setting

| Android | iPhone | Owner |
|---|---|---|
| Screen: `ConversationInstrumentedTest`, `HomeInstrumentedTest.theReadReceiptSwitchShowsTheStoredChoiceAndSavesATap`; Device crypto: `ChatCryptoInstrumentedTest` | Logic: `ChatStoreTests`, `DeliveryTicksTests`, `ConversationScreenTests`, `ChatSettingsTests` | Owner: AT-006 on two phones |

### J8b. Checking it is really them
- **Given** a chat
- **When** they compare safety numbers, or scan each other's safety code
- **Then** a match marks the chat Verified (kept on reopening). A mismatch warns without blocking. An expired code says it ran out.

| Android | iPhone | Owner |
|---|---|---|
| Screen: `SafetyNumberInstrumentedTest`, `SafetyCodeInstrumentedTest`, `SafetyLargeTextInstrumentedTest` | Logic: `SafetyCodesTests`, `SafetyCodeModelTests`, `SafetyNumberStoreTests` | Owner: two phones |

### J8c. Ending a conversation or blocking
- **Given** a chat
- **When** they open the shield menu and confirm
- **Then** it acts only after confirming, and names the person

| Android | iPhone | Owner |
|---|---|---|
| Screen: `ConversationInstrumentedTest.theSafetySheetNamesThePersonActsOnlyWhenConfirmedAndThenCloses` | Logic: `ConversationSafetyTests` | Owner: AT-018, a block across every path |

## Feature 7: Safety and privacy

### J9. The wipe guard
- **Given** a profile
- **When** they open Emergency wipe and type the wrong words
- **Then** nothing is erased, and the screen says the words did not match
- **And** "Keep everything" goes back

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest`, `WipeInstrumentedTest` | Device: `PersonJourneyUITests.testAPersonsFirstDay` | — |

### J9b. The wipe
- **When** they type the right words
- **Then** everything is erased, keys first, and Lumos starts again at the age gate

| Android | iPhone | Owner |
|---|---|---|
| Device: `WipeInstrumentedTest.theWipeErasesARealInstallUnderTheRealKeystore`, `EmergencyWipeInstrumentedTest` (AT-019). A finished wipe ends the app's process, so the journey stops at the guard | Device: `PersonJourneyUITests.testAPersonsFirstDay`; Logic: `AppWipeTests`, `PostWipeRemnantScanTests` | — |

### J9c. Nothing private in the app switcher
- **When** they leave the home or chat screen
- **Then** its app-switcher thumbnail is blank

| Android | iPhone | Owner |
|---|---|---|
| Screen: `HomeInstrumentedTest`, `ConversationInstrumentedTest` | Logic: `ScreenPrivacyPolicyTests`. Gap on device | — |

### J9d. A recovery file
- **When** they save their content to a file and open it on a new phone
- **Then** the content comes back without any keys, and a wrong passphrase is refused

| Android | iPhone | Owner |
|---|---|---|
| Device (format only): `RecoveryFlowInstrumentedTest`, `RecoveryRecordInstrumentedTest`. Gap: no screen opens it yet | Logic: `RecoveryRecordTests`. Gap: no screen | — |

## Feature 8: Coming back

### J10. Reopening keeps everything
- **Given** an account with a profile
- **When** they close Lumos and open it again
- **Then** it opens at home, not the age gate, with the profile as they left it

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest` (relaunched in the same process), `OnboardingActivityInstrumentedTest` | Device: `PersonJourneyUITests.testAPersonsFirstDay` (a real cold relaunch) | — |

## Feature 9: Every phone, every person

### J11. The largest text size
- **Given** the phone set to its largest standard text size
- **When** they go through the first day
- **Then** each step's action and each tab is whole on screen

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.theFirstDayAtTheLargestTextSize`, `SafetyLargeTextInstrumentedTest` | Device: `PersonJourneyUITests.testTheFirstDayAtTheLargestTextSize` | Owner: AT-023 |

### J11b. Dark and light
- **Then** both themes use the design tokens

| Android | iPhone | Owner |
|---|---|---|
| Device: `ThemeTokensInstrumentedTest` | Logic: `LumosTokensTests`. Gap on device | — |

### J11c. Screen readers and touch
- **Then** every button on every screen has a name a screen reader can say, and room for a finger
- **And** each row and card is read as one sentence

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.aPersonsFirstDay` checks every tappable thing on the age gate, documents, set-up, Nearby, Matches, Chats, Profile and wipe screens (named, at least 48 dp); Screen: `HomeInstrumentedTest`, `ConversationInstrumentedTest`, `SafetyNumberInstrumentedTest` (one sentence) | Device: `PersonJourneyUITests.testEveryScreenPassesTheAccessibilityAudit`, Apple's audit (labels, touch areas, clipped text, dynamic type, contrast) on the same screens | Owner: AT-023, with TalkBack and VoiceOver on |

### J11d. Small phones, tablets and landscape
- **Then** nothing is cut off or overlaps

| Android | iPhone | Owner |
|---|---|---|
| Device: `FirstDayJourneyInstrumentedTest.theFirstDayOnASmallPhoneATabletAndInLandscape` (the emulator's screen resized to 360×640 dp, then 800×1280 dp, then turned on its side) | Device: `PersonJourneyUITests.testTheFirstDayInLandscape` and `testTheFirstDayAtTheLargestTextSize`, on the newest iPhone Pro, the smallest iPhone the runner has, and an iPad (the app is universal) | Owner: AT-023 |

---

## Not in these journeys yet, because the features are not in the app

Venues (AT-013, AT-014), billing (AT-016), ads (AT-015), photo and voice transfer
nearby (AT-008, AT-009), relaying for others (AT-010, behind G-07) and moderation
(AT-022). Each gets its journeys when its slice lands.

## Found by these journeys

| Date | Phone | What a person would have hit | Fixed |
|---|---|---|---|
| 2026-12-30 | Android | On a small phone (360×640 dp), Nearby's not-visible screen was taller than the space between the title and the tab bar and did not scroll, so **"Be visible for an hour" could not be reached**. Large text sizes do the same. | The part above the people list now scrolls as one (`panel_nearby.xml`, `NearbyPanel.scrollFills`). |
| 2026-12-30 | Android | At the largest text size, after scrolling through the documents, the set-up step opened part-way down with its title off screen: the onboarding steps share one scroll view and nothing reset it. | Each new step now opens at its top (`OnboardingActivity.render`). |
| 2026-12-30 | Android | The screenshot tour showed "Stop Nearby" at the top of Nearby while nothing was running: a button with nothing to stop, above the screen's one real action. The iPhone shows no stop in that state. | The stop, and its row, show only while Nearby runs, as the indicator does (`NearbyPanel.render`). SRS-NBY-017's one action is there whenever there is something to stop. |
| 2026-12-30 | Android (tests) | The onboarding in progress lives in the app's process, so a journey that stopped half-way left the next test on its step. | `LumosApplication.forgetOnboardingInProgress()`, called before and after each journey. It erases nothing. |
| 2026-12-31 | Android | **A crash.** The two-person journey's first keyed handshake killed the app on the API 30 emulator: `LinkKeys.derive` called `Arrays.compareUnsigned(byte[], byte[])`, which is API 33 on Android and is not backported by D8. Every phone on Android 8 to 12 that met another Lumos phone speaking HELLO v2 would have crashed. The protocol module is plain Java, so Android lint never checked it, and its tests run on a desktop JDK. | The same unsigned order by hand (`LinkKeys.compareUnsigned`); the conformance vectors pass unchanged. |
| 2026-12-31 | Android | Going visible with no name and age does nothing but say "Add your name and age in Profile first". That is the product rule, and the screen says so; the journeys now add both first, as a person must. | No change: recorded so nobody reads it as a dead button. |
| 2027-01-01 | Android | **Nobody nearby could be seen at the largest text size.** With someone nearby, the part above the people list took its own height, and at font scale 2.0 that is taller than the page. The list got no height, and no card could be reached by scrolling. | While people are listed, the list keeps at least 240 dp, or its first card's full height when taller, up to 70% of the page. The controls above scroll within what's left. |
| 2027-01-01 | Both | A request to you sat below the visible controls, out of sight on a small phone or at a large text size. | Requests come first on Nearby on both phones, and on Android a new one scrolls into view. |
| 2027-01-01 | Both | **A request vanished after 90 s while the asker was still there.** Waiting requests aged out 90 s after they arrived, so anyone slower to decide lost them. | A request ages out 90 s after the asker was last on a card (ADR-016 notes). Unit tests on both phones. |
| 2027-01-01 | Both | **A request vanished when the screen changed size.** Found on Android by the small-phone-then-tablet journey. Rebuilding the page takes the app off screen for a moment, that pauses the radio, and the radio's stop ran the "Visible Nearby is off" clean-up. The same happened on both phones whenever the app left the screen for a second (a call, Control Center, the app switcher), and an unread match pop-up went with it. | A radio pause now drops only the links. Requests and the match pop-up wait for age-out or for Visible Nearby really going off (the person, the window, the kill switch, a refused radio). Unit tests on both phones; the Android journey covers the rebuild. |
| 2027-01-01 | Both | Two ways to stop Nearby on Android's Nearby tab (the bar's Stop Nearby and the card's Turn off), and a different one on the iPhone. | One way on both phones: Stop Nearby in the bar at the top of every tab, Nearby included. |

## Open findings

| Date | Phone | What the journeys saw | Next step |
|---|---|---|---|
| 2026-12-30 | iPhone | The first time the Profile tab opens, iOS reports the app is not idle for about 70 seconds ("App event loop idle notification not received"). Taps stay quick, so the main thread is not blocked; something keeps redrawing. The suspect is the system photo picker's "Add a photo" button, the one view only that screen has. Proven so far: onboarding (age gate, a document read, accept), home not visible, How this works, Choose how long cancelled, and the name and age saved. | Profile the tab with Instruments (Time Profiler and Core Animation) on a Mac. If it is the picker, build it lazily. |
| 2026-12-31 | iPhone | Run 52848567428, with the warm launch from #228: the first launch took 7 s. The second launch in the same test (set-up launches, terminates, then opens again) then hung for 19 minutes in "Setting up automation session" and was stopped at the 10-minute allowance. The first-day journey then passed, in order: the age gate, the documents, accept, home, Nearby, "You're not visible", and "Be visible for an hour" with no profile, where Lumos says to add a name and age first and stays invisible. It stalled again on the first Profile tab, as above, until the job's time ran out. | Launch once per test: skip the set-up's launch-and-terminate when the `-lumosForgetAgeRefusal` launch already gives a fresh phone. Then the Profile stall, with Instruments, on a Mac. |
| 2026-12-31 | iPhone | **Follow-up (#234).** Each journey now starts on the app that set-up left open, and every reopen waits until the app has stopped. A full run (52956936285) then lost its CI runner after 90 minutes ("The hosted runner lost communication with the server"), taking the log, the thread samples and every result with it. A dispatch can now run named journeys alone. In the named run 52971655589, the first Profile tab opened and the app was idle in under a second: the 70-second stall did not happen there. XCTest also lost the app's event loop once at launch ("Unable to monitor event loop"). | The stall is not proven fixed: one run without it is not enough. The thread sampler stays in place for the next stall. |
| 2026-12-31 | iPhone | **The app does not report idle (run 52982008860).** Seen after the "Be visible for an hour" tap ("App event loop idle notification not received"; the journey then ran out its 10 minutes), and as "Timed out while evaluating UI query" while typing the name on Profile and while waiting for the age gate. One run earlier, the same journey passed. The thread sampler never fired, because XCTest's retry lines keep the log growing, so its "a quiet minute" rule cannot see this kind of stall. | Next: sample on the words "idle notification not received" or "Timed out while evaluating" instead of a quiet log. Then look in the samples for a repeating animation or a once-a-second redraw: the visible state's indicator and Nearby's refresh are the first suspects. Until then, the iPhone journeys are not a passing check. **2027-01-01:** the Nearby, home and chat screens published every value on every refresh, whether or not it had changed, so every tab redrew each second while discovery ran. They now publish only what changed (#244). The stall has not come back in the last two runs, one before that change and one after: no "idle notification not received", and the longest of 348 waits for idle took 23 seconds (run 53144611213). It is not proven fixed; the change is right regardless, as it saves a redraw a second. |
| 2027-01-01 | iPhone | **The Mac runner dies during the journeys.** Runs 53054373724 and 53065342586 ran two journeys each. Both lost their runner after about 60 to 90 minutes ("The hosted runner lost communication with the server ... starves it for CPU/Memory"), and the log, the thread samples and the results went with it. **What the flight recorder (#243) then showed:** the runner has 3 cores and 7 GB (macOS 27, iOS 27.0 to 27.2 runtimes). When the iOS 27 simulator first boots it starts hundreds of system services (wallpaper posters and their shaders, widgets, Spotlight, News): about 980 processes, with the load at 100 to 850 for half an hour while the simulator's own CPU is near 0 %. Once the recorder itself went silent for 18 minutes, and once xcodebuild found no simulator at all. The runner is starved by the simulator's start-up, not by Lumos. | #244: each device waits (up to ten minutes) for the load to come down and for the simulator to answer, and a run that cannot find it tries once more. With that, run 53144611213 passed six of seven journeys. **Owner decision:** a larger Mac runner (more cores and memory) for the `xcode-27` label would make the iPhone journeys fast and dependable; until then they stay a by-hand check, not a required one. |
| 2027-01-01 | iPhone | **The app crashed once in the first-day journey's set-up** (run 53144611213), right after the Emergency wipe tap that erases the last journey's install, while the Mac's load was about 200. No crash report was kept, and nothing in the wipe screen's code explains it. The same tap worked in run 53138079038. | The journeys workflow now keeps Lumos's crash reports. The next run with a report says whether it is the app or the starved simulator. Two runs since (53152236850 and 53159621837) never reached the point where a report is kept: each time the flight record stopped mid-run, the second time with the record posted in the background, so the Mac itself froze under the simulator's load (about 600, 907 processes) rather than a call to GitHub hanging. |
| 2026-12-31 | Android (and the iPhone's twin, by the same design) | The two-person journey (#229): when the other phone dials first, this phone shows their card but has no radio address for them. A consent link may only dial an address that this phone's own verified link reached (ADR-016, `ConsentQueue`). Tapping Interested straight away then says "Couldn't reach them. They may have left." while the person is right there, until this phone's own scan dials them. | **Fixed (owner's go, 2026-12-31), on both phones:** the request now waits for this phone's own verified link to the person, then goes, or is unreachable at PRESENCE_AGEOUT_SEC (ADR-016 implementation notes). Tests: `ConsentLinkTest.someoneWhoDialledFirstIsSentTheRequestOnceThisPhoneReachesThem` and `someoneWhoDialledFirstAndIsNeverReachedIsUnreachableAtTheDeadline`, and their iPhone twins in `ConsentLinkTests`. The two-person journeys in #229 are the end-to-end check. |

## Requirements these journeys exercise but do not close

The size and text-size journeys exercise SRS-UX-005 (layouts for every size),
SRS-UX-007 (dynamic type) and SRS-SAF-016 (safety actions at large text). The
trace matrix keeps those requirements `not_started`. Foldables, master-detail
chat, reduced motion and the screen-reader audit are not covered, so linking
the journeys would overstate them. A dedicated accessibility slice closes
them.

## Gaps to close next, in order

1. **G1. Two people on one test device.** Done on both phones. Android runs seven two-person journeys on every pull request, and CI now counts them as executed tests (#244). On the iPhone, run 53144611213 passed all of its two-person journeys: find each other, ask and match, Not now, Hide, and the bar with its one stop on every tab.
   - **What runs now:** the real app and a second person, Aanya, meet on CI's emulator. `LoopbackNearby` stands in for the three radios through `AppHost.setRadiosForTest`. Aanya is built from production classes: a signed identity speaking keyed HELLO v2 through `NearbyIdentity`, her own `DiscoveryEngine`, and her own sealed store and `ConsentDesk` (`AanyasDesk`).
   - **The three journeys:** find each other; ask, she says yes, both phones show one code; she asks, "Not now" tells her nothing. Each runs in its own process after the full suite.
   - **Still open:** the match in Matches and chat, which need a relay (G5).
   - **iPhone (step 3, #234):** a Staging build launched with `-lumosLoopbackPeer yes|asks` puts Aanya in range over loopback radios (`LoopbackRoom`, app target, `#if DEBUG`: the App Store build has none of it). She is built from the shell's production classes: `IdentityKeyGenerator` under a software KEK, keyed HELLO v2 through `AppBoot.nearbyIdentity`, her own `DiscoveryEngine`, and a `ConsentDesk` over a sealed in-memory store. Her one scripted choice stands in for her taps.
     - **Proven:** run 52971655589 passed `testAanyaAsksAndNotNowTellsHerNothing` end to end:
       1. onboarding;
       2. the name and age;
       3. "Be visible for an hour";
       4. her card after a real handshake;
       5. her request with her name;
       6. "Not now", which removes it, and no match.
     - **Not proven yet:** the other two journeys (find, then ask and match) failed in set-up in the same run. Set-up now launches each journey once with its room, and reopens once when XCTest loses the app at launch. Their rerun (run 52982008860, on main) failed all three, the earlier-passing one included. Every time, XCTest waited for the app to idle and it never did: after the "Be visible for an hour" tap, and while typing the name on Profile. This is the same symptom as the Profile stall, and the next thing to fix (see Open findings).
     - **Limit:** a UI test cannot read Aanya's phone, so the iPhone journeys check only what this person sees. Android's twin also checks what reached her.
2. **G2. Every journey on every size.** The size journeys run on three sizes. The full first day runs on one. The two-person flow runs at the largest text size, and on a small phone, a tablet and in landscape, on Android (#239).
3. **G3. Themes on iPhone, and screen readers in use** (the audits check the labels; a person using TalkBack or VoiceOver is the owner's test).
4. **G5. Chat on the real app.** Every Android build flavor's `RELAY_BASE_URL` is empty, and the iPhone's relay is not deployed either, so the real app never starts its chat stack. Matches and Chats stay empty, and nobody can chat. Chat is proven per screen (scripted source) and in logic, including X3DH and the ratchet on the emulator. A real-app chat journey needs the staging relay (owner, `docs/ops/staging-deploy.md`), or CI's `lumosd` from the staging-integration job, reached from the emulator.
5. **G4. Set-up failure on the iPhone device.** Closed on both phones. The iPhone offers Try again after a failed set-up, as Android does (#240), and its journey `testASetUpThatFailsSaysSoAndTryAgainWorks` (Staging-only `-lumosFailSetUpOnce`) passed in run 53144611213.

## Owner decisions recorded here

**Q1 (answered 2026-12-30: remember it).** Until then, a person stopped at the
age gate could close the app, reopen it and enter another date. Both phones now
keep an empty marker on the phone, and reopening shows the refusal again. Only
removing Lumos clears it.

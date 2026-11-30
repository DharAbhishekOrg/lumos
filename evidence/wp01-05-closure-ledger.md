<!--
  Lumos - evidence / WP-01..WP-05 closure ledger: every requirement in those packages' scope that is not yet `tested`.
  Author: dhar.abhishek.email@gmail.com
  Implements: TRS-AI-008, TRS-AI-013 (honest status), TRS Sec. 19.3
  ADRs: -
  Threading: n/a
  Notes: Asked for by the owner on 2026-11-29: "Close all action points till
  WP05 so that we would know till WP05 we have everything completed". Built
  from the five closeout records and the trace matrix at main d07ea02. A row
  moves to `tested` only when its requirement's own verification method has
  been performed and a linked test ran in that pipeline run (TRS Sec. 19.3);
  nothing here is upgraded on trust. Kept up to date slice by slice.
-->

# WP-01 to WP-05: what is still open, and what closes it

**Baseline:** trace matrix at `main` `d07ea02` (2026-11-29). Of the 181 requirements in the five packages' declared scope, **79 were not yet `tested`**: 58 `implemented`, 21 `not_started`.

Where a requirement's stated verification is a review or an inspection, it is graded the way the closeouts already graded such rows: an automated inspection in CI counts when it checks exactly what the review would; a human act (an audit of the cloud, a store build, a reviewer's sign-off) stays with the owner.

## Where WP-01..05 stands (2026-11-30, after the laptop run)

| Group | Count | Open now | What closes the rest |
| --- | --- | --- | --- |
| A. Agent | 23 | **0** | Done: every row closed in code and CI, or moved with its reason |
| B. Owner | 31 | 28 | Hardware, radio, cloud or a reviewer: steps in `docs/handover/tuesday-device-checks.md`. TRS-REP-005, TRS-REP-006 and TRS-CICD-001 closed on the owner's laptop run and review |
| C. Later WP | 25 | 25 | The package named in each row (WP-06..WP-11, or the CR-006 slice) |

Rows moved between groups as batches went on; each move is recorded in the
Progress table at the end, with its reason.

**Three kinds of open item:**

| Group | Meaning | Count |
| --- | --- | --- |
| **A. Agent, now** | Closable in code and CI without hardware (unit, conformance and the CI emulator job). Closed slice by slice below | 23 |
| **B. Owner** | The requirement's own verification is on physical phones, a radio capture, the cloud or a reviewer's inspection (EDP §8 gates, AT-003/005/006/007). Code and CI tests exist; the agent may not mark them `tested` | 31 |
| **C. Later WP by design** | The EDP gives the missing part to WP-06..WP-11 (mesh, venue, billing, safety UI, hardening). Closing it now means doing that package early | 25 |

"Owner" rows become `tested` only with your evidence (a capture, a device run, an audit note). The agent prepares the test steps for each.

## Group A: agent, closable now (23)

| Req | WP | Now | What closes it | Slice |
| --- | --- | --- | --- | --- |
| SRS-MAT-001 | 04 | **tested** | Interested on a card sends a request to that person only, through a consent desk on both apps (rate limit first; unreachable if they left); emulator test of the card and the request list | **batch 6, done** |
| SRS-NFR-SEC-009 | 05 | **tested** | Static rule (lumoslint) plus the untrusted-certificate refusal on both apps, now linked | **batch 1, done** |
| SRS-NFR-SEC-006 | 05 | **tested** | The last gap, the dedup id cap, is enforced and tested on both apps; replay, MAX_SKIP and skipped-key limits were already conformance-tested | **batch 1, done** |
| TRS-CONST-003 | 01 | **tested** | The loop ran for real (CR-010, CR-011), and a new CI gate fails any register whose hash is not recorded by an accepted CR (tested both ways) | **batch 1, done** |
| TRS-CICD-005 | 01 | **tested** | A second protocol version exists (HELLO v1 and v2); v1/v2 step-down and config rollback/hash-mismatch vectors run in three languages on every PR | **batch 1, done** |
| SRS-IDN-007 | 02 | **tested** | One match's envelope opens and changes nothing in another, and no secret of one stored ratchet state appears in the other (key-state inspection), on both apps | **batch 2, done** |
| SRS-DAT-012 | 02 | **tested** | Android backup off with every domain excluded; iOS database, sidecars and media excluded, Keychain items ThisDeviceOnly and never synchronised. A real iCloud restore stays RR-4 (owner, TRS-IOS-007) | **batch 2, done** |
| TRS-LOC-007 | 02 | **tested** | The install's wipe: KEK (and its keystore alias), wrapped data key, store keys; then rows (outbox included), photo files, scheduled relay work. Pinned by test on both apps and on an Android emulator under the real keystore | **batch 3, done** |
| SRS-NFR-SEC-013 | 02 | **tested** | Encrypted at rest (no plaintext in the database file), out of backups (both apps), out of screenshots and the app switcher (tested), and out of logs and crash payloads: the apps have neither, and a lint rule fails any logging call in app code or any crash or analytics SDK in a build file | **batch 7, done** |
| SRS-NBY-003 | 03 | **tested** | While advertising is really on, Matches, Chats and Profile show a bar with the stop; Nearby has its own (emulator test over every tab); same bar on iPhone | **batch 5, done** |
| SRS-NBY-008 | 03 | **tested** | Every string a person can read on either phone is scanned on every PR for MAC, UUID, MTU, mesh, GATT, EID and identifier-like hex; proven to fail on both apps | **batch 5, done** |
| SRS-NBY-012 | 03 | **tested** | Tap Hide on a real authenticated card: it is gone and only recorded locally (emulator test) | **batch 5, done** |
| SRS-NBY-014 | 03 | **tested** | Every radio situation is a sentence (emulator test); a lint rule fails any spinner on a Nearby screen of either app | **batch 5, done** |
| SRS-NBY-015 | 03 | **tested** | 110 real authenticated peers, 100 feed updates, each drawn and laid out on the emulator inside 100 ms | **batch 5, done** |
| SRS-NFR-PERF-009 | 03 | **tested** | Same emulator test: the slowest update must stay under 100 ms | **batch 5, done** |
| SRS-NFR-BAT-002 | 03 | **tested** | Turning off, leaving the app and a radio refusal each stop advertising and discovery at once (Android test added; iPhone tests existed) | **batch 5, done** |
| SRS-NBY-009 | 03 | **tested** | Before a request nothing about the other person is fetched: a card is their HELLO only; the only preview that crosses is the asker's REQUESTER preview inside the request, bounded to fit (desk, preview and engine tests, both apps) | **batch 6, done** |
| SRS-IDN-006 | 04 | **tested** | When the registry answers for a match with a different long-term identity, no session starts (prior trust never reused), nothing is queued, and the chat shows a calm "this phone is no longer the one you matched with; meet again and match nearby" notice before anything is sent; the notice goes once the pinned identity is met again (both apps) | **batch 6, done** |
| TRS-CRY-004 | 05 | **tested** | When the registry answers for a match with a different long-term identity, no session starts (prior trust never reused), nothing is queued, and the chat shows a calm "this phone is no longer the one you matched with; meet again and match nearby" notice before anything is sent; the notice goes once the pinned identity is met again (both apps) | **batch 6, done** |
| SRS-RMT-005 | 05 | **tested** | Every one of the seven states reads differently on the bubble, and a delivered receipt redraws while the chat is open (emulator test); state machine and ticks on both apps | **batch 4, done** |
| SRS-RMT-014 | 05 | **tested** | Read receipts off: read stays on the phone, delivered still goes (both apps); the switch on screen (emulator). Typing: none to switch, CR-012 | **batch 4, done** |
| SRS-RMT-012 | 05 | **tested** | CR-012 (owner, 2026-11-29): no typing indicator in v1. The relay refuses TYPING and stores nothing; lint fails any app code naming it | **batch 4, done** |
| SRS-RMT-010 | 05 | **tested** | Reply, react, copy, delete for me and delete for everyone are offered on every eligible bubble, reachable without a long-press; times are shown (emulator and Swift tests) | **batch 4, done** |

## Group B: owner, on devices, radio, cloud or review (31)

| Req | WP | What the owner runs (the agent prepares the steps) |
| --- | --- | --- |
| TRS-CICD-001 | 01 | **tested, 2026-11-30.** The owner inspected the pipeline and accepted it on one condition: real formatter checks for Java, Swift and TypeScript, not only gofmt. They landed in #135, #136 and #137 (`evidence/wp01/owner-laptop-run-2026-11-30.md`) |
| SRS-ONB-004 | 02 | Permissions only at first use. Built that way: Bluetooth is asked when Visible Nearby is first turned on (iPhone creates its Bluetooth managers only then), the photo picker needs no permission, and camera, microphone and notifications have no feature yet. The requirement's own check is a permission-flow run on both phones: install fresh, confirm nothing is asked at launch, turn Visible Nearby on, see the Bluetooth question |
| SRS-ONB-005 | 02 | Reduced features on denial, with the exact loss named. Built: deny Bluetooth and Nearby says why and how to allow it; the rest of the app keeps working. The check is the deny matrix on both phones |
| TRS-PROTO-016 | 01 | Release process audit. The agent half is done (batch 2): CI now fails a register change whose CR has no versioning and compatibility section; CR-011 has one. The audit at release is the owner's |
| TRS-REP-005 | 01 | **tested, 2026-11-30.** Owner reviewed the full-history secret-scan job: scanner proven live, 304 commits, no leaks (`evidence/wp01/owner-laptop-run-2026-11-30.md`) |
| TRS-REP-006 | 01 | **tested, 2026-11-30.** Owner followed the README on a fresh Windows laptop; everything a Windows host can build built and passed. Four faults found and fixed on the way (#131, #132, #133) (`evidence/wp01/owner-laptop-run-2026-11-30.md`) |
| TRS-REP-007 | 01 | Release artefacts carry version, protocol version, constants set and revision. The agent half is done (batch 7): both apps build them in (Android BuildConfig and the register; iPhone Info.plist, set by the TestFlight job) and show one line at the foot of Profile, tested on both. The check is an inspection of a real store build |
| SRS-IDN-001, SRS-NFR-SEC-003, TRS-IOS-007 | 02 | StrongBox / Secure Enclave on the real phones |
| SRS-IDN-004 | 03 | 15-minute BLE capture: EIDs rotate, no static correlator (AT-003, G-01) |
| SRS-NBY-005, SRS-NFR-BAT-001 | 03 | Battery and radio trace on hardware |
| TRS-AND-005 | 03 | Permissions on the device matrix |
| TRS-AND-006 | 03 | Foreground service survives in the background on a phone |
| TRS-IOS-003 | 03 | Two-device CoreBluetooth exchange (G-01; Tuesday's test is the first half) |
| TRS-IOS-009 | 03 | Background BLE on an iPhone, and the UX saying so (the copy half the agent writes with the screens) |
| TRS-PROTO-009 | 03 | Radio capture of the advertising layout |
| TRS-TRN-002, TRS-TRN-003 | 03 | Negotiated MTU and real fault injection on hardware |
| SRS-NBY-017 | 03 | One-action stop: the agent half is tested (every tab and the Nearby tab, both apps). The requirement also asks for a radio trace showing the radio goes silent: a phone and a sniffer |
| SRS-NFR-PERF-005 | 03 | Preview within 3 s at P75 on real radios |
| SRS-MAT-003 | 04 | Cross-device accept/decline/ignore/block/report (AT-005), once the screens exist |
| SRS-RMT-001 | 05 | Two phones on separate networks (AT-006) |
| SRS-RMT-002 | 05 | Traffic capture of the relay |
| SRS-RMT-003 | 05 | Airplane mode on a phone |
| SRS-RMT-006 | 05 | Locked-screen push (AT-007) |
| SRS-RMT-018 | 05 | Radios off on a phone |
| SRS-NFR-PERF-006 | 05 | Round-trip timing on the deployed backend |
| SRS-NFR-SEC-008 | 05 | TLS 1.3 on the deployed endpoint (a scan) |
| TRS-BCK-012 | 05 | Cloud security audit of service accounts |

## Group C: later work packages by design (25)

| Req | WP | Why it waits | Destination |
| --- | --- | --- | --- |
| TRS-PROTO-008 | 01 | Compression negotiation and bomb limits: nothing is compressed today | WP-06 |
| TRS-PROTO-012 | 01 | Mesh forwarding | WP-06 |
| TRS-CONST-004 | 01 | Calibration values from signed config | WP-06 / WP-08 |
| TRS-CONST-006 | 01 | Environment profiles from signed config | WP-06 / WP-08 |
| TRS-CONST-002 | 01 | A client that rejects bad signed config at runtime | WP-08 |
| SRS-NBY-011 | 03 | Filter by compatible intent and preferences: CR-006 (accepted 2026-11-23) makes this mutual and mandatory and is ruled to run after WP-05. The local filter engine is already tested | CR-006 slice |
| TRS-LOC-001 | 02 | Schema coverage: 11 of the 16 domains exist after WP-05 (note brought up to date in batch 2); chunk state, venue, voucher, configuration, entitlement and report arrive with their packages | WP-07 / 08 / 09 / 10 |
| SRS-SAF-010 | 02 | The wipe now clears every store that exists after WP-05 (profile, matches, conversations, messages, queued packets, photos, scheduled work, crypto state), and says so on screen. Venue tokens have no store until WP-08 | WP-08 |
| TRS-LOC-006 | 02 | Cache quotas, cleanup and low storage: every cache that exists has them (message-id cache: 7-day expiry and 10,000 cap; the store refuses writes on low storage; received previews live in memory and age out at 90 s), tested on both apps. The media cache and its quota arrive with nearby media | WP-07 |
| TRS-REP-008 | 01 | ADRs, threat model, privacy data map, generated docs. Brought current for WP-03..05 in batch 7 (threat model §4a: radio, consent and relay; data map §2.6 to §2.8: nearby, matching, chat and everything held off the phone). Both documents name WP-11 for the final documentation audit | WP-11 |
| TRS-LOC-004 | 02 | Media transfer state surviving process death (the outbox half is done) | WP-07 |
| TRS-LOC-005 | 02 | Dedup at high message volume (mesh volume) | WP-06 |
| TRS-LOC-008 | 02 | Support export through a redaction layer | WP-09 |
| SRS-MAT-012 | 04 | Venue match perks | WP-08 |
| SRS-MAT-013 | 04 | No "who viewed me": true by absence; verified by UI inspection | WP-10 |
| SRS-SAF-001 | 04 | Block, mute, hide, unmatch, report from every context (venue context included) | WP-10 |
| SRS-SAF-002 | 04 | Blocking across mesh routing and venue rooms (local and remote halves done) | WP-06 / WP-08 |
| TRS-ARCH-009 | 04 | Every network and radio callback serialized: the mesh path does not exist yet | WP-06 |
| SRS-RMT-013 | 05 | Visual distinction between relay text and nearby-only media or voice notes: there is no media or voice in chat until WP-07, so there is nothing to distinguish yet | WP-07 |
| SRS-MAT-010 | 05 | Report flow's "retain evidence" choice (CR-007) | WP-10 |
| SRS-RMT-016 | 05 | Blocking from every context | WP-10 |
| TRS-BCK-001 | 05 | Venue, voucher, billing and report APIs | WP-08 / 09 / 10 |
| TRS-BCK-008 | 05 | Venue, billing, campaign and safety records | WP-08 / 09 / 10 |
| TRS-CRY-010 | 05 | Trust-anchor rotation (active, next, emergency) for signed config | WP-08 |
| TRS-CRY-016 | 05 | Post-quantum upgrade path (a design review) | WP-11 |


## Progress

| Batch | Date | Closed | Open after (A / B / C) |
| --- | --- | --- | --- |
| 1 | 2026-11-29 | 4 rows to `tested`: TRS-CONST-003, TRS-CICD-005, SRS-NFR-SEC-006, SRS-NFR-SEC-009. SRS-MAT-001 enforced and tested in the engine, still `implemented` | 75 (28 / 28 / 19) |
| 2 | 2026-11-29 | 2 rows to `tested`: SRS-IDN-007, SRS-DAT-012. TRS-PROTO-016 to `implemented`, and to B (the release audit is the owner's). TRS-LOC-001 to C: six of its sixteen domains belong to WP-07..10 | 73 (24 / 29 / 20) |
| 3 | 2026-11-29 | TRS-LOC-007 to `tested`. SRS-SAF-010 to C (only venue tokens are missing). Found and fixed: the emergency wipe had no button on either phone, though SRS-SAF-009 was `tested`; it is now under Profile → Safety on both, with a device test of the screen | 72 (22 / 29 / 21) |
| 4 | 2026-11-29 | 4 rows to `tested`: SRS-RMT-005, SRS-RMT-010, SRS-RMT-012, SRS-RMT-014 (CR-012: no typing in v1). SRS-RMT-013 to C (no chat media until WP-07) | 68 (17 / 29 / 22) |
| 5 | 2026-11-29 | 7 rows to `tested`: SRS-NBY-003, -008, -012, -014, -015, SRS-NFR-PERF-009, SRS-NFR-BAT-002. SRS-NBY-017 to B (radio trace). SRS-NBY-011 to C (CR-006, after WP-05) | 61 (8 / 30 / 23) |
| 6 | 2026-11-29 | 4 rows to `tested`: SRS-MAT-001, SRS-NBY-009, SRS-IDN-006, TRS-CRY-004 (key-change notice). Built on both phones: Interested on a card, the request list with the asker's preview, Interested / Not now, the match moment with the shared token | 57 (4 / 30 / 23) |
| 7 | 2026-11-29 | SRS-NFR-SEC-013 to `tested` (no logs, no crash SDK, enforced in CI). SRS-ONB-004/005 to B (their check is a permission run on phones). TRS-LOC-006 to `implemented` and C (media cache with WP-07). Also the agent halves of two B rows: build provenance on both apps (TRS-REP-007), and the threat model and data map brought current (TRS-REP-008, its audit to WP-11). **Group A is now empty.** | 56 (0 / 31 / 25) |
| Laptop | 2026-11-30 | Owner's fresh-laptop run. TRS-REP-006 and TRS-REP-005 to `tested`. Found and fixed: no root README (#131); Node exact-pin and unpinned Go install (#132); a Windows-only rename bug in `KeyRootFile` that failed two unit tests (#133). TRS-CICD-001 stays open: the owner wants real formatter checks for Java, Swift and TypeScript | 54 (0 / 29 / 25) |
| Format gates | 2026-11-30 | TRS-CICD-001 to `tested`: Prettier (#135), palantir-java-format through Spotless (#136) and swift-format from a pinned toolchain (#137) now check format on every pull request beside gofmt. The Java reformat pushed four classes past TRS-CODE-004, and they were split by moving code (owner's ruling) | 53 (0 / 28 / 25) |

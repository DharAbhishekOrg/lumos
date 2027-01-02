<!--
  Lumos - docs/plans / WP-06 execution plan.
  Author: dhar.abhishek.email@gmail.com
  Implements: TRS-AI-001, TRS-AI-013 (planning discipline); scope per EDP Sec. 7 WP-06
  ADRs: ADR-001, ADR-002, ADR-015, ADR-016, ADR-017
  Threading: n/a
  Notes: Ordered slice checklist for WP-06 (transport orchestrator, mesh and
  store-and-forward), written at kickoff on 2026-12-01. Two owner rulings
  were taken at kickoff and are recorded below; they are binding for every
  slice. The first four slices are pure policy and state machines with
  cross-language vectors; the fast local paths are built capability-gated,
  and their real hardware proof is owner-executed.
-->

# WP-06 Execution Plan: Transport Orchestrator, Mesh and Store-and-Forward

**Baseline:** SRS v1.1 / TRS v1.1 / EDP v1.0 · **Kickoff:** 2026-12-01.

**Entry criteria (EDP §7):**

| Criterion | State |
| --- | --- |
| WP-05 green | **Met.** The relay path exists to fall back to. |
| WP-03 adapters stable | **Met.** BLE discovery, the GATT link, HELLO v2 and the sealed link frames are proven in CI on the emulator and by the owner's phones. |

**Open owner rows carried from WP-01..05 (none blocks WP-06):** the Tuesday phone checks in `docs/handover/tuesday-device-checks.md`, group B of the closure ledger.

## Scope, from the EDP §7 brief

- SRS-TRN-001..015, SRS-MSH-001..012, TRS-TRN-001..016, TRS §11
- SRS-NFR-REL-008/012, SRS-NFR-BAT-006
- AT-010/011/012/025

Also touched because TRS §11 names them:
- TRS-PROTO-012 (mesh authentication)
- SRS-SAF-002 (block applies to mesh)
- SRS-MED-017 (relays see opaque bytes only)
- SRS-NOT-002/003 and TRS-AND-006 (iOS opportunistic, Android foreground service)
- SRS-NFR-BAT-008 (a control to stop it)
- SRS-NFR-ENV-007 / TRS-ENV-006 (pause mesh under heat or low battery)
- SRS-NBY-008 and SRS-UX-002 (no mesh words in the UI)

**Out of scope:**
- The media pipeline (WP-07). The orchestrator carries text and control first; OBJECT_* frames ride it in WP-07.
- Venue rooms and their moderation, SRS-MSH-009 (WP-08).
- The remote kill-switch console, SRS-OPS-004 (WP-09). WP-06 provides the switch hooks only.

## Owner rulings at kickoff (2026-12-01)

1. **ADR-017 option A, with its package.**
   - The original frame travels untouched inside a per-hop MESH_RELAY envelope.
   - That envelope counts the hops left, sealed hop by hop.
   - Expiry is absolute.
   - Recipient tags rotate every hour, so relays can't tell who talks to whom.
   - The store-and-forward acknowledgement is checked against a commitment.
   - The register values arrive as CR-013, which the owner accepts separately.
   - G-07 reviews the derivations before relaying goes beyond his phones.
2. **A phone passes on other people's sealed messages by default while Visible Nearby is on.**
   - It pauses on low battery or heat (SRS-NFR-ENV-007).
   - It has a plain off switch in settings (SRS-NFR-BAT-008).
   - Off means no relaying and no holding for others; the phone's own messages are unaffected.

## Owner rulings after S5 (2026-12-02)

1. **ADR-017 stays at option A.** RR-8 is accepted as corrected in ADR-017. TRS-PROTO-012 is read as "never above the sender's authenticated budget or the ceiling".
2. **A new slice S5b adds per-neighbour relay limits** (SRS-MSH-010) before any mesh wiring.
3. **The quality bar is "better than the large messengers", and it is measured, not claimed.** Two quality slices, Q1 and Q2, come **before** S5b, S6 and the remaining wiring. Every performance requirement stays unproven until it is measured on the owner's reference phones.
   - **Q1 (Android):** debug builds and the instrumented suite fail on disk or network work on the main thread (StrictMode), and on cryptography on the main thread (a guard on the installed crypto backend). Covers SRS-NFR-PERF-004.
   - **Q2 (iOS):** the store, the chat runtime and the crypto move off the main actor onto one serial queue, so the screens only draw. Debug builds assert it. Covers SRS-NFR-PERF-004.
     Q2 done 2026-12-02 (#154, the chat lane); Q2b done 2026-12-04: boot, the Nearby desk and the Profile tab on a second serial lane (the desk lane, which never does network), the wipe behind both lanes, and debug builds assert on any key, store or media work on the main thread. SRS-NFR-PERF-004 is `implemented` on both platforms (owner, 2026-12-04); `tested` waits for the reference phones.
   - **Later quality slices**, each with its dependency named before it is added: start-up and scroll benchmarks in CI (SRS-NFR-PERF-001/002/003), and an owner device sheet for latency, battery, soak and a crowded room (SRS-NFR-PERF-006, SRS-NFR-BAT-004, SRS-NFR-REL-010/011).
4. **Raising the crash-free launch bar** above the spec's 99.5% (SRS-NFR-REL-002) needs a change request. It is not changed here.

## Owner ruling on the mesh switch (2026-12-07)

The person's mesh switch (SRS-NFR-BAT-008), the "help relay" control:

1. **Off on a fresh install.** Off means the load is paused: the phone still receives messages meant for it and never forwards anyone else's.
2. **Offered once, in plain words,** the first time the person turns Visible Nearby on, for example: "Help messages reach people nearby? Uses a little battery. You can turn this off anytime." The answer is kept, and the switch can be changed at any time.
3. **Not offered at all until G-07 has passed,** because relaying for people beyond the owner's phones waits on that review.
4. **Default-on inside venues** may be proposed later by a change request, if venue tests after G-07 show the mesh is too sparse.

**Built 2026-12-07 (S7b/S8b), on both phones:**
- `MeshSwitch` (stored choice, off by default; offered once; an unreadable row is off and never asks again).
- `MeshGate` (closed until G-07, flipped only by a pull request citing the owner's sign-off).
- The choice feeds `MeshLoadPolicy`, so with the gate closed the mesh is paused whatever is stored.
- The on-screen offer and switch are drawn when the gate opens; until then nothing is shown, as ruled.

Reasons: off costs the person nothing; relaying spends their battery and radio on strangers' traffic, so privacy by default applies; and an active Android mesh needs a permanent notification (TRS-AND-006), which a default-on switch would show unasked.

## Slices

Every slice follows the WP-05 pattern:
- a Go reference;
- a vector family under `test-vectors/transport/`, replayed byte for byte (or step for step) by Go, Java and Swift;
- then the app wiring;
- the trace matrix updated in the same commit.

### Both phones together (owner instruction, 2026-12-18)

**Rule:** a slice is done only when it has landed on **Android and iPhone in the same pull request**, both checked against the same golden vectors or the same tests. The only exceptions are things that exist on one platform by nature (an Apple build rule such as Xcode 27, Android's Wi-Fi Aware), and the slice says so. Platform-specific UI work that has only one half done stays on its branch, unmerged (example: `ui/lists-v2`, parked 2026-12-17 with Android done and iPhone not).

**Parity check, 2026-12-18, against the code on main:**

| Slice | Building block | Android (Java) | iPhone (Swift) |
|---|---|---|---|
| S1 | `RouteHealth` | yes | yes |
| S2 | `PeerRoute` (orchestrator) | yes | yes |
| S3 | `RoutePolicy`, `FrameSender` | yes | yes |
| S4 | `FrameDedup` | yes | yes |
| S5 / S5b | `MeshRelay`, `MeshLimiter` | yes | yes |
| S6 | `StoreForward`, `HeldStore` | yes | yes |
| S7 / S8 | `MeshLoadPolicy`, `KillSwitches`, `RouteBook` | yes | yes |
| S7i/S8i, S7j/S8j | `ScanDutyCycle`, `RescanLadder` wired | yes | yes |
| S9a | `StreamReader` | yes | yes |
| S12a / S12b | `TransportMetrics`, forward-compat vectors | yes | yes |
| S9b (Wi-Fi discovery, links, Nearby, consent, counts) | built on both (#201); the radio disclosure updated with the owner's wording, 2026-12-19 | twin tests | twin tests |
| S11a | `QrBootstrap`, `QrTokenBook` (the code itself) | yes | yes |
| S11b (engine) | `Rendezvous`: token sent and checked in the sealed link (#203) | twin tests | twin tests |
| S11c1 | `QrImage`: the code drawn as a QR and read back | twin tests | twin tests |
| S11c2a | `NearbyEid`: the real rotating EID in every HELLO (ADR-020) | yes | yes |
| S11c2b | `MeetByCode` over both engines; the "Your code" sheet | yes | yes |
| S11c2c | The "Scan their code" sheet: camera, read, met / not confirmed | yes | yes |
| S11d1 | The safety number in production code, and its screen | yes | yes |
| S11d2a | The safety code (CR-020): register, codec and vectors | yes | yes |
| S11d2b | Show and scan the safety code; the kept Verified mark | yes | yes |
| S10 | iPhone-to-iPhone peer-to-peer Wi-Fi on every Bonjour listener, browser and link (#248); Android Wi-Fi Aware on Android 13+ as a second local lane (AwareDirectory, AwareSockets, AwareRendezvous, LocalLanes), asked for once with one plain line, never in a loop; store paperwork drafted (`docs/privacy/fast-wifi-store-paperwork.md`) | unit tests (rendezvous, permission table); real phones owner-run | unit test; real phones owner-run |


- One policy object per path, from the frozen TRS §23.4 values:
  - `RETRY_BUDGET_PER_PATH` (5);
  - `RETRY_BACKOFF` (1 s base, ×2, jitter, 60 s cap);
  - `CIRCUIT_BREAKER` (open after 3 failures, half-open after 30 s).
- Jitter comes from an injected source, so vectors are exact.
- An optional fast path whose circuit opens, or that the OS reports unavailable, is switched off on its own (SRS-NFR-BAT-006).
- Requirements: TRS-TRN-009, SRS-TRN-007, SRS-NFR-REL-008, SRS-NFR-BAT-006.
- Vectors: `transport/route_health.json`.

### S2: The orchestrator state machine (TRS §11, Figure 5)
- States: IDLE → BLE DISCOVER → SECURE SESSION → LOCAL ACTIVE → FAST LOCAL (after a healthy path test) → REMOTE RELAY (matched text only) → QUEUED → QR HANDOFF.
- Typed events; failures fall back down the same ladder with jittered backoff.
- No state reports success it does not have.
- The orchestrator is the **only writer of route state**; adapters report, they never promote themselves (EDP guardrail).
- Model-based tests cover every transition in the table, plus a generated walk of random event sequences checked against the invariants.
- Requirements: SRS-TRN-001/002/003/004/005/008/010, TRS-TRN-008, SRS-NFR-REL-012.
- Vectors: `transport/orchestrator_timelines.json`.

### S3: Frame route classes and send policy
- Every frame is classified as local-only, relay-eligible, mesh-eligible or control-only before routing.
- The frame's RELAY_ELIGIBLE and LOCAL_ONLY flags must agree with its class.
- A local-only frame offered to the internet relay fails with `ERR_TRANSPORT_LOCAL_ONLY_VIOLATION`.
- When every local path fails, local-only frames wait in the local outbox.
- The per-class table goes in the register with CR-013, so it is generated, not hand-written (ADR-004). Until CR-013 is accepted, S3 runs against the draft table.
- Requirements: TRS-TRN-001/011, SRS-TRN-009, SRS-MSH-005.

### S4: Multi-path dedup and identity-preserving migration
- Receiver-side dedup on (session id, message id), before any domain sees the frame, so the same message arriving over BLE, Wi-Fi, mesh and relay is delivered once.
- Session id, message id and sequence survive a path change.
- A frame is sent on two paths at once only where the dedup policy allows.
- A fault-injection suite covers:
  - path death mid-frame;
  - no route (the message is queued, never errored);
  - a flapping path.
- Requirements: SRS-TRN-005/006, TRS-TRN-008/010; AT-011 logic, AT-025 logic.

### S5: Mesh relay rules (ADR-017 A, values from CR-013)
- The MESH_RELAY envelope.
- The hop, ceiling, expiry, skew, dedup, block, size and class drop rules.
- Rotating tags.
- Adaptive connection limits: moved to S5b (owner ruling after S5).
- A **three-phone mesh simulation over loopback links**, with a dishonest relay.
- Requirements: SRS-MSH-001..005/010/011, TRS-TRN-013, TRS-PROTO-012, SRS-SAF-002; AT-010 logic.

### S5b: Per-neighbour relay limits (SRS-MSH-010, values from CR-014)
- A confined limiter per phone: forwards counted per fixed `MESH_RELAY_WINDOW_SEC` window, per neighbour (`MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW`) and in all (`MESH_RELAY_TOTAL_PER_WINDOW`); `MESH_RELAY_CONSTRAINED_PCT` of both under low battery or heat; nothing while paused; a `MESH_RELAY_NEIGHBOUR_TABLE`-bounded table evicting the least recently admitted neighbour.
- The relay step: the S5 checks, then the limiter for a forward only; a refused forward is `drop_limited`. Deliveries are never limited.
- The load (normal, constrained, paused) is an input; the OS signals and the off switch are S7/S8.
- Requirements: SRS-MSH-010, SRS-SAF-002 (RR-8); the input for SRS-NFR-ENV-007 / TRS-ENV-006.
- Vectors: `transport/mesh_limits.json` (limiter timelines and the composed step). Simulation: a flooding neighbour gets exactly the per-neighbour share forwarded; two neighbours share the total; constrained halves; paused delivers but never forwards; the next window restores the budget.
- Done 2026-12-04 (CR-014 in #157, the slice in the following pull request).

### S6: Store-and-forward (ADR-017 A, values from CR-013 and CR-015)
- Held opaque envelopes, with the quota per mesh tag (`STORE_FORWARD_QUOTA`), the tag cap (`STORE_FORWARD_TAGS_MAX`, CR-015) and the hold window = send time + `STORE_FORWARD_TTL_SEC` (CR-015 reading 1).
- The class-49 codec: a hold is kind 1, the commitment, the original frame; its header repeats the original's id and expiry with hop byte 1 (fresh) or 0 (released, for the recipient only); an ack is kind 2, the message id, the ack secret.
- Deletion on a commitment-checked acknowledgement (the recipient derives it from its own pair secret) or at the deadline plus skew; the holder adjacent to the recipient deletes, others keep to the deadline.
- Paused: no new holds, no offers, existing holds stay (owner decision 4). Offers are forwards gated by the S5b limits.
- UI wording that says "may arrive later", never "delivered" (SRS-MSH-007): moved to S7/S8 with the wiring (owner decision 3).
- Requirements: SRS-MSH-006/008/011, SRS-MED-017, TRS-TRN-013; SRS-MSH-007 stays with S7/S8.
- Vectors: `transport/store_forward.json` (the codec, the window, holder timelines, the recipient's receipt). Simulation: a message sent while its recipient is away is held past the mesh expiry, delivered once when the recipient appears next to the holder and deleted on its ack; a hold past its deadline is gone; quota, paused, blocked, two holders, a released copy.
- Done 2026-12-06 (CR-015 in #160, the slice in the following pull request).

### S7: Android wiring
- The existing BLE link and relay client become route adapters behind the orchestrator (Adapter + Strategy). Chat sends go through it.
- Queued / waiting-for-peer states appear in the conversation (AT-025).
- Mesh activity is stopped by the user control and paused under heat or low battery.
- A foreground service with a clear notification runs while mesh is active (TRS-AND-006, SRS-NOT-003).
- Kill-switch hooks.

- **S7a, done 2026-12-07:** the load input. `MeshLoadPolicy` turns the phone's own state into the limiter's load. Switch off or severe heat → paused; moderate heat, battery saver or the OS battery-low flag → constrained; otherwise normal. `MeshLoadSignals` reads the OS. Only states the OS reports are used, so there are no thresholds to calibrate; the mapping is the agent's and the owner may change it. Wiring it to the running mesh, the switch UI and its default stay with S7.

- **S7d/S8d, done 2026-12-08, the kill-switch hooks (SRS-OPS-004):**
  - `KillSwitches` and `KillSwitchState` on both phones, starting at the safe baseline (nothing killed; TRS-ARCH-010).
  - The remote relay job runs no pass while the relay is killed (messages stay queued), and is kicked when the switch is lifted.
  - A killed mesh stays paused (`MeshSwitch.allowsRelaying`).
  - **The Nearby-discovery hook, done 2026-12-08:** while Lumos has paused Nearby, Visible Nearby cannot be turned on, a running window is turned off and stored off, and the screen says so. Lifting the switch turns nothing back on by itself; the person turns it on again.
  - Still to do: mapping the signed package's key names onto the features (WP-08, names agreed then).

- **S7f/S8f, done 2026-12-08, the route book (first adapter step):**
  - `RouteBook` on both phones holds one orchestrator `PeerRoute` per conversation. Only it writes route state; adapters only report events.
  - Nearby chat reports Visible Nearby on and off and a matched person's consent link coming up. The desk reports their card leaving the feed as the link being lost. The relay job reports after each run whether the relay answered (waiting for the network or backing off means no).
  - "Here now" on the conversation screen is now the route being in a local session. This replaces the timer-based `NearbyPresence`, which is removed.
  - ~~Still to do: chat sends choosing their path through the orchestrator, and the queued / waiting-for-peer states in the conversation (AT-025).~~ Checked 2026-12-17: both exist. Text and receipts follow the S3 plan (handover 2026-12-08 §3). The conversation shows "Waiting to send" on the tick and the offline line (`ConversationPresenter.Offline` / `ConversationOffline`), tested on both phones with AT-025 tags. What remains is local-only media, with WP-07.

- **S7i/S8i, done 2026-12-17, the scan pace (SRS-NFR-ENV-007 / TRS-ENV-006, first stage):**
  - Found while scoping: with Visible Nearby on, both phones scanned for Bluetooth continuously. Android's `ScanDutyCycle` was built and tested but never in the scan path; the iPhone had none. The trace listed SRS-NBY-005 and SRS-NFR-BAT-001 as implemented on the strength of the unwired class.
  - `ScanDutyCycle` now wraps the radio scanner on both phones, so the register's `SCAN_WINDOW_FG_MS` windows apply.
  - The pace is asked at every scan window by the same rule as the mesh (`MeshLoadPolicy`): anything but a normal load runs the saving pace, the same on-window with the off-window stretched to the register's own `duty_min_pct`. No new value, no CR. No answer counts as saving.
  - Nearby says so while visible: "Your phone is saving power, so Lumos looks for people less often."
  - Still to do for SRS-NFR-ENV-007: deferring media (WP-07, when media exists); the owner's thermal and battery-saver scenario run on the reference phones before `tested`.
  - **Found, not fixed here:** the rescan ladder (TRS-ENV-003) is not wired on either phone. Nothing reports a finished scan cycle to it (`scanCycleCompleted` has no caller) and nothing reads its on-window. TRS-ENV-003 is marked `tested` on the class's own tests. Fixed in S7j/S8j below.

- **Owner ruling 2026-12-17, the rescan ladder's ceiling:** the register's top step (`max_steps` 3 at `step_pct` 50) would give 62.5% foreground duty, above `duty_max_pct` (60). The ladder stops climbing at the highest step inside the ceiling (step 2, 57%), computed from the register; no value changes.

- **S7j/S8j, done 2026-12-17, the rescan ladder wired (TRS-ENV-003):**
  - The scan cycle counts each on-window's sightings and reports the finished cycle to this session's ladder (on the store's thread); the next foreground on-window is the ladder's.
  - The ladder stops at `topStep()` (the ruling above), and a ladder window past the duty ceiling is refused for the base one.
  - The ladder never applies at the saving pace: staged degradation never spends more radio.
  - Android: a scan failure stops the cycle from the radio's callback thread, so the cycle's shared state is now volatile (SpotBugs found it once the cycle became multi-threaded in this slice).

### S8: iOS wiring
- The same on iOS.
- **S8a, done 2026-12-07:** the same rule in the shell. Low Power Mode stands in for the battery saver; iOS has no battery-low flag; serious heat → constrained, critical heat → paused.
- Mesh participation is opportunistic and foreground-bound (SRS-NOT-002). Nothing assumes it.

### S9: Local network path
- **ADR-018 decided 2026-12-17 (B: everyone on the same network). CR-017 accepted 2026-12-18** (`LAN_SERVICE_TYPE`, `LAN_INSTANCE_NAME_BYTES`).
- **S9a, done 2026-12-18, the stream reader (ADR-018 decision 3, build order steps 2 and 3):**
  - Frames back to back on one TCP connection, exactly as encoded, with no prefix. `StreamReader` in Go (the reference), Java and Swift returns each frame once whole, whatever the read sizes.
  - Each header is checked the moment its fixed bytes arrive. An over-bound declaration is refused before its payload is buffered. An unknown non-critical class passes, to be skipped, bounded by the largest class bound. The first bad header ends the stream.
  - Vectors: `transport/lan_stream.json`, 13 cases (whole, byte by byte, split in the header or payload, a frame and a half, the skippable class, and five endings with exact codes). Each platform also checks that every cut point of the same bytes gives the same frames.
  - Java's `Frame.validateHeader` and Swift's new `FrameCodec.checkHeader` are shared by decode and the stream, so the rule order lives in one place per platform.
  - S9b built on both phones 2026-12-19 (#201): NSD and Bonjour advertise and browse (random instance name, no TXT, Wi-Fi only), the TCP links, a second discovery engine in Nearby (one card per person; "On the same Wi-Fi" for a Wi-Fi-only card), consent items over whichever local link has the person, and the Wi-Fi counts. Owner approved the iPhone prompt wording and the card line on 2026-12-19.
  - Two link bugs found under CPU load and fixed (a hang-up could drop the last HELLO frame, both phones; a frame read just before the end could be dropped, Android).
  - The local-radio disclosure gained the Wi-Fi section in the owner's approved wording (version 2026-12-19.1). After merge: AT-011 on two real phones (owner).
- The ADR, written 2026-12-08, says: who the Wi-Fi path is for, what goes on the network, and the stream layout.
- LAN discovery over `_lumos._tcp` (NSD / Bonjour).
- The same HELLO v2 and sealed framing over TCP, with `LAN_CHUNK_PAYLOAD_BYTES`.
- Loopback tests on both apps.
- Requirements: TRS-TRN-007, SRS-TRN-003.

### S10: Fast local paths
- **Owner ruling 2026-12-29 (accepted "Yes to all these" on Claude's recommendations):**
  1. **Android Wi-Fi Aware on Android 13 (API 33) and newer only,** under `NEARBY_WIFI_DEVICES` with `neverForLocation`. Wi-Fi Aware asks for no location permission on any version. Android 8 to 12 phones keep Bluetooth and the same-Wi-Fi path (S9). Android 8 to 11 already need location for the Bluetooth scan itself (capped at API 30 in the manifest); that is unchanged.
  2. **iPhone to iPhone uses Apple's Network-framework peer-to-peer** (no Multipeer, AMD-006), with no new library.
  3. **Android to iPhone has no direct Wi-Fi.** It uses Bluetooth and, when both are on the same Wi-Fi, the S9 local network path (already built; the iPhone prompt was approved 2026-12-19). Over Bluetooth alone, text, profile cards and safety codes work fully. Photos and voice notes get a size cap and an on-screen "sending slowly" line. The cap's value comes by change request.
  4. **A declined Wi-Fi permission falls back to Bluetooth silently.** Lumos never re-asks in a loop. One plain line in Settings explains what the permission adds.
  5. **The fast Wi-Fi paths run only while Lumos is open on screen** in version 1. Bluetooth and mesh behaviour are unchanged (SRS-NOT-002, TRS-AND-006). Any background use comes later as an opt-in, by change request.
  6. **Store paperwork ships with the slice:**
     - plain-language permission texts (iPhone purpose strings, the Android "Nearby devices" explanation);
     - the local-radio disclosure gains its Wi-Fi Aware and peer-to-peer section;
     - the Play Data safety and App Store privacy answers say no location and nothing leaving the phone.
  7. **Real-phone proof is owner-run.** Phones:
     - Android 13 or newer (Pixel or Samsung);
     - Android 10 to 12;
     - an iPhone on iOS 17 or 18.

     Pairs: Android-Android, iPhone-iPhone, Android-iPhone. Each pair runs find, match, chat, the safety code to Verified, and a photo. Claude prepares the step sheet.
  8. **The privacy notice update** (safety code and the nearby permissions) is drafted as one document for the G-09 legal review.
  9. **CI:** a PR merges only with every check green, iPhone included. A shortage of hosted Mac runners is waited out. A self-hosted Mac runner is brought back to the owner, with costs, only if the shortage lasts more than about two days.
  10. **Order:**
      1. merge #218;
      2. the store paperwork (6) and the privacy notice draft (8);
      3. S10 on both phones;
      4. the step sheet;
      5. the owner's real-phone run.
- Android Wi-Fi Aware adapter: only after capability and permission checks, with sockets bound to the returned Network (TRS-TRN-005).
- Apple Network-framework peer-to-peer adapter; no Multipeer, per AMD-006 (TRS-TRN-006).
- The capability-absence matrix on the emulator: the baseline works with neither (AT-012, SRS-NFR-REL-012).
- **Real-hardware proof is owner-executed and stays unproven until run.**

### S11: QR handoff
- **ADR-019 decided 2026-12-17:** meet by code and safety-code checking; no lasting identifier in the code; the token is checked inside the sealed link; Android reads with CameraX and ZXing core (camera permission on tap only). Next: the CR for `QR_BOOTSTRAP_TTL_SEC`, then the slice. The safety-number screen is needed for the safety-code scan and does not exist yet.
- A small signed bootstrap payload, at most `QR_BOOTSTRAP_MAX_BYTES`, as the manual last resort (SRS-TRN-014, TRS-TRN-014).
- **S11a, done 2026-12-19, the code itself on both phones (no screens, no library), exactly as CR-018 lays it out:**
  - The payload is 38 bytes: version 1, kind 1 (meet; 2 reserved for the safety-code scan), the current 12-byte EID, a fresh 16-byte token, and the expiry as 8-byte big-endian Unix seconds, carried in the QR as binary with no text wrapper. No key, alias, photo or stored identifier (ADR-019 decision 2).
  - Decoding checks length, then version, then kind, before anything connects. The scanner refuses a code when now > expiry + `MESH_CLOCK_SKEW_SEC`.
  - The shown phone's `TokenBook`: one code at a time, its token accepted once and only before the expiry on that phone's own clock (`QR_BOOTSTRAP_TTL_SEC`, 180 s), forgotten when a new code is shown or Visible Nearby turns off; a wrong token does not use the code up; compared in constant time.
  - Go reference `protocol/qr`; vectors `transport/qr_bootstrap.json` (3 codec, 11 decode, 4 scan-expiry, 7 token timelines); Java `QrBootstrap` and `QrTokenBook`; Swift `QrBootstrap` and `QrTokenBook`, each replaying the same file.
  - **CR-019 accepted and applied 2026-12-19:** the token travels in a new class, `QR_RENDEZVOUS` (code 8, control: this link only, never queued or meshed), outside the consent gate like HELLO (its own check is the token book).
- **S11b, done 2026-12-21, the token in the sealed link on both phones (#203; no screens yet):**
  - The scanning phone dials the code's person (again, even if they are already on a card: the engine remembers which radio address each verified EID answered at), sends the token as the first sealed `QR_RENDEZVOUS` frame on the keyed link, and waits for the echo.
  - The shown phone accepts the token once, before its own expiry, echoes it sealed and reports who scanned it. A wrong, used or expired token closes the link with nothing kept; an expired code is refused before anything connects.
  - `Rendezvous` holds all of it, handed out as `engine.rendezvous()` (iPhone `engine.rendezvous`). Twin tests on both phones: meets once even when already on a card; a wrong token is refused and the real code still works; an expired code is refused; a phone showing no code accepts nothing; the token never crosses the radio in clear.
  - The Android engine was split to stay within the class budget (TRS-CODE-004): the radio and identity interfaces now live in `DiscoveryRadio` and `DiscoveryIdentity`.
- **S11c1, done 2026-12-21, the picture layer on both phones (no screens yet):**
  - Android `QrImage` draws the payload as one QR byte-mode segment (ISO-8859-1, the QR default, which maps every byte to itself; the character set is not named to ZXing, so no ECI header), medium error correction, four-module quiet zone. New dependency: ZXing core 3.5.4 (Apache-2.0, owner-approved 2026-12-19), recorded in the catalogue, the toolchain manifest (with its SHA-256), the shipped third-party notices and the SBOM.
  - iPhone `QrImage`, no dependency: Core Image draws the code.
  - **One reader on every platform, `QrSegments` (Go reference, Java, Swift; vectors `transport/qr_segments.json`).** Both phones read a code's data codewords with it: Android from ZXing's raw bytes (the version found from the codeword count and error-correction level), iPhone from the `CIQRCodeDescriptor`. Core Image may draw a run of digits or capitals in numeric or alphanumeric mode, or Shift-JIS pairs in Kanji mode, and ZXing writes an ECI header when a character set is named; the first version of this slice read byte segments only, and CI caught it on the iPhone (`text_wrapped`). All four data modes now read back to their bytes and ECI designators are read past; structured append, FNC1, Hanzi, cut streams, out-of-range values, no bytes or more than `QR_BOOTSTRAP_MAX_BYTES` refuse the code. 32 cases (14 read, 18 refused), written by a segment writer separate from the reader.
  - Both only carry bytes; `QrBootstrap` still decides whether they are a valid code, after reading and before anything connects.
  - Twin tests replay every payload in `transport/qr_bootstrap.json` (codec and decode cases, malformed ones included) through a drawn picture and back, byte for byte: Android at three pixel sizes through ZXing, plus a mixed-mode drawing (ZXing's compact encoder, as Core Image draws) that reading byte segments alone gets wrong, plus a check that Android's own codes are one byte segment with no ECI; iPhone through Core Image's own detector, independent of the reader under test. Go, Java and Swift replay `qr_segments.json`; empty or oversized payloads are never drawn on both phones.
  - Store check of the approved libraries (2026-12-22, owner ask: no store hurdles, future-proof). ZXing core has no native code, so Play's 16 KB page-size rule (mandatory for updates from 1 Feb 2027) cannot touch it; it is in upstream maintenance mode, accepted because the QR standard is fixed, Apache-2.0 lets us patch it, and the reading logic is now our own `QrSegments`. CameraX: the current stable is 1.7.0 (18 Nov 2026), so S11c2 takes 1.7.0, not the 1.6.2 approved on 2026-12-19; its two native libraries were measured (64-bit, arm64 and x86_64): every LOAD segment 16 KB aligned, and the one library whose GNU_RELRO end is not 16 KB aligned (`libsurface_util_jni.so`) shares that page with no writable data, so the runtime crash case does not arise. Lazysodium 5.2.0's `libsodium.so` measured the same way: aligned, safe. iPhone: swift-sodium is not on Apple's list of SDKs needing a privacy manifest and signature, and the QR and camera work uses Apple frameworks only.
- **S11c2a, done 2026-12-25, the real rotating EID on both phones (ADR-020, owner ruling the same day):**
  - Building the screens showed every HELLO still carried an all-zero EID, so a scanner could not tell one phone from another. ADR-020 (owner's choice A): a fresh 32-byte secret each time Visible Nearby turns on, kept only in memory and wiped when it turns off; `K_adv` and each epoch's EID come from the vector-pinned `Adv` derivation.
  - `NearbyEid` on both phones; `NearbyIdentity` builds every HELLO at link time with that moment's EID (`Hello.Fields.withEid` / `withEID`); discovery starts the session before the first HELLO and ends it after the last. Android keeps advertising UUID-only; the iPhone never puts an EID on air (ADR-002).
  - Twin tests: zeros outside a session; the shared derivation of the session's secret for now's epoch; one EID all epoch and a new one at the boundary; a new session shares nothing with the last; stopping wipes the key; a real HELLO (Android through a full link, iPhone parsed off the wire, v1 and keyed v2) carries the current EID and the next epoch's after the boundary.
- **S11c2b, done 2026-12-25, one code over both engines and the "Your code" sheet on both phones:**
  - `MeetByCode` (both phones) combines each engine's `Rendezvous` (now behind the `MeetDesk` seam): one fresh token goes to every engine and the first to accept it takes it off the others, so a code still works exactly once; a scan goes to every engine that takes it, the first "met" wins and the rest forget it silently, and "not confirmed" comes only when every engine has given up. A code carries the current EID, is made only while Visible Nearby runs, and is replaced at its expiry or the EID's epoch end, whichever is first.
  - "Your code" (Android bottom sheet, iPhone sheet), opened from "Show my code" while Visible Nearby is on. The code sits on a paper card in the Daylight paper and ink tokens in both themes (16:1), sized from the space the sheet gets (width less margins, at most 45% of the height) at a whole number of pixels per module; a live "New code in m:ss" countdown; a "Connected" state when someone's phone is accepted; full screen brightness while a code shows, given back on close. Logic in `ShowCodePresenter` / `ShowCodeModel`, twin-tested.
  - Android instrumented test: the real sheet on the emulator; the code lies wholly on screen, is square and at least a third of the screen's width, and the code card's own drawing, at its size on screen, decodes through `QrImage` to the EID and token handed out (CI's ATD emulator image returns black screenshots, so the card draws itself). The sheet closes with its screen, so a turned or closed screen never leaves a countdown drawing into a dead window.
  - Still to do (S11c2c): the scan screen on both phones (Android CameraX 1.7.0; iPhone AVFoundation), the camera permission asked only on the tap, the met / not-confirmed outcomes on screen, and the safety-number screen.
- **S11c2c, done 2026-12-25, "Scan their code" on both phones:**
  - Opened from "Scan a code", under "Show my code", while Visible Nearby is on. The camera is asked for only on the tap on "Allow camera" (Android through `FeaturePermissions.MEET_BY_CODE_SCAN`; iPhone through `NSCameraUsageDescription`); a no turns the sheet to "The camera is off for Lumos" with "Open Settings", and showing one's own code still works.
  - The viewfinder is the same square "Your code" draws (Android `CodeSide`, shared by both sheets; iPhone the same rule), with the picture clipped to the extra-large corner and white corner marks over it. The camera runs only while the sheet is open (Android: bound to the sheet's lifecycle; iPhone: the session stops on close); nothing is recorded, saved or sent.
  - Android: CameraX 1.7.0 preview plus a keep-only-latest analysis; `QrImage.readFrame` reads each frame's brightness plane, padded rows included. iPhone: AVFoundation's QR detector, read through the same `QrImage`/`QrSegments` path.
  - `ScanCodePresenter` / `ScanCodeModel` (twins) hold every rule: bytes that are not a Lumos code, or a code past its expiry plus the allowed clock skew, only change the hint; the first good code stops reading and goes to `MeetByCode`; "Connected", or "Not confirmed" with "Try again"; a refused code is not retried by itself; closing while connecting lets it go.
  - New dependency CameraX 1.7.0 (Apache-2.0, owner-approved 2026-12-19 at 1.6.2; 1.7.0 after the store check). It brings Media3, Guava, Dagger and small annotation libraries with it, all Apache-2.0 except Checker Framework qualifiers (MIT); every one is named in the notices, the MIT text reproduced. The 16 KB check (`tools/pagecheck`) runs on the built APK in CI.
  - Android instrumented test: the real sheet without the camera permission; nothing is asked before the tap, the tap asks for exactly the camera, a no shows "Open Settings" wholly on screen; with Visible Nearby off the camera is not asked for at all. The emulator has no camera to point at a code, so reading is covered by the padded-frame test and the presenter tests; a person-to-person check on two real phones is still to do.
  - Still to do (S11d): the safety-number screen and its safety-code scan (`KIND` reserved in CR-018).
- **S11d1, done 2026-12-26, the safety number on both phones:**
  - The derivation moves out of the conformance tests into production code: Java `com.lumos.protocol.safety.SafetyNumber`, Swift `LumosProtocol.SafetyNumber`, the twins of Go `protocol/crypto/safety`. The conformance tests now replay `test-vectors/crypto/safety_number.json` through them, in both argument orders, and check a wrong-length key is refused.
  - `ChatStore.safetyNumber(matchId)` on both phones: this device's identity and the identity the match pinned, so both phones show the same number and it changes only when an identity does (TRS-CRY-004). Derived on the worker (Android) / chat lane (iPhone).
  - "Safety number" is now first in each chat's safety menu, above Unmatch and Block. The sheet shows one card: the six emoji large, a hairline, then the sixty digits in four rows of three groups of five, in tabular figures. `SafetyNumberText` (twins) holds the layout and the spoken sentence; Android shrinks the digits and emoji only when a row would not fit its column, iPhone scales each one-line row the same way, so the number is whole on any phone at any text size. A screen reader hears the whole number in order.
  - Tests: Java conformance (vectors through the production class), `SafetyNumberTextTest` (4) and its iPhone twin `SafetyNumberTextTests` (4); `SafetyNumberInstrumentedTest` on the emulator (offered first as a 64 dp row; four rows of three that read back as the digits; every group within its column and on screen; the spoken sentence; Done closes).
  - Still to do (S11d2): scanning the other person's safety code instead of reading it, by CR-020 (**accepted 2026-12-27**): the 42-byte kind-2 code (nonce, HMAC tag keyed by the pair's safety digest, expiry), `SAFETY_CODE_TAG_INFO` and `SAFETY_CODE_TAG_BYTES` into the register first, then the codec with a vector family on Go, Java and Swift, "Show my safety code" / "Scan their code" on the safety-number screen of both phones, and the "Verified" mark kept sealed per chat (option A), cleared if that person's identity changes.
- **S11d2a, done 2026-12-29, the safety code in the protocol:**
  - CR-020's two values are in the register (`SAFETY_CODE_TAG_INFO` = `lumos/safety-code/v1`, `SAFETY_CODE_TAG_BYTES` = 16, neither overridable), with codegen for Go, Java and Swift; `constants_hash` is now `sha256:8769efcb…` and is recorded in CR-020.
  - The safety code on all three platforms: Go `protocol/qr/safetycode.go` (the reference), Java `com.lumos.protocol.qr.SafetyCode`, Swift `LumosProtocol.SafetyCode`, and the pair's combined safety digest exposed by each `SafetyNumber` (`safety.Combined`). 42 bytes: version, kind 2, nonce, tag, expiry; the check reports an expired code before it looks at the tag, and compares tags in constant time.
  - New vector family `test-vectors/transport/safety_code.json`: 3 codec cases (both phones of a pair make the same code; a fresh nonce changes it), 9 decode cases (a meet-by-code QR is not a safety code), 9 check cases (match from either side, within the skew; any changed byte of tag, nonce or expiry, or another pair, is a mismatch; expired is reported first). Replayed in Go, Java and Swift; a shape test holds the 42 bytes and that no key or digest appears in a code.
  - Still to do (S11d2b): "Show my safety code" and "Scan their code" on the safety-number screen of both phones, and the kept Verified mark.
- **S11d2b, done 2026-12-29, show and scan the safety code; Verified:**
  - The conversation record gains an optional trailing Verified byte, written only when set, so every stored row reads as before (not verified) and no schema version changes. Re-pinning the same identity keeps the mark; another identity drops it. Android `ConversationChecks` (split out of `ChatStore` for TRS-CODE-004) and iPhone `ChatStore` hold the digest, the mark and the safety number.
  - `SafetyCodes` (twins): a fresh code per show (new nonce, `QR_BOOTSTRAP_TTL_SEC` life); a scan says match (and marks the chat Verified), mismatch, expired, or not a safety code. Only a match writes anything; a mismatch never blocks (owner's choice, 2026-12-27).
  - The safety-number sheet shows "Verified" once checked, and "Scan their code" / "Show my code" (stacked, full width). They open one safety-code sheet with two tabs (`SafetyCodePresenter` / `SafetyCodeModel` twins): the code on Daylight paper at the shared square with a countdown and full brightness; the camera asked for only on the tap and running only while reading; "Verified" or "Safety numbers don't match" with Try again. The chat header shows a Verified shield beside the name, spoken as "…, Verified".
  - Shared now by every code screen: Android `QrPicture`, `QrCamera` and `CodeSide` (in `com.lumos.app.qr`); iPhone `CodePicture`, `CameraReader`, `CameraPreview`, `CornerMarks`.
  - Fixed on the way: in the dark theme the "Connecting…" words over the camera on "Scan their code" (#208) were near-black on a dark veil; the words over the camera are now white in both themes.
  - Tests: `SafetyCodesTest` / `SafetyCodesTests` (5 each) through real stores (Alice shows, Bob scans: only Bob's chat is Verified; someone in between, a changed byte, an expired code, another QR never verify; re-pin rules; old rows read as not verified); `SafetyCodePresenterTest` / `SafetyCodeModelTests` (6 each); `SafetyCodeInstrumentedTest` on the emulator (the shown code reads back from the card's own drawing; the scan tab asks nothing before the tap; a wrong code says "don't match", the right one says Verified and the header gains its tick).
  - Verified has one way out on both phones: "Done" closes the sheet, so the sheet's "Close" is hidden there (found by the first safety-screen tour; `SafetyCodeInstrumentedTest` checks that Close stays on a mismatch and is gone on Verified).
  - The screens workflow photographs the safety screens on both phones: Android `SafetyTourInstrumentedTest` (chat, shield menu, safety number, My code, the camera question, scanning, mismatch, Verified, the chat and safety number once Verified, over a scripted chat; the camera is granted to the test app only for the scanning shot) and iPhone `testSafetyScreensGallery` (the same up to the camera question, at the default and the largest text size) over `ScreenGallery`, a debug-only scripted chat opened by `-lumosGallery` and never compiled into the App Store build.
  - `SafetyLargeTextInstrumentedTest`: at Android's largest text size (200%), every digit group still fits its column, the emoji fit their line, the actions and tabs show their whole words, and the shown code stays a square within the screen.
  - Still to do: the person-to-person check on two real phones.
- Any QR library needs its name, version and licence stated before it is added. iOS needs none.

### S12: Capability memory and diagnostics
- Capability memory that is short-lived and scoped, with no cross-user tracking (SRS-TRN-011, TRS-TRN-016).
- Diagnostics only in non-production builds.
- Privacy-scrubbed transport metrics that never log payload content (SRS-TRN-015, TRS-TRN-015).
- **S12a, done 2026-12-08, the transport counts on both phones:**
  - `TransportMetrics` is owned by the route book. It holds counts only, since the app started, in memory: nearby items sent, failed and repeats dropped; links up and lost (on the change, not each report); relay runs answered or not.
  - It records no person, conversation, message, time, address or payload.
  - Shown as one plain line under the build line on the Profile tab, in debug builds only (SRS-TRN-015).
  - The apps still log nothing (lumoslint's no-logging rule).
  - Still to do: capability memory (with S10) and counts for the Wi-Fi path (with S9).
- **S12b, done 2026-12-18, forward compatibility and the trace brought up to date:**
  - New vectors: `session/hello_exchange.json` gains `forward_compat`, a later version's HELLO and HELLO_ACK with every capability bit set. Go, Java and Swift must each accept them and report the bits exactly as sent (SRS-TRN-013). Before this, the behaviour was right but nothing tested it. Every existing vector byte is unchanged.
  - SRS-TRN-013 and SRS-TRN-012 are linked to the cross-language suite that already runs in CI (the frame-level skippable and minor-version cases, the major-version refusals, the crypto known answers, the suite-completeness checks), now `tested`.
  - SRS-TRN-015 and TRS-TRN-015 are linked to S12a's counts, the debug-only display and the no-logging lint, as `implemented`. Still to do: the release-build inspection (owner), and the Wi-Fi adapter's counts (S9).

### S13: WP-06 close
- Full regression of WP-01..05.
- The evidence pack.
- Owner rows ready for execution:
  - AT-010 on three phones;
  - AT-011 Bluetooth→Wi-Fi migration on phones;
  - Wi-Fi Aware on supported hardware.

## Guardrails (EDP §7 "Known traps", restated)

- Only the orchestrator writes route state. No adapter may promote itself.
- Mirror-send only where dedup policy permits.
- iOS mesh participation is opportunistic. Do not build features that assume it.
- Local-only media never reaches the internet relay (SRS-TRN-009). This is already enforced at the relay; S3 enforces it again at the sender.

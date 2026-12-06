# Handover: WP-06 Q2b, S5b and S6 (work of the second Claude account, 3 to 6 December 2026)

**For:** the Claude account that develops Lumos day to day. **From:** a second Claude account that worked on this repository from Abhi's laptop between 3 and 6 December 2026 and then stopped developing, on the owner's instruction, to audit its own work and hand over. **Status at handover:** everything below is merged on `main`; nothing is in flight; the laptop checkout at `C:\lumos-fresh` equals `origin/main`.

Read in this order: this page, then `AGENTS.md` §7 (the state of the repository), `docs/plans/wp06-plan.md` (S5b and S6 sections, the owner rulings), `docs/adrs/ADR-017-mesh-envelope.md` (the two rulings sections), `docs/change-requests/CR-014.md` and `CR-015.md`.

## 1. What was delivered, pull request by pull request

| PR | Merged | Title | What it is |
|---|---|---|---|
| [#155](https://github.com/DharAbhishekOrg/lumos/pull/155) | 2026-12-04 | Q2b (iOS): boot, the Nearby desk and the Profile tab off the main actor | The iOS quality slice: a second serial lane (`SerialLane` / `ChatLane`, `ios-app/shell/Sources/LumosAppShell/ChatLane.swift`) carries boot, the Nearby desk and the Profile feed; `MainThreadWatch` asserts in DEBUG that no store, key or media work runs on the main thread (XCTest opts out). SRS-NFR-PERF-004 moved to implemented; it stays unproven until measured on the owner's phones. |
| [#156](https://github.com/DharAbhishekOrg/lumos/pull/156) | 2026-12-04 | docs: AGENTS.md section 7 describes the repository as it is | §7 rewritten to the real state (what exists, what is unproven, what the gates are). No code. |
| [#157](https://github.com/DharAbhishekOrg/lumos/pull/157) | 2026-12-04 | CR-014: mesh relay limits in the register (SRS-MSH-010) | Five register values for the relay limits (window 60 s frozen; per neighbour 20; total 100; constrained 50 %; neighbour table 64), the CR, every vector regenerated for the new hash. |
| [#158](https://github.com/DharAbhishekOrg/lumos/pull/158) | 2026-12-04 | Q2b: the parked-queue test restarts both phones before expecting them to meet | A flaky discovery test fixed on both platforms: the engine remembers refusals for the presence age-out, so the test restarts both phones before expecting them to meet. |
| [#159](https://github.com/DharAbhishekOrg/lumos/pull/159) | 2026-12-05 | WP-06 S5b: per-neighbour mesh relay limits (SRS-MSH-010) | `MeshLimiter` in Go, Java and Swift (`protocol/transport/meshlimit.go`, `MeshLimiter.java`, `MeshLimiter.swift`): forwards counted per fixed window, per neighbour and in all, the constrained share, paused forwards nothing, a bounded neighbour table; `MeshRelayStep` composes it with the S5 checks; `transport/mesh_limits.json` replayed on three platforms; flooding-neighbour simulation. |
| [#160](https://github.com/DharAbhishekOrg/lumos/pull/160) | 2026-12-06 | CR-015: store-and-forward tag cap, quota scope and hold window (SRS-MSH-006) | `STORE_FORWARD_TAGS_MAX` = 32 (8..128); the `STORE_FORWARD_QUOTA` note corrected to "per mesh tag"; the owner's five S6 readings recorded (hold window, hop byte, who deletes on the ack, paused, where the wording lives). |
| [#161](https://github.com/DharAbhishekOrg/lumos/pull/161) | 2026-12-06 (655d5c3) | WP-06 S6: store-and-forward - held envelopes, the commitment-checked ack, quota and TTL (SRS-MSH-006/008) | The held-envelope store on three platforms with one vector family; see §3. Includes the audit follow-ups of §5. |
| [#162](https://github.com/DharAbhishekOrg/lumos/pull/162) | 2026-12-06 (3170669) | Q2b audit: wipe destroys chat keys on the chat lane, the main-thread check is live in Staging, no refusal memo (SRS-SAF-002) | The three #155 defects of §5, fixed; Swift only. |

Earlier in the same stretch, on the owner's instruction, this account also kept the laptop in step with GitHub (both repositories) and set up Python 3.13 with the research packages for the AutoBot repository; that is outside Lumos and recorded in that repository's notes.

## 2. Owner decisions taken during this work (binding; do not re-open without the owner)

- **CR-014 values** (2026-12-04, "balanced"): window 60 s frozen; 20 per neighbour, 100 in all per window; 50 % under constrained load; table 64.
- **S6 hold window** (2026-12-06): the hold deadline is the sender's send time + `STORE_FORWARD_TTL_SEC`, computed as `(original.expiry_seconds - MESH_FRAME_TTL_SEC) + STORE_FORWARD_TTL_SEC` and judged with `MESH_CLOCK_SKEW_SEC`. Live relaying still uses the mesh expiry.
- **S6 quota scope**: per mesh tag, plus the tag cap `STORE_FORWARD_TAGS_MAX` (least recently touched tag evicted whole).
- **S6 wording**: SRS-MSH-007's "may arrive later" is written by S7/S8 with the wiring. SRS-MSH-007 stays `not_started`.
- **S6 paused**: a paused phone keeps what it holds to the deadline or an ack, admits nothing new, offers nothing.
- **Class-49 hop byte** (accepted with the S6 plan): 1 on a fresh hold, 0 on a released copy; a non-recipient drops a 0 as `drop_spent`. Holders are the sender's direct keyed neighbours only.

## 3. S6 in one page (what the next slice builds on)

- **Codec** (`protocol/transport/storeforward.go`): a hold is `kind 1 | 32-byte commitment | the original frame`; its header is `HoldWrap(original)` (class 49, the original's message id and expiry, zero session id, hop byte 1). An ack is `kind 2 | message id | ack secret` (49 bytes) with header `AckWrap(id)` (hop 0, expiry 0). `HoldCheck` runs the checks in a fixed order (see the vector file's `notes`); `HoldReceive` adds the ack derived from the recipient's own pair secret. **The recipient never trusts the carried commitment.**
- **Store** (`protocol/transport/heldstore.go`): `HeldStore.Hold / Ack / Sweep / Offer`. Quotas per tag; tag cap; a hold goes on a matching ack or at deadline + skew; `Offer` releases every hold (hop 0) that passes the S5b limiter under the neighbour it came from. Ticks order every scan so the three platforms agree.
- **One correction found in simulation, recorded in ADR-017:** dedup gates the delivery only. A phone that relayed the text live still holds it; a second hold of one (tag, message id) is the store's `duplicate`.
- **Vectors:** `test-vectors/transport/store_forward.json` (register, codec + malformed shapes, window, nine holder timelines, 25 recipient receipts). Go replays it in `storeforward_vectors_test.go`, Java in `StoreForwardConformanceTest`, Swift in `StoreForwardConformanceTests`.
- **Simulation:** `protocol/transport/storeforward_sim_test.go` on the S5 mesh harness (`mesh_sim_test.go` gained `sendHeld`, `linkUp`, `disconnect`, `receiveHeld`).
- **Not done, by design:** nothing in the apps sends or holds class 49 yet. S7 (Android) and S8 (iOS) wire `MeshLimiter`, `HeldStore`, the load input (normal / constrained / paused) to the OS signals and the off switch, and write the SRS-MSH-007 wording. Device acceptance (AT-010, SRS-MSH-006's disappearance test, SRS-MSH-008's venue inspection) is owner-executed and unproven.

## 4. How to verify the state (all of this was run at handover)

```
go test ./...
go run ./tools/constantsgen -check
go run ./tools/vectorgen -check
go run ./tools/lumoslint -headers -constants -architecture -budgets
go run ./tools/tracecheck -base origin/main
.\gradlew.bat :protocol-conformance:test spotlessCheck :protocol-java:staticAnalysis :protocol-conformance:staticAnalysis --console=plain
```

Swift compiles only in CI (macOS job `swift conformance`, plus `format - Swift`); there is no Swift toolchain on the laptop.

## 5. Audit of this account's own work (6 December 2026)

Three independent reviews were run over #155/#158 (iOS concurrency), #157/#159 (register and relay limits on three platforms) and #161 (store-and-forward), looking for defects only. Findings and what was done about them:

**#157 / #159 (CR-014, S5b relay limits): no runtime defect.** The three limiters are step-for-step twins on every input class examined, including ones the vectors do not cover (integer widths, window boundaries, a clock going backwards, eviction ties, refusal paths). One test-coverage gap: CR-014 and CR-015 had not pinned their values and bounds in `tools/constantsgen/register_test.go`'s `goldenValues`, so a typo in a bound would have regenerated cleanly. Pinned in #161. One subtlety recorded, not a defect: the window reset runs before the paused check in all three ports, so a paused step in a later window does clear the counts.

**#161 (S6 store-and-forward): no defect.** Go, Java and Swift are rule-for-rule twins; the security questions (spoilt commitment, what a holder learns, memory bound, re-offer radio spend, released copies) all hold. Four observations were applied in #161 itself: the simulation's recipient now answers over the link the hold came on (as the reference and CR-015 say) rather than on every link; the Swift ack encoder refuses wrong-length inputs as Java does; the threat model records what the adjacent holder learns from the link-scoped ack and the dishonest-holder residual (a copy released with hop byte 1), both for G-07's list.

**#155 (Q2b iOS): three real defects, fixed in [#162](https://github.com/DharAbhishekOrg/lumos/pull/162).**
1. A data race introduced by #155: the wipe zeroed the live chat store's keys from the desk lane while the chat lane could still be reading them (the drain only orders the wipe behind work already queued; an open conversation keeps ticking). The keys now go on the chat lane, behind the wipe, and only once the wipe held.
2. The Staging build's main-thread assertion was inert: `MainThreadWatch`'s `#if DEBUG` lives in the shell package, which Xcode builds as Release under a configuration not named Debug, so the app target's `DEBUG` never reached it. The app now sets `MainThreadWatch.assertsInThisProcess` at launch under its own `#if DEBUG`, and the check fails fast at runtime. **Still unproven on a phone**: run a Staging build and confirm the first main-thread store access stops the process.
3. A safety regression: #155's per-session memo of block-list answers let a person blocked while both phones were visible complete their next HELLO and receive this phone's card (SRS-SAF-002), and diverged from Android. The memo is removed and a test covers the mid-session block.
Everything else in #155 was checked and found sound: boot ordering, Keychain and SQLite confinement, Core Bluetooth queue confinement, completion handlers, weak captures, the XCTest opt-out. #158's engine change (clearing presence on stop) is the true fix for the flake and holds on both platforms.

## 6. Process notes worth keeping (things that cost a CI round)

- **Trace stamps need the commit to exist.** `go run ./tools/tracecheck -stamp -auto -base origin/main` stamps the entries whose paths changed between `origin/main` and `HEAD`; run it after committing the code, then commit the matrix (squash-merge folds the two). A status change (not_started → implemented) is stamped by id: `go run ./tools/tracecheck -stamp SRS-X-001 SRS-X-002`. The matrix uses one-space JSON indentation; keep it, or the diff is the whole file.
- **lumoslint's literal rule** refuses any whole number ≥ 100 that equals a register value, including inside comments and vector generators (100, 300, 1800 are all register values). Use the generated symbol or a value under 100; `// lumoslint:allow-literal - reason` only where a literal is truly not a register value.
- **SpotBugs on Java records with `byte[]`** wants a compact constructor that clones and accessor overrides that clone (see `StoreForward.Hold`); Checkstyle then wants `@param` tags on the compact constructor.
- **Swift rounds:** SwiftLint 130 columns applies to the header line too; swift-format wants multi-statement closures and long calls broken one argument per line; `multiple_closures_with_trailing_closure` means pass the completion by name. Expect one CI round per Swift change.
- **Gradle** runs only from the Terminal panel (`.\gradlew.bat` at the repository root); the Bash tool's shell cannot open the Gradle daemon's loopback socket.
- **GitHub without `gh`:** the token from `git credential fill` works with the REST API for creating and squash-merging pull requests and for reading check runs; job logs need the signed redirect followed without the auth header.

## 7. Open items handed over (not started here, on purpose)

1. S7 Android wiring and S8 iOS wiring (the plan's next slices), including the SRS-MSH-007 wording and the load input.
2. The owner-executed device checks for Q2b (SRS-NFR-PERF-004 measurements) and the mesh (AT-010).
3. G-07 cryptographic review of the mesh derivations and what a holder sees (owner gate; unchanged by this work).

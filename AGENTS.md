# AGENTS.md — Lumos Implementation Contract (read every session)

You are implementing **Lumos**, a privacy-first proximity dating and venue-social
platform: native Android (Java 17), native iOS (Swift 6/SwiftUI), Go backend,
TypeScript admin console. This file is binding. Where it conflicts with anything
else except the baselined documents, this file and the documents win.

## 1. Source of truth (reading order)

1. `docs/Lumos_SRS_v1_1.pdf` — behavior (396 requirements, 33 acceptance tests)
2. `docs/Lumos_TRS_v1_1.pdf` — architecture, protocol, constants (§23), DFMEA (§22),
   code standard (§24), extensibility (§25) (252 requirements)
3. `docs/Lumos_EDP_v1_0.pdf` — ADR-001..004 full records, WP-01..WP-11 kickoff
   briefs (§7), owner-executed gates G-01..G-09 (§8)
4. Machine-readable equivalents (same content, easier to query):
   - `docs/requirements/srs_requirements_v1_1.json`
   - `docs/requirements/trs_requirements_v1_1.json`
   - `docs/acceptance/acceptance_tests_v1_1.csv`
   - `protocol/constants/lumos_constants.seed.json`

If prose and a numbered requirement conflict, the stricter privacy/safety/security
interpretation applies (SRS §2.4).

## 2. Binding decisions — do not re-open

- **ADR-001** Crypto: libsodium X25519 / Ed25519 / ChaCha20-Poly1305 / HKDF-SHA-256
  on all platforms; in-house X3DH-compatible + Double Ratchet state machines per the
  Signal specs, vector-proven. **libsignal is prohibited** (AGPL-3.0).
- **ADR-002** BLE: asymmetric advertising; canonical trust ONLY at authenticated
  GATT HELLO. Android 18-byte Service Data hint + scan response; iOS service-UUID
  only. Never attempt service-data advertising on iOS.
- **ADR-003** Recovery: content-only RecoveryRecord; identity keys hardware-backed,
  non-exportable, never escrowed; backups exclude all cryptographic state.
- **ADR-004** Every tunable value comes from generated constants
  (`/protocol/constants/lumos_constants.json`). No magic numbers anywhere.

## 3. Absolute prohibitions (release-blocking if violated)

- No placeholders, stubs presented as done, demo keys, fake billing, hard-coded
  success, fake telemetry, or unexecuted tests reported as passed (TRS-AI-002/008).
- Never claim BLE/radio interoperability, store approval, load results, legal or
  security sign-off. Physical-radio and third-party gates are **owner-executed**
  (EDP §8, G-01..G-09): deliver them "ready for execution" and mark the trace
  matrix `unproven`. The correct final state of such work is *ready, awaiting
  owner evidence* — say so plainly (TRS-AI-009/010/014).
- No plaintext profile/chat/media/keys in the backend, logs, analytics, push
  payloads or crash reports — ever (TRS-BCK-002, TRS-OBS-002).
- Local-only media/voice notes never touch the internet relay (SRS-TRN-009).
- No new dependency without stating name, version, license and why; ISC/MIT/Apache-2
  preferred; any copyleft requires explicit owner approval first.
- Never touch signing material, production credentials or `.env` secrets; never
  commit them (TRS-REP-005).

## 4. Per-session workflow

1. State which **work package** you are in. Work strictly by the WP kickoff brief
   (EDP §7). Do not start a WP whose entry criteria are unmet; do not drift scope.
2. Before coding, list the requirement IDs the change implements.
3. Small vertical slices ending in working, tested behavior (TRS-AI-013).
4. **Same-commit rule:** every code/test change updates
   `evidence/trace/trace-matrix.json` (status, code paths, tests, last_commit).
   A stale matrix is a CI failure by design.
5. Run the relevant tests and the protocol-conformance vectors before claiming
   anything. `tested` status requires an execution in this session's run.
6. Full regression of prior WPs at each WP close (TRS-AI-004/005).

## 5. Code standard (TRS §24 — lint-enforced)

Every source file starts with:

```
/*
 * Lumos - <module> / <one-line purpose>
 * Author: dhar.abhishek.email@gmail.com
 * Implements: <requirement IDs>
 * ADRs: <IDs or '-'>
 * Threading: <main-safe | serial-executor | actor | any>
 * Notes: <non-obvious intent, or '-'>
 */
```

Public APIs documented (Javadoc/DocC/godoc). Complexity ≤15/function, ≤800
lines/file, ≤500/class — all four enforced since WP-02 S5: complexity by each
language's own analyser, the file and class budgets by `lumoslint -budgets`.
TRS-CODE-004's exception clause is one optional extra header line, and the ADR
it cites must exist:

```
 * Budget-exception: class ADR-012 - <why THIS file needs the room>
```

There are none in the tree. Splitting the type is the first answer; an
exception is what you write when splitting it would be worse, and it is
reviewed as a decision rather than granted by writing a number. Zero analyzer warnings (Checkstyle+SpotBugs+Android Lint /
SwiftLint+Swift 6 strict / golangci-lint / ESLint+tsc strict). Patterns per TRS
§24.2: transports = Adapter+Strategy; routing/match/transfer/config = explicit
State machines with typed events (no boolean-flag state); Repository for data;
unidirectional immutable view state for UI; Command outbox; Circuit
Breaker/Backoff as policy objects; constructor injection, no mutable singletons.

## 6. When to stop and ask the owner

Stop — do not improvise — when you hit: a genuine ambiguity not resolved by the
documents (write an ADR draft first, TRS-AI-006); any need for credentials,
consoles, cloud resources, physical devices or spending; any temptation to relax
a P0; a failing gate you cannot fix within the WP's scope. Honesty about a gap
is success; papering over it is the only real failure mode.

## 7. Current state

- **WP-01 to WP-05 are closed.** Records: `evidence/wp0N/closeout.md`, each with
  a machine-readable twin. `evidence/wp01-05-closure-ledger.md` is what those
  five packages still owe: the agent's group is **empty**; 28 rows wait on the
  owner with phones, a BLE sniffer or the cloud (steps in
  `docs/handover/tuesday-device-checks.md`); 25 belong to WP-06..WP-11 by design.
- Active WP: **WP-06** (transport orchestrator, mesh, store-and-forward), kicked
  off 2026-12-01; the ordered plan and the owner's rulings are in
  `docs/plans/wp06-plan.md`. Done: S1 route health, S2 route state machine, S3
  send policy, S4 dedup and migration, S5 mesh relay rules (ADR-017 A, CR-013),
  S5b per-neighbour relay limits (CR-014), S6 store-and-forward (CR-015), the
  quality slices Q1 / Q2 / Q2b, and on both phones S7a/S8a mesh load input,
  S7b/S8b the help-relay switch (off, offered once, behind G-07), S7b nearby
  text, S7c honest reach line, S7d/S8d and S7e/S8e kill-switch hooks, S7f/S8f
  the route book (only the orchestrator writes route state; "Here now" is the
  route), S7g no network plumbing in UI copy, and S12a debug-only transport
  counts. Open: S9 LAN (waits on **ADR-018, proposed** 2026-12-08), S10 fast
  local paths, S11 QR, the rest of S12, S13 close. Relaying for others and
  previews beyond the owner's phones wait on G-07 (ADR-015, ADR-017); the
  reviewer's index is `docs/security/g07-review-dossier.md`.
- The Ed25519 gap WP-02 found (no `KeyPairGenerator` in Android's JCA) was
  resolved in WP-03: libsodium generates and signs on Android devices through
  the one-method `Hello.Signer` seam, JCA in JVM tests, CryptoKit on iOS
  (`evidence/wp03/closeout.md` §5.1). `PlatformKeyAlgorithmInstrumentedTest`
  remains the tripwire.
- Trace matrix (main at 2026-12-08): 648 entries — 140 `tested`, 94
  `implemented`, 414 `not_started`. All nine EDP §8 owner gates remain
  `unproven_owner`; no agent may advance one. Every performance requirement
  stays unproven until measured on the owner's reference phones (ruling
  2026-12-02); `SRS-NFR-PERF-004` is `implemented` on both platforms.
- **The repository ruleset is owner-held (ruling 2026-08-19).** Never modify
  branch protection and do not offer to. Required check names live in
  `docs/ci/required-checks.md`; `tools/cicheck` fails the build if a workflow
  job name drifts from that register, and a rename means the owner must edit
  the ruleset before the pull request can merge.
- Repo layout is the TRS §4.1 ten-root form. The handover pack's
  `requirements/`, `acceptance/` and `prompts/` directories were moved under
  `docs/` in slice S1; the original archive is retained at
  `docs/handover/Lumos_Codex_Handover_Pack.zip`.
- Toolchains are pinned in `tools/toolchain/toolchain-manifest.json`. **Java 21
  LTS since CR-002**; the Android module still compiles to Java 17 language
  level, deliberately. Swift is unavailable on the Windows authoring host by
  design; the iOS conformance runner, the iOS shell and the unsigned iOS app
  build on a GitHub Actions `macos-latest` runner, so a Swift change is
  verified by reading plus that job, never locally. One command runs every
  check a developer machine can run: `tools/bootstrap/check-all.ps1` / `.sh`.
- What exists after WP-05: the frozen register with tri-language codegen (no
  hand-written constant anywhere; a register change needs an accepted CR that
  records the new hash); the complete golden-vector suite, replayed byte for
  byte by Go, Java and Swift; a device-bound two-key identity per ADR-008;
  encrypted persistence at schema version 8 with a forward-only ladder, Room
  behind the cross-platform seam on Android and raw SQLite on iOS; the profile,
  its field policy, preview and encrypted photos; offline no-account onboarding
  behind an adult gate; the keys-first emergency wipe; BLE discovery with the
  authenticated HELLO v2 and sealed link frames (ADR-013..015); interest,
  consent links and the match moment (ADR-016); the `lumosd` backend (device
  registry, prekeys, envelope relay with quotas and rate limits, FCM/APNs wake
  pushes) on PostgreSQL and Redis with a docker-compose staging stack in CI;
  X3DH and Double Ratchet sessions, the outbox, receipts and ticks; nearby text
  over Bluetooth; the Midnight Aurora design tokens (CR-008); and the full CI
  stack with nine required checks, formatter gates included.
- **Both apps have real screens.** Android: `OnboardingActivity`, `HomeActivity`
  (Nearby, Matches, Chats, Profile tabs), `ConversationActivity`, `WipeActivity`.
  iOS: SwiftUI onboarding, the four home tabs, the conversation and wipe screens,
  over the `LumosAppShell` library, which never imports SwiftUI. Logic lives in
  plain-Java presenters and the Swift shell so it is tested on every CI run.
  Still do not assume a surface exists that you have not read.
- ADRs 005–017 are Accepted (`docs/adrs/README.md`); ADR-015 and ADR-017 need
  the G-07 cryptographic review before release. CRs 001–013 are Accepted
  (`docs/change-requests/README.md`); CR-003, CR-006 and CR-007 are accepted but
  not yet executed (WP-07 and after WP-05 respectively).
- **Not deployed:** the staging relay (`docs/ops/staging-deploy.md`, every
  command the owner's); FCM and APNs credentials; TestFlight builds are a manual
  workflow. The admin console is an empty shell until WP-08.

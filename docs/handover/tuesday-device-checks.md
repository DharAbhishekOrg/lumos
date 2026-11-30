# Tuesday: what to check on the laptop and the two phones

**For:** the owner, with the laptop, the Android phone and the iPhone.
**Why:** after the WP-01..05 closure, nothing is left that the agent can close
alone (`evidence/wp01-05-closure-ledger.md`, group A is empty). These steps are
group B: requirements whose own check is a person with real hardware.
**Record:** for each step, note pass or fail. A screenshot or a short note is
enough. The agent turns them into trace evidence afterwards.

## 0. Before you start

1. Laptop: `powershell -ExecutionPolicy Bypass -File tools\bootstrap\check-all.ps1` in the repository folder. It pulls `main` and runs every laptop check; the last line must read `ALL ... STEPS PASSED`.
2. Android: install the newest `android-shell-apks` artifact from the latest
   green `pipeline` run on `main`.
3. iPhone: install the newest TestFlight build.
4. On each phone, open **Profile** and scroll to the foot. The last line says
   `Lumos <version> · protocol 1.0 · constants <8 characters> · build <revision>`.

| # | Check | Requirement | Pass when |
| --- | --- | --- | --- |
| 0.1 | Both phones show a build line, and the revision matches the commit you installed | TRS-REP-007 | Version, protocol 1.0, constants and revision are all there |

## 1. Laptop (about 20 minutes)

| # | Step | Requirement | Pass when |
| --- | --- | --- | --- |
| 1.1 | On a clean checkout, follow the root `README.md`, section "Set up a fresh machine", steps 1 to 5 (skip the two Swift/iOS rows; they need a Mac) | TRS-REP-006 | Everything builds and every test passes, without needing anything the README does not say |
| 1.2 | Read the CI pipeline file and the gates list in `docs/ci` | TRS-CICD-001 | You agree every gate in the TRS is present |
| 1.3 | Look at the secret-scan job of the latest run | TRS-REP-005 | It ran over the full history and found nothing |

## 2. First launch and permissions (each phone, about 10 minutes)

Delete the app first, so this is a fresh install.

| # | Step | Requirement | Pass when |
| --- | --- | --- | --- |
| 2.1 | Open the app and finish onboarding | SRS-ONB-004 | No permission question at all until step 2.2 |
| 2.2 | Nearby tab: turn **Visible Nearby** on | SRS-ONB-004 | The Bluetooth question appears now, not before |
| 2.3 | Answer **Don't allow** | SRS-ONB-005 | Nearby says plainly that Bluetooth is not allowed and how to allow it; Matches, Chats and Profile still work |
| 2.4 | Allow Bluetooth in Settings, come back | SRS-ONB-005, TRS-AND-005 | Visible Nearby can be turned on |

## 3. Two phones find each other (about 10 minutes)

| # | Step | Requirement | Pass when |
| --- | --- | --- | --- |
| 3.1 | Both phones: Visible Nearby on, side by side | TRS-IOS-003 (first half) | Each shows **Someone nearby** within about a minute |
| 3.2 | On either phone, switch to Chats | SRS-NBY-003 | A bar says "You are visible to people nearby" with **Stop Nearby** |
| 3.3 | Tap **Stop Nearby** in that bar | SRS-NBY-017 | Visibility is off; the other phone's card goes within about 90 s |

## 4. From Nearby to a match (about 10 minutes)

| # | Step | Requirement | Pass when |
| --- | --- | --- | --- |
| 4.1 | Android: tap **Interested** on the iPhone's card | SRS-MAT-003 (AT-005) | The card says "Request sent..." |
| 4.2 | iPhone: look at Nearby | SRS-MAT-003 | "Someone nearby is interested" with only what Android chose to show people they are interested in |
| 4.3 | iPhone: tap **Not now** | SRS-MAT-004 | The request goes; Android shows nothing new |
| 4.4 | Android: tap Interested again later; iPhone: tap **Interested** | SRS-MAT-003, SRS-MAT-008 | Both phones say "It's a match" and show the **same** two emoji and colour |
| 4.5 | Repeat 4.1 to 4.4 the other way round (iPhone asks first) | AT-005 | Same result |

The chat after a match needs the relay, which is not deployed yet
(`docs/ops/staging-deploy.md`). The relay checks (SRS-RMT-001/002/003/006/018,
SRS-NFR-PERF-006, SRS-NFR-SEC-008, TRS-BCK-012) wait for that deploy.

## 5. Emergency wipe (each phone, about 5 minutes; use a test install)

| # | Step | Requirement | Pass when |
| --- | --- | --- | --- |
| 5.1 | Profile → **Emergency wipe** (Android) or Profile → Safety → **Emergency wipe** (iPhone) | SRS-SAF-009 | The screen lists what is lost and asks for the words |
| 5.2 | Type something else, tap **Erase everything now** | SRS-SAF-009 | Nothing happens except "Those words don't match..." |
| 5.3 | Type `erase everything`, tap **Erase everything now** | SRS-SAF-010 | Android closes; iPhone returns to the start. Opening again starts at onboarding |

## 6. Needs extra equipment (schedule separately)

| Requirement | What it needs |
| --- | --- |
| SRS-IDN-004, TRS-PROTO-009 | A BLE sniffer: 15-minute capture, the identifier rotates and carries nothing about the person (AT-003, G-01) |
| SRS-NBY-005, SRS-NFR-BAT-001 | A battery and radio trace over a session |
| TRS-TRN-002, TRS-TRN-003 | MTU and link-loss on real radios (walk out of range mid-request) |
| SRS-NFR-PERF-005 | Timing a preview on real radios (P75 under 3 s) |
| TRS-AND-006, TRS-IOS-009 | Screen off and app in the background with Visible Nearby on |
| SRS-IDN-001, SRS-NFR-SEC-003, TRS-IOS-007 | Confirming the keys sit in StrongBox / the Secure Enclave on these phones |
| TRS-PROTO-016 | A release-process audit, at the first release |

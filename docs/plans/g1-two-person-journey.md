<!--
  Lumos - docs/plans / G1: two people on one test device - the design for the next session.
  Author: dhar.abhishek.email@gmail.com
  Implements: TRS-TST-001
  ADRs: ADR-003, ADR-015, ADR-016
  Threading: n/a
  Notes: Written 2026-12-30 after the person journeys landed (#223, #224).
  The largest remaining gap in docs/acceptance/user-journeys.md. A plan, not
  a baseline. Android steps 1 and 2 are built (see Size and order).
-->

# G1: two people on one test device

## The gap

A match, a chat and a safety code need two people. Today that part is proven in three ways, and none of them is a journey on a device:
- **Logic:** `MutualConsentFlowTest` (two stores over one loopback link, JVM).
- **Per screen:** scripted sources, such as `NearbyStatesInstrumentedTest`.
- **Real phones:** your two-phone run.

## Why it is not a quick add

- **Android:** finding people starts only from a Bluetooth scan sighting. Discovery runs only while Visible Nearby's advertiser runs (ruling 2026-11-28). The host builds its radios inline in `AppHost.attach`. CI's emulator (API 30, ATD) has no Bluetooth, so the real app can never reach a second person there.
- **iPhone:** XCUITest drives the app from another process, so a test cannot reach into the app to add a peer.

## The design

### Android

1. **A radios seam in the host.** `AppHost` takes its three radios from a factory, the way the iPhone's `AppBootstrap` already takes `Radios(link:scanner:advertiser:)`:
   - `BleAdvertiser advertiser(...)`
   - `BleScanner scanner(...)`
   - `LinkRadio link(...)`

   The default factory builds today's `AndroidBleAdvertiser`, `AndroidBleScanner` and `AndroidGattLink`, unchanged. A test may set another factory before onboarding, like the existing `NearbyActivity.setHost` and `HomeActivity.setSource` hooks. The release build never sets it.
2. **Loopback radios, in the test source set only:**
   - **The advertiser** always starts.
   - **The scanner** reports one sighting: the second person's rotating ID.
   - **`connect`** wires a link to the second person's own `DiscoveryEngine`, and frames cross in memory in both directions.
3. **The second person,** built in the test from production classes, as `MutualConsentFlowTest` builds them:
   - its own identity and a temporary store;
   - its own `NearbyDiscovery` and `ConsentDesk`;
   - it answers HELLO, sends and answers interest, and accepts.
4. **The journey:**
   1. The real app is visible, and Aanya's card appears after a real HELLO.
   2. **Interested:** Aanya sees exactly what the asker chose.
   3. Aanya shows interest back.
   4. The match moment.
   5. The match in Matches.
   6. "Not now" tells nothing, and hiding tells nothing.
5. **What it cannot cover yet:** chat needs the chat stack, which needs a relay (G5). The journey stops at the match until the staging relay is deployed, or until the emulator can reach CI's `lumosd`.

### iPhone

The same, but inside the app:
- a **Staging-only** launch argument (`-lumosLoopbackPeer`, like `-lumosGallery`) gives the bootstrap loopback `Radios` and an in-app second person;
- the App Store build has no such switch.

The XCUITest then drives the same journey. It runs in `journeys.yml`.

## Size and order

1. **Android seam and loopback radios:** about half a day, with one or two emulator runs. **The seam landed on 2026-12-30** (#227: `ble/Radios`, `AppHost.setRadiosForTest`). **The loopback radios landed on 2026-12-31** (#229: `LoopbackNearby`).
2. **Android second person and journey:** about half a day. **Landed on 2026-12-31** (#229: `AanyasDesk`, `TwoPeopleJourneyInstrumentedTest`, three journeys, each in its own process). The first run found a crash on Android 8 to 12 (`Arrays.compareUnsigned`, fixed in the same PR).
3. **iPhone twin:** about a day, gated by Mac availability.

Each step merges on its own, and the seam first. It changes nothing in a release build, and the existing tests prove that.

## What could go wrong

- **The seam is a door into the host.** It is set only by test code: a static setter, null in the app. A lumoslint rule can forbid calling it from `main/`.
- **Timing:** the loopback link must deliver frames on the radio's own executor, as the real adapters do, or the journey would prove an ordering the phone never has.

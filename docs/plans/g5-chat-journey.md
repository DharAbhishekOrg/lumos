# G5: matches and chat on the real app, end to end

Status: plan (2026-12-31). Nothing here is built yet. It follows G1: the
two-person journeys (Android, #229; iPhone, #234) end at the match moment.

## Why chat is not in the journeys yet

The real app starts its chat stack only when a relay origin is configured.

- **Android:** `AppBoot.boot` returns no `ChatRuntime` while `BuildConfig.RELAY_BASE_URL` is empty, and it is empty in all four flavors. `LumosApplication` schedules relay passes only when it is set.
- **iPhone:** `LUMOS_RELAY_BASE_URL` is empty in `project.yml`, so `AppBoot.boot` returns nil.

So on the real app, Matches and Chats stay empty and nobody can chat. Chat itself is proven in two other places:

- Per screen, with a scripted source.
- In logic, including X3DH and the ratchet. `StagingCrossStackTest` runs two devices' real chat stacks against the composed `lumosd`, PostgreSQL and Redis in CI's staging integration job.

## Constraints found (all read in the code, 2026-12-31)

1. **http only on loopback.** Both transports refuse plain http unless the host is loopback: Android's `UrlConnectionTransport.to`, and the iPhone's `URLSessionTransport.isAcceptableOrigin`, which needs a literal loopback address.
   - Android's emulator reaches the runner as 10.0.2.2, which is not loopback. `adb reverse tcp:8080 tcp:8080` makes the runner's `lumosd` answer at `http://127.0.0.1:8080` inside the emulator, so the transport rule stays unchanged.
   - An iPhone simulator shares the Mac's network, so 127.0.0.1 is the Mac.
2. **Cleartext.** Android blocks cleartext by default from API 28. A debug-only network security config allowing cleartext to 127.0.0.1 is needed (`src/debug/res/xml`). Release builds never carry it. The iPhone needs nothing for a literal loopback.
3. **The origin is compiled in.** Each build flavor fixes `RELAY_BASE_URL` at build time. A relay-configured build would change every other journey (Matches, Chats and the reach line all read it). So the chat journey needs its own build:
   - a Gradle property such as `-PlumosTestRelay=http://127.0.0.1:8080`;
   - read only for the dev flavor's debug build;
   - with a check that refuses any non-loopback value.
4. **Aanya needs a chat stack of her own.** It must be built from production classes, as `StagingCrossStackTest` builds its two devices: `ChatStore`, `RelaySync`, `PrekeyPublisher`, `RelaySessions` and `UrlConnectionTransport`. She would use her in-memory store and the same identity her discovery speaks, so the relay sees one person.
5. **The iPhone backend.** GitHub's macOS runners have no Docker. `lumosd` would have to run natively, built with Go, with PostgreSQL and Redis from Homebrew, on the one scarce Mac runner. That is costly, so the iPhone half comes last.

## Steps

**Status, 2027-01-02:** step 1 done (#235). Reading the path end to end found that a nearby match never became a conversation on either phone, relay or not; fixed in #249, a precondition for step 4. Steps 2 to 4 are built for Android in one pull request: the test relay in the instrumented job, Aanya's chat (`AanyasChat`, production classes on her desk's store), and the journey `theyMatchThenChatAndTheConversationStays`. Step 5 (iPhone) is next.


1. **Android test relay build.** The `lumosTestRelay` property (loopback only, dev debug only) and a debug-only cleartext config for 127.0.0.1, with unit tests for the loopback check. About 1 to 2 hours.
2. **CI wiring.** In the android instrumented job, after the two-person journeys:
   - start the staging stack with the job's existing compose files (`backend/deploy/staging`);
   - run `adb reverse`;
   - build the relay-configured APKs;
   - run the chat journey in its own process.

   About half a day, because emulator and Docker on one runner need a trial run.
3. **Aanya's chat side** (`AanyasChat`, androidTest only), ported from `StagingCrossStackTest`'s device wiring. About half a day.
4. **The journey:**
   1. Match, as now.
   2. Matches lists her, and the conversation opens with the safety number.
   3. A text sent reaches her runtime exactly once.
   4. Her reply shows with its ticks.
   5. Closing and reopening keeps the conversation.

   About half a day with emulator runs.
5. **iPhone twin:** `lumosd` natively on the Mac runner, then the same journey through `LoopbackRoom`. About a day, mostly runner set-up.

## Owner-held, unchanged

Deploying the real staging relay (`docs/ops/staging-deploy.md`), and FCM and APNs credentials, stay the owner's. None of the steps above needs them, and none deploys anything: the relay lives only inside a CI runner for the length of a job.

<!--
  Lumos - evidence / Owner's fresh-laptop run, 2026-11-30: TRS-REP-006, TRS-REP-005, TRS-CICD-001.
  Author: dhar.abhishek.email@gmail.com
  Implements: TRS-REP-006, TRS-REP-005, TRS-CICD-001 (review half)
  ADRs: -
  Threading: n/a
  Notes: Section 1 of docs/handover/tuesday-device-checks.md, run by the owner
  on his own Windows laptop and pasted back into the session step by step.
  Every result below is quoted from that output, not inferred. Where the
  agent read something itself (the secret-scan job log), it says so.
-->

# Owner's fresh-laptop run, 2026-11-30

**Who:** the owner, on his Windows laptop, in Windows PowerShell 5.1.
**Machine:** a user profile with no Go, no JDK and no Android SDK installed. Git 2.56.0 and Node 26.13.0 were already there.
**Checkout:** a new clone of `main` into `C:\lumos-fresh`, following the root `README.md`.

## Check 1.1: fresh-machine setup (TRS-REP-006)

| Step | What was run | Result on the laptop |
| --- | --- | --- |
| 1 | `git clone` | OK |
| 2 | `.\tools\bootstrap\bootstrap.ps1` | First run: Go, JDK and Android SDK missing; Node FAIL (finding F2) |
| 2a | `winget install --id GoLang.Go --exact --version 1.26.5`, `winget install --id EclipseAdoptium.Temurin.21.JDK --exact` | Go 1.26.5, JDK 21.0.13.1 installed |
| 3 | Android command-line tools from developer.android.com, the README's PowerShell block, `sdkmanager --licenses`, `sdkmanager "platforms;android-36" "build-tools;36.1.0" "platform-tools"` | All 8 licences accepted by the owner; SDK platform 36 and cmdline-tools present |
| 2b | `bootstrap.ps1` again, after `git pull` of the fixes | `Ready. 1 warning(s).` Go OK, Node OK "26.13.0 (needs 22 or newer)", Git, Gradle wrapper, Android SDK and sample environment OK. The warning: JDK patch drift (21.0.13.1 against 21.0.12) |
| 4 | `Copy-Item tools\bootstrap\sample-env\lumos.env.sample .env.local` | OK |
| 5 | `go test ./...` | 34 packages ok; 1 FAIL, `tools/toolchain` `TestNodeVersionMatchesPin` (finding F2). After the fix, `go test ./tools/toolchain/`: ok |
| 6 | `.\gradlew.bat :protocol-conformance:test` | BUILD SUCCESSFUL, every conformance test PASSED |
| 7 | `.\gradlew.bat -PlumosAndroid=true :app:assembleDevDebug :app:testDevDebugUnitTest` | First run: 489 tests, 2 failed, 4 skipped (finding F4). After the fix: BUILD SUCCESSFUL, 0 failed, 4 skipped (the staging cross-stack tests, which need the staging server) |
| 8 | `.\gradlew.bat -PlumosAndroid=true :app:lintDevDebug :app:checkstyleApp :app:spotbugsApp` | BUILD SUCCESSFUL |
| 9 | `cd admin-console; npm ci; npm test` | 0 vulnerabilities; tests 4, pass 4, fail 0 |

Not run, because they need a Mac: `swift test` and the iOS app. The README says so; the macOS CI job runs both.

### What the run found, and what fixed it

| # | Finding | Fix | Pull request |
| --- | --- | --- | --- |
| F1 | The checklist said "follow README.md from the top", but the repository had no root README | Root `README.md` with fresh-machine steps per host | #131 |
| F2 | Node 26 failed an exact-pin check against the authoring container's 22.23.5, in the script and in `go test`, although nothing needs Node 22 (CI runs 24; `engines.node` is `>=22`) | Node is judged against `minimum_major` 22, equal to `engines.node` and held equal by a test | #132 |
| F3 | The Go winget command was unpinned, and the Android SDK steps were not copy-pasteable on Windows | Go install pins `--version`, held to the manifest by a test; the README carries the PowerShell the owner ran | #132 |
| F4 | Two Android unit tests failed on Windows: `KeyRootFile.write` used `File.renameTo`, which cannot replace an existing file on Windows | Atomic `Files.move` (`rename(2)` on Android, replace on Windows). Phones were never affected | #133 |

Seen but not defects:

- The Android Gradle plugin installed build-tools 36.0.0 by itself on first build, after the licences were accepted.
- `sdkmanager` prints a deprecation notice; it still works.
- On the lint step, Gradle warned that its daemon ran out of metaspace (384 MiB cap) and would restart next time. The build succeeded.

**Verdict:** the README, followed on a fresh machine, builds and tests everything a Windows host can build, with no step the README does not state. TRS-REP-006 passes.

## Check 1.3: secret scan (TRS-REP-005)

- **Owner:** opened the `secret scan (full history)` job of `pipeline` run 46281236823 (`main`, `b96e9f0`) and confirmed that every step succeeded, including "prove the scanner is live" and "scan full history" (screenshot in the session).
- **Agent:** read the same job's log through the API.
  - The canary step flagged its planted key ("leaks found: 2", which is expected: it proves the scanner works).
  - The real scan then reported "304 commits scanned" and "no leaks found".
- The same job ran green on every pull request since: #131, #132 and #133.

**Verdict:** TRS-REP-005 passes.

## Check 1.2: CI gates (TRS-CICD-001)

The owner reviewed the six things TRS-CICD-001 requires on every pull request and **did not accept "format" as covered**.

- Today the only formatter check is gofmt.
- Java, Swift and TypeScript style is enforced by lint rules, not by a formatter.

His decision on 2026-11-30: add real formatter checks for Java, Swift and TypeScript. TRS-CICD-001 stays open until those land.

### Resolved the same day

The three formatter gates landed on 2026-11-30, each running in check mode on every pull request:

| Language | Formatter | Where it runs | Pull request |
| --- | --- | --- | --- |
| Go | gofmt | `go conformance` | (already in place) |
| TypeScript | Prettier 3.10.1 | `lint` job, `npm run format:check` | #135 |
| Java | palantir-java-format 2.103.0 via Spotless 8.12.0 | `static analysis` job, `spotlessCheck` on all three modules | #136 |
| Swift | swift-format from the pinned Swift 6.1.2 toolchain | new `format - Swift` job, under `pipeline gate` | #137 |

`tools/cicheck/format_test.go` fails the build if any of the four steps is removed, is allowed to fail, or stops checking what it should. With "format" covered, every one of TRS-CICD-001's six gates runs on every pull request. That was the owner's condition for 1.2.

**Verdict:** TRS-CICD-001 passes.

## Re-run with check-all, 2026-11-30 18:41 UTC

After the format gates (#135, #136, #137) and the one-command runner (#138)
landed, the owner pulled `main` at `7679638` on the same laptop and ran
`powershell -ExecutionPolicy Bypass -File tools\bootstrap\check-all.ps1`.
That was the script's first execution on Windows.

| Step | Result |
| --- | --- |
| update from GitHub | PASS |
| tools (bootstrap) | PASS |
| Go tests | PASS (82 s) |
| Java protocol tests | PASS (25 s) |
| Android build + unit tests | PASS (74 s) |
| Android lint + static analysis | PASS (24 s) |
| Java format | PASS (10 s) |
| admin console install | PASS |
| admin console lint + format | PASS |
| admin console tests | PASS |

`ALL 10 STEPS PASSED`, on Windows 10.0.26300. This confirms on a second host
that the Java and Swift reformat, the class splits and the new format gates
build and pass. It also confirms that check-all.ps1 works as written.

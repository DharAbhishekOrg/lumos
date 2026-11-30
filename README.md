# Lumos

Offline-first proximity social app: a native Android app (Java), a native iOS
app (Swift), a small Go backend (registry, relay, push) and an admin console.

Before changing anything, read [`AGENTS.md`](AGENTS.md). It is the binding
implementation contract. The baselined SRS, TRS and EDP are in [`docs/`](docs/README.md).

## Check a machine with one command

After the tools are installed (steps 2 and 3 below), one command runs every
check this machine can run and ends with a PASS/FAIL table. It is also
written to `build/check-all/summary.txt`, with one log per step beside it.

```powershell
# Windows, from the repository folder
powershell -ExecutionPolicy Bypass -File tools\bootstrap\check-all.ps1
```

```bash
# Linux, macOS
./tools/bootstrap/check-all.sh
```

It updates the checkout from GitHub (`git pull --ff-only`), checks the
tools, then runs the Go, Java and Android tests, Android lint and static
analysis, the Java and TypeScript format checks and the admin console
tests (and the Swift tests on a Mac). It keeps going when a step fails, so
one run shows every problem. Add `-Install` (Windows) or `--install` to let
the tool check install anything missing first. The steps live in
`tools/bootstrap/check-all.steps`, which both scripts read.

## Set up a fresh machine (TRS-REP-006)

Follow these steps in order. If a step needs something this file does not
say, that is a defect in this file: write it down.

### 1. Get the code

```bash
git clone https://github.com/DharAbhishekOrg/lumos.git
cd lumos
```

`.gitattributes` keeps every text file LF in the index, so a Windows checkout
hashes the same as Linux and macOS.

### 2. Check the tools

The bootstrap script reads the pinned versions from
`tools/toolchain/toolchain-manifest.json` and reports what is present, missing
or the wrong version. By default it changes nothing.

| Host | Check | Install what is missing |
| --- | --- | --- |
| Windows (PowerShell) | `.\tools\bootstrap\bootstrap.ps1` | `.\tools\bootstrap\bootstrap.ps1 -Install` (winget) |
| Linux, macOS | `./tools/bootstrap/bootstrap.sh` | `./tools/bootstrap/bootstrap.sh --install` (apt or brew) |

It checks Go, JDK 21, Node, Git, the Gradle wrapper and the Android SDK. For
Go and Java a different minor (Go) or major (Java) version is a failure and a
patch difference is a warning. Node only has a floor: 22 or newer. Open a new
terminal after installing so the new `PATH` is used.

Do not install Gradle. The committed wrapper (`gradlew`, `gradlew.bat`) pins
the distribution by SHA-256.

On Windows, if PowerShell refuses to run the script, allow local scripts for
this window only:

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
```

Details: [`tools/bootstrap/README.md`](tools/bootstrap/README.md).

### 3. Android SDK (only for the Android app)

The script reports the SDK but does not download it, because accepting the SDK
licence is your act. If you have Android Studio, its SDK Manager can install
the packages below instead.

**Windows** (tested on a fresh laptop, 2026-11-30):

1. In a browser, open developer.android.com/studio, scroll to
   **Command line tools only**, download the Windows zip and accept the terms.
   It lands in `Downloads`.
2. In PowerShell, unpack it into the SDK folder. The zip's `cmdline-tools`
   folder must end up renamed to `latest`, which is the step most people miss:

   ```powershell
   $sdk = "$env:LOCALAPPDATA\Android\Sdk"
   $zip = Get-ChildItem "$env:USERPROFILE\Downloads\commandlinetools-win-*_latest.zip" | Select-Object -First 1
   Expand-Archive $zip.FullName -DestinationPath "$env:TEMP\clt" -Force
   New-Item -ItemType Directory -Force "$sdk\cmdline-tools" | Out-Null
   Move-Item "$env:TEMP\clt\cmdline-tools" "$sdk\cmdline-tools\latest"
   [Environment]::SetEnvironmentVariable('ANDROID_HOME', $sdk, 'User')
   ```

3. Close PowerShell, open a new one, then accept the licences (type `y` at
   each) and install the packages CI uses:

   ```powershell
   $sdk = "$env:LOCALAPPDATA\Android\Sdk"
   & "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" --licenses
   & "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" "platforms;android-36" "build-tools;36.1.0" "platform-tools"
   ```

**Linux, macOS:** unpack the zip for your system so that
`<sdk>/cmdline-tools/latest/bin/sdkmanager` exists, set `ANDROID_HOME=<sdk>`,
then run the same two `sdkmanager` lines. If `ANDROID_HOME` is not set, the
script looks in `~/Android/Sdk` (Linux) or `~/Library/Android/sdk` (macOS).

Instead of `ANDROID_HOME` you may write `sdk.dir=<sdk>` in `local.properties`
at the repository root (git-ignored; on Windows use `/` or `\\` in the path).

### 4. Sample environment

```bash
cp tools/bootstrap/sample-env/lumos.env.sample .env.local          # Linux, macOS
Copy-Item tools\bootstrap\sample-env\lumos.env.sample .env.local   # Windows
```

Every value is a fixed placeholder. Real credentials never live in this
repository (TRS-REP-005).

### 5. Build and test

Run from the repository root. On Windows use `.\gradlew.bat` for `./gradlew`.

| What | Command | Needs |
| --- | --- | --- |
| Go: backend, tools, protocol vectors | `go test ./...` | Go; with a JDK (`JAVA_HOME` or `PATH`) one more test compiles the generated Java (skipped without it) |
| Protocol conformance on the JVM | `./gradlew :protocol-conformance:test` | JDK |
| Android app: build and unit tests | `./gradlew -PlumosAndroid=true :app:assembleDevDebug :app:testDevDebugUnitTest` | JDK, Android SDK |
| Android app: lint and static analysis | `./gradlew -PlumosAndroid=true :app:lintDevDebug :app:checkstyleApp :app:spotbugsApp` | JDK, Android SDK |
| Admin console | `cd admin-console && npm ci && npm test` | Node |
| Swift protocol conformance | `swift test --parallel` | macOS with Xcode |
| iOS app | see [`ios-app/README.md`](ios-app/README.md) | macOS with Xcode |

`-PlumosAndroid=true` is required for any `:app` task. Without it Gradle
leaves the Android module out, so the JVM-only modules build on a machine with
no Android SDK.

The first Gradle run downloads the wrapper distribution and dependencies, which
takes several minutes. The debug APK is written to
`android-app/app/build/outputs/apk/dev/debug/`.

## Where things are

| Path | Contents |
| --- | --- |
| `android-app/` | Android app (`app`), shared JVM protocol library, JVM conformance runner |
| `ios-app/` | iOS app and its shell package |
| `backend/` | Go services: registry, relay, push |
| `admin-console/` | Admin console (TypeScript) |
| `protocol/` | Wire format, generated constants, Swift conformance package |
| `test-vectors/` | Golden protocol vectors shared by every implementation |
| `config-schema/` | Remote configuration schema |
| `tools/` | Generators, linters, bootstrap and trace tools |
| `docs/` | SRS, TRS, EDP, ADRs, change requests, threat model, data map |
| `evidence/` | Trace matrix and verification records |

## Continuous integration

Every pull request runs the jobs in `.github/workflows/`. The checks the
repository ruleset requires, and how to compare them with the ruleset, are in
[`docs/ci/required-checks.md`](docs/ci/required-checks.md).

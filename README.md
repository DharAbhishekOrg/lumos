# Lumos

Offline-first proximity social app: a native Android app (Java), a native iOS
app (Swift), a small Go backend (registry, relay, push) and an admin console.

Before changing anything, read [`AGENTS.md`](AGENTS.md). It is the binding
implementation contract. The baselined SRS, TRS and EDP are in [`docs/`](docs/README.md).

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

It checks Go, JDK 21, Node, Git, the Gradle wrapper and the Android SDK. A
different minor (Go) or major (Java) version is a failure; a patch difference
is a warning. Open a new terminal after installing so the new `PATH` is used.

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
licence is your act. Either install Android Studio, or:

1. Download the "command line tools only" package from
   developer.android.com/studio and unpack it to
   `<sdk>/cmdline-tools/latest`.
2. Set `ANDROID_HOME` to `<sdk>`. If it is not set, the script looks in
   `%LOCALAPPDATA%\Android\Sdk` (Windows), `~/Android/Sdk` (Linux) or
   `~/Library/Android/sdk` (macOS), which is where Android Studio puts it.
3. Install the packages CI uses and accept the licences:

   ```bash
   sdkmanager "platforms;android-36" "build-tools;36.1.0" "platform-tools"
   sdkmanager --licenses
   ```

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

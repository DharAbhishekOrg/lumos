# /android-app

Native Java consumer app (TRS Sec. 4.1, Sec. 5).

Baseline per TRS Sec. 5.3: compileSdk/targetSdk 36, minSdk 26, and a Java 21 LTS
toolchain since CR-002 (WP-02 slice S5). The toolchain and the language level are
different numbers on purpose: the app still COMPILES to Java 17
(`compileOptions`), because CR-002 needed a javac that can read bytecode-65 class
files and that is a property of the JDK, not of `-source`/`-target`.

## Status

Modules:

| Module | What it is |
| --- | --- |
| `app` | The Android app: onboarding, profile, Nearby, interest and match, chat, safety and emergency wipe (WP-02..WP-05) |
| `protocol-java` | Pure-JVM protocol library: frame codec, fragmentation, crypto primitives; shipped inside `app` |
| `protocol-conformance` | Pure-JVM runner of the shared golden vectors; needs only a JDK |

How to build and test on a fresh machine: the root [`README.md`](../README.md),
section "Set up a fresh machine". Every `:app` task needs `-PlumosAndroid=true`.

## Rules

- Consumes generated constants from `/protocol/constants` only (TRS-REP-002,
  TRS-CONST-001). Hand-written constants are a defect.
- Layering and dependency rules of TRS Sec. 4.3 are enforced by architecture
  lint; a violating import fails the build (TRS-CODE-003).

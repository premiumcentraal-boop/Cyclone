# Cyclone Mobile

Cyclone Mobile is the Android app and execution engine. The package is `com.cyclone.mobile`
and its launcher is `.MainActivity`. Android 13 (API 33) is the minimum; isolated background
displays require Android 15+. Follow [the Android architecture map](../../docs/architecture/android.md)
to find the owning code. Use [release/version.toml](../../release/version.toml) for version
identity; a checkout version is not evidence that a build was published.

## Build from a checkout

CI uses JDK 17 and the checked-in Gradle Wrapper. Install SDK platforms **35 and 36**:
the app and connector modules compile against 36, and the embedded library against 35.
The app targets API 35. Match the rest of the [CI SDK setup](../../.github/workflows/_mobile-build.yml):
build-tools 34.0.0 and 35.0.0, NDK 27.2.12479018 and CMake 3.22.1. Set
`ANDROID_HOME` to that SDK (or put its path in ignored `local.properties`).

From the repository root:

```bash
./apps/mobile/gradlew -p apps/mobile :app:testDebugUnitTest :app:assembleDebug
python3 scripts/ci/mobile_product_guard.py
```

On Windows use `apps\mobile\gradlew.bat -p apps/mobile` with the same Gradle tasks.
The unsigned candidate gates are `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease`.
The [CI workflow](../../.github/workflows/mobile-ci.yml) also builds the connector kit and records
source and APK identity. Local assembly does not sign, publish, or verify a physical phone.

See [repository architecture](../../docs/ARCHITECTURE.md) and [repository instructions](../../AGENTS.md)
before changing cross-component boundaries.

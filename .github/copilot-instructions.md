# Copilot instructions — Kon

This repository contains the independent Linux-native Kon PC fork/port of AppFuton/Futon. See NOTICE.md for upstream attribution; do not remove upstream copyright or GPL-3.0-only notices.

## Build identity

- Language/UI: Kotlin/JVM; GTK4/Libadwaita is the native Linux UI shell and Compose Desktop is the compatibility workspace.
- Runtime: JDK 25. Native `createDistributable` packaging uses JEP 493 runtime-image linking; keep `includeAllModules` disabled so `jdk.jlink` is not linked into the application runtime.
- Root project is the app. Use `./gradlew` from the repository root.
- Current Linux packages: Debian, RPM, AppImage, Flatpak, and portable tar.gz for x86-64 and ARM64.
- Do not add an Android application module or Android Gradle plugin. Android SDK/AndroidX are not build prerequisites.

## Structure

- `src/main/kotlin/io/github/landwarderer/kon/desktop/`: Kon desktop application entry point and desktop-owned services.
- `io.github.landwarderer.futon.desktop.extensions`: legacy Futon extension SPI retained for binary compatibility; new extension-manager implementation lives under the Kon namespace.
- `src/test/kotlin/io/github/landwarderer/kon/desktop/`: JVM tests.
- `scripts/`: package/host verification and smoke tests.
- `flatpak/`, `resources/`, `examples/`: Linux packaging assets and extension repository example.

## Hard separation rules

- Do not import Android framework (`android.*`), Android-only AndroidX components (for example Activity, Lifecycle, Room, or WorkManager), Hilt, or Kon Android packages. Compose Multiplatform APIs under `androidx.compose.*` are permitted.
- Do not add the Android repository's `app/`, manifest, res/ resource tree, Gradle plugins, version catalog, or mobile release workflows.
- Implement desktop storage, scheduling, UI, media, downloads, and credentials with JVM and host OS APIs.
- Shared wire formats are acceptable only as independent protocol implementations; they must not create a source-code/runtime dependency on Kon Android.
- Mihon/Tachiyomi APK and DEX files are supported only through an independently installed Suwayomi-Server. That server needs its own Java 21+ runtime. Kon is an API client and never executes those APK/DEX files.
- Desktop JAR extensions run with the user's process privileges. Keep signature verification, checksum checks, and explicit signer trust.
- CAPTCHA bypass is intentionally unsupported. Keep manual challenge handling.
- Provider metadata must remain absent when neither the connected provider nor an exact-title supplemental source returns it.

## Commands

```bash
./gradlew --no-daemon test check
./gradlew --no-daemon run
./gradlew --no-daemon createDistributable
bash scripts/package-linux-native.sh 10.0.0
bash -n scripts/*.sh
bash scripts/tests/linux-device-smoke-test.sh
bash scripts/tests/verify-suwayomi-runtime-test.sh
```

Preserve the repository's JDK/toolchain and packaging matrix. Add tests for behavior changes and do not claim physical E-Ink verification without target-device testing.

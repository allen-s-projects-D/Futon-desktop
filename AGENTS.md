# Kon — agent guide

Kon is an independent Linux-native PC fork/port of AppFuton/Futon, itself derived from Kotatsu. The repository root is the application root. Preserve attribution and GPL-3.0-only notices in NOTICE.md and LICENSE.

## Product and architecture boundaries

- Application: Kotlin/JVM with a GTK4/Libadwaita-native Linux shell and a Compose Desktop compatibility workspace.
- Current packaging target: Linux x86-64 and ARM64.
- Build/runtime JDK: 25. Kotlin bytecode is configured for the project's selected JVM toolchain. Compose Desktop native image packaging uses JEP 493 runtime-image linking. Keep `includeAllModules` disabled so the linked application image does not request `jdk.jlink`.
- There is no Android app module, Android SDK, Android framework dependency, Android manifest, Android lifecycle, or Android Gradle plugin in this repository. `androidx.compose.*` imports are permitted because Compose Multiplatform uses that namespace; Android-only AndroidX libraries are not.
- Do not copy Android Activities, Fragments, Services, ViewModels, Hilt modules, Room DAOs, WorkManager workers, Android resources, Android-only AndroidX components, or Android build configuration into this project. Compose Multiplatform UI/runtime artifacts under `androidx.compose.*` are allowed.
- Keep Kon desktop implementations under `src/main/kotlin/io/github/landwarderer/kon/desktop/`. The legacy `io.github.landwarderer.futon.desktop.extensions` package is retained solely as the binary-compatible v1 extension SPI for existing Futon desktop extension JARs; new internal services live under the Kon namespace.
- Desktop storage, scheduling, credential handling, media decoding, readers, and extensions must use JVM/Linux desktop facilities.
- Shared protocol compatibility (for example, encrypted vault sync) is allowed, but it must not require Android source code or runtime libraries.
- Mihon/Tachiyomi APK and DEX compatibility is external: a separately installed Suwayomi-Server runs those extensions with its own Java 21+ runtime. Kon only connects through the server API.
- Extension JARs execute in-process with the current user's permissions. Preserve checksum/signature verification and explicit signer trust; do not describe this as a sandbox.

## Build and test

Use JDK 25 and the Gradle wrapper:

```bash
./gradlew --no-daemon test check
./gradlew --no-daemon run
./gradlew --no-daemon createDistributable
bash scripts/package-linux-native.sh 10.0.0 fedora
bash scripts/package-linux-native.sh 10.0.0 opensuse
```

The Linux CI workflow additionally assembles AppImage, Flatpak, and portable tar.gz artifacts and runs CLI/package smoke checks.

## Code conventions

- Kotlin official style, four-space indentation, trailing commas in multiline declarations.
- Keep I/O off the Compose UI thread; use coroutines with explicit dispatchers.
- Preserve coroutine cancellation; rethrow `CancellationException`.
- Validate untrusted URLs, archive contents, extension manifests, signatures, and decoded image dimensions.
- Restrict permissions on credential, token, cookie, and cache files where POSIX permissions are available.
- Bound image sizes, process timeouts, network payloads, and external command output.
- Keep optional external integrations optional and report their unavailability accurately.
- Do not invent provider metadata when the provider and exact-title supplemental source do not return it.
- CAPTCHA bypass is intentionally unsupported. Support manual authentication and cookie/header entry instead.

## Verification

- Add or update JVM unit tests for changed behavior.
- Run `./gradlew test check`.
- For packaging, run `./gradlew createDistributable`, then `bash scripts/package-linux-native.sh 10.0.0 fedora` and `bash scripts/package-linux-native.sh 10.0.0 opensuse`.
- Shell scripts must pass `bash -n` and their corresponding script tests.
- Hardware-dependent E-Ink refresh quality must be called unverified unless tested on the actual reader.

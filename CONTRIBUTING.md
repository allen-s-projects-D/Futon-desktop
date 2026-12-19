# Contributing to Kon

Kon is an independent Linux-native PC fork/port of AppFuton/Futon, itself derived from Kotatsu. Contributions should target the Kotlin/JVM desktop application. See NOTICE.md for upstream credits and license details. The Linux default UI is GTK4/Libadwaita; remaining feature screens are migrated from the Compose Desktop compatibility workspace over time in this repository, not the Android app.

## Before opening a pull request

- Describe the user-visible behavior and the reason for the change.
- Keep the desktop app independent of the Android SDK, Android framework, Android-only AndroidX components, and mobile app modules. Compose Multiplatform APIs under `androidx.compose.*` are permitted.
- Avoid new dependencies unless they solve a concrete desktop requirement; explain licensing, platform support, native runtime needs, and packaged size.
- Add JVM tests for changed behavior and shell tests for changed verification scripts.
- Run `./gradlew test check` and the relevant packaging or shell checks. Native image packaging uses Temurin JDK 25 JEP 493 linking; keep `includeAllModules` disabled so `jdk.jlink` is not requested in the application image.
- Explain any platform limitations, optional host tools, or physical hardware requirements in the pull request.

## Implementation expectations

- Keep I/O and blocking work off the Compose UI thread.
- Preserve coroutine cancellation.
- Validate URLs, extension manifests, archives, image dimensions, and external process execution.
- Keep secrets and cookies out of logs; restrict local credential file permissions.
- Do not invent tracking metadata. Do not bypass CAPTCHA or other source access controls.
- E-Ink hardware refresh must be described as unverified until tested on the target reader.
- Mihon/Tachiyomi APK/DEX support must remain isolated in a separately installed Suwayomi-Server with its own Java 21+ runtime.

## Development

Use JDK 25 and the repository wrapper:

```bash
./gradlew test check
./gradlew run
```

See [README.md](README.md) for building and packaging the desktop application.

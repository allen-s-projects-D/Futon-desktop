# Desktop CI and release verification

The `Linux desktop` workflow is the only application build workflow in this repository. It runs JVM tests and checks, builds the jpackage application image, produces Debian, Fedora/openSUSE RPM, AppImage, Flatpak, and portable artifacts, and performs package/CLI smoke tests.

## Local verification

Requirements: JDK 25 with JEP 493 runtime-image linking enabled, Gradle wrapper, Linux x86-64 or ARM64, and network access to Maven/Gradle repositories. The native runtime configuration must not request `jdk.jlink` in the image being linked.

```bash
bash -n scripts/verify-linux-install.sh
bash -n scripts/linux-device-smoke.sh
bash -n scripts/tests/linux-device-smoke-test.sh
bash -n scripts/tests/verify-suwayomi-runtime-test.sh
bash -n scripts/tests/linux-desktop-integration-test.sh
bash -n scripts/tests/linux-native-ui-smoke-test.sh
bash -n scripts/verify-linux-desktop-session.sh
bash -n scripts/package-linux-native.sh
bash scripts/tests/linux-device-smoke-test.sh
bash scripts/tests/verify-suwayomi-runtime-test.sh
bash scripts/tests/linux-desktop-integration-test.sh
bash scripts/tests/linux-native-ui-smoke-test.sh
./gradlew --no-daemon test check
./gradlew --no-daemon createDistributable
bash scripts/package-linux-native.sh 10.0.0 fedora
bash scripts/package-linux-native.sh 10.0.0 opensuse
```

The GitHub Actions matrix targets Ubuntu 26.04 x86-64 and ARM64 with Temurin JDK 25 using JEP 493 runtime-image linking, GTK 4.22, and Libadwaita 1.9. CI verifies the JEP 493 capability and archives jlink diagnostics for runtime-image failures. It builds a DEB, distinct Fedora/openSUSE RPM packages with GTK/Adw typelib dependencies, a GNOME 50 Flatpak, AppImage and portable archives. X11 and Weston headless-Wayland smoke tests exercise the GTK shell. Debian testing, Fedora and openSUSE container tests perform package upgrades, removal, and user-data retention checks.

## What CI cannot prove

- A successful FBInk capability probe does not prove correct panel waveforms, refresh, ghosting, or readability. Test the connected reader physically.
- CI cannot validate every graphics driver, Wayland compositor, desktop environment, monitor setup, or host Linux distribution.
- Suwayomi is an optional external server. Its Java 21+ runtime is separate from Futon Desktop and must be installed and configured by the user.
- Source websites and tracking-provider APIs can change independently of this repository.
- CAPTCHA bypass is not supported by design.

# Desktop CI and release verification

The `Linux desktop` workflow is the only application build workflow in this repository. It runs JVM tests and checks, builds the jpackage application image, produces Debian/RPM/AppImage/Flatpak/portable artifacts, and performs package/CLI smoke tests.

## Local verification

Requirements: JDK 21, Gradle wrapper, Linux x86-64 or ARM64, and network access to Maven/Gradle repositories.

```bash
bash -n scripts/verify-linux-install.sh
bash -n scripts/linux-device-smoke.sh
bash -n scripts/tests/linux-device-smoke-test.sh
bash -n scripts/tests/verify-suwayomi-runtime-test.sh
bash -n scripts/tests/linux-desktop-integration-test.sh
bash scripts/tests/linux-device-smoke-test.sh
bash scripts/tests/verify-suwayomi-runtime-test.sh
bash scripts/tests/linux-desktop-integration-test.sh
./gradlew --no-daemon test check
./gradlew --no-daemon createDistributable packageDeb packageRpm
```

The GitHub Actions matrix targets Ubuntu 24.04 x86-64 and ARM64. It additionally builds AppImage, Flatpak, and a portable tar.gz and smoke-tests supported package formats. Desktop entries and AppStream metadata are validated when the corresponding validators are installed; the integration script always checks required assets, MIME declarations, portal use and Flatpak permissions.

## What CI cannot prove

- A successful FBInk capability probe does not prove correct panel waveforms, refresh, ghosting, or readability. Test the connected reader physically.
- CI cannot validate every graphics driver, Wayland compositor, desktop environment, monitor setup, or host Linux distribution.
- Suwayomi is an optional external server. Its Java 21+ runtime is separate from Futon Desktop and must be installed and configured by the user.
- Source websites and tracking-provider APIs can change independently of this repository.
- CAPTCHA bypass is not supported by design.

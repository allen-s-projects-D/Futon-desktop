# Futon Desktop for Linux

Futon Desktop is a native Kotlin/JVM and Compose Desktop client being developed alongside Futon's Android app. It brings a subset of Futon's manga discovery, library, reading, and encrypted phone-sync features to Linux.

> **Development build — not a full Android replacement.** The desktop client is still in development. It does not yet implement all Android features, and Linux packaging has not completed a successful CI verification on this branch. There is no stable Linux release to download yet. The instructions below build and install the current source yourself.

## Contents

- [Current capabilities](#current-capabilities)
- [Requirements and compatibility](#requirements-and-compatibility)
- [Build from source](#build-from-source)
- [Install on Linux](#install-on-linux)
- [First launch and basic use](#first-launch-and-basic-use)
- [Optional encrypted phone sync](#optional-encrypted-phone-sync)
- [Files and privacy](#files-and-privacy)
- [Tests and CI](#tests-and-ci)
- [Current limitations](#current-limitations)
- [Troubleshooting](#troubleshooting)

## Current capabilities

| Area | Current desktop implementation |
| --- | --- |
| Home | Desktop application landing screen |
| Discover | Browse available JVM-compatible manga parsers, search, view manga details, and load chapters/pages |
| Library | Desktop-local favorites and reading progress |
| Reader | Remote manga page reading and local CBZ, PDF, and EPUB reading |
| History | Locally tracked reading history/progress |
| Bookmarks | Phone-synced bookmarks for remote manga reading |
| Offline files | Import and read local CBZ, PDF, and EPUB files |
| Phone sync | Optional account sign-in/registration, encrypted vault snapshots and granular library records, conflict handling, and automatic sync while the app is open |
| Settings | Basic desktop settings/status information |

The navigation includes a Downloads/Offline files screen. It is currently a local-file import/view, **not** an Android-equivalent background download manager.

## Requirements and compatibility

### Build requirements

- Linux x86-64 (the current CI packaging target).
- JDK 17.
- Git and a working network connection to download Gradle dependencies.
- A graphical Linux desktop environment with the usual Java desktop/window-system and graphics libraries.

The Gradle wrapper is included; a separate Gradle installation is not required. You do not need Android Studio or the Android SDK to build the standalone desktop target.

### Runtime compatibility

Debian and RPM packages are generated using jpackage; the portable application image includes its own Java runtime. The application still relies on compatible host graphics/window-system libraries.

The project has **not** been validated on every Linux distribution, libc version, desktop environment, or CPU architecture. The current CI target is Ubuntu 24.04 x86-64. ARM64, Flatpak, and AppImage are not currently release targets.

## Build from source

Clone the development branch:

~~~bash
git clone --branch feature/linux-desktop-client https://github.com/allen-s-projects-D/Futon-desktop.git
cd Futon-desktop
~~~

Build and run the standalone desktop project from its own directory:

~~~bash
cd desktop

# Compile and run the desktop unit tests and static checks.
../gradlew --no-daemon test check

# Launch the desktop application from source.
../gradlew run
~~~

Build the native Linux application image and package formats:

~~~bash
../gradlew createDistributable
../gradlew packageDeb packageRpm
~~~

Build outputs are written under desktop/build:

| Output | Location |
| --- | --- |
| Native application image | build/compose/binaries/main/app/ |
| Debian package | build/compose/binaries/main/deb/*.deb |
| RPM package | build/compose/binaries/main/rpm/*.rpm |

These commands produce local build outputs only. They do not publish a GitHub Release.

### Make a portable tarball

After createDistributable succeeds, run these commands from the desktop/ directory:

~~~bash
mkdir -p build/outputs
tar -C build/compose/binaries/main/app \
  -czf build/outputs/futon-linux-portable.tar.gz .
~~~

The archive contains the application image, including its launcher and bundled runtime. It is not an AppImage and does not remove the host's graphics-library requirements.

## Install on Linux

A prebuilt public Linux release is not available yet. First build one of the packages using the preceding instructions.

### Debian, Ubuntu, Linux Mint, and related distributions

From the repository root:

~~~bash
sudo apt install ./desktop/build/compose/binaries/main/deb/*.deb
~~~

To remove the package:

~~~bash
sudo apt remove futon
~~~

### Fedora, RHEL, openSUSE, and related RPM distributions

From the repository root:

~~~bash
sudo dnf install ./desktop/build/compose/binaries/main/rpm/*.rpm
~~~

On systems that use zypper, install the generated RPM with:

~~~bash
sudo zypper install ./desktop/build/compose/binaries/main/rpm/*.rpm
~~~

To remove the package:

~~~bash
sudo dnf remove futon
~~~

Use your distribution's package manager to resolve dependencies. Package integration and dependency behavior still need validation across the wider range of distributions.

### Portable application image

The portable tarball is useful when you do not want to install a Debian or RPM package. From the repository root:

~~~bash
mkdir -p "$HOME/.local/opt/futon"
tar -xzf desktop/build/outputs/futon-linux-portable.tar.gz \
  -C "$HOME/.local/opt/futon"

"$HOME/.local/opt/futon/bin/futon"
~~~

To remove this portable copy, close Futon and remove $HOME/.local/opt/futon. This does not remove your library data under ~/.local/share/futon.

## First launch and basic use

1. Start Futon from your application menu after installing a package, or run the portable launcher shown above.
2. Open **Discover** to browse available sources and search for manga.
3. Open a title to inspect its details and available chapters.
4. Use the reader to read remote chapters. Add a title to the desktop library to keep it in the Library view.
5. Use **Library** and **History** to return to saved titles and locally tracked reading progress.
6. Use the local-file import action in the Library/Offline files area to add a CBZ, PDF, or EPUB stored on your computer.

A local import stores a reference to the file path; it does not move or copy the book into Futon's data directory. Do not delete or move an imported book if you expect its library entry to continue opening it.

Source coverage depends on the parser implementation and website behavior. Some sources may fail when they require Android-only integrations, browser cookie hand-off, interactive challenges, or source-specific configuration that the desktop client does not yet provide.

## Optional encrypted phone sync

Phone sync is optional and disabled until enabled by the user. It is designed to connect to the same Futon sync account/server used by the Android app.

### Connect the desktop to the phone

1. On Android, configure and use Futon's existing zero-knowledge sync account/server.
2. In Futon Desktop, open **Phone Sync**.
3. Enable phone synchronization.
4. Sign in with the same account, or create an account from the desktop if this is a new account.
5. Run **Sync now**. Review any conflict prompt before choosing a resolution.

The server URL must be the HTTPS base URL for the same sync service used by the phone. The desktop API client rejects non-HTTPS server URLs. Do not enter a manga-source URL here.

### What sync currently covers

The desktop uses the phone's existing encrypted protocol, rather than sending a separate readable desktop format. Implemented pieces include:

- Argon2id credential derivation, HKDF key separation, AES-256-GCM envelopes, and the phone-compatible compressed full-vault envelope.
- Download, decrypt, and merge the phone's full-vault snapshot while retaining snapshot sections that the desktop does not edit.
- Encrypted granular synchronization for reading history, categories, favorites, bookmarks, and bookmark deletion tombstones.
- Snapshot version checks and conflict resolution choices (Keep desktop, Use phone, or Merge both).
- Optional periodic sync while the desktop application is running. It does not sync while the application is closed.
- Master-password rotation and recovery-kit export.

This is a development implementation. Successful interoperability with a real Android account/server has not yet been established by an end-to-end device test. Back up important data before testing sync between devices.

### Important sync behavior and limitations

- Sync is opt-in. Turning it off signs the desktop out of its in-memory session.
- The bearer token is not persisted. You must sign in again after restarting the desktop application.
- The encrypted local sync cache is retained across sign-outs and is unlocked after a successful sign-in.
- If an existing phone account has granular records but has not yet published its first full-vault snapshot, desktop deliberately avoids uploading an empty full snapshot that could overwrite phone-only settings. The phone must publish its first full snapshot before desktop can safely consolidate the full vault.
- Android-only settings, source preferences, reader configuration, scrobbling providers, statistics, saved filters, and other data that desktop does not edit are preserved in snapshot merges, but are not currently configurable from the desktop UI.
- Sync transfers library metadata and supported progress/bookmark records. It does **not** transfer downloaded chapter files, Android download queues, or the desktop's local book files.
- Automatic sync runs only while Futon Desktop remains open and the user has enabled it.
- The desktop UI currently exports a recovery kit. Recovery-kit parsing/validation exists in the implementation, but a full recovery restore workflow is not yet available in the UI.

## Files and privacy

The desktop library is stored as a JSON file:

- If XDG_DATA_HOME is set: $XDG_DATA_HOME/futon/library.json.
- Otherwise: ~/.local/share/futon/library.json.

The library file contains local title metadata, source identifiers, imported file paths, and reading progress. It is **not encrypted**; the application restricts file and directory permissions to the current user on POSIX filesystems where those permissions are supported.

The phone-sync cache is stored under:

~~~text
$XDG_DATA_HOME/futon/sync/
~~~

or, when XDG_DATA_HOME is unset:

~~~text
~/.local/share/futon/sync/
~~~

That cache is encrypted using the account vault key and authenticated to the account ID. The access token and master password are not saved there. The application does not yet integrate Linux Secret Service, KWallet, or another OS keyring for session-token persistence.

Keep a separate backup of your library file and imported media. Export recovery material to a secure location and do not share the recovery code or recovery JSON with anyone.

## Tests and CI

Run the desktop tests/checks:

~~~bash
cd desktop
../gradlew --no-daemon test check
~~~

The Linux GitHub Actions workflow is intended to run the same checks, build the application image, generate Debian and RPM packages, create a portable tarball, and upload the artifacts. The workflow targets Ubuntu 24.04 x86-64.

The branch's latest Android debug workflow has passed, but the Linux desktop test workflow has not yet passed. Until the Linux workflow completes successfully, treat native package and portable-image installation as unverified.

## Current limitations

This is a subset port, not feature parity with Android. In particular, the following Android features are not yet fully ported:

- Background manga/novel downloading, queue management, scheduling, and downloaded-content synchronization.
- Full Android reader feature set: gestures, Webtoon and double-page modes, reader themes/layout controls, TTS, E-Ink behavior, and all Android-supported image/archive formats.
- Full light novel source/catalog and reading experience.
- Source authentication/configuration editors, extension/repository management, parser updates, and complete challenge/cookie hand-off.
- Tracking/scrobbling integrations such as AniList, MyAnimeList, Kitsu, and Shikimori.
- Android notifications, recommendations, Updates Map, cross-source migration, and many advanced library filters/sorts.
- App locking, biometrics, Android-specific settings, and several account/recovery workflows.
- Background synchronization while the desktop client is closed.
- Full recovery-kit import/restore UI and OS keyring integration.

See PORTING_STATUS.md for the porting checklist and sync implementation notes.

## Troubleshooting

### Gradle cannot download a dependency

Check the network connection and retry from the desktop/ directory:

~~~bash
../gradlew --refresh-dependencies test check
~~~

The build uses Maven Central, Google Maven, Gradle Plugin Portal, and JitPack. A dependency outage or unavailable JitPack artifact can prevent the build from completing.

### The application does not start

Run it from a terminal to see the error output. Confirm that the host has a working graphical session and compatible graphics/window-system libraries. The current build is targeted at Linux x86-64.

### A manga source does not load

Not every Android source integration is available on desktop. Sites that require Android-only source authentication, interactive browser challenges, or browser cookies may not work yet.

### An imported book no longer opens

The library stores the original absolute file path. Restore the file to that path or remove the stale entry and import the file again.

### Phone sync asks you to sign in again

This is expected after restarting the desktop app. Session tokens are intentionally not persisted in the current implementation.

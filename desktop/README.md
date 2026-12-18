# Futon Desktop for Linux

Futon Desktop is a native Kotlin/JVM and Compose Desktop client developed alongside Futon's Android application. It includes manga and light-novel discovery, a persistent offline download queue, desktop readers, source authentication, a signed JVM extension API, tracking integrations, and optional encrypted phone sync.

> **Development build — not complete Android feature parity.** The desktop port now implements the core behavior in the parity areas listed below, but some advanced Android behavior and platform-specific features remain unported. The packaging workflow targets Linux x86-64 and ARM64 on Ubuntu 24.04. No package can be guaranteed to run on every distribution, libc, CPU architecture, or desktop environment.

## Current desktop features

| Area | Linux desktop implementation |
| --- | --- |
| Manga discovery | Futon's JVM-compatible parser bundle for source selection, search, details, chapter lists, and remote pages. |
| Background downloads | Persistent manga and novel chapter queues, page progress, pause, resume, retry, removal, interrupted-task recovery, manga CBZ output, and novel EPUB output. |
| Manga reader | Paged, double-page, and Webtoon layouts; LTR/RTL; keyboard and tap navigation; pinch/double-tap zoom; light, sepia, dark, and AMOLED palettes. |
| Local library and history | Desktop favorites, progress, custom categories, pinned favorites, category filters, imported files, and offline reading. |
| Local reader formats | CBZ, PDF, and EPUB. |
| Light novels | Thirteen built-in source adapters, catalogue/search, details, chapter lists, text reader, themes, TTS, and offline EPUB downloads. |
| Source authentication | Per-source HTTP headers and cookies. Linux Secret Service persistence when available. |
| Extensions | HTTPS repository catalogues, repository checksum verification, publisher-signed JVM JAR installation, explicit signer fingerprint trust, and extension-provided sources. |
| Tracking/scrobbling | AniList, MyAnimeList, Kitsu, and Shikimori connection, manga search/linking, chapter-progress updates, and list status/score/comment editing. |
| Phone sync | Optional encrypted Android-compatible vault snapshots, granular history/categories/favorites/bookmarks, pin metadata, deletion tombstones (including offline category deletion), and conflict handling. |

The manga and novel queues run while Futon Desktop is open. They do not use Android WorkManager. Downloaded files remain on the desktop and do not transfer through phone sync.

### Extension security

Desktop extensions are JVM code and execute with the same user permissions as Futon. The loader is **not a Java sandbox**. Install only code from publishers you trust and independently verify the SHA-256 signing fingerprint. Android Mihon/Tachiyomi APK or DEX extensions cannot run in a regular Linux JVM; desktop extensions must implement Futon's desktop JAR API.

## Linux compatibility and packages

The current workflow matrix is configured to build on **Ubuntu 24.04 x86-64 and Ubuntu 24.04 ARM64** and generate:

- Debian package (.deb).
- RPM package (.rpm).
- AppImage.
- Flatpak bundle.
- Portable tar.gz with the jpackage application image and bundled Java runtime.

These formats broaden distribution coverage: Debian/RPM packages suit their package-manager families, while AppImage and Flatpak are distribution-neutral formats. They do not guarantee compatibility with every kernel, libc, GPU/graphics stack, desktop environment, or filesystem. The matrix is configured for x86-64 and ARM64, but each architecture still requires a successful build and target-machine smoke test. 32-bit and musl/Alpine are not targets.

GitHub Actions artifacts are temporary (currently 14-day retention), not a stable public release. See the [Linux desktop workflow](https://github.com/allen-s-projects-D/Futon-desktop/actions/workflows/linux-desktop.yml) for the latest artifacts after a successful run.

## Build and test from source

Requirements: Linux x86-64 or ARM64, JDK 17, network access to Gradle repositories, and a graphical X11 or Wayland session with compatible host graphics libraries.

The Gradle wrapper is included. Android Studio and the Android SDK are not required for the standalone desktop build.

~~~bash
git clone --branch feature/linux-desktop-client https://github.com/allen-s-projects-D/Futon-desktop.git
cd Futon-desktop/desktop

# Unit tests and static checks
../gradlew --no-daemon test check

# Run from source
../gradlew run

# Build application image and Debian/RPM packages
../gradlew createDistributable packageDeb packageRpm
~~~

The application image is under desktop/build/compose/binaries/main/app/. Debian and RPM packages are generated under desktop/build/compose/binaries/main/deb/ and desktop/build/compose/binaries/main/rpm/.

### Install a Debian package

From the repository root after building:

~~~bash
sudo apt install ./desktop/build/compose/binaries/main/deb/*.deb
sudo apt remove futon
~~~

### Install an RPM package

From the repository root after building:

~~~bash
sudo dnf install ./desktop/build/compose/binaries/main/rpm/*.rpm
sudo dnf remove futon
~~~

Use zypper on openSUSE instead of dnf.

### Run the AppImage

Download the matching architecture from the successful Linux workflow artifact: `futon-linux-x86_64.AppImage` for x86-64 or `futon-linux-aarch64.AppImage` for ARM64:

~~~bash
chmod +x futon-linux-x86_64.AppImage
./futon-linux-x86_64.AppImage
~~~

On ARM64, use `futon-linux-aarch64.AppImage` in the same commands.

On systems without compatible FUSE support, try:

~~~bash
APPIMAGE_EXTRACT_AND_RUN=1 ./futon-linux-x86_64.AppImage
~~~

### Install the Flatpak bundle

Download `futon-linux-x86_64.flatpak` for x86-64 or `futon-linux-aarch64.flatpak` for ARM64 from the workflow artifact. The Flathub remote supplies the Freedesktop runtime:

~~~bash
flatpak remote-add --user --if-not-exists flathub https://flathub.org/repo/flathub.flatpakrepo
flatpak install --user ./futon-linux-x86_64.flatpak
flatpak run io.github.landwarderer.futon
~~~

On ARM64, install `futon-linux-aarch64.flatpak` instead. Remove it with:

~~~bash
flatpak uninstall --user io.github.landwarderer.futon
~~~

The Flatpak requests home-directory access for local-file imports and data storage, plus access to the Secret Service D-Bus interface. Review sandbox permissions before installing.

### Run the portable tar archive

Download futon-linux-portable.tar.gz from the workflow artifact:

~~~bash
mkdir -p "$HOME/.local/opt/futon"
tar -xzf futon-linux-portable.tar.gz -C "$HOME/.local/opt/futon"
"$HOME/.local/opt/futon/bin/futon"
~~~

The app image includes Java, but host graphics/window-system libraries are still required. Removing this portable copy does not remove personal data under XDG_DATA_HOME/futon or ~/.local/share/futon.

## First launch and use

### Manga downloads and reading

Open **Discover**, choose a parser source, and search. Open a manga and choose **Download** beside a chapter to enqueue it. The **Downloads** view shows status and page progress. Queued or downloading tasks can be paused; paused tasks can resume; failed tasks can retry. Completed manga chapters are saved as CBZ files and added to the library.

Manga download queues are stored under XDG_DATA_HOME/futon/downloads/ or ~/.local/share/futon/downloads/. Interrupted manga chapters restart from their first page; incomplete CBZ files are not published as completed downloads.

The Library screen supports custom categories, category assignment, pin/unpin, category filters, and favorite removal. Category changes and deletions are included in the encrypted phone-vault sync; category deletions are retained locally while sync is disabled and replayed as tombstones on a later sync.

The manga reader includes paged, double-page, and Webtoon layouts, keyboard and tap navigation, LTR/RTL direction, zoom, and palettes. Android-only E-Ink behavior, the complete tap-grid/gesture configuration, and every Android image decoder are not ported.

### Light novels

Open **Light novels**, choose a source, and search or browse its catalogue. Open a title to view chapters. Read a chapter online, or queue one or all chapters for offline reading. Completed offline chapters are saved as EPUB files and can be opened from the novel workspace or main library.

The novel reader has light, sepia, dark, and AMOLED themes. Local text-to-speech uses espeak-ng or espeak if installed on the host; Futon does not bundle a speech engine. The thirteen site adapters may stop working if a source website changes its markup or blocks automated requests.

### Source authentication

Open **Source authentication**, choose the Manga sources or Light novel sources tab, then select a source. You can supply custom HTTP headers (one per line) and a cookie header. Save the session. If Linux Secret Service is available and unlocked, credentials are stored there; otherwise they remain in memory until Futon exits.

Some sites still require a browser challenge, JavaScript behavior beyond the parser runtime, or manual cookie refresh. Futon does not automatically extract cookies from browser profiles.

### Extensions

Open **Extensions** to add an HTTPS repository manifest, refresh its catalogue, and inspect an available extension. The repository entry advertises the JAR checksum and publisher fingerprint; Futon verifies both against the downloaded, signed JAR and checks the extension manifest/API before asking for explicit publisher trust. You can also install a local JAR or inspect one from a direct HTTPS URL. Extension code runs with the user's process permissions and is not sandboxed.

Repository manifests use schema version 1. See [the example manifest](examples/extension-repository.json). Each extension entry must contain `id`, `name`, `version`, `apiVersion`, `downloadUrl`, `signerSha256`, and `sha256`. Both fingerprints are 64-character hexadecimal SHA-256 values. Generate the archive checksum with `sha256sum extension.jar` and inspect the signing certificate with `keytool -printcert -jarfile extension.jar`. Host the manifest and JAR over HTTPS. The repository URL is not a trust decision; users still verify and approve the publisher fingerprint at install time.

Android Mihon/Tachiyomi APK or DEX packages are not compatible with the desktop plugin API.

### Tracking and scrobbling

Open **Tracking** and choose AniList, MyAnimeList, Kitsu, or Shikimori. OAuth providers require a developer application and client credentials supplied by the user; Futon does not ship private OAuth secrets. Kitsu currently uses its supported account login flow. Connect the account, select a local manga, search the provider catalogue, and link the matching title. Reading progress is submitted when the reader reaches the end of a chapter. For linked entries, you can also update status, a normalized 0–10 score, and notes/comments; the desktop adapter converts those values to each provider's format.

## Optional encrypted phone sync

Phone sync is opt-in. Configure the existing zero-knowledge sync account/server on Android, then open **Phone sync** on desktop and sign in to the same account. The server URL must use HTTPS.

The desktop uses the Android-compatible Argon2id, HKDF, AES-256-GCM, and compressed snapshot format. Granular records include history, categories, favorites, bookmarks, and deletion tombstones. Snapshot version conflicts can be resolved with Keep desktop, Use phone, or Merge both. Optional automatic sync runs every 15 minutes while the app remains open.

Important limitations:

- When Linux Secret Service is available and unlocked, the desktop stores the bearer token and vault key in the OS keyring and restores the session after you enable phone sync. The master password is never stored. If Secret Service is unavailable or locked, sign in again after restarting.
- Downloaded CBZ/EPUB file bytes and download queues do not sync.
- Android-only snapshot sections are preserved by full snapshot merges but are not editable from desktop.
- Full recovery-kit restore UI is not available; recovery export is supported.
- Live end-to-end interoperability with a real Android account and deployed sync server still needs dedicated device-level verification.

Back up important data before first cross-device sync.

## Data and privacy

Data is stored under XDG_DATA_HOME/futon/, or ~/.local/share/futon/ if XDG_DATA_HOME is unset. The local library is a JSON file and is not encrypted; Futon restricts permissions to the current user where POSIX permissions are supported. Manga and novel downloads, queue state, tracking links, and other local records are kept under this directory.

The phone-sync cache is encrypted separately under sync/. The master password and access token are not stored there. Source and tracking credentials use Linux Secret Service when available. Keep backups of local data and imported media. Treat recovery codes, recovery JSON, access tokens, and site cookies as secrets.

The Flatpak bundle grants home-directory access for desktop file imports and data storage. It is not a tightly restricted filesystem sandbox; review permissions during installation.

## Automated verification

The Linux workflow runs desktop unit tests and checks, builds the jpackage app image, creates Debian and RPM packages, assembles the portable tar archive, builds a Flatpak bundle and an AppImage, then uploads all artifacts. The workflow matrix targets Ubuntu 24.04 x86-64 and ARM64 with JDK 17. A successful CI run verifies a build pipeline on the corresponding runner, not installation on every Linux distribution.

## Remaining Android parity work

Outstanding Android parity includes:

- Advanced Android download scheduling (network, charging, off-peak), priority/smart-download rules, auto-download-next-chapter, notifications, and cross-device download state.
- Full reader parity: E-Ink flash behavior, all image codecs, complete configurable tap grids/gesture mappings, advanced cropping/image filters, and all display/orientation settings.
- Full Android light-novel parsing/configuration parity and the complete site-specific parser catalog.
- Complete source configuration/presets, parser update management, automatic browser challenge/cookie hand-off, and all Android extension formats/ecosystems.
- Broader scrobbling parity (complete Android metadata, advanced provider-specific management, ratings/status/comments fields not exposed by every provider, and the full provider management UI).
- Recommendations, updates feed/map, push notifications, backups/restore, cross-source migration, advanced filters/sorts, app lock/biometrics, widgets, and Android OS-specific integrations.
- Background operation and synchronization while the desktop app is closed.
- Complete recovery-kit restore UI and persistent sync-session token integration with Linux Secret Service.

## Troubleshooting

**Gradle cannot download a dependency:** retry from desktop/ with ../gradlew --refresh-dependencies test check.

**The app does not start:** run ../gradlew run from desktop/ to view errors. Check the active X11/Wayland session and host graphics libraries.

**A source fails:** confirm it works in a browser. Websites can change, require authentication, or block automated requests. Add source headers/cookies where applicable.

**A JAR extension is rejected:** verify the signed JAR, desktop API version, and signer fingerprint. Android APK/DEX extensions are not supported.

**TTS is unavailable:** install espeak-ng or espeak and restart Futon.

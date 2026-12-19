# Kon for Linux

Kon is an independent Linux-first desktop application derived from AppFuton/Futon and
Kotatsu. It is now undergoing a full migration from the original Kotlin/JVM port to a
Rust-native application using GTK4 and Libadwaita through gtk-rs. New application
functionality belongs in the Rust workspace under native/.

The Kotlin/JVM implementation remains temporarily available as a feature-complete
reference and compatibility fallback while its features are ported. The GTK/Rust
executable currently provides the new application shell and core infrastructure, not
complete reader or feature parity. The feature table below describes capabilities in the
existing Kotlin fallback; it must not be interpreted as proof that those features have
already been ported to Rust.

The product goal is a native Linux desktop reader that preserves useful Futon workflows
while improving source reliability, local data ownership, networking, privacy, accessibility,
and Linux integration. Futon Android sync remains a compatibility requirement. See
[the Rust migration plan](docs/RUST_MIGRATION.md) and [PORTING_STATUS.md](PORTING_STATUS.md).

## Project origin, credits, and license

Kon builds on the work and ideas of the AppFuton/Futon maintainers and [contributors](https://github.com/AppFuton/Futon/graphs/contributors). Futon is a fork of the original Kotatsu project; Kon also acknowledges the Kotatsu developers and [contributors](https://github.com/KotatsuApp/Kotatsu/graphs/contributors), community contributors, translators, and the [Kotatsu-Redo parser project](https://github.com/Kotatsu-Redo/kotatsu-parsers-redo) whose source adapters are used by this desktop port.

Kon is independently maintained. It is not published by, affiliated with, sponsored by, or endorsed by AppFuton or Kotatsu. Upstream copyright and license notices are retained. This modified desktop distribution is licensed under **GNU GPL-3.0-only**; see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Rust-native development status

The migration foundation currently includes a native GTK shell, a capability-aware
multi-source registry, source-specific HTTP transport and proxy routing, encrypted
local storage, Futon sync services, and a user-controlled content-policy engine. These
services are under active development and are not yet full Rust feature parity. The
existing feature table below describes the retained Kotlin fallback, not a guarantee that
each feature is already available in the Rust app. No NSFW image model is bundled yet.

## Current desktop features

| Area | Linux desktop implementation |
| --- | --- |
| Manga discovery | Kon's JVM-compatible parser bundle for source selection, search, details, chapter lists, and remote pages; the GTK shell exposes parser-advertised genre, state, rating, type, demographic, year, and author filters where supported. |
| Background downloads | Persistent manga and novel chapter queues, page progress, pause, resume, retry, removal, interrupted-task recovery, manga CBZ output, and novel EPUB output. |
| Manga reader | GTK reader with single-page, two-page RTL/LTR spreads, and batched continuous Webtoon scrolling; keyboard/page navigation, configurable tap zones, crop/rotation/fit, light/sepia/dark/AMOLED palettes, software E-Ink tones, and double-click zoom. Automatic adaptation to monitor or device rotation remains unimplemented. |
| Local library and history | Native GTK Library with local documents, desktop and phone-synced favorites, custom categories, category filtering, pin/unpin and favorite removal; dedicated GTK History with local/remote manga and novel resume; imported files and offline reading. |
| Local reader formats | CBZ, PDF, and EPUB. |
| Light novels | Thirteen built-in source adapters, catalogue/search, details, chapter lists, GTK-native include/exclude genre filters where supplied by the source, Pango typography, local eSpeak TTS controls, and offline EPUB downloads. |
| Source authentication | Per-source HTTP headers and cookies. Linux Secret Service persistence when available. |
| Extensions | HTTPS repository catalogues, repository checksum verification, publisher-signed JVM JAR installation, explicit signer fingerprint trust, and extension-provided sources. |
| Tracking/scrobbling | AniList, MyAnimeList, Kitsu, and Shikimori connection, manga search/linking, chapter-progress updates, and list status/score/comment editing. |
| Phone sync and bookmarks | Optional encrypted Android-compatible vault snapshots, granular history/categories/favorites/bookmarks, native GTK Bookmarks with open and remove actions, remote-reader bookmark creation, pin metadata, deletion tombstones (including offline category deletion), and conflict handling. |

The manga and novel queues use desktop-owned scheduling and persisted local state while Kon is running. The application does not use or depend on Android WorkManager. Downloaded files remain on the desktop and do not transfer through phone sync.

### Extension security

Desktop extensions are JVM code and execute with the same user permissions as Kon. The loader is **not a Java sandbox**. Install only code from publishers you trust and independently verify the SHA-256 signing fingerprint. Mihon/Tachiyomi APK or DEX extensions run only in a separately installed Suwayomi-Server with its own Java 21+ runtime. Kon connects to that server over its API; APK/DEX code is never loaded or executed inside Kon.

New extension source code can use the Kon-named Kotlin API aliases in `io.github.landwarderer.kon.desktop.extensions`, such as `KonDesktopExtension`, `KonDesktopSource`, and `KonMihonExtension`. New JAR manifests should use `Kon-Extension-Id`, `Kon-Extension-Name`, `Kon-Extension-Version`, and `Kon-Extension-API`. For binary compatibility, the aliases still compile to the Futon v1 JVM interface, so the ServiceLoader file must remain `META-INF/services/io.github.landwarderer.futon.desktop.extensions.FutonDesktopExtension`. Kon also accepts the older `Futon-Extension-*` manifest attributes when inspecting existing signed JARs.

## Linux compatibility and packages

The current workflow matrix builds on **Ubuntu 26.04 x86-64 and Ubuntu 26.04 ARM64** and generates:

- Debian package (.deb).
- RPM package (.rpm).
- AppImage.
- Flatpak bundle.
- Portable tar.gz with the jpackage application image and bundled Java runtime.

These formats broaden distribution coverage: Debian/RPM packages suit their package-manager families, while AppImage and Flatpak are distribution-neutral formats. They do not guarantee compatibility with every kernel, libc, GPU/graphics stack, desktop environment, or filesystem. The matrix is configured for x86-64 and ARM64, but each architecture still requires a successful build and target-machine smoke test. 32-bit and musl/Alpine are not targets.

GitHub Actions artifacts are temporary (currently 14-day retention), not a stable public release. See the [Linux desktop workflow](https://github.com/allen-s-projects-D/Kon/actions/workflows/linux-desktop.yml) for the latest artifacts after a successful run.

## Build the Rust-native application

Requirements: stable Rust, GTK4 and Libadwaita development packages, pkg-config, and a
C toolchain for native dependencies.

    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --all-targets
    cargo run -p kon-app

The Rust UI is an early shell. The Kotlin fallback remains the usable feature reference
until the corresponding Rust reader, parser, library, sync, download, and settings workflows
have passed migration checks.

## Build the Kotlin migration fallback

The existing implementation still requires JDK 25 and the Gradle wrapper while its features
are being ported. These commands validate the fallback, not the Rust application.

## Build and test from source

Requirements: Linux x86-64 or ARM64, JDK 25 with JEP 493 runtime-image linking, GTK 4.22+, Libadwaita 1.9+, GTK/Adw GObject Introspection typelibs, and network access to Gradle repositories. The application runtime keeps `includeAllModules` disabled; it does not request the `jdk.jlink` tool module.

The Gradle wrapper is included. Android Studio and the Android SDK are not required for the standalone desktop build.

~~~bash
git clone https://github.com/allen-s-projects-D/Kon.git
cd Kon

# Unit tests and static checks
./gradlew --no-daemon test check

# Run from source
./gradlew run

# Build the self-contained JVM application image
./gradlew createDistributable

# Assemble the DEB and Fedora RPM
bash scripts/package-linux-native.sh 10.0.0 fedora

# Assemble the openSUSE-specific RPM
bash scripts/package-linux-native.sh 10.0.0 opensuse
~~~

The application image is under build/compose/binaries/main/app/. The DEB and RPM packages are generated under build/compose/binaries/main/deb/ and build/compose/binaries/main/rpm/. The Fedora RPM depends on `gtk4` and `libadwaita`, which contain the typelibs on Fedora. The openSUSE RPM has its own release suffix and depends on `libgtk-4-1`, `libadwaita-1-0`, `typelib-1_0-Gtk-4_0`, and `typelib-1_0-Adw-1`. AppImage and portable archives use the system GTK/Libadwaita runtime; they are not self-contained GTK distributions.

### Install a Debian package

From the repository root after building:

~~~bash
sudo apt install ./build/compose/binaries/main/deb/*.deb
sudo apt remove kon
~~~

### Install an RPM package

From the repository root after building:

~~~bash
sudo dnf install ./build/compose/binaries/main/rpm/kon-10.0.0-1.x86_64.rpm
sudo dnf remove kon
~~~

On openSUSE Tumbleweed, install its dedicated RPM variant:

~~~bash
sudo zypper install ./build/compose/binaries/main/rpm/kon-10.0.0-1.opensuse.x86_64.rpm
sudo zypper remove kon
~~~

### Run the AppImage

Download the matching architecture from the successful Linux workflow artifact: `kon-linux-x86_64.AppImage` for x86-64 or `kon-linux-aarch64.AppImage` for ARM64:

~~~bash
chmod +x kon-linux-x86_64.AppImage
./kon-linux-x86_64.AppImage
~~~

On ARM64, use `kon-linux-aarch64.AppImage` in the same commands.

On systems without compatible FUSE support, try:

~~~bash
APPIMAGE_EXTRACT_AND_RUN=1 ./kon-linux-x86_64.AppImage
~~~

### Install the Flatpak bundle

Download `kon-linux-x86_64.flatpak` for x86-64 or `kon-linux-aarch64.flatpak` for ARM64 from the workflow artifact. The Flathub remote supplies the GNOME 50 runtime (GTK 4.22 and Libadwaita 1.9):

~~~bash
flatpak remote-add --user --if-not-exists flathub https://flathub.org/repo/flathub.flatpakrepo
flatpak install --user ./kon-linux-x86_64.flatpak
flatpak run io.github.landwarderer.kon
~~~

On ARM64, install `kon-linux-aarch64.flatpak` instead. Remove it with:

~~~bash
flatpak uninstall --user io.github.landwarderer.kon
~~~

The Flatpak uses the GNOME 50 platform runtime, does not request blanket home-directory access, and selects files through XDG document-portal grants. It receives read-only access to the old Futon Flatpak data directory for one-time migration. Kon stores new application data in its own Flatpak-specific XDG data directory and uses the XDG Secret portal for optional keyring persistence.

### Run the portable tar archive

Download kon-linux-portable.tar.gz from the workflow artifact:

~~~bash
mkdir -p "$HOME/.local/opt/kon"
tar -xzf kon-linux-portable.tar.gz -C "$HOME/.local/opt/kon"
"$HOME/.local/opt/kon/bin/kon"
~~~

The app image includes Java, but host graphics/window-system libraries are still required. Removing this portable copy does not remove personal data under XDG_DATA_HOME/kon or ~/.local/share/kon.

## Rebrand compatibility

The Debian/RPM packages install Kon as the primary launcher, Flatpak ID, application ID, and data directory. They also provide a futon command/path alias and a hidden legacy desktop handler for existing integrations. Kon accepts both kon:// and legacy futon:// links. On first start, a link-free ~/.local/share/futon tree is moved into Kon's data directory. If the legacy tree contains symbolic links, Kon copies regular files/directories without following links and retains the original directory as a recovery copy. When Kon data already exists, only missing files are copied and the legacy directory is retained. Existing Futon Secret Service entries are read as a fallback and are removed when the matching Kon credential is deleted.

## First launch and use

### Manga downloads and reading

Open **Discover**, choose a parser source, and search. Open a manga and choose **Download** beside a chapter to enqueue it. The **Downloads** view shows status and page progress. Queued or downloading tasks can be paused; paused tasks can resume; failed tasks can retry. Completed manga chapters are saved as CBZ files and added to the library.

Manga download queues are stored under XDG_DATA_HOME/kon/downloads/ or ~/.local/share/kon/downloads/. Interrupted manga chapters restart from their first page; incomplete CBZ files are not published as completed downloads.

The Library screen supports custom categories, category assignment, pin/unpin, category filters, and favorite removal. Category changes and deletions are included in the encrypted phone-vault sync; category deletions are retained locally while sync is disabled and replayed as tombstones on a later sync.

The GTK reader supports single-page, two-page RTL/LTR spreads, and batched five-page vertical Webtoon scrolling. It applies crop/rotation/fit transforms, light/sepia/dark/AMOLED palettes, grayscale E-Ink tone rendering, configurable left/center/right tap actions, and double-click zoom. Automatic adaptation to monitor or device rotation is not yet implemented. Device-specific FBInk refresh is available only when a compatible backend is detected; waveform quality and ghosting remain unverified until checked on the physical reader.

### Light novels

Open **Light novels**, choose a source, and search or browse its catalogue. Open a title to view chapters. Read a chapter online, or queue one or all chapters for offline reading. Completed offline chapters are saved as EPUB files and can be opened from the novel workspace or main library.

The GTK novel reader applies font family/size, theme and custom colors, Pango line height, paragraph spacing, margins, alignment, continuous/paged paragraph mode, and persisted speech speed. Local text-to-speech uses espeak-ng or espeak if installed on the host; Kon does not bundle a speech engine. The thirteen site adapters may stop working if a source website changes its markup or blocks automated requests.

### Source authentication

Open **Source authentication**, choose the Manga sources or Light novel sources tab, then select a source. You can supply custom HTTP headers (one per line) and a cookie header. Save the session. If Linux Secret Service is available and unlocked, credentials are stored there; otherwise they remain in memory until Kon exits.

Some sites still require a browser challenge, JavaScript behavior beyond the parser runtime, or manual cookie refresh. Kon does not automatically extract cookies from browser profiles.

### Extensions

Open **Extensions** to add an HTTPS repository manifest, refresh its catalogue, and inspect an available extension. The repository entry advertises the JAR checksum and publisher fingerprint; Kon verifies both against the downloaded, signed JAR and checks the extension manifest/API before asking for explicit publisher trust. You can also install a local JAR or inspect one from a direct HTTPS URL. Extension code runs with the user's process permissions and is not sandboxed.

Repository manifests use schema version 1. See [the example manifest](examples/extension-repository.json). Each extension entry must contain `id`, `name`, `version`, `apiVersion`, `downloadUrl`, `signerSha256`, and `sha256`. Both fingerprints are 64-character hexadecimal SHA-256 values. Generate the archive checksum with `sha256sum extension.jar` and inspect the signing certificate with `keytool -printcert -jarfile extension.jar`. Host the manifest and JAR over HTTPS. The repository URL is not a trust decision; users still verify and approve the publisher fingerprint at install time.

Mihon/Tachiyomi APK or DEX packages are not Kon plugins. Install and run them in a separate Suwayomi-Server configured with its own Java 21+ runtime; Kon only acts as an API client.

### Tracking and scrobbling

Open **Tracking** and choose AniList, MyAnimeList, Kitsu, or Shikimori. OAuth providers require a developer application and client credentials supplied by the user; Kon does not ship private OAuth secrets. Kitsu currently uses its supported account login flow. Connect the account, select a local manga, search the provider catalogue, and link the matching title. Reading progress is submitted when the reader reaches the end of a chapter. For linked entries, you can also update status, a normalized 0–10 score, and notes/comments; the desktop adapter converts those values to each provider's format.

## Optional encrypted phone sync

Phone sync is opt-in. Configure the existing zero-knowledge sync account/server on Android, then open **Phone sync** on desktop and sign in to the same account. The server URL must use HTTPS.

The desktop uses the Android-compatible Argon2id, HKDF, AES-256-GCM, and compressed snapshot format. Granular records include history, categories, favorites, bookmarks, and deletion tombstones. Snapshot version conflicts can be resolved with Keep desktop, Use phone, or Merge both. Optional automatic sync runs every 15 minutes while the app remains open.

Important limitations:

- When Linux Secret Service is available and unlocked, the desktop stores the bearer token and vault key in the OS keyring and restores the session after you enable phone sync. The master password is never stored. If Secret Service is unavailable or locked, sign in again after restarting.
- Downloaded CBZ/EPUB file bytes and download queues do not sync.
- platform-specific snapshot sections are preserved by full snapshot merges but are not editable from desktop.
- Full recovery-kit restore UI is not available; recovery export is supported.
- Live end-to-end interoperability with a real Android account and deployed sync server still needs dedicated device-level verification.

Back up important data before first cross-device sync.

## Data and privacy

Data is stored under XDG_DATA_HOME/kon/, or ~/.local/share/kon/ if XDG_DATA_HOME is unset. Existing Futon data is migrated as described in Rebrand compatibility. The local library is a JSON file and is not encrypted; Kon restricts permissions to the current user where POSIX permissions are supported. Manga and novel downloads, queue state, tracking links, and other local records are kept under this directory.

Phone sync remains interoperable with the original Futon Android client when both devices use the same account and compatible sync server. The phone-sync cache is encrypted separately under sync/. The master password and access token are not stored there. Source and tracking credentials use Linux Secret Service when available. Keep backups of local data and imported media. Treat recovery codes, recovery JSON, access tokens, and site cookies as secrets.

The Flatpak bundle does not request unrestricted home-directory access. File imports and recovery exports use XDG document portal grants; Secret Service access is optional and handled through the desktop keyring.

## Automated verification

The Linux workflow targets Ubuntu 26.04 x86-64 and ARM64 with Temurin JDK 25 and JEP 493 runtime-image linking. It runs unit tests, X11 and Weston headless-Wayland GTK smoke tests, builds the jpackage app image and GNOME 50 Flatpak, creates AppImage and portable archives, and packages a DEB plus distinct Fedora/openSUSE RPM variants. jlink diagnostics are preserved when runtime-image creation fails. It upgrades 9.9.9 packages to 10.0.0 and checks desktop registration, removal, and user-data retention in Debian testing, Fedora, and openSUSE containers. A successful CI run still does not replace a real workstation test.

## Linux desktop integration status

Kon now starts in a GTK4/Libadwaita-native shell while retaining the existing Compose workspace as a compatibility path for screens not yet migrated:

- **File selection:** Linux open/save dialogs use `xdg-desktop-portal` FileChooser. The portal backend supplies the desktop-native chooser (for example, GTK on GNOME or Qt on KDE Plasma), and file access is limited to selected document grants inside Flatpak. Non-sandboxed minimal sessions retain a fallback chooser.
- **Notifications:** host sessions use the Freedesktop notification D-Bus service; Flatpak uses the notification portal. `notify-send` is a compatibility fallback.
- **Credentials:** host sessions use Secret Service through `secret-tool`; Flatpak uses the XDG Secret portal through the GNOME 50 runtime. Availability checks inspect the relevant D-Bus service/interface rather than looking for an existing Kon item, so a new empty keyring can still be used. When the portal/keyring is unavailable or locked, persistence fails safely and Kon keeps credentials only for the running process; no plaintext credential file is written.
- **Background downloads:** optional systemd user timer/service installation supports persistent timers, service status, next-run information, last result, and logout lingering where permitted. Flatpak cannot install a host systemd user service.
- **Desktop launch:** supported PDF, EPUB, and CBZ MIME types, file-open arguments, an import action, launcher actions, application icon, and AppStream metadata are included in the Linux assets. Kon registers the `kon://` URL scheme and retains the old `futon://` scheme as a compatibility alias. Version 1 supports `kon://open?path=%2Fabsolute%2Fpath%2Fbook.cbz` for a local CBZ/PDF/EPUB and `kon://library?item=ITEM_ID` for an existing imported local-library item. Links cannot fetch remote URLs or execute commands.

The following are still not complete and must not be mistaken for native integration:

- **Toolkit:** the GTK4/Libadwaita shell, Home, local Library/import with Gdk file-list drag-and-drop, local CBZ/PDF/EPUB reader, authenticated manga-page reader, parser-capability-aware manga discovery filters, 13-source light-novel discovery/details/text reader with include/exclude filters and native Pango typography/TTS, manga and novel download queues, signed-JVM-extension repository management, AniList/MyAnimeList/Kitsu/Shikimori connections, encrypted phone sync, and core download/reader settings are native. The remaining Compose compatibility path is used for automatic orientation behavior that depends on the host display or device rotation.
- **Wayland and scaling:** the native shell uses GDK's Wayland backend when the session is Wayland; GDK handles compositor scale information and fractional scaling. CI runs X11 at 2x and a headless Weston Wayland smoke test. Mixed-DPI monitor moves and fractional-scale presentation still require real GNOME/Plasma/wlroots sessions. The compatibility window remains on Compose/Skiko.
- **Accessibility:** native GTK controls use GTK accessibility roles/actions and AT-SPI. CI launches the native shell with GTK's AT-SPI backend under X11 and Wayland. Orca announcements, high contrast, focus order, and the remaining Compose compatibility screens still need actual desktop screen-reader testing.
- **Desktop coverage:** automated tests run generic X11 and Weston Wayland sessions. `scripts/verify-linux-desktop-session.sh --report PATH --start-orca` records the active desktop, portal service and installed backend descriptors, monitor tools, input-method daemon, and accessibility availability. Actual GNOME, KDE Plasma, Xfce, Cinnamon, Sway, and Hyprland portal requests, mixed-DPI transitions, IME interaction, drag/drop, Orca speech/focus, and high contrast still require a human-run desktop session; use docs/LINUX_DESKTOP_VALIDATION.md.
- **Package lifecycle:** CI creates 9.9.9 and 10.0.0 DEBs, Fedora RPMs, and openSUSE-specific RPMs, then exercises upgrades, launcher registration, removal, and persistence of ~/.local/share/kon in Debian testing, Fedora, and openSUSE. Other distro releases still need testing.

## Platform and integration boundaries

| Area | Desktop behavior and requirement |
| --- | --- |
| **E-Ink hardware** | Software rendering is available. Hardware waveform control requires a device-specific FBInk build that matches the connected reader. Actual refresh quality, ghosting, and readability require testing on that physical device. |
| **Image formats** | Bundled ImageIO providers handle the formats listed by the desktop decoder. HEIC/HEIF and JPEG XL use the optional FFmpeg fallback when no compatible ImageIO reader is registered. Install FFmpeg on the host for those formats when needed. |
| **Mihon/Tachiyomi APK and DEX** | Compatibility is provided only through a separately installed Suwayomi-Server. That server needs its own Java 21+ runtime. Kon connects to the server API and never executes Android APK/DEX code in its own process. |
| **Source authentication** | CAPTCHA bypass is intentionally unsupported. Complete browser challenges manually and provide valid source cookies or headers through Source authentication. |
| **Tracking metadata** | Fields are shown only when the linked provider or an exact-title supplemental catalogue returns them. Missing provider fields remain unavailable rather than being fabricated or inferred. |

The native window accepts local CBZ/PDF/EPUB drops through GTK's GdkFileList drop target; real file-manager/portal combinations still need testing on each target desktop. The host-session report is a diagnostic and checklist generator, not a pass/fail certification for desktop environments. These are explicit hardware, upstream-service, or security boundaries; they are not Android modules embedded in the desktop application.

## Troubleshooting

**Gradle cannot download a dependency:** retry from desktop/ with ./gradlew --refresh-dependencies test check.

**The app does not start:** run ./gradlew run from desktop/ to view errors. Check the active X11/Wayland session and host graphics libraries.

**A source fails:** confirm it works in a browser. Websites can change, require authentication, or block automated requests. Add source headers/cookies where applicable.

**A JAR extension is rejected:** verify the signed JAR, desktop API version, and signer fingerprint. Android APK/DEX extensions are not supported.

**TTS is unavailable:** install espeak-ng or espeak and restart Kon.

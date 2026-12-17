# Linux desktop port status

**Status: usable development port with remaining Android parity work. Not a stable release.**

The desktop app is a separate Kotlin/JVM + Compose Desktop client. Android remains the mobile client and the source of truth for unported Android-only functionality.

## Feature implementation status

| Android area | Desktop status | Notes |
| --- | --- | --- |
| Background downloads | Core flow implemented | Persistent manga/novel queues, pause/resume/retry/remove, manga CBZ and novel EPUB outputs. Android WorkManager constraints, charging/off-peak policies, priority/smart-download rules and notifications are not ported. |
| Manga reader | Partially ported | Paged, double-page, Webtoon, LTR/RTL, keyboard/tap navigation, zoom, palettes, remote manga, local CBZ/PDF/EPUB. E-Ink, full tap-grid settings, all codecs and Android-specific reader controls remain. |
| Light novels | Core flow implemented | Thirteen source adapters, catalogue/search/details/chapters, text reader, themes, optional eSpeak TTS and offline EPUB queue. Site-specific Android parser logic and Android configuration behavior are not equivalent. |
| Source authentication | Core flow implemented | Per-source HTTP headers/cookies are shared by manga parsers and novel adapters. Secret Service persistence is used when available. Browser challenge hand-off and all Android source configuration editors remain incomplete. |
| Extension management | Desktop API implemented | HTTPS repository manifests, catalog refresh, archive checksum checks, signed JVM JAR inspect/download/install/trust/uninstall, and extension-provided sources. Android APK/DEX Mihon/Tachiyomi extensions cannot run through this API. Extensions are not sandboxed. |
| Tracking/scrobbling | Core provider flows implemented | AniList, MyAnimeList, Kitsu and Shikimori connection, search/link, chapter progress, status changes, score updates and comment/notes editing. Some provider-specific management and metadata parity remains. |
| Local library | Core category and favorite management implemented | Custom categories, rename/delete, per-manga assignment, pin/unpin, category filters, favorite removal, and persistent deletion IDs. Offline category deletions are replayed as phone-vault tombstones on the next sync. |\n| Linux packaging | CI matrix configured | Debian, RPM, AppImage, Flatpak and portable tar outputs are configured for x86-64 and ARM64 using Ubuntu 24.04 runners. Each architecture still needs a successful workflow run and target-distro smoke test. 32-bit and musl/Alpine are not targets. |

## Manga and novel downloads

Manga pages are fetched through the desktop parser HTTP session and packed into CBZ files. Novel chapters are stored as EPUBs and can be opened by the EPUB reader. Queue metadata is written atomically and restricted to the current user where POSIX permissions are supported. Interrupted manga tasks are re-queued after restart; the interrupted chapter restarts from its first page. Downloaded content and queues remain local and are not transferred by phone sync.

Queues execute while the app is running. They do not reproduce Android WorkManager's background scheduling, metered/Wi-Fi/charging/off-peak constraints, notification actions, smart-download policy, or cross-device download state.

## Reader and novel behavior

The manga reader includes paged, double-page and Webtoon modes, LTR/RTL, keyboard/tap navigation, pinch/double-tap zoom and four palettes. The novel reader has themes and optional eSpeak/eSpeak-ng integration. E-Ink behavior, full tap-grid/gesture configuration, all Android codecs and all Android reader settings are not implemented.

## Source credentials and extension model

The parser context applies per-source headers and cookies to tagged manga requests. The novel adapter uses the same source-session store. Linux Secret Service is used to persist credentials when the service is installed and unlocked. If unavailable, credentials are in-memory only. Browser-profile cookie extraction and automatic challenge resolution are not provided.

Desktop extension repositories use an HTTPS schema-versioned catalogue. Manifest checksums and the signed JAR publisher fingerprint are checked before explicit user trust. The desktop extension API is a JVM ServiceLoader SPI. JARs must carry Futon desktop manifest metadata and a verifiable signature; installation requires explicit fingerprint trust. Extension code runs in the application process with the user's permissions. Android APK/DEX packages and the Android Mihon runtime are incompatible with this desktop API.

## Tracking/scrobbling

The desktop has account connection and token handling for AniList, MyAnimeList, Kitsu and Shikimori. OAuth providers use user-created client credentials. Users link a local library manga to a provider catalogue; progress is submitted at chapter completion. Linked entries can also update reading status, a normalized 0–10 score, and comment/notes fields where supported by the provider. Advanced metadata and management flows remain incomplete.

## Encrypted phone synchronization

The desktop implements the Android account's zero-knowledge format:

- Argon2id derivation, HKDF-SHA256 key separation, AES-256-GCM envelopes and Zstandard-compressed full-vault snapshots.
- Snapshot download/decrypt/merge/upload with ETag/If-Match preconditions and conflict choices.
- Granular synchronization for history, categories, favorites, bookmarks and deletion tombstones. Category definitions, assignments, pin state and offline category-deletion tombstones are retained in the desktop library and reconciled through sync.
- Cache encryption with the vault key and atomic owner-restricted writes.

Important limitations:

- Live device-to-device interoperability with a real Android account/server still needs a dedicated end-to-end test.
- When Linux Secret Service is available and unlocked, the bearer token and vault key are stored in the OS keyring and can restore the session after phone sync is enabled. The master password is never stored. Without Secret Service, the user must sign in again after restarting.
- Android-only snapshot sections are preserved in merges but not editable from desktop.
- Downloaded chapter bytes, local documents and download queues do not sync.
- Automatic sync runs only while the app is open.
- Recovery-kit export is available; complete restore UI is not.

## Linux packaging and compatibility

The CI matrix targets Ubuntu 24.04 x86-64 and ARM64 with JDK 17 and builds:

- Debian and RPM packages from the jpackage application image.
- A portable tar.gz with the application image and bundled Java runtime.
- An architecture-matched AppImage.
- An architecture-matched Flatpak bundle using the Freedesktop 26.08 runtime.

These portable formats reduce package-manager and distribution-specific dependency friction; they do not remove host kernel, graphics, GPU, filesystem or architecture dependencies. The Flatpak manifest requests home-directory access for local file import/data and Secret Service D-Bus access. ARM64 is included in the packaging matrix; CI completion verifies the build on the ARM64 runner, but target-distribution installation and smoke tests are still required. 32-bit and musl/Alpine are not currently included. Each artifact still needs real installation/smoke tests on a user's target distribution before that distribution can be called supported.

## Remaining Android-only parity work

- Advanced Android download policies, schedule/queue priority, smart next chapter, notifications and cross-device download state.
- E-Ink, all Android image codecs, complete tap-grid/gesture settings, cropping, orientation and other reader controls.
- Full source configuration/presets, parser update management, browser challenge automation and all Android extension ecosystems.
- Advanced tracking provider management and complete provider metadata UI; status/score/comment editing is now supported for linked entries, subject to each provider's API capabilities.
- Recommendations, updates feed/map, push notifications, backups/restore, cross-source migration, advanced filters/sorts, app lock/biometrics, widgets and Android OS integration.
- Background sync and tasks while the desktop app is closed.
- Full recovery-kit restore screen and persistent session restoration through Linux Secret Service when available.

See README.md for the user installation and usage guide.

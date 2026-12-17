# Linux desktop port status

**Status: incomplete development port; not a release.** This document records implementation scope, not a claim of full Android parity or verified cross-distribution compatibility.

Read [desktop/README.md](README.md) for end-user instructions, build steps, installation methods, first-run usage, data locations, and troubleshooting.

The desktop app is a separate JVM/Compose Desktop target. Android remains unchanged as the mobile client. The desktop project has its own Gradle settings so Linux builds do not have to resolve Android Gradle plugins or install the Android SDK.

## Encrypted phone synchronization

The desktop implements the existing Futon phone sync protocol rather than a desktop-only format.

- Account registration, sign-in, session expiry/re-authentication, account metadata lookup, and master-password rotation.
- Android-compatible Argon2id credential derivation, HKDF-SHA256 key separation, AES-256-GCM envelope encryption, versioned snapshot encryption, and Zstandard compression.
- Full-vault snapshot download, decrypt, schema validation, merge, and upload. The implementation preserves all 11 Android snapshot sections, including settings, reader grid, source preferences, tracking/scrobbling, statistics, and saved filters that desktop does not currently edit.
- Encrypted /api/items pull/push for history, categories, favorites, bookmarks, and bookmark tombstones. Payload discriminator names, IDs, and item:<userId>:<itemId> AAD match Android.
- Per-record conflict checks based on timestamps; snapshot upload uses the existing ETag/If-Match version precondition. The UI offers Keep desktop, Use phone, and Merge both conflict resolution.
- Bookmark creation from the remote reader, bookmark listing/removal, and deletion tombstones.
- Desktop favorites and reading progress are merged into phone data without re-importing stale local rows after a phone-side deletion.
- Optional automatic sync while the desktop app is running; it is disabled until the user enables it.
- A local cache for the encrypted snapshot, sync cursors, bookmark IDs, tombstones, and retry counters. The cache is AES-GCM encrypted with the account vault key, uses atomic writes and owner-only permissions when supported, and does not persist the bearer token or master password. Users sign in again after restarting the app.
- Recovery-code and recovery-kit export/import primitives matching the Android recovery document and AAD. The desktop UI exports the JSON recovery file and displays the separate code.
- Master-password rotation rewraps the same vault key; it does not re-encrypt the full vault.

### Sync safety details

The desktop does not invent another encryption layer or upload readable user data. Granular item payloads are encrypted before they leave the client. Snapshot data is compressed and then encrypted using the phone's FSK1 binary envelope. The server only receives encrypted blobs and envelopes.

A tombstone stays queued until both the granular item upload and the subsequent full snapshot upload have completed. When the snapshot version changes concurrently, the desktop retries against the latest remote version and retains pending deletions. If the retry limit is reached, the user must explicitly choose a conflict resolution.

A pre-existing account with no full-vault snapshot is treated specially: desktop can synchronize its encrypted granular records, but it will not upload a new empty 11-section snapshot. Only an account registered from desktop can initialize its first snapshot there; otherwise the phone must publish its first full snapshot first. Snapshot merge baselines are tracked separately from granular push cursors, so pending desktop changes are retained without reintroducing old local rows that the phone deleted.

## Other desktop functionality already ported

- Compose Desktop app shell with Home, Discover, Library, Downloads, History, Bookmarks, Phone Sync, and Settings views.
- Futon's JVM-compatible manga parser bundle for source discovery, search, manga details, chapters, and remote page loading.
- Local CBZ, PDF, and EPUB reading.
- XDG data-directory library persistence and owner-only permissions where supported.
- A Linux CI workflow configured to run tests/checks and generate Debian, RPM, and self-contained portable application artifacts. The workflow is not yet green on the current branch; no Linux package or portable archive should be treated as a verified release.

## Remaining sync limitations

- The app currently requires a fresh sign-in after each process restart. The vault cache is encrypted and persistent, but the access token is deliberately not stored in a desktop secret service yet.
- The desktop has not ported an OS keyring integration (Secret Service/KWallet/libsecret). Session lifetime is therefore process-scoped.
- The desktop does not edit Android-only source preferences, saved filters, reader settings, scrobbling providers, statistics, or tracking integrations. Those sections are preserved at the JSON data-model level during desktop snapshot merges and full snapshot uploads, but are not editable in the desktop UI.
- Recovery-kit validation/import exists in the crypto layer; the desktop UI currently focuses on safely exporting the kit. Account authentication still requires a valid password-derived login credential.
- The desktop does not currently synchronize Android background download queues or downloaded file bytes. Phone sync shares the library metadata and bookmark/progress records, not the actual content cache.

## Remaining desktop parity work

- Android background download scheduling and queue controls; dedicated remote manga download management.
- Scrobbling/tracking provider integrations and authorization flows.
- Source-specific configuration editors and authentication flows.
- Browser challenge integration. The desktop adapter can open a verification link, but it does not import browser cookies back into the parser session. Some Cloudflare or JavaScript-heavy sources will therefore not work.
- Parser-bundle updates, extension management, and Android-only source integrations.
- Android reader controls, gestures, themes, layouts, TTS, and the full range of archive formats. Local reading currently covers CBZ, PDF, and EPUB.
- Full import/restore of a recovery kit into an already authenticated sync session.
- Automatic startup/background sync when Futon is not running.

## Linux compatibility and packaging

The desktop build currently targets Linux x86-64 on an Ubuntu 24.04 CI baseline. The workflow is configured to build Debian, RPM, and self-contained portable application artifacts, but Linux CI has not passed on the current branch, so those packages have not yet been validated. Debian and RPM packages target their respective package-manager families. The portable archive avoids a package-manager requirement, but it still depends on a compatible CPU architecture and the system's graphics/windowing libraries. No binary can be guaranteed to run on every Linux distribution, libc version, architecture, or desktop environment.

Flatpak/AppImage packaging and an ARM64 release matrix remain follow-up work. The mobile app remains the source of truth for features that have not yet been ported.

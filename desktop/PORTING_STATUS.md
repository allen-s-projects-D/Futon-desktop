# Linux desktop port status

This is the first native desktop implementation milestone. It establishes a Linux/JVM application without removing or replacing the Android app. It is not yet full Android feature parity.

## Implemented in the desktop target

- Compose Desktop application shell with Home, Discover, Library, Downloads, History, Phone Sync, and Settings views.
- Futon's existing JVM-compatible manga parser bundle for source discovery, search, manga details, chapters, and remote page loading.
- Local CBZ, PDF, and EPUB reading.
- XDG data-directory library persistence, atomic index writes, and owner-only POSIX permissions where supported.
- Opt-in Futon account registration and sign-in using the mobile Argon2id/HKDF/AES-256-GCM protocol.
- Opt-in phone account registration and login using Futon's Argon2id/HKDF/AES-256-GCM credentials.
- Bidirectional encrypted `/api/items` synchronization for reading history, favorite entries, and categories, using the phone's item-specific AAD and server timestamps.
- Encrypted full-vault snapshot download and merge. The desktop does not upload a reconstructed full snapshot, preventing it from overwriting phone-only bookmark, settings, and tracking data.
- Unit tests for vault cryptography, local library persistence, and CBZ page ordering.
- Linux CI for desktop tests, runtime image generation, Debian packages, RPM packages, and a self-contained portable archive.

## Current limitations

The Android app has substantially more functionality than this first desktop target. The following are not ported yet:

- The Android database and complete backup/restore model, including every bookmark, saved filter, source preference, category operation, tracking provider, statistics view, and settings screen.
- Android background download scheduling and queue controls; dedicated remote manga download management.
- Scrobbling / tracking providers and their account authorization flows.
- Source-specific configuration editors and authentication flows.
- Browser challenge integration. The desktop adapter can open a verification link, but it does not import browser cookies back into the parser session. Some Cloudflare or JavaScript-heavy sources will therefore not work.
- Parser-bundle updates, extension management, and Android-only source integrations.
- Android reader controls, gestures, themes, layouts, TTS, and the full range of archive formats. Local reading currently covers CBZ, PDF, and EPUB.
- Bookmark creation/removal and sync of bookmarks, source preferences, saved filters, scrobbling, statistics, and other Android-only granular record types. These records remain phone/server-owned and are not rewritten by desktop.
- Full-vault snapshot upload from desktop. The desktop intentionally uses the granular endpoint for its supported records and only reads full snapshots, so it cannot become an Android database backup replacement.
- Automatic background synchronization and desktop token/key storage in the operating system's secret service. Sync is user-triggered; the session and unlocked vault key are held in memory and are cleared on sign-out or process exit.

## Linux compatibility and packaging

The desktop build targets Linux x86-64 on the CI baseline and produces Debian, RPM, and self-contained portable application artifacts. Debian and RPM packages cover their respective package-manager families. The portable archive avoids a package-manager requirement, but it still depends on a compatible CPU architecture and the system's graphics/windowing libraries. No binary can be guaranteed to run on every Linux distribution, libc version, architecture, or desktop environment.

Additional Flatpak/AppImage packaging and an ARM64 release matrix remain follow-up work. The mobile app remains the source of truth for features that have not yet been ported.

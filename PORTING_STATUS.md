# Kon platform migration status

Kon is migrating from a Kotlin/JVM desktop port to a Linux-first Rust application using
GTK4 and Libadwaita. The previous implementation remains a temporary feature reference
and build fallback. It must not be removed until replacement features pass parity checks.

## Rust-native foundation introduced

| Area | Initial Rust implementation | Still required |
|---|---|---|
| Workspace | Stable Rust 2024 workspace; kon-core and GTK4/Libadwaita kon-app crates | Lockfile, packaging integration, release toolchain policy |
| Application | Rust GTK4/Libadwaita window with Library, Discover, History, Downloads, Sources, Phone Sync and Settings navigation shell | Port real feature screens, accessibility audit, actions and settings |
| Networking | Reusable async HTTP client; direct/system/HTTP/SOCKS5H/Tor routes, Tor remote DNS, connection pooling, bounded timeouts and sync responses | Per-source routing policy, rate limits, retries/backoff, scheduler, cache and real Tor leak tests |
| Futon sync | Argon2id/HKDF, AES-256-GCM envelopes/snapshots, FSK1 header, Zstd compression, AAD-bound items, matching API models and endpoints | Cross-client fixtures, password rotation, recovery UX, keyring, merge/conflict orchestration, full mapping and real Android test account |
| Library identity | Source-scoped work/chapter IDs, metadata provenance and reading progress types | SQLite schema, migrations, index, duplicate reconciliation and import/export |
| Sources | Capability-aware async MangaSource contract | Port actual manga/light-novel parser sources, auth/cookie persistence, source filters and update process |
| Content policy | User-configurable rating/category decisions and local detector interface | Licensed classifier model, ONNX inference, image/text pipeline, confidence calibration and false-positive review |
| Security | Typed settings, bounded API/decompression, remote DNS and key zeroization | Secret Service integration, encrypted local DB/cache, secure extension/update boundary and independent review |
| Media | Domain foundation only | CBZ/PDF/EPUB, image decode, downloads, cache, manga/novel readers, Webtoon/spread, E-Ink and TTS |
| Linux integration | Native GTK shell | XDG portals, notifications, systemd services, MIME/URI handling, Flatpak, DEB/RPM/AppImage |

## Migration rule

New product functionality belongs in native/. Kotlin code remains only to keep the current
release usable and provide a behavior reference. Retire a Kotlin feature only after:
1. Rust functional parity or an explicitly documented replacement exists;
2. data migration and sync compatibility tests pass;
3. GTK workflows have accessibility and keyboard coverage;
4. x86-64 and ARM64 tests pass; and
5. package upgrade/removal preserves user data.

## Futon Android interoperability

Rust sync is modeled on Futon's current authentication, snapshot and granular-item APIs,
key derivation, envelope AAD and FSK1 snapshot format. This is not yet proof of live
device-to-device interoperability. Shared fixtures and an Android/Rust live account
round-trip remain release blockers.

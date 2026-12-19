# Kon platform migration status

Kon is migrating from a Kotlin/JVM desktop port to a Linux-first Rust application using
GTK4 and Libadwaita. The Kotlin implementation remains a temporary feature reference and
compatibility fallback. It must not be removed until the Rust implementation passes the
feature-parity, data-migration, accessibility, and cross-device checks.

## Rust-native foundation introduced

| Area | Current Rust implementation | Still required |
|---|---|---|
| Workspace | Stable Rust 2024 workspace; kon-core and GTK4/Libadwaita kon-app crates | Lockfile, release toolchain policy, CI/package integration |
| Application | Native Rust GTK4/Libadwaita executable and primary navigation shell | Real Library/Discover/reader/history/download screens, accessibility audit, keyboard UX and settings |
| Networking | Pooled async reqwest client, rustls TLS, HTTP/2, bounded timeouts/responses, direct/system/HTTP/SOCKS5H/Tor routes and per-source route selection | Authenticated proxy credential store, source-level rate limits, retries/backoff, bandwidth controls, cache, Tor daemon status and DNS-leak tests |
| Futon account sync | Argon2id/HKDF, AES-256-GCM, FSK1/Zstd snapshots, account register/login, KDF parameter compatibility, password rotation, protected session restore/sign-out, snapshot upload/download and optimistic version metadata | Recovery-kit export/import UX, complete conflict UI/orchestration, encrypted opaque-record persistence, shared upstream binary/JSON fixtures and live Android account round-trip |
| Futon granular sync | /api/items pagination and batching, authenticated item envelopes, history/category/favorite/bookmark merge, deletion tombstones, stale-record protection, unknown record retention in sync results | Persist opaque encrypted items, crash-safe cursors/tombstones, complete snapshot+delta transaction orchestration and cross-client fixtures |
| Library and history | Source-scoped work/chapter IDs, metadata provenance, progress models, encrypted SQLCipher database, Secret Service device key, connection pool, schema for source/work/chapter/history/library/categories/bookmarks/downloads/provider links | Full CRUD/search/index, duplicate resolution, import/export, durable migration from Kotlin/old Futon desktop data, device backup and x86-64/ARM64 load benchmarks |
| Sources | Capability-aware async MangaSource adapter contract | Port real manga and light-novel source adapters, authentication/cookies, filters, source catalogue/update manager and compatibility mapping |
| Content policy | User-configurable categories, source-rating thresholds, unknown-rating handling and local classifier interface | Licensed local model, ONNX execution/runtime, image/text analysis pipeline, calibrated thresholds, representative dataset and measured false-positive/false-negative rates |
| Security | Zeroized key material, HTTPS-only phone sync, encrypted local database, bounded API payloads and decompression | Review, process isolation for third-party extensions, archive/image sandbox boundaries, secure auto-update and Flatpak/Secret Service host validation |
| Media and reading | Typed source/page/progress foundations only | CBZ/PDF/EPUB, image decoding, memory-bounded cache, manga/novel reader, Webtoon/spreads, E-Ink, TTS and chapter downloads |
| Linux integration | Native GTK shell | XDG portals, notifications, systemd services, MIME/URI handling, Flatpak, DEB/RPM/AppImage and desktop-environment validation |

## Migration rule

New product functionality belongs in native/. Kotlin code remains to keep the current
release usable and serve as a behavior/data-format reference. Retire a Kotlin feature only
after:
1. Rust functional parity or an explicitly documented replacement exists;
2. old data migration and sync compatibility tests pass;
3. GTK workflows have accessibility and keyboard coverage;
4. x86-64 and ARM64 tests and resource benchmarks pass; and
5. package upgrade/removal preserves user data.

## Futon Android interoperability

Rust sync follows Futon's authentication, vault snapshot and granular item protocol,
including KDF, envelope AAD, FSK1/Zstandard format, cursors, tombstones and record fields.
That is a source-level compatibility implementation, not proof of live device-to-device
interoperability. Shared fixtures and an Android/Rust live account round-trip are release
blockers. Unknown phone-owned snapshot sections are preserved as JSON; unknown granular
records are returned as encrypted opaque items and must be persisted by the sync coordinator
before the Kotlin fallback is retired.

## Performance and content safety

Rust and async networking do not guarantee zero performance issues. Measure startup,
search latency, source request throughput, page decode, memory, database latency, cache
behavior, and concurrent download throughput on x86-64 and ARM64. Tor routing must be
tested against a local Tor daemon with DNS leak checks; it must never silently fall back
to direct. The NSFW/content-policy core is only a deterministic rules engine and detector
interface at this stage; there is no trained classifier model bundled yet.

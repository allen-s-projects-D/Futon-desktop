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
| Networking | Pooled async reqwest client, rustls TLS, HTTP/2, bounded timeouts/responses, direct/system/HTTP/SOCKS5H/Tor routes, per-source route selection, secure source headers/cookies, host allowlists, HTTPS redirects and per-source request pacing | Authenticated proxy credential store, retries/backoff, bandwidth controls, cache, Tor daemon status and DNS-leak tests |
| Futon account sync | Argon2id/HKDF, AES-256-GCM, FSK1/Zstd snapshots, account register/login, KDF parameter compatibility, password rotation, protected session restore/sign-out, snapshot upload/download, conflict retries, account-scoped snapshot/checkpoint persistence, opaque records and tombstones | Recovery-kit export/import UX, shared upstream binary/JSON fixtures and live Android account round-trip |
| Futon granular sync | /api/items pagination and batching, authenticated item envelopes, history/category/favorite/bookmark merge, deletion tombstones, stale-record protection, opaque encrypted item persistence and atomic sync checkpoint/tombstone acknowledgement | Shared cross-client fixtures and live Android round-trip |
| Library and history | Source-scoped work/chapter IDs, metadata provenance, progress models, encrypted SQLCipher database, Secret Service device key, connection pool, schema for source/work/chapter/history/library/categories/bookmarks/downloads/provider links | Full CRUD/search/index, duplicate resolution, import/export, durable migration from Kotlin/old Futon desktop data, device backup and x86-64/ARM64 load benchmarks |
| Sources | Capability-aware bounded multi-source registry, partial search failure reporting, source identity validation, HTTPS-by-default HTTP transport, Secret Service headers/cookies, redirect host allowlists, per-source pacing and per-source proxy/Tor routing | Port real manga and light-novel parser implementations, login flows, filters, source catalogue/update manager and compatibility mapping |
| Content policy | Persistent encrypted user profile, source rating and tag rules, confidence thresholds, unified local image gate, fail-closed behavior when an enabled detector is missing/fails, explicit disable override | Licensed local ONNX model and runtime, image decoding/normalization, model provenance and hash checks, representative evaluation set, calibrated thresholds and measured false-positive/false-negative rates |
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

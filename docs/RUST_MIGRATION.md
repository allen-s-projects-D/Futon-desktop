# Rust-native migration

## Target architecture

Kon is moving from a Kotlin/JVM desktop application to a Rust application with GTK4 and
Libadwaita bindings. The previous Kotlin implementation remains available during migration
as a feature reference and temporary compatibility fallback. Do not remove it until the
corresponding Rust feature has replacement coverage and passes the parity checklist.

The target is a Linux-first application, not a wrapper around the Android app:

- Rust owns application lifecycle, domain models, networking, storage, sync, content policy,
  downloads, source adapters, indexing, and reader orchestration.
- GTK4/Libadwaita owns the desktop interface and accessibility surface.
- Linux integration uses XDG portals, Secret Service, notifications, and systemd user
  services where available.
- Android remains an independent client. Shared sync is implemented from a documented
  wire contract, not by embedding Android code or runtime libraries.

## Feature migration order

1. Foundations: stable source-scoped IDs, structured errors, bounded async networking,
   secure secret interfaces, SQLite storage, sync protocol, and regression fixtures.
2. Source system: parser catalogue, source capabilities, authentication, cookies/headers,
   source filters, novels, tracking metadata, and source update process.
3. Library and sync: manga/novel library, local imports, categories, favorites, tags,
   history, reading positions, bookmarks, tombstones, conflicts, and recovery.
4. Media: image decoding, download queue, archive validation, CBZ/PDF/EPUB, page caching,
   manga/novel readers, Webtoon/spread layouts, E-Ink, and TTS.
5. Desktop parity: extension security, notifications, accessibility, settings, data
   migration, package lifecycle, Wayland/HiDPI, and power/network constraints.

## Futon phone interoperability

The Android client's sync protocol is a compatibility requirement:

- api/auth/params, api/auth/register, api/auth/login, api/auth/me,
  api/auth/rotate-password
- api/vault/sync and api/vault/sync/meta
- api/items with cursor/since pagination, per-record ciphertext, and tombstones
- Argon2id v=19, HKDF-SHA256 using auth and enc info strings, AES-256-GCM,
  Zstandard level 3, FSK1 snapshot header, and the existing AAD strings

The Rust implementation must add shared binary and JSON fixtures captured from upstream
Android/client tests. Unit round trips alone are not proof. Unknown snapshot sections must
survive read/merge/write. Every remote record key must preserve source identity where
needed. Android-only settings and records may be retained even if Kon does not render them.

The initial Rust sync crate implements the core cryptographic and HTTP wire formats.
Cross-client fixtures, password rotation/recovery UX, keyring storage, full conflict
orchestration, and complete record mapping remain required before it replaces old sync.

## Networking, proxies, and Tor

Use reusable asynchronous clients with connection pooling, bounded timeouts and response
sizes, HTTP/2 where available, and rustls TLS. Network routes are explicit: direct, system
proxy, HTTP proxy, SOCKS5H, or Tor SOCKS5H. SOCKS5H performs destination DNS resolution
through the proxy. Tor is opt-in and must never silently fall back to direct networking.
Sync endpoints require HTTPS. Credentials must not be embedded in proxy URLs or logs.

Source-specific proxy routing must not bypass certificate validation, origin
authentication, or rate limits. Tor does not prevent application-level tracking, account
identifiers, or user behavior from identifying a user.

## Content safety and privacy

The policy engine is user controlled. Users choose whether to block suggestive material,
nudity, sexual content, explicit material, violence, gore, source ratings, or unknown
ratings. Decisions include reasons and must be enforceable before display and download.

Detection should prefer source-provided ratings and metadata, then use a local model
pipeline for images. Page images and reading history must not be uploaded to a moderation
service. Models require documented licenses, provenance, versioning, resource limits,
and a clear way to disable inference. A classifier interface exists in this first milestone;
no trained model or ONNX runtime is bundled yet. Do not claim model accuracy until it has
been evaluated on a representative labeled set with false-positive and false-negative rates.

## Security and performance

- No plaintext fallback for passwords, tokens, cookies, or vault keys.
- Use Linux Secret Service or an explicitly selected secure backend; never invent a
  keyring or silently fall back to plaintext files.
- Zeroize temporary key material and exclude secrets from logs.
- Validate URLs, redirects, archives, image dimensions, MIME types, extension signatures,
  and decompression limits.
- Bound concurrent downloads, response bodies, decoded pixels, queues, and model resources.
- Support cancellation and backpressure throughout parser and download pipelines.
- Benchmark startup, search latency, page fetch throughput, image decode, memory, cache
  hit rate, and sustained concurrency on x86-64 and ARM64. Rust alone does not guarantee
  that an application has no performance problems.


## Local persistence and account lifecycle

The first Rust storage layer uses SQLCipher to encrypt the complete SQLite database.
The per-installation database key and Futon session secrets are stored through Linux
Secret Service; the implementation intentionally fails closed when the keyring is
unavailable and does not fall back to plaintext. The storage schema has source-scoped
composite keys for works, chapters and reading history. Account registration, login,
KDF-parameter compatibility, remembered-session restore, sign-out, password rotation and
full-vault snapshot transfer are now implemented as Rust services.

The first granular sync repository follows Futon's category-before-favorite ordering,
timestamp reconciliation, bookmark grouping and tombstone shapes. It preserves unknown
encrypted granular records as opaque items for the caller to store in the encrypted local
database. The cross-section sync coordinator must commit its local database, local vault
snapshot, cursors, tombstones, and remote acknowledgements crash-safely before replacement
of the Kotlin sync implementation.


## Crash-safe sync persistence

The encrypted database now persists future/unknown granular records as their original
encrypted envelopes, alongside per-account server cursors and vault versions. Checkpoint
updates, opaque item upserts and acknowledged tombstone removal execute in one immediate
SQLite transaction. This allows a repeated pull after a process crash to remain idempotent.
The sync coordinator still needs to commit the merged recognized snapshot and its checkpoint
as a single higher-level operation before full sync parity is complete.


## Full sync orchestration

The Rust sync coordinator serializes sync attempts, restores an account-scoped encrypted
snapshot/checkpoint, downloads a changed remote snapshot, applies granular item deltas,
and retries optimistic snapshot-version conflicts. It writes the merged snapshot, cursor,
bookmark baseline, opaque encrypted records and acknowledged tombstone removals in one
SQLCipher transaction after the remote snapshot upload succeeds. This gives the client an
idempotent retry boundary after process interruption. Shared Android fixtures and a live
test-account round trip remain mandatory before removing Kotlin sync.


## Source networking and parser registry

The source registry now supports bounded parallel discovery across independent parsers,
retains partial results when one source fails, rejects records returned under the wrong
source identity, and validates parser capabilities and descriptors. A shared transport
uses each source's configured proxy/Tor route, securely retrieves source headers and
cookies from Secret Service, restricts destinations and redirects to explicitly allowed
hosts, refuses HTTPS downgrade redirects, strips credentials on cross-origin redirects,
bounds response bodies and paces requests per source. Concrete parser adapters, login
workflows, source-specific CDN allowlists, retry/circuit-breaker behavior, and an
authenticated-proxy credential UI remain to be implemented.


## User-controlled content safety

Kon now has one policy service for source content ratings, blocked source tags and local
image-classifier scores. Profiles are validated and persisted in the encrypted SQLCipher
database. The detector interface is local-only. If a user selects image categories to block
but no local model is installed or inference fails, the policy fails closed for that image;
the user can explicitly disable the policy. No image or reading history is sent to a
moderation service. No model weights are bundled yet, so image inference is not enabled
until a model's license, provenance, artifact hash, supported labels and independent
false-positive/false-negative evaluation are documented.

## Source registry and transport

The parser registry supports capability-aware source discovery with bounded concurrency and
partial failure reporting. Each record is validated against the source that returned it.
The shared source transport uses per-source proxy/Tor routes, secrets-backed cookies/custom
headers, explicit host allowlists, manual redirects, cross-origin credential stripping,
response limits and per-source request pacing. Actual parser implementations and source
login/refresh flows remain to be ported.

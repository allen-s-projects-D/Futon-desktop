# Kon — agent guide

Kon is an independent Linux-first desktop fork derived from AppFuton/Futon and Kotatsu.
Preserve upstream attribution and GPL-3.0-only notices in NOTICE.md and LICENSE.

## Target architecture

- Target implementation: Rust application/runtime with GTK4 and Libadwaita via gtk-rs.
- New business logic, networking, persistence, source adapters, sync, downloads, media
  processing, and security policy must be implemented in Rust under native/.
- native/kon-core is platform-independent domain and infrastructure code.
  native/kon-app is the GTK4/Libadwaita shell and Linux integration adapter.
- The existing Kotlin/JVM tree is migration reference and temporary fallback only. Do not
  add product features to Kotlin unless required to keep the current fallback working.
  Do not remove old features until their Rust replacements pass feature-specific tests
  and the parity checklist.
- No Android application module, SDK, framework, manifest, or runtime dependency belongs
  in Kon.
- Preserve the Futon Android sync wire contract as an independent Rust implementation.
  Never copy Android Activities, Fragments, Services, ViewModels, Hilt, Room DAOs,
  WorkManager, Android resources, or Android-only AndroidX components into Kon.
- Mihon/Tachiyomi APK and DEX compatibility, if retained, must remain an isolated external
  Suwayomi-Server integration. Never execute Android bytecode in-process.

## Linux integration

- Prefer GTK4/Libadwaita, GDK, GIO, XDG portals, Secret Service, system notifications,
  and standard Linux MIME/URI conventions.
- Keep kon-core independent of GTK so core tests run headlessly.
- Use XDG data/config/cache/state directories and honor Flatpak document grants.
- New source/download traffic uses the shared Rust networking policy and supports direct,
  system proxy, HTTP proxy, SOCKS5H, and opt-in Tor routes.
- Tor must never silently fall back to direct networking. Sync endpoints require HTTPS.

## Security and content policy

- Never log passwords, tokens, cookies, authorization headers, proxy credentials, decrypted
  vault material, or private reading history.
- No plaintext secret fallback. Use a Linux secure secret backend with explicit errors
  when unavailable.
- Bound untrusted responses, archive extraction, image dimensions, decompression, process
  output, and concurrent work.
- Preserve TLS certificate verification; do not add insecure-TLS toggles as a workaround.
- Content filtering is user-configurable. Local classification must not transmit content
  or history to third parties. Do not claim model accuracy without labeled evaluation.
- CAPTCHA bypass and source access-control evasion are unsupported. Manual auth and
  user-provided cookies/headers are acceptable.

## Rust conventions and verification

Use stable Rust, edition 2024, rustfmt, and Clippy. Prefer small domain modules, typed IDs,
structured errors, cancellation-safe async work, and tests for security edges.

    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --all-targets
    cargo run -p kon-app

Preserve upstream credits, licenses, and attribution for all migrated code.

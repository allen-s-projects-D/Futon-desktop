# Copilot instructions — Kon

Kon is migrating to a Linux-first Rust application with GTK4/Libadwaita. Preserve upstream
AppFuton/Futon and Kotatsu attribution and GPL-3.0-only notices.

## Architecture

- New implementation belongs in native/kon-core and native/kon-app.
- Use stable Rust, edition 2024, gtk-rs, GTK4 and Libadwaita.
- Existing Kotlin/JVM code is a temporary migration reference/fallback, not the target
  architecture for new features. Keep it building until Rust feature parity is verified.
- Keep kon-core independent of GTK and desktop UI dependencies.
- Never add Android SDK, Android app modules, Android framework, Hilt, Room, WorkManager,
  or Android-only runtime components.

## Compatibility

- Preserve Futon Android sync endpoints, KDF, AES-GCM, AAD, FSK1 snapshot format,
  Zstandard compression, granular record IDs, tombstones, and unknown snapshot sections.
- Model a work by source ID and remote ID; remote IDs alone are not globally unique.
- Preserve actual source URL, source ID, chapter ID, page, and scroll progress. Never
  fabricate provider metadata or guess which source owns a record.
- Do not remove Kotlin reference code until Rust tests and cross-client Android sync fixtures pass.

## Security, networking, and moderation

- Reuse shared Rust HTTP transport. Require HTTPS for account sync and preserve TLS
  verification. Bound response sizes and concurrent work.
- Tor requires SOCKS5H remote DNS and explicit opt-in. Never silently fall back to direct
  networking. Proxy credentials do not belong in URLs, logs, or ordinary config files.
- Never log credentials, tokens, cookies, authorization headers, or reading history.
- Use secure Linux secret storage; never write plaintext secret fallbacks.
- Content policy is user-controlled and local-first. Do not upload images or history for
  classification. Do not claim classifier accuracy without evaluation.
- Do not bypass CAPTCHA or source access controls.

## Verification

    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --all-targets

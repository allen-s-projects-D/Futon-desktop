# Contributing to Kon

Kon is transitioning into a Linux-first Rust application derived from AppFuton/Futon and
Kotatsu. New application features must target the Rust workspace. Keep the Kotlin/JVM
implementation operational during migration, but do not expand it with new features except
for fixes needed by the current fallback.

## Development

Requirements: stable Rust, edition 2024, GTK4 and Libadwaita development packages,
pkg-config, and a C toolchain for native dependencies.

    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --all-targets
    cargo run -p kon-app

The legacy Kotlin fallback can still be built during transition with JDK 25:

    ./gradlew --no-daemon test check

## Implementation expectations

- Put reusable behavior in native/kon-core; keep it independent of GTK.
- Put widgets, accessibility, and Linux integration in native/kon-app.
- Use typed source-scoped IDs and preserve metadata provenance.
- Preserve Android sync compatibility with shared protocol fixtures, not just local
  encode/decode tests.
- Add tests for malformed responses, crypto AAD binding, sync conflicts, source identity,
  reading progress, and content-policy behavior.
- Preserve TLS verification, enforce payload and decompression limits, and never log secrets.
- Content detection must be local-first and configurable. Model licensing and evaluation
  data must be documented before packaging model weights.
- Do not claim Tor anonymity, classifier accuracy, E-Ink behavior, or distro compatibility
  unless actually verified.
- Retain upstream licensing and attribution for migrated code.

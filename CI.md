# CI and verification

The Linux workflow verifies both the current migration fallback and the Rust-native target.

## Rust workspace

    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --all-targets

The Rust CI job builds the GTK4/Libadwaita application against the runner's native GTK
runtime and tests the platform-independent core independently of a running display.

## Legacy migration reference

The Kotlin/JVM build remains temporarily available while features are ported:

    ./gradlew --no-daemon test check
    ./gradlew --no-daemon createDistributable

Do not remove fallback CI until Rust feature parity, Futon Android cross-client sync
fixtures, and Rust package lifecycle validation are complete.

## What CI cannot prove

- Compilation does not establish Android interoperability; shared fixtures and a real
  Android/Kon test-account round-trip are required.
- Tor requires testing against a local Tor daemon with DNS-leak checks. SOCKS5H setup
  alone does not prove anonymity.
- NSFW classifiers require a representative labeled evaluation set and human review of
  false positives and false negatives.
- CI cannot validate every graphics driver, compositor, source website, provider API,
  or physical E-Ink reader.

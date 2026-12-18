#!/usr/bin/env bash
set -euo pipefail

JAVA_BIN="${SUWAYOMI_JAVA:-}"
if [[ -z "$JAVA_BIN" ]]; then
    if [[ -n "${JAVA_HOME:-}" ]]; then
        JAVA_BIN="$JAVA_HOME/bin/java"
    else
        JAVA_BIN="java"
    fi
fi

if [[ "$JAVA_BIN" == */* ]]; then
    if [[ ! -x "$JAVA_BIN" ]]; then
        printf 'Suwayomi Java executable is not executable: %s\n' "$JAVA_BIN" >&2
        exit 2
    fi
elif ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
    printf 'Suwayomi Java executable was not found: %s\n' "$JAVA_BIN" >&2
    exit 2
fi

JAVA_VERSION="$("$JAVA_BIN" -version 2>&1 | sed -nE 's/.*version "([^"]+)".*/\1/p' | head -n 1)"
if [[ -z "$JAVA_VERSION" ]]; then
    printf 'Could not read a Java version from %s -version.\n' "$JAVA_BIN" >&2
    exit 2
fi

JAVA_MAJOR="$(printf '%s\n' "$JAVA_VERSION" | sed -E 's/^1\.([0-9]+).*/\1/; s/^([0-9]+).*/\1/')"
if [[ ! "$JAVA_MAJOR" =~ ^[0-9]+$ ]]; then
    printf 'Could not parse Java major version from: %s\n' "$JAVA_VERSION" >&2
    exit 2
fi

if (( JAVA_MAJOR < 21 )); then
    printf 'Suwayomi requires its own Java 21+ runtime; found Java %s at %s.\n' "$JAVA_VERSION" "$JAVA_BIN" >&2
    exit 1
fi

printf 'Suwayomi runtime requirement satisfied: Java %s (%s).\n' "$JAVA_VERSION" "$JAVA_BIN"

#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SCRIPT="$ROOT/scripts/verify-linux-desktop-session.sh"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

bash -n "$SCRIPT"
dbus-run-session -- env \
    DISPLAY=:99 \
    XDG_CURRENT_DESKTOP=TestDesktop \
    XDG_SESSION_DESKTOP=TestDesktop \
    XDG_SESSION_TYPE=x11 \
    GTK_A11Y=atspi \
    bash "$SCRIPT" --report "$TMP/report.md" >"$TMP/output.txt"

grep -Fq "Futon Linux desktop session report" "$TMP/output.txt"
grep -Fq "XDG_CURRENT_DESKTOP=TestDesktop" "$TMP/output.txt"
grep -Fq "## XDG desktop portal" "$TMP/output.txt"
grep -Fq "## Input method" "$TMP/output.txt"
grep -Fq "## Accessibility" "$TMP/output.txt"
grep -Fq "Interactive checks (manual result required)" "$TMP/report.md"
grep -Fq "IME behavior: NOT RUN" "$TMP/report.md"
grep -Fq "RESULT: host diagnostics collected" "$TMP/report.md"

echo "Linux desktop session diagnostics tests passed."

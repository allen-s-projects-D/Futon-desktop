#!/usr/bin/env bash
set -euo pipefail

APP="${FUTON_BIN:-futon}"
EXPECTED_VERSION="${FUTON_EXPECTED_VERSION:-10.0.0}"
CLI_ONLY=false

if [[ "${1:-}" == "--cli-only" ]]; then
    CLI_ONLY=true
elif [[ $# -gt 0 ]]; then
    echo "Usage: $0 [--cli-only]" >&2
    exit 2
fi

if ! command -v "$APP" >/dev/null 2>&1 && [[ ! -x "$APP" ]]; then
    echo "Futon executable not found: $APP" >&2
    exit 1
fi

VERSION="$("$APP" --version)"
if ! grep -Fq "Futon Desktop $EXPECTED_VERSION" <<<"$VERSION"; then
    echo "Unexpected Futon version output: $VERSION" >&2
    exit 1
fi
printf "%s\\n" "$VERSION"

if command -v ffmpeg >/dev/null 2>&1; then
    echo "Optional FFmpeg codec fallback: available."
else
    echo "Optional FFmpeg codec fallback: unavailable (AVIF uses bundled ImageIO)."
fi

FBINK="${FUTON_FBINK:-fbink}"
if { [[ "$FBINK" == */* && -x "$FBINK" ]] || { [[ "$FBINK" != */* ]] && command -v "$FBINK" >/dev/null 2>&1; }; }; then
    FBINK_HELP="$("$FBINK" --help 2>&1 || true)"
    if grep -Fq -- "--image" <<<"$FBINK_HELP" && grep -Fq -- "--waveform" <<<"$FBINK_HELP"; then
        echo "E-Ink hardware backend: device-specific FBInk image and waveform controls detected."
        echo "A real panel refresh must still be tested on the target E-Ink reader."
    else
        echo "E-Ink hardware backend: generic FBInk detected without waveform support."
    fi
else
    echo "E-Ink hardware backend: FBInk not found; software E-Ink rendering remains available."
fi

if command -v secret-tool >/dev/null 2>&1; then
    echo "Linux Secret Service CLI: available."
else
    echo "Linux Secret Service CLI: unavailable; unlock/persistence features may be limited."
fi

if command -v loginctl >/dev/null 2>&1; then
    LINGER="$(loginctl show-user --property=Linger --value 2>/dev/null || true)"
    echo "systemd user lingering: ${LINGER:-unknown}."
else
    echo "systemd user lingering: loginctl unavailable."
fi

if [[ "$CLI_ONLY" == true ]]; then
    exit 0
fi

if [[ -z "${DISPLAY:-}" && -z "${WAYLAND_DISPLAY:-}" ]]; then
    echo "No graphical session detected. Use --cli-only for headless package checks." >&2
    exit 2
fi

LOG="$(mktemp -t futon-linux-smoke.XXXXXX)"
cleanup() { rm -f "$LOG"; }
trap cleanup EXIT
set +e
timeout --signal=TERM --kill-after=5s 20s "$APP" >"$LOG" 2>&1
STATUS=$?
set -e
if [[ "$STATUS" -ne 124 && "$STATUS" -ne 137 ]]; then
    cat "$LOG" >&2
    echo "Futon exited before the GUI smoke window elapsed (exit=$STATUS)." >&2
    exit 1
fi
echo "Futon remained running for 20 seconds in the current graphical session."

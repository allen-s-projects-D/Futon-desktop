#!/usr/bin/env bash
set -euo pipefail

APP="${FUTON_BIN:-futon}"
EXPECTED_VERSION="${FUTON_EXPECTED_VERSION:-10.0.0}"
CLI_ONLY=false
EINK_REFRESH=false

while (($#)); do
    case "$1" in
        --cli-only)
            CLI_ONLY=true
            ;;
        --eink-refresh)
            EINK_REFRESH=true
            ;;
        --help|-h)
            printf 'Usage: %s [--cli-only] [--eink-refresh]\\n' "$0"
            printf 'For --eink-refresh, set FUTON_EINK_TEST_IMAGE to a local PNG and optionally FUTON_EINK_WAVEFORM.\\n'
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            echo "Usage: $0 [--cli-only] [--eink-refresh]" >&2
            exit 2
            ;;
    esac
    shift
done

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
    echo "Optional FFmpeg fallback for unsupported formats (including HEIC/HEIF and JPEG XL): available."
else
    echo "Optional FFmpeg fallback: unavailable; formats without a bundled ImageIO reader (including HEIC/HEIF and JPEG XL) will not decode. AVIF uses bundled ImageIO."
fi

FBINK="${FUTON_FBINK:-fbink}"
FBINK_CAPABLE=false
if { [[ "$FBINK" == */* && -x "$FBINK" ]] || { [[ "$FBINK" != */* ]] && command -v "$FBINK" >/dev/null 2>&1; }; }; then
    FBINK_HELP="$("$FBINK" --help 2>&1 || true)"
    if grep -Fq -- "--image" <<<"$FBINK_HELP" && grep -Fq -- "-W, --waveform MODE" <<<"$FBINK_HELP"; then
        FBINK_CAPABLE=true
        echo "E-Ink hardware backend: device-specific FBInk image and waveform controls detected."
        echo "A real panel refresh must still be verified on the target E-Ink reader."
    else
        echo "E-Ink hardware backend: generic FBInk detected without waveform support."
    fi
else
    echo "E-Ink hardware backend: FBInk not found; software E-Ink rendering remains available."
fi

if [[ "$EINK_REFRESH" == true ]]; then
    if [[ "$FBINK_CAPABLE" != true ]]; then
        echo "Cannot run an E-Ink refresh test: the configured FBInk binary lacks device waveform support." >&2
        exit 1
    fi
    TEST_IMAGE="${FUTON_EINK_TEST_IMAGE:-}"
    if [[ -z "$TEST_IMAGE" || ! -f "$TEST_IMAGE" ]]; then
        echo "Set FUTON_EINK_TEST_IMAGE to an existing local PNG before using --eink-refresh." >&2
        exit 2
    fi
    WAVEFORM="${FUTON_EINK_WAVEFORM:-GC16}"
    case "$WAVEFORM" in
        AUTO|GC16|GL16|DU|A2) ;;
        *)
            echo "Unsupported FUTON_EINK_WAVEFORM: $WAVEFORM (use AUTO, GC16, GL16, DU, or A2)." >&2
            exit 2
            ;;
    esac
    FLASH_FLAG=()
    case "${FUTON_EINK_FLASH:-0}" in
        0) ;;
        1) FLASH_FLAG=(-f) ;;
        *)
            echo "FUTON_EINK_FLASH must be 0 or 1." >&2
            exit 2
            ;;
    esac
    echo "Refreshing the connected panel using waveform $WAVEFORM."
    "$FBINK" -i "$TEST_IMAGE" -g "w=-2,h=-2" -W "$WAVEFORM" "${FLASH_FLAG[@]}" -w
    echo "FBInk completed. Visually inspect the panel for ghosting, partial refresh artifacts, and readability."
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

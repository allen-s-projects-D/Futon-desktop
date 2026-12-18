#!/usr/bin/env bash
set -Eeuo pipefail

GUI_SMOKE=false
case "${1:-}" in
    "")
        ;;
    --gui-smoke)
        GUI_SMOKE=true
        ;;
    --help|-h)
        printf 'Usage: %s [--gui-smoke]\\n' "$0"
        printf 'Set FUTON_BIN to the installed Futon launcher when it is not on PATH.\\n'
        exit 0
        ;;
    *)
        printf 'Unknown option: %s\\nUse --help for usage.\\n' "$1" >&2
        exit 2
        ;;
esac

APP="${FUTON_BIN:-futon}"
EXPECTED_VERSION="${FUTON_EXPECTED_VERSION:-10.0.0}"
FAILURES=0
WARNINGS=0

fail() {
    printf 'FAIL  %s\n' "$1" >&2
    FAILURES=$((FAILURES + 1))
}
warn() {
    printf 'WARN  %s\n' "$1"
    WARNINGS=$((WARNINGS + 1))
}
pass() {
    printf 'PASS  %s\n' "$1"
}

if ! command -v "$APP" >/dev/null 2>&1 && [[ ! -x "$APP" ]]; then
    printf 'Futon launcher not found: %s\nSet FUTON_BIN to the installed launcher or AppImage path.\n' "$APP" >&2
    exit 2
fi

if ! VERSION_OUTPUT="$("$APP" --version 2>&1)"; then
    fail "Installed launcher did not complete --version."
else
    printf '%s\n' "$VERSION_OUTPUT"
    if grep -Fq "Futon Desktop $EXPECTED_VERSION" <<<"$VERSION_OUTPUT"; then
        pass "Launcher version matches $EXPECTED_VERSION."
    else
        fail "Launcher version did not match $EXPECTED_VERSION."
    fi
fi

if ! DIAGNOSTICS="$("$APP" --diagnostics 2>&1)"; then
    fail "Installed launcher could not run --diagnostics."
else
    printf '%s\n' "$DIAGNOSTICS"
    if grep -Fq "Application data:" <<<"$DIAGNOSTICS" && grep -Fq "writable)" <<<"$DIAGNOSTICS"; then
        pass "Futon application data directory is writable."
    else
        fail "Futon application data directory is not writable."
    fi
    if grep -Fq "Graphics session: available" <<<"$DIAGNOSTICS"; then
        pass "A graphical display session is available."
    else
        warn "No graphical session is visible. Run this from the desktop session before testing window startup."
    fi
    if grep -Fq "AVIF reader: available" <<<"$DIAGNOSTICS"; then
        pass "Bundled AVIF ImageIO reader is registered."
    else
        warn "AVIF ImageIO reader is unavailable; FFmpeg may be needed for AVIF images."
    fi
    if grep -Fq "WebP reader: available" <<<"$DIAGNOSTICS"; then
        pass "WebP ImageIO reader is registered."
    else
        warn "WebP ImageIO reader is unavailable."
    fi
    if grep -Fq "HEIC/HEIF reader: available" <<<"$DIAGNOSTICS"; then
        pass "HEIC/HEIF ImageIO reader is registered."
    else
        warn "HEIC/HEIF needs the optional FFmpeg fallback when no host ImageIO provider is installed."
    fi
    if grep -Fq "JPEG XL reader: available" <<<"$DIAGNOSTICS"; then
        pass "JPEG XL ImageIO reader is registered."
    else
        warn "JPEG XL needs the optional FFmpeg fallback when no host ImageIO provider is installed."
    fi
    if grep -Fq "FFmpeg HEIC/JXL fallback: " <<<"$DIAGNOSTICS"; then
        if grep -Fq "FFmpeg HEIC/JXL fallback: not installed" <<<"$DIAGNOSTICS"; then
            warn "FFmpeg is not installed; HEIC/HEIF and JPEG XL may not decode."
        else
            pass "FFmpeg fallback is available for formats without a bundled ImageIO reader."
        fi
    fi
    if grep -Fq "E-Ink hardware refresh: FBInk waveform control available" <<<"$DIAGNOSTICS"; then
        pass "A device-specific FBInk build exposes image and waveform controls."
        warn "A real E-Ink page refresh still needs verification on the target reader."
    else
        warn "No device-specific FBInk waveform backend was detected; software E-Ink rendering remains available."
    fi
    if grep -Fq "Secret Service CLI: " <<<"$DIAGNOSTICS"; then
        if grep -Fq "Secret Service CLI: not installed" <<<"$DIAGNOSTICS"; then
            warn "secret-tool is missing; credentials will not persist in the Linux keyring."
        else
            pass "secret-tool is installed. Unlock the keyring before testing credential persistence."
        fi
    fi
    if grep -Fq "systemd user manager: available" <<<"$DIAGNOSTICS"; then
        pass "systemd user manager is reachable."
    else
        warn "systemd user manager is unavailable; opt-in background scheduling cannot be installed."
    fi
fi

printf '\\nPhysical environment:\\n'
if [[ -r /etc/os-release ]]; then
    # shellcheck disable=SC1091
    . /etc/os-release
    printf '  Distribution: %s %s (%s)\\n' "${PRETTY_NAME:-unknown}" "${VERSION_ID:-}" "${ID:-unknown}"
else
    printf '  Distribution: unknown (/etc/os-release unavailable)\\n'
fi
printf '  Desktop: %s\\n' "${XDG_CURRENT_DESKTOP:-${DESKTOP_SESSION:-unknown}}"
printf '  Session type: %s\\n' "${XDG_SESSION_TYPE:-unknown}"
printf '  Display: %s\\n' "${WAYLAND_DISPLAY:-${DISPLAY:-not set}}"
printf '  Runtime directory: %s\\n' "${XDG_RUNTIME_DIR:-not set}"

if [[ -n "${WAYLAND_DISPLAY:-}" || -n "${DISPLAY:-}" ]]; then
    pass "A graphical display endpoint is present."
else
    warn "No graphical endpoint is present; run with --gui-smoke from a logged-in desktop session to test the real window."
fi

if command -v glxinfo >/dev/null 2>&1; then
    GLX_INFO="$(glxinfo -B 2>&1 | head -n 24 || true)"
    printf '%s\\n' "$GLX_INFO"
    if grep -qiE 'OpenGL renderer string:|OpenGL core profile renderer:' <<<"$GLX_INFO"; then
        pass "OpenGL renderer information is available."
    else
        warn "OpenGL renderer information is unavailable; verify graphics drivers and Mesa."
    fi
elif command -v vulkaninfo >/dev/null 2>&1; then
    VULKAN_INFO="$(vulkaninfo --summary 2>&1 | head -n 24 || true)"
    printf '%s\\n' "$VULKAN_INFO"
    if grep -qi "deviceName" <<<"$VULKAN_INFO"; then
        pass "Vulkan device information is available."
    else
        warn "Vulkan device information is unavailable."
    fi
else
    warn "Neither glxinfo nor vulkaninfo is installed; GPU-driver details were not inspected."
fi

if command -v xrandr >/dev/null 2>&1 && [[ -n "${DISPLAY:-}" ]]; then
    xrandr --current 2>&1 | grep -E ' connected|Screen ' | head -n 12 || true
elif command -v wlr-randr >/dev/null 2>&1 && [[ -n "${WAYLAND_DISPLAY:-}" ]]; then
    wlr-randr 2>&1 | head -n 24 || true
else
    warn "Display layout tools are unavailable; connected monitor modes were not inspected."
fi

if command -v pactl >/dev/null 2>&1; then
    if pactl info >/dev/null 2>&1; then
        pass "PulseAudio/PipeWire audio server is reachable through pactl."
    else
        warn "pactl is installed but no user audio server is reachable."
    fi
elif command -v wpctl >/dev/null 2>&1; then
    if wpctl status >/dev/null 2>&1; then
        pass "PipeWire audio control is reachable through wpctl."
    else
        warn "wpctl is installed but no PipeWire session is reachable."
    fi
else
    warn "No pactl/wpctl command found; desktop audio integration was not inspected."
fi

if $GUI_SMOKE; then
    if [[ -z "${WAYLAND_DISPLAY:-}" && -z "${DISPLAY:-}" ]]; then
        fail "--gui-smoke requires a logged-in graphical session."
    else
        GUI_LOG="$(mktemp)"
        set +e
        timeout --signal=TERM --kill-after=5s 20s "$APP" >"$GUI_LOG" 2>&1
        GUI_STATUS=$?
        set -e
        sed -n '1,100p' "$GUI_LOG"
        rm -f "$GUI_LOG"
        if [[ "$GUI_STATUS" -eq 124 || "$GUI_STATUS" -eq 137 ]]; then
            pass "Futon remained open for the 20-second interactive GUI smoke test."
        else
            fail "Futon exited during the GUI smoke test (exit=$GUI_STATUS)."
        fi
    fi
fi

LAUNCHER_PATH="$(command -v "$APP" 2>/dev/null || printf '%s' "$APP")"
LAUNCHER_PATH="$(readlink -f "$LAUNCHER_PATH" 2>/dev/null || printf '%s' "$LAUNCHER_PATH")"
LAUNCHER_DIR="$(dirname "$LAUNCHER_PATH")"
if command -v ldd >/dev/null 2>&1; then
    NATIVE_ROOT="$(dirname "$LAUNCHER_DIR")"
    mapfile -t NATIVE_LIBS < <(
        find "$NATIVE_ROOT" -type f \( \
            -name 'libawt_xawt.so' -o \
            -name 'libfontmanager.so' -o \
            -name 'libglassgtk3.so' \
        \) -print 2>/dev/null | head -n 20
    )
    if ((${#NATIVE_LIBS[@]} == 0)); then
        warn "Could not locate bundled Java GUI libraries for ldd inspection."
    else
        # jpackage's bundled JRE keeps libjvm.so and AWT libraries outside the
        # host linker cache. Include the application image's own shared-library
        # directories so ldd evaluates the same runtime the launcher uses.
        mapfile -t NATIVE_LIBRARY_DIRS < <(
            find "$NATIVE_ROOT" -type f -name '*.so' -printf '%h\n' 2>/dev/null | sort -u
        )
        NATIVE_LD_LIBRARY_PATH="$(IFS=:; printf '%s' "${NATIVE_LIBRARY_DIRS[*]}")"
        NATIVE_MISSING=0
        for LIB in "${NATIVE_LIBS[@]}"; do
            LDD_OUTPUT="$(LD_LIBRARY_PATH="$NATIVE_LD_LIBRARY_PATH${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ldd "$LIB" 2>&1 || true)"
            if grep -Fq 'not found' <<<"$LDD_OUTPUT"; then
                printf '%s\n' "Missing native dependency referenced by $LIB:"
                grep -F 'not found' <<<"$LDD_OUTPUT" || true
                NATIVE_MISSING=1
            fi
        done
        if ((NATIVE_MISSING == 0)); then
            pass "Bundled Java GUI libraries have no unresolved ldd dependencies."
        else
            fail "One or more bundled Java GUI libraries have unresolved native dependencies."
        fi
    fi
else
    warn "ldd is unavailable; native shared-library dependencies were not inspected."
fi

if command -v desktop-file-validate >/dev/null 2>&1; then
    SEARCH_DIRS=()
    for DIRECTORY in "$HOME/.local/share/applications" /usr/share/applications /usr/local/share/applications; do
        [[ -d "$DIRECTORY" ]] && SEARCH_DIRS+=("$DIRECTORY")
    done
    mapfile -t DESKTOP_FILES < <(
        if (("${#SEARCH_DIRS[@]}" > 0)); then
            find "${SEARCH_DIRS[@]}" -type f -iname '*futon*.desktop' -print 2>/dev/null | sort -u
        fi
    )
    if (("${#DESKTOP_FILES[@]}" > 0)); then
        for DESKTOP_FILE in "${DESKTOP_FILES[@]}"; do
            if desktop-file-validate "$DESKTOP_FILE"; then
                pass "Desktop entry is valid: $DESKTOP_FILE."
            else
                fail "Desktop entry validation failed: $DESKTOP_FILE."
            fi
        done
    else
        warn "No Futon desktop entry found in user or system application directories."
    fi
else
    warn "desktop-file-validate is unavailable; desktop entry integration was not checked."
fi

printf '\nPhysical-host verification result: %s failure(s), %s warning(s).\n' "$FAILURES" "$WARNINGS"
printf 'This script does not verify GPU drivers, window-manager behavior, suspend/resume, multi-monitor rendering, or every desktop environment.\n'
if ((FAILURES > 0)); then
    exit 1
fi

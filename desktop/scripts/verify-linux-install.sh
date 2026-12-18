#!/usr/bin/env bash
set -Eeuo pipefail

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
    if (("${#NATIVE_LIBS[@]}" == 0)); then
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
    fii
else
    warn "ldd is unavailable; native shared-library dependencies were not inspected."
fi

if command -v desktop-file-validate >/dev/null 2>&1; then
    DESKTOP_FILE=""
    for CANDIDATE in \
        "$HOME/.local/share/applications/futon.desktop" \
        "/usr/share/applications/futon.desktop" \
        "/usr/local/share/applications/futon.desktop"
    do
        if [[ -f "$CANDIDATE" ]]; then
            DESKTOP_FILE="$CANDIDATE"
            break
        fi
    done
    if [[ -n "$DESKTOP_FILE" ]]; then
        if desktop-file-validate "$DESKTOP_FILE"; then
            pass "Desktop entry is valid: $DESKTOP_FILE."
        else
            fail "Desktop entry validation failed: $DESKTOP_FILE."
        fi
    else
        warn "No installed futon.desktop entry found."
    fi
else
    warn "desktop-file-validate is unavailable; desktop entry integration was not checked."
fi

printf '\nPhysical-host verification result: %s failure(s), %s warning(s).\n' "$FAILURES" "$WARNINGS"
printf 'This script does not verify GPU drivers, window-manager behavior, suspend/resume, multi-monitor rendering, or every desktop environment.\n'
if ((FAILURES > 0)); then
    exit 1
fi

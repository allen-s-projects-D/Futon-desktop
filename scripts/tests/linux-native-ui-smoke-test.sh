#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

run_and_check() {
    local name="$1"
    local expected_marker="$2"
    local expected_scale_marker="$3"
    shift 3
    local log
    log="$(mktemp)"
    if ! "$@" >"$log" 2>&1; then
        cat "$log" >&2
        rm -f "$log"
        echo "$name failed." >&2
        return 1
    fi
    cat "$log"
    if ! grep -Fq "GTK_NATIVE_UI_READY" "$log"; then
        rm -f "$log"
        echo "$name exited without creating the native GTK application." >&2
        return 1
    fi
    if [[ -n "$expected_marker" ]] && ! grep -Fq "$expected_marker" "$log"; then
        cat "$log" >&2
        rm -f "$log"
        echo "$name did not report native GDK monitor enumeration." >&2
        return 1
    fi
    if [[ -n "$expected_scale_marker" ]] && ! grep -Fq "$expected_scale_marker" "$log"; then
        cat "$log" >&2
        rm -f "$log"
        echo "$name did not report the expected compositor monitor scale." >&2
        return 1
    fi
    rm -f "$log"
    printf 'PASS  %s\n' "$name"
}

command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required for the GTK X11 smoke test." >&2
    exit 1
}
command -v dbus-run-session >/dev/null 2>&1 || {
    echo "dbus-run-session is required for GTK application activation." >&2
    exit 1
}

run_and_check "GTK4/Libadwaita X11 startup at 2x scale with accessibility backend" \
    "GTK_DISPLAY_DIAGNOSTIC: Display enumeration: GDK" "" \
    dbus-run-session -- xvfb-run -a env \
    GDK_BACKEND=x11 GDK_SCALE=2 GSK_RENDERER=cairo GTK_A11Y=atspi \
    ./gradlew --no-daemon --console=plain run --args=--gtk-smoke-test

command -v weston >/dev/null 2>&1 || {
    echo "Weston is required for the headless native Wayland smoke test." >&2
    exit 1
}
RUNTIME_DIR="$(mktemp -d "${TMPDIR:-/tmp}/futon-wayland-runtime.XXXXXX")"
chmod 0700 "$RUNTIME_DIR"
WAYLAND_SOCKET="wayland-futon"
WESTON_LOG="$RUNTIME_DIR/weston.log"
WESTON_PID=""
cleanup() {
    if [[ -n "$WESTON_PID" ]]; then
        kill "$WESTON_PID" 2>/dev/null || true
        wait "$WESTON_PID" 2>/dev/null || true
    fi
    rm -rf "$RUNTIME_DIR"
}
trap cleanup EXIT

XDG_RUNTIME_DIR="$RUNTIME_DIR" weston \
    --backend=headless \
    --socket="$WAYLAND_SOCKET" \
    --idle-time=0 \
    --no-config \
    --log="$WESTON_LOG" \
    >"$WESTON_LOG.stdout" 2>&1 &
WESTON_PID=$!

for _ in $(seq 1 80); do
    [[ -S "$RUNTIME_DIR/$WAYLAND_SOCKET" ]] && break
    if ! kill -0 "$WESTON_PID" 2>/dev/null; then
        cat "$WESTON_LOG" "$WESTON_LOG.stdout" >&2 || true
        echo "Weston headless compositor exited during startup." >&2
        exit 1
    fi
    sleep 0.25
done
if [[ ! -S "$RUNTIME_DIR/$WAYLAND_SOCKET" ]]; then
    cat "$WESTON_LOG" "$WESTON_LOG.stdout" >&2 || true
    echo "Weston did not create its Wayland socket." >&2
    exit 1
fi

run_and_check "GTK4/Libadwaita Wayland startup with accessibility backend" \
    "GTK_DISPLAY_DIAGNOSTIC: Display enumeration: GDK" "" \
    dbus-run-session -- env \
    XDG_RUNTIME_DIR="$RUNTIME_DIR" WAYLAND_DISPLAY="$WAYLAND_SOCKET" \
    XDG_SESSION_TYPE=wayland GDK_BACKEND=wayland GSK_RENDERER=cairo GTK_A11Y=atspi \
    ./gradlew --no-daemon --console=plain run --args=--gtk-smoke-test

# Recreate Weston at 2x. GDK_SCALE stays unset so GTK receives the scale from Wayland.
kill "$WESTON_PID" 2>/dev/null || true
wait "$WESTON_PID" 2>/dev/null || true
WESTON_PID=""
WAYLAND_SOCKET="wayland-futon-2x"
WESTON_LOG="$RUNTIME_DIR/weston-2x.log"
XDG_RUNTIME_DIR="$RUNTIME_DIR" weston \
    --backend=headless \
    --socket="$WAYLAND_SOCKET" \
    --width=1600 \
    --height=900 \
    --scale=2 \
    --idle-time=0 \
    --no-config \
    --log="$WESTON_LOG" \
    >"$WESTON_LOG.stdout" 2>&1 &
WESTON_PID=$!
for _ in $(seq 1 80); do
    [[ -S "$RUNTIME_DIR/$WAYLAND_SOCKET" ]] && break
    if ! kill -0 "$WESTON_PID" 2>/dev/null; then
        cat "$WESTON_LOG" "$WESTON_LOG.stdout" >&2 || true
        echo "Weston 2x headless compositor exited during startup." >&2
        exit 1
    fi
    sleep 0.25
done
if [[ ! -S "$RUNTIME_DIR/$WAYLAND_SOCKET" ]]; then
    cat "$WESTON_LOG" "$WESTON_LOG.stdout" >&2 || true
    echo "Weston 2x compositor did not create its Wayland socket." >&2
    exit 1
fi
run_and_check "GTK4/Libadwaita Wayland startup at compositor-provided 2x scale" \
    "GTK_DISPLAY_DIAGNOSTIC: Display enumeration: GDK" \
    "GTK_DISPLAY_DIAGNOSTIC: Display 1: scale 2.00x" \
    dbus-run-session -- env \
    XDG_RUNTIME_DIR="$RUNTIME_DIR" WAYLAND_DISPLAY="$WAYLAND_SOCKET" \
    XDG_SESSION_TYPE=wayland GDK_BACKEND=wayland GSK_RENDERER=cairo GTK_A11Y=atspi \
    ./gradlew --no-daemon --console=plain run --args=--gtk-smoke-test

printf 'GTK native UI X11 and Wayland 1x/2x smoke tests passed.\n'

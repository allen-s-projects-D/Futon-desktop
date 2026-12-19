#!/usr/bin/env bash
set -Eeuo pipefail

echo "Futon Linux desktop session diagnostics"
printf 'XDG_CURRENT_DESKTOP=%s\n' "${XDG_CURRENT_DESKTOP:-unknown}"
printf 'XDG_SESSION_DESKTOP=%s\n' "${XDG_SESSION_DESKTOP:-unknown}"
printf 'XDG_SESSION_TYPE=%s\n' "${XDG_SESSION_TYPE:-unknown}"
printf 'WAYLAND_DISPLAY=%s\n' "${WAYLAND_DISPLAY:-not set}"
printf 'DISPLAY=%s\n' "${DISPLAY:-not set}"
printf 'GDK_BACKEND=%s\n' "${GDK_BACKEND:-automatic}"
printf 'GDK_SCALE=%s\n' "${GDK_SCALE:-compositor default}"
printf 'GDK_DPI_SCALE=%s\n' "${GDK_DPI_SCALE:-compositor default}"

if command -v pkg-config >/dev/null 2>&1; then
    pkg-config --modversion gtk4
    pkg-config --modversion libadwaita-1
else
    echo "pkg-config is missing; GTK library versions cannot be inspected." >&2
    exit 1
fi

if [[ -n "${WAYLAND_DISPLAY:-}" && -S "${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/${WAYLAND_DISPLAY}" ]]; then
    echo "Wayland socket: available"
elif [[ -n "${DISPLAY:-}" ]]; then
    echo "X11 display: available"
else
    echo "No graphical display socket was detected." >&2
    exit 1
fi

if command -v gdbus >/dev/null 2>&1 && gdbus introspect --session \
    --dest org.a11y.Bus --object-path /org/a11y/bus >/dev/null 2>&1; then
    echo "AT-SPI bus: available"
else
    echo "AT-SPI bus: unavailable (screen-reader testing requires an active accessibility registry)."
fi

if command -v orca >/dev/null 2>&1; then
    orca --version | head -n 1
else
    echo "Orca is not installed; run screen-reader checks in a desktop session with Orca installed."
fi

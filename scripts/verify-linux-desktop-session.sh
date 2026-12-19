#!/usr/bin/env bash
set -Eeuo pipefail

REPORT_FILE=""
START_ORCA=false

while (($#)); do
    case "$1" in
        --report)
            [[ $# -ge 2 ]] || { echo "--report requires a file path." >&2; exit 2; }
            REPORT_FILE="$2"
            shift
            ;;
        --start-orca)
            START_ORCA=true
            ;;
        --help|-h)
            printf 'Usage: %s [--report PATH] [--start-orca]\n' "$0"
            printf 'Collect host diagnostics; --start-orca launches Orca so a person can verify live speech and focus.\n'
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            exit 2
            ;;
    esac
    shift
done

if [[ -n "$REPORT_FILE" ]]; then
    mkdir -p "$(dirname "$REPORT_FILE")"
    : >"$REPORT_FILE"
fi

emit() {
    printf '%s\n' "$*"
    if [[ -n "$REPORT_FILE" ]]; then
        printf '%s\n' "$*" >>"$REPORT_FILE"
    fi
}

emit "# Futon Linux desktop session report"
emit "Generated: $(date --iso-8601=seconds 2>/dev/null || date)"
emit "XDG_CURRENT_DESKTOP=${XDG_CURRENT_DESKTOP:-unknown}"
emit "XDG_SESSION_DESKTOP=${XDG_SESSION_DESKTOP:-unknown}"
emit "XDG_SESSION_TYPE=${XDG_SESSION_TYPE:-unknown}"
emit "DESKTOP_SESSION=${DESKTOP_SESSION:-unknown}"
emit "WAYLAND_DISPLAY=${WAYLAND_DISPLAY:-not set}"
emit "DISPLAY=${DISPLAY:-not set}"
emit "GDK_BACKEND=${GDK_BACKEND:-automatic}"
emit "GDK_SCALE=${GDK_SCALE:-compositor default}"
emit "GDK_DPI_SCALE=${GDK_DPI_SCALE:-compositor default}"
emit "GTK_IM_MODULE=${GTK_IM_MODULE:-toolkit default}"
emit "QT_IM_MODULE=${QT_IM_MODULE:-toolkit default}"
emit "XMODIFIERS=${XMODIFIERS:-not set}"
emit "GTK_A11Y=${GTK_A11Y:-not set}"
emit ""

if command -v pkg-config >/dev/null 2>&1; then
    emit "GTK4 version: $(pkg-config --modversion gtk4 2>/dev/null || echo unavailable)"
    emit "Libadwaita version: $(pkg-config --modversion libadwaita-1 2>/dev/null || echo unavailable)"
else
    emit "GTK library versions: pkg-config is unavailable"
fi

if [[ -n "${WAYLAND_DISPLAY:-}" && -S "${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/${WAYLAND_DISPLAY}" ]]; then
    emit "Display socket: Wayland socket available"
elif [[ -n "${DISPLAY:-}" ]]; then
    emit "Display socket: X11 display configured (socket ownership not independently verified)"
else
    emit "Display socket: unavailable"
    emit "ERROR: Run this command from an active graphical session." >&2
    exit 1
fi

emit ""
emit "## XDG desktop portal"
if command -v gdbus >/dev/null 2>&1; then
    PORTAL_OUTPUT="$(timeout 5s gdbus introspect --session \
        --dest org.freedesktop.portal.Desktop \
        --object-path /org/freedesktop/portal/desktop 2>&1 || true)"
    if grep -Fq "org.freedesktop.portal.FileChooser" <<<"$PORTAL_OUTPUT"; then
        emit "Portal service: running; FileChooser interface advertised"
        for interface in OpenURI Notification Settings; do
            if grep -Fq "org.freedesktop.portal.$interface" <<<"$PORTAL_OUTPUT"; then
                emit "Portal interface: $interface available"
            else
                emit "Portal interface: $interface not advertised"
            fi
        done
    else
        emit "Portal service: not reachable or FileChooser interface unavailable"
        [[ -n "$PORTAL_OUTPUT" ]] && emit "Portal diagnostic: ${PORTAL_OUTPUT//$'\n'/ }"
    fi
else
    emit "Portal service: gdbus is unavailable; install dbus tools to inspect it"
fi

PORTAL_DIR="${XDG_PORTAL_DESCRIPTOR_DIR:-/usr/share/xdg-desktop-portal/portals}"
if [[ -d "$PORTAL_DIR" ]]; then
    shopt -s nullglob
    PORTAL_DESCRIPTORS=("$PORTAL_DIR"/*.portal)
    shopt -u nullglob
    if (("${#PORTAL_DESCRIPTORS[@]}" > 0)); then
        for descriptor in "${PORTAL_DESCRIPTORS[@]}"; do
            backend="$(basename "$descriptor" .portal)"
            backend_name="$(sed -n 's/^Name=//p' "$descriptor" | head -n 1)"
            emit "Installed portal backend: $backend${backend_name:+ ($backend_name)}"
        done
    else
        emit "Installed portal backends: no .portal descriptors found in $PORTAL_DIR"
    fi
else
    emit "Installed portal backends: descriptor directory not found ($PORTAL_DIR)"
fi

emit ""
emit "## Monitors and scaling tools"
for tool in wlr-randr kscreen-doctor xrandr gnome-randr; do
    if command -v "$tool" >/dev/null 2>&1; then
        emit "Monitor tool: $tool available"
        case "$tool" in
            wlr-randr) timeout 3s wlr-randr 2>&1 | sed -n '1,80p' | while IFS= read -r line; do emit "  $line"; done || true ;;
            kscreen-doctor) timeout 3s kscreen-doctor -o 2>&1 | sed -n '1,80p' | while IFS= read -r line; do emit "  $line"; done || true ;;
            xrandr) timeout 3s xrandr --listmonitors 2>&1 | sed -n '1,40p' | while IFS= read -r line; do emit "  $line"; done || true ;;
        esac
    fi
done

emit ""
emit "## Input method"
if command -v fcitx5-remote >/dev/null 2>&1; then
    emit "Fcitx5 state: $(fcitx5-remote -n 2>/dev/null || echo unknown)"
elif command -v ibus >/dev/null 2>&1; then
    emit "IBus engine: $(ibus engine 2>/dev/null || echo unknown)"
else
    emit "Input method daemon: no fcitx5 or ibus probe found"
fi
emit "IME behavior: NOT RUN (type with a composition-based input method in Futon and confirm preedit, commit, and candidate navigation)"

emit ""
emit "## Accessibility"
if command -v gdbus >/dev/null 2>&1 && timeout 4s gdbus introspect --session \
    --dest org.a11y.Bus --object-path /org/a11y/bus >/dev/null 2>&1; then
    emit "AT-SPI bus: available"
else
    emit "AT-SPI bus: unavailable"
fi
if command -v orca >/dev/null 2>&1; then
    emit "Orca version: $(orca --version 2>&1 | sed -n '1p')"
    if [[ "$START_ORCA" == true ]]; then
        nohup orca --replace >"${TMPDIR:-/tmp}/futon-orca-session.log" 2>&1 </dev/null &
        emit "Orca: launched (log: ${TMPDIR:-/tmp}/futon-orca-session.log); verify speech and keyboard focus manually"
    else
        emit "Orca: installed; re-run with --start-orca to launch it for an interactive check"
    fi
else
    emit "Orca: not installed"
fi
if command -v gsettings >/dev/null 2>&1; then
    SCREEN_READER_SETTING="$(gsettings get org.gnome.desktop.a11y.applications screen-reader-enabled 2>/dev/null || echo unavailable)"
    HIGH_CONTRAST_SETTING="$(gsettings get org.gnome.desktop.interface high-contrast 2>/dev/null || echo unavailable)"
    GTK_THEME_SETTING="$(gsettings get org.gnome.desktop.interface gtk-theme 2>/dev/null || echo unavailable)"
    emit "GNOME screen-reader setting: $SCREEN_READER_SETTING"
    emit "GNOME high-contrast setting: $HIGH_CONTRAST_SETTING"
    emit "GNOME GTK theme: $GTK_THEME_SETTING"
fi

emit ""
emit "## Interactive checks (manual result required)"
emit "- [ ] Move Futon between monitors with different fractional scale factors; verify window size, text, icons, and pointer alignment."
emit "- [ ] Drag a CBZ/PDF/EPUB file from the desktop/file manager into the application; verify import and cancellation/error paths."
emit "- [ ] Use an IME to enter and commit composed text in manga/novel search and source authentication fields."
emit "- [ ] Navigate every sidebar item and reader action with Tab, Shift+Tab, Enter, Space, and arrow keys."
emit "- [ ] With Orca running, verify window title, accessible names, focus order, status updates, speech announcements, and no focus traps."
emit "- [ ] Enable high contrast and a dark/light system theme; verify text, focus indicators, buttons, and icons remain legible."
emit "- [ ] Open/save files, notifications, and futon:// links; verify the active desktop portal backend handles the requests."
emit "- [ ] On an E-Ink device, compare AUTO/GC16/GL16/DU/A2 refresh behavior and inspect ghosting, partial-refresh artifacts, and readability."
emit ""
emit "RESULT: host diagnostics collected. Interactive checks remain NOT RUN until a person records observations."

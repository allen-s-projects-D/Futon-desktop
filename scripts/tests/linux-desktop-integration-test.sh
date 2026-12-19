#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
BUILD="$ROOT/build.gradle.kts"
MAIN="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/Main.kt"
DEEPLINKS="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/platform/DesktopDeepLinks.kt"
DEEPLINK_TEST="$ROOT/src/test/kotlin/io/github/landwarderer/futon/desktop/platform/DesktopDeepLinksTest.kt"
PORTAL="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/platform/LinuxXdgDesktopPortal.kt"
FILES="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/platform/DesktopFileDialogs.kt"
NOTIFICATIONS="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/platform/LinuxDesktopNotifications.kt"
SECRET="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/security/DesktopSecretStore.kt"
FLATPAK="$ROOT/flatpak/io.github.landwarderer.futon.yml"
DESKTOP="$ROOT/resources/linux/futon.desktop"
NATIVE_TEMPLATE="$ROOT/resources/linux/futon-futon.desktop"
FLATPAK_DESKTOP="$ROOT/flatpak/futon.desktop"
METAINFO="$ROOT/resources/linux/io.github.landwarderer.futon.metainfo.xml"
ICON="$ROOT/resources/linux/io.github.landwarderer.futon.svg"

failures=0
pass() { printf 'PASS  %s\n' "$1"; }
fail() { printf 'FAIL  %s\n' "$1" >&2; failures=$((failures + 1)); }
require_file() {
    if [[ -s "$1" ]]; then pass "Required asset exists: ${1#"$ROOT"/}"; else fail "Missing or empty asset: ${1#"$ROOT"/}"; fi
}
require_text() {
    local file="$1" text="$2" label="$3"
    if grep -Fq -- "$text" "$file"; then pass "$label"; else fail "$label"; fi
}
reject_text() {
    local file="$1" text="$2" label="$3"
    if grep -Fq -- "$text" "$file"; then fail "$label"; else pass "$label"; fi
}

for file in "$BUILD" "$MAIN" "$DEEPLINKS" "$DEEPLINK_TEST" "$PORTAL" "$FILES" "$NOTIFICATIONS" "$SECRET" "$FLATPAK" "$DESKTOP" \
    "$FLATPAK_DESKTOP" "$NATIVE_TEMPLATE" "$METAINFO" "$ICON"; do
    require_file "$file"
done

require_text "$BUILD" "com.github.hypfvieh:dbus-java-core:5.2.2" "Linux D-Bus client API is included at compile time."
require_text "$BUILD" "com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2" "Linux D-Bus native Unix transport is included at runtime."
require_text "$BUILD" "fileAssociation(" "Native DEB/RPM packages define JPackage file associations."
require_text "$BUILD" 'mimeType = "application/pdf"' "Native packages register PDF files."
require_text "$BUILD" 'mimeType = "application/epub+zip"' "Native packages register EPUB files."
require_text "$BUILD" 'mimeType = "application/vnd.comicbook+zip"' "Native packages register CBZ files."
require_text "$MAIN" "DesktopDeepLinks.fromArguments(args)" "Application launch arguments are parsed by the validated Futon deep-link handler."
require_text "$DEEPLINKS" "futon://open?path=" "The Futon local-file URL scheme is documented in code."
require_text "$DEEPLINKS" "futon://library?item=" "The Futon local-library URL scheme is documented in code."
require_text "$MAIN" "DesktopFileDialogs.openFile" "Application file selection uses the desktop dialog abstraction."
require_text "$MAIN" "DesktopFileDialogs.saveFile" "Recovery-kit export uses the desktop save dialog abstraction."
require_text "$MAIN" "--import-file" "The desktop import action has an application entry point."
reject_text "$MAIN" "import java.awt.FileDialog" "The application no longer imports Java AWT FileDialog directly."
require_text "$PORTAL" "org.freedesktop.portal.FileChooser" "The XDG FileChooser portal is implemented."
require_text "$PORTAL" "interface PortalRequest : DBusInterface" "The XDG Request interface owns the Response signal class."
require_text "$PORTAL" "class Response(" "Portal Response is a typed D-Bus signal."
require_text "$PORTAL" "OpenFile" "The XDG open-file request is implemented."
require_text "$PORTAL" "SaveFile" "The XDG save-file request is implemented."
require_text "$NOTIFICATIONS" "org.freedesktop.Notifications" "Freedesktop D-Bus notifications are implemented."
require_text "$NOTIFICATIONS" "org.freedesktop.portal.Notification" "The Flatpak notification portal is implemented."
require_text "$FILES" "LinuxXdgDesktopPortal.openFile" "Linux file imports use the XDG document portal."
require_text "$FILES" "FLATPAK_ID" "Flatpak does not silently fall back to unrestricted host file dialogs."

reject_text "$FLATPAK" "--filesystem=home" "Flatpak does not request blanket home-directory access."
require_text "$SECRET" "org.freedesktop.portal.Secret" "Flatpak keyring probing requires the XDG Secret portal interface."
reject_text "$FLATPAK" "--talk-name=org.freedesktop.secrets" "Flatpak does not request direct access to the host Secret Service."
require_text "$SECRET" "org.freedesktop.secrets" "Unconfined Linux sessions use the Secret Service bus name."
require_text "$SECRET" "secretToolAvailable" "Missing secret-tool CLI is detected before persistence is attempted."
require_text "$DESKTOP" "MimeType=application/pdf;application/epub+zip;application/vnd.comicbook+zip;x-scheme-handler/futon;" "Native desktop entry registers reader MIME types and the Futon URL scheme."
require_text "$NATIVE_TEMPLATE" "Exec=APPLICATION_LAUNCHER %U" "Native package launcher template receives files opened from the desktop."
require_text "$DESKTOP" "Exec=futon %U" "Portable application launcher receives files opened from the desktop."
require_text "$DESKTOP" "Actions=NewWindow;ImportFile;" "Native desktop entry exposes launcher actions."
require_text "$FLATPAK_DESKTOP" "Exec=futon %U" "Flatpak launcher receives files opened from the desktop."
require_text "$METAINFO" "<id>io.github.landwarderer.futon</id>" "AppStream metadata uses the application ID."
require_text "$METAINFO" "<launchable type=\"desktop-id\">io.github.landwarderer.futon.desktop</launchable>" "AppStream metadata declares the desktop launcher."
require_text "$METAINFO" "<mediatype>x-scheme-handler/futon</mediatype>" "AppStream metadata declares the Futon URL scheme."

if command -v desktop-file-validate >/dev/null 2>&1; then
    desktop-file-validate "$DESKTOP" "$FLATPAK_DESKTOP" || fail "Desktop entry validation failed."
    pass "desktop-file-validate accepted both installed desktop entries."
else
    printf 'WARN  desktop-file-validate is not installed; desktop entry syntax was checked by required-field assertions only.\n'
fi

if command -v appstreamcli >/dev/null 2>&1; then
    appstreamcli validate --no-net "$METAINFO" || fail "AppStream metadata validation failed."
    pass "appstreamcli accepted the AppStream metadata."
else
    printf 'WARN  appstreamcli is not installed; AppStream validation is deferred to CI/package tooling.\n'
fi

if ((failures > 0)); then
    printf '\nLinux desktop integration checks: %s failure(s).\n' "$failures" >&2
    exit 1
fi
printf '\nLinux desktop integration checks passed.\n'

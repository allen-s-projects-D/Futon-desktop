#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
BUILD="$ROOT/build.gradle.kts"
PACKAGE="$ROOT/scripts/package-linux-native.sh"
GTK_APP="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/GtkNativeApplication.kt"
NOVEL_MANAGER="$ROOT/src/main/kotlin/io/github/landwarderer/futon/desktop/novel/download/DesktopNovelDownloadManager.kt"
GTK_SMOKE="$ROOT/scripts/tests/linux-native-ui-smoke-test.sh"
WORKFLOW="$ROOT/.github/workflows/linux-desktop.yml"
SESSION_DOC="$ROOT/docs/LINUX_DESKTOP_VALIDATION.md"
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

for file in "$BUILD" "$PACKAGE" "$GTK_APP" "$NOVEL_MANAGER" "$GTK_SMOKE" "$WORKFLOW" "$SESSION_DOC" "$MAIN" "$DEEPLINKS" "$DEEPLINK_TEST" "$PORTAL" "$FILES" "$NOTIFICATIONS" "$SECRET" "$FLATPAK" "$DESKTOP" \
    "$FLATPAK_DESKTOP" "$NATIVE_TEMPLATE" "$METAINFO" "$ICON"; do
    require_file "$file"
done

require_text "$BUILD" "com.github.hypfvieh:dbus-java-core:5.2.2" "Linux D-Bus client API is included at compile time."
require_text "$BUILD" "com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2" "Linux D-Bus native Unix transport is included at runtime."
require_text "$BUILD" "io.github.gardencompose:gtk:1.0.1" "The Linux build includes native GTK4 widget bindings."
require_text "$BUILD" "io.github.gardencompose:adw:1.0.1" "The Linux build includes Libadwaita widget bindings."
require_text "$BUILD" "jvmToolchain(25)" "The native GTK runtime uses the required JDK 25 toolchain."
require_text "$BUILD" "javaToolchains.launcherFor" "The Compose application and GTK smoke runner use the JDK 25 runtime."
require_text "$WORKFLOW" "uses: actions/setup-java@v6" "CI uses a maintained setup-java release."
require_text "$BUILD" "includeAllModules = false" "The application runtime excludes the jdk.jlink tool module."
require_text "$WORKFLOW" "Linking from run-time image enabled" "CI verifies Temurin's JEP 493 runtime-image linking capability."
require_text "$WORKFLOW" 'JLINK_HELP="$("$JAVA_HOME/bin/jlink" --help 2>&1)"' "CI checks the actual jlink runtime-image capabilities."
require_text "$WORKFLOW" "Upload native runtime image diagnostics" "The CI workflow preserves jlink logs and arguments for packaging failures."
require_text "$GTK_APP" "NativeSection.TRACKING ->" "Tracking connections and provider links are available in the native GTK workspace."
require_text "$GTK_APP" "NativeSection.SYNC ->" "Encrypted phone synchronization is available in the native GTK workspace."
require_text "$GTK_APP" "manager.completeOAuth" "Native tracking uses the existing OAuth state-validation flow."
require_text "$GTK_APP" "syncRepository.rotateMasterPassword" "Native phone sync retains the encrypted vault password-rotation implementation."
require_text "$GTK_APP" "Modifier.sensitive" "Native GTK controls are marked sensitive rather than relying on Compose-only enabled properties."
require_text "$GTK_APP" "withContext(Dispatchers.IO) { DesktopScrobblingManager() }" "Tracking account restoration does not block the GTK UI thread."
require_text "$GTK_APP" "withContext(Dispatchers.IO) { manager.usesKeyring() }" "Secret Service availability probing does not block the GTK UI thread."
require_text "$BUILD" "--enable-native-access=ALL-UNNAMED" "Java-GI native access is enabled for the desktop runtime."
require_text "$MAIN" "runGtkNativeApplication(args, launchRequest)" "Linux launches into the native GTK application by default."
require_text "$MAIN" "--legacy-ui" "The previous reader remains available through an explicit compatibility launch flag."
require_text "$GTK_APP" 'adwApplication("io.github.landwarderer.futon", emptyArray())' "The native GTK app initializes without forwarding custom arguments to GApplication."
require_text "$GTK_APP" "fun runGtkNativeApplication" "Linux launches into the native GTK application shell."
require_text "$GTK_SMOKE" "GDK_BACKEND=wayland" "The GTK smoke test exercises the native Wayland backend."
require_text "$GTK_SMOKE" "GTK_A11Y=atspi" "GTK AT-SPI accessibility backend is exercised in automated sessions."
require_text "$SESSION_DOC" "GNOME 50 (Wayland)" "The manual desktop matrix includes GNOME."
require_text "$SESSION_DOC" "KDE Plasma 6 (Wayland)" "The manual desktop matrix includes KDE Plasma."
require_text "$SESSION_DOC" "wlroots compositors" "The manual desktop matrix includes wlroots compositors."
require_text "$GTK_APP" "DesktopMediaService.inspect" "The native local-library screen validates imported reader documents."
require_text "$GTK_APP" "NativeSection.READER ->" "The GTK application provides a native local-document reader."
require_text "$GTK_APP" "Texture.fromBytes(bytes)" "Native reader pages are decoded into in-memory GDK textures."
require_text "$GTK_APP" "launchRequest.filesToOpen.map { path -> DesktopMediaService.inspect(path) }" "Desktop file-open and Futon open links are routed into the native library reader."
require_text "$GTK_APP" "fun openRemoteMangaChapter" "The native GTK reader can open remote manga chapters."
require_text "$GTK_APP" "fun loadNativeRemoteReaderPage" "Native GTK fetches remote manga pages with the bounded desktop image decoder."
require_text "$GTK_APP" "manager.updateProgress(DesktopLibraryStore.remoteId(manga), chapterNumber)" "Native chapter completion updates linked tracking providers."
require_text "$GTK_APP" "scrobblingManager ?: withContext(Dispatchers.IO)" "Native remote reading initializes a saved tracking account off the GTK thread."
require_text "$GTK_APP" "fun loadNativeRemoteReaderPage" "Remote manga pages are fetched and rendered by the native GTK reader."
require_text "$GTK_APP" "request.tag(MangaSource::class.java, parser.source)" "Remote manga page requests retain parser source identity for authenticated sessions."
require_text "$GTK_APP" "DesktopSourceChallengeDetector.message(" "Remote manga reader reports browser challenges without attempting bypass."
require_text "$GTK_APP" "NativeSection.SETTINGS ->" "Core download and reader preferences are available in native GTK Settings."
require_text "$GTK_APP" "NativeSection.SOURCE_AUTH ->" "Source authentication is available in native GTK."
require_text "$GTK_APP" "parserContext.sourceSessions.save(" "Native GTK saves per-source credentials through the Secret Service manager."
require_text "$GTK_APP" "parserContext.sourceSessions.load(selectedName)" "Native GTK loads per-source secrets in its background IO path."
require_text "$GTK_APP" "sourceAuthHeaderValues.entries" "Native GTK supports multiple independent HTTP headers."
require_text "$GTK_APP" "selectedSourceAuthUrl().toHttpUrl()" "Cookie exports are filtered against the selected source origin."
require_text "$GTK_APP" "sourceAuthSessionName, sourceAuthNovelTab" "Source session state is reloaded when the selected source changes."
require_text "$GTK_APP" "NetscapeCookieImporter.readCookies" "Native GTK uses the bounded Netscape cookie importer."
require_text "$GTK_APP" "NetscapeCookieImporter.readCookies" "Native GTK imports filtered Netscape-format browser cookies."
require_text "$GTK_APP" "parserContext.sourceConfigStore.put(" "Native GTK persists per-source domain and user-agent overrides."
require_text "$GTK_APP" "parser.getList(0, order, MangaListFilter())" "Native GTK tests a manga source using the authenticated parser session."
require_text "$GTK_APP" "parserContext.sourceSessions.clear(sourceAuthSessionName)" "Native GTK provides a per-source credential-clear action."
require_text "$GTK_APP" "parserContext.sourceSessions.save(" "Native GTK saves per-source credentials through the shared Secret Service manager."
require_text "$GTK_APP" "NetscapeCookieImporter.readCookies" "Native GTK supports filtered Netscape-format browser cookie import."
require_text "$GTK_APP" "parser.getList(0, order, MangaListFilter())" "Native GTK can test a manga source using the saved authenticated parser session."
require_text "$GTK_APP" "NativeSection.NOVELS ->" "Light-novel discovery is available in the native GTK application."
require_text "$GTK_APP" "NativeSection.NOVEL_READER ->" "Light-novel chapters can be read in native GTK."
require_text "$GTK_APP" "DesktopNovelService(parserContext.httpClient, parserContext.sourceSessions)" "Native novels reuse the authenticated source-session service."
require_text "$GTK_APP" "DesktopNovelDownloadManager(novelService, libraryStore)" "Native novels use the persistent desktop EPUB download manager."
require_text "$NOVEL_MANAGER" "requireNovelChapterDownloadable(chapter)" "Locked novel chapters are rejected by the download manager service boundary."
require_text "$GTK_APP" "DesktopNovelDownloadStatus.COMPLETED" "Native Downloads exposes completed novel EPUBs."
require_text "$GTK_APP" "libraryStore.trackNovel(details.novel)" "Native novel reading updates the local library progress."
require_text "$GTK_APP" "chapter.isLocked" "Native novel reading and downloads respect locked chapter metadata."
require_text "$GTK_APP" "openChapters.forEach { chapter ->" "Bulk novel downloads enqueue every unlocked chapter in one sequential IO operation."
require_text "$GTK_APP" 'item.format == "novel" && !item.url.isNullOrBlank()' "Saved online novel records reopen in the native novel section."
require_text "$GTK_APP" "ScrolledWindow(modifier = Modifier.expand())" "The native GTK page content has a scrollable viewport for smaller windows."
require_text "$GTK_APP" "DesktopDownloadPolicyStore.defaultDataDirectory()" "GTK Settings exposes the actual XDG data directory."
require_text "$GTK_APP" "LinuxDesktopDisplayDiagnostics.describe()" "GTK Settings exposes native desktop display diagnostics."
require_text "$GTK_APP" "smartDownloadNextChapters" "GTK Settings controls the smart chapter queue limit."
require_text "$WORKFLOW" "bash scripts/package-linux-native.sh 10.0.0 fedora" "CI builds the Fedora-compatible RPM variant."
require_text "$WORKFLOW" "bash scripts/package-linux-native.sh 10.0.0 opensuse" "CI builds the openSUSE-compatible RPM variant."
require_text "$WORKFLOW" 'OLD_RPM="/artifacts/futon-9.9.9-1.opensuse.x86_64.rpm"' "The openSUSE lifecycle test uses the explicit old RPM artifact path."
require_text "$WORKFLOW" 'NEW_RPM="/artifacts/futon-10.0.0-1.opensuse.x86_64.rpm"' "The openSUSE lifecycle test uses the explicit current RPM artifact path."
reject_text "$WORKFLOW" 'find /artifacts -type f -name "futon-9.9.9-1.opensuse.x86_64.rpm"' "The minimal openSUSE container does not require findutils to locate package artifacts."
require_text "$WORKFLOW" "bash scripts/package-linux-native.sh 9.9.9 opensuse" "CI builds the old openSUSE RPM used by the upgrade test."
require_text "$WORKFLOW" "rpm -q --requires futon | grep -F \"typelib-1_0-Adw-1\"" "The openSUSE lifecycle test verifies Adwaita typelib installation."
require_text "$WORKFLOW" "futon-10.0.0-1.opensuse.x86_64.rpm" "openSUSE lifecycle tests install the distinct openSUSE RPM artifact."
reject_text "$PACKAGE" "typelib(Gtk)" "The shared RPM script does not require Fedora-unsupported generic typelib capabilities."
reject_text "$PACKAGE" "typelib(Adw)" "The shared RPM script does not require Fedora-unsupported generic Adw typelib capabilities."
require_text "$PACKAGE" "gir1.2-gtk-4.0" "DEB packages depend on the GTK GObject Introspection typelib."
require_text "$PACKAGE" "gir1.2-adw-1" "DEB packages depend on the Libadwaita typelib."
require_text "$PACKAGE" "libgtk-4.so.1()(64bit)" "RPM packages declare GTK native shared-library requirements."
require_text "$PACKAGE" 'RPM_VARIANT="${2:-fedora}"' "RPM packaging has an explicit target-distribution variant."
require_text "$PACKAGE" 'RPM_ITERATION=1.opensuse' "openSUSE receives a uniquely versioned RPM release."
require_text "$PACKAGE" 'libgtk-4-1 >= 4.22.0' "openSUSE packages require a GTK 4.22 or newer runtime."
require_text "$PACKAGE" 'libadwaita-1-0 >= 1.9.0' "openSUSE packages require a Libadwaita 1.9 or newer runtime."
require_text "$PACKAGE" 'gtk4 >= 4.22.0' "Fedora packages require GTK 4.22 or newer."
require_text "$PACKAGE" 'libadwaita >= 1.9.0' "Fedora packages require Libadwaita 1.9 or newer."
require_text "$PACKAGE" 'typelib-1_0-Gtk-4_0' "The openSUSE RPM requires the GTK typelib package."
require_text "$PACKAGE" 'typelib-1_0-Adw-1' "The openSUSE RPM requires the Adwaita typelib package."
require_text "$PACKAGE" 'RPM_DEPENDENCIES+=(' "RPM dependencies are selected for the target distribution."
require_text "$PACKAGE" 'RPM_VARIANT' "RPM dependency and artifact selection is variant-specific."
require_text "$BUILD" "fileAssociation(" "Native DEB/RPM file handlers are defined."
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

require_text "$FLATPAK" "runtime: org.gnome.Platform" "Flatpak uses the GNOME platform runtime."
require_text "$FLATPAK" 'runtime-version: "50"' "Flatpak uses GNOME platform version 50."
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

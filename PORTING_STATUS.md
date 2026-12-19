# Desktop platform and integration status

Futon Desktop is a standalone Kotlin/JVM Linux application. Its default Linux entry shell is GTK4/Libadwaita via Garden Compose; feature screens still being migrated use a retained Compose Desktop compatibility workspace.

| Area | Current implementation | Remaining work / validation |
| --- | --- | --- |
| File management | Linux open/save operations use the XDG FileChooser portal. Flatpak does not request blanket home access and relies on returned document grants. Host fallback remains for portal-less non-sandboxed sessions. | Test portal request/response lifecycle, filters and document permissions on actual GNOME and KDE sessions; review non-local URI support and portal cancellation. |
| Desktop integration | PDF, EPUB and CBZ MIME types, %U file/URI arguments, import/new-window actions, SVG/PNG icons, AppStream metadata, and the versioned futon:// scheme are registered. | Verify file/URL launching and desktop database refresh across target desktop environments. Deep links only open validated local files or existing imported records. |
| Notifications | Host uses org.freedesktop.Notifications; Flatpak uses org.freedesktop.portal.Notification; notify-send is a fallback. | Verify action/urgency presentation and notification behavior on GNOME, Plasma and minimal notification daemons. |
| Credentials | Host sessions use secret-tool via org.freedesktop.secrets; Flatpak uses org.freedesktop.portal.Secret through libsecret in runtime 26.08. Availability checks the bus service/interface and do not require an existing saved item. | Verify locked keyring prompts, startup/unlock, logout, deletion, and GNOME Keyring/KWallet Secret Portal compatibility. Empty or unavailable keyrings must not block initial storage; no plaintext disk fallback is permitted. |
| Background services | Optional systemd user service and persistent timer; installation checks host Flatpak boundary, attempts user lingering, and can report timer/worker state, next run, last result and lingering. | Verify suspend/resume, expired credentials, shutdown during a worker, failed downloads, and real reboot/logout recovery. Non-systemd desktops need a documented scheduler alternative. |
| Native UI | GTK4/Libadwaita-native application shell, native sidebar/navigation, Home, local Library, and portal-based import. The existing Compose UI remains as a compatibility workspace for not-yet-migrated screens. | Port Discover, Downloads, Extensions, Tracking, Phone Sync, Settings, and the full reader to native GTK widgets and retire the Linux compatibility UI after parity. |
| Wayland / HiDPI | Native GTK shell uses GDK's Wayland backend and compositor scale information; CI runs X11 at 2x and Weston headless Wayland smoke tests. | Real fractional scaling, mixed-DPI monitor moves, input methods, decorations, drag/drop, and screen sharing still require GNOME, Plasma, and wlroots desktop tests. The Compose compatibility window is not GTK-native. |
| Desktop environments | Generic GTK X11 and headless Weston Wayland startup are automated. Portals delegate chooser/notifications to the desktop backend. | Full GNOME, KDE Plasma, Xfce, Cinnamon, and wlroots portal, theme, fractional-scaling, and accessibility tests remain manual; see docs/LINUX_DESKTOP_VALIDATION.md. |
| Accessibility | Native GTK widgets expose native accessible roles/actions through GTK and AT-SPI; CI launches the native shell with GTK_A11Y=atspi under X11/Wayland. | Real Orca navigation/announcements, focus order, high contrast, and the compatibility screens require manual screen-reader verification in running desktops. |
| Packaging | FPM builds DEB/RPM with GTK 4.22+, Libadwaita 1.9+, and GObject Introspection typelibs; Flatpak uses GNOME 50; AppImage/tar use host GTK. CI builds 9.9.9 and 10.0.0 packages and tests upgrades/removal/data retention in Debian testing, Fedora, and openSUSE. | Other distro releases and GTK/portal backend combinations remain unverified. AppImage/tar users must install compatible GTK/Libadwaita and typelibs. |
| E-Ink hardware | Software rendering and optional FBInk probing are available. | Physical waveform control, refresh, ghosting and readability must be checked on the target device. |
| Image formats | Bundled ImageIO codecs are used; FFmpeg remains the fallback for unsupported HEIC/HEIF/JPEG XL images. | Test exact format support against packaged runtime and target files. |
| Mihon/Tachiyomi APK/DEX | Supported only through the external Suwayomi-Server API. Futon does not load APK/DEX files. | Install Suwayomi separately and run it with its own Java 21+ runtime. |
| Source authentication | Per-source headers/cookies and manual browser challenge completion are supported. | Automated CAPTCHA bypass is intentionally unsupported. |
| Tracking metadata | Provider and exact-title supplemental data are displayed when available. | Missing provider fields remain unavailable rather than being fabricated. |

## Critical architecture boundary

The Linux entry shell and initial Home/Library/import workflows are native GTK4/Libadwaita widgets. Remaining feature screens are still delegated to the Compose compatibility workspace; this is a phased native migration, not yet a full-screen replacement of every feature.

The native GTK shell uses GTK accessibility and AT-SPI. Automated GTK_A11Y=atspi startup verifies the GTK AT-SPI integration path is initialized, but it does not prove screen-reader usability; real Orca testing and validation of the remaining compatibility screens are required.

Portal code and package checks are implemented in the standalone branch, but real behavior across desktop environments and hardware cannot be established by CI alone.

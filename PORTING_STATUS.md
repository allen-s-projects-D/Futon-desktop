# Desktop platform and integration status

Futon Desktop is a standalone Kotlin/JVM + Compose Desktop application. This table distinguishes implemented Linux service integration from work that requires a native toolkit migration or physical desktop validation.

| Area | Current implementation | Remaining work / validation |
| --- | --- | --- |
| File management | Linux open/save operations use the XDG FileChooser portal. Flatpak does not request blanket home access and relies on returned document grants. Host fallback remains for portal-less non-sandboxed sessions. | Test portal request/response lifecycle, filters and document permissions on actual GNOME and KDE sessions; review non-local URI support and portal cancellation. |
| Desktop integration | PDF, EPUB and CBZ MIME types, %F open arguments, import and new-window actions, SVG icon, and AppStream metadata are included. | Validate registration, file-open and unregistration after install/upgrade/remove on target distributions. The versioned `futon://` scheme opens validated local files and existing imported library records; remote URL fetches and arbitrary actions are rejected. |
| Notifications | Host uses org.freedesktop.Notifications; Flatpak uses org.freedesktop.portal.Notification; notify-send is a fallback. | Verify action/urgency presentation and notification behavior on GNOME, Plasma and minimal notification daemons. |
| Credentials | Host sessions use secret-tool via org.freedesktop.secrets; Flatpak uses org.freedesktop.portal.Secret through libsecret in runtime 26.08. Availability checks the bus service/interface and do not require an existing saved item. | Verify locked keyring prompts, startup/unlock, logout, deletion, and GNOME Keyring/KWallet Secret Portal compatibility. Empty or unavailable keyrings must not block initial storage; no plaintext disk fallback is permitted. |
| Background services | Optional systemd user service and persistent timer; installation checks host Flatpak boundary, attempts user lingering, and can report timer/worker state, next run, last result and lingering. | Verify suspend/resume, expired credentials, shutdown during a worker, failed downloads, and real reboot/logout recovery. Non-systemd desktops need a documented scheduler alternative. |
| Native UI | Compose Desktop custom-rendered components. | Not GTK4/libadwaita-native. A full GTK UI and app-layer separation are still required. |
| Wayland / HiDPI | Wayland and X11 can be detected; monitor geometry and AWT scale transforms are reported for diagnostics. | Native Wayland behavior, fractional scaling, mixed-DPI monitor transitions, input methods, decorations, drag/drop and screen sharing remain unverified. |
| Desktop environments | Portal integration delegates chooser/notification UI to the installed backend. | Real testing remains required on GNOME, KDE Plasma, Xfce, Cinnamon and wlroots compositors; portal backends and versions vary. |
| Accessibility | Existing Compose UI exposes normal keyboard controls where implemented. | Linux AT-SPI accessibility and reliable Orca/screen-reader support are not complete in the current Compose Desktop stack. Native accessible widgets or a proven accessibility bridge are required. |
| Packaging | CI generates DEB, RPM, Flatpak, AppImage and portable tar.gz builds for x86-64 and ARM64. | Upgrade/reinstall/removal and retained user-data checks need to run on each supported distro family; no claim of universal distro compatibility. |
| E-Ink hardware | Software rendering and optional FBInk probing are available. | Physical waveform control, refresh, ghosting and readability must be checked on the target device. |
| Image formats | Bundled ImageIO codecs are used; FFmpeg remains the fallback for unsupported HEIC/HEIF/JPEG XL images. | Test exact format support against packaged runtime and target files. |
| Mihon/Tachiyomi APK/DEX | Supported only through the external Suwayomi-Server API. Futon does not load APK/DEX files. | Install Suwayomi separately and run it with its own Java 21+ runtime. |
| Source authentication | Per-source headers/cookies and manual browser challenge completion are supported. | Automated CAPTCHA bypass is intentionally unsupported. |
| Tracking metadata | Provider and exact-title supplemental data are displayed when available. | Missing provider fields remain unavailable rather than being fabricated. |

## Critical architecture boundary

The current UI is not yet a complete Linux-native GTK application. Compose Desktop renders the screens itself; it does not turn Compose Material controls into GTK/libadwaita widgets. A complete native UI requires a separate front end and an application/service boundary that does not currently exist throughout the monolithic UI file.

The current Linux Compose Desktop accessibility implementation is insufficient for production screen-reader support. Until a supported AT-SPI bridge is in place, accessible Linux screen-reader operation must be reported as incomplete.

Portal code and package checks are implemented in the standalone branch, but real behavior across desktop environments and hardware cannot be established by CI alone.

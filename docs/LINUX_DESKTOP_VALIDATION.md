# Linux desktop session validation

The automated workflow checks native GTK startup under X11/Xvfb, headless Weston Wayland at compositor-provided 1x and 2x scale, live GDK monitor enumeration, traversal of the live AT-SPI tree, and Orca's own application discovery with speech and braille output disabled. It dispatches the new kon://open URI and legacy futon://open URI through GIO against the installed Debian package and tests the host-session report tool. These tests do not simulate a complete desktop environment, real fractional/mixed-DPI monitor transitions, or interactive Orca speech and keyboard navigation.

From a real logged-in desktop session, generate a report and optionally start Orca with:

```bash
bash scripts/verify-linux-desktop-session.sh --report "$HOME/kon-desktop-session.md" --start-orca
```

The report records the active environment, portal service/interfaces and installed backend descriptors, monitor tooling, IME daemon, AT-SPI and Orca availability, then appends an unchecked manual checklist. It does not mark interactive checks passed; record observations after testing.

## GNOME 50 (Wayland)

- Launch Kon from the application grid. Verify the native Libadwaita window, decorations, app icon, and application ID.
- Import CBZ, PDF, and EPUB files through the document portal and open each in the native GTK reader. Also drag one and multiple files from the file manager into the GTK window and verify import, duplicate handling, unsupported-file rejection, and cancellation/error behavior. Verify image pages, EPUB text, previous/next navigation, and return to Library.
- In Manga, search a title, open a chapter, navigate pages, and verify parser cookies/headers, challenge messages, reading progress, and chapter-end tracking updates.
- In Light novels, browse source catalogues, search a title, open details, verify locked chapters cannot be read or queued, read chapters, download all unlocked chapters, use pause/resume/retry/remove, and reopen a downloaded EPUB from Library. Verify saved progress and source-session cookies.
- Open kon://open and kon://library links from another application. Also open legacy futon://open and futon://library links to verify compatibility after an upgrade. CI dispatches both open schemes through GIO on the installed Debian package.
- Move the window between a 100% and fractional-scale monitor. Verify text, icons, pointer, and touch targets before and after moving. Use the generated host report to record actual scale factors and monitor identifiers.
- Test keyboard-only navigation through the sidebar, Home, Library, local reader, Manga filters and results, Light novels and genre filters, Novel reader, Downloads, Extensions and repositories, Tracking, Phone Sync, Settings, import, and remaining compatibility hand-off. Test IBus and Fcitx composition, candidate selection, and commit in the manga and novel search fields.
- Enable Orca and verify window title, sidebar labels, button names, focus order, status messages, and import completion announcements. CI verifies Orca can enumerate Kon through AT-SPI with output disabled; use the host report's `--start-orca` option for interactive speech/keyboard checks.
- Test drag-and-drop import from the file manager, input-method composition/commit/candidate selection in search and authentication fields, high contrast, dark/light preference changes, notifications, and portal file access. Record the selected portal implementation/backend (for example GNOME, KDE, GTK or wlroots).
- Change download concurrency, metered-network/power/off-peak constraints, retries/backoff, notification settings and smart chapter queue count. Exercise native reader crop, rotation, fit, palette, grayscale tone level, tap-zone actions and zoom; change novel font size/family, theme, line height, alignment, margins, paged mode and speech speed. Verify saved values after restart.
- Refresh display diagnostics and compare GDK-reported per-monitor geometry, fractional scale, estimated device-pixel size, and refresh rate with the host; move between monitors with different scale factors and confirm GTK updates its rendering.
- Connect test accounts to each tracking provider and verify OAuth state validation or Kitsu login; search/link a manga, update status/score/comment, disconnect, and confirm credentials are removed from Secret Service.
- Against a test sync server, create/sign in, synchronize, toggle auto-sync, resolve each conflict direction, rotate the master password, export the recovery JSON, and verify the export is owner-readable/writable only.

## KDE Plasma 6 (Wayland)

- Install the GTK runtime and KDE portal backend. Confirm the chooser uses the Plasma portal backend.
- Verify the GTK shell launches under Wayland without forcing XWayland.
- Test fractional scaling and moving between monitors with different scale factors.
- Check GTK/Libadwaita theme, icons, pointer size, drag/drop, file URI, kon:// URLs, and legacy futon:// URLs.
- Verify AT-SPI exposure and Orca navigation through the GTK shell and compatibility workspace.

## Xfce (X11) and Cinnamon

- Verify native GTK rendering, application launcher, icon, MIME associations, and URL scheme.
- Test the GTK file chooser portal backend where available, notification delivery, keyboard navigation, and scaling.
- Test Orca focus traversal and the accessibility tree.

## wlroots compositors (Sway / Hyprland)

- Install xdg-desktop-portal and the compositor-appropriate portal backend.
- Confirm the native window uses the GDK Wayland backend, not XWayland, unless the user deliberately requests the X11 fallback.
- Test launcher, file portal, notification portal, scaling, touch targets, and mixed-DPI behavior.
- Verify that a portal backend is available before file chooser tests.

## Package lifecycle

CI builds 9.9.9 and 10.0.0 DEB/RPM packages and tests upgrade, launcher registration, removal, and retention of ~/.local/share/kon in Debian testing, Fedora, and openSUSE Tumbleweed containers. On a real workstation, also verify kon.desktop, x-scheme-handler/kon, MIME associations, AppStream metadata, icon-cache refresh, and that package removal leaves user data intact.

Record the distribution/version, desktop environment, session type, GTK/Libadwaita versions, graphics backend, scale factors, portal backend, AT-SPI registry state, Orca version, and any failure before marking a manual test complete.

# Kon project notices and upstream credits

Kon is an independently maintained Linux-native PC fork and desktop port of **[AppFuton/Futon](https://github.com/AppFuton/Futon)**. The Futon project is itself derived from **[Kotatsu](https://github.com/KotatsuApp/Kotatsu)**. Kon acknowledges and credits:

- The AppFuton/Futon maintainers and [contributors](https://github.com/AppFuton/Futon/graphs/contributors), for the manga and light-novel reader project from which this desktop fork derives.
- The original Kotatsu developers and [contributors](https://github.com/KotatsuApp/Kotatsu/graphs/contributors), whose work is upstream of Futon.
- The [Kotatsu-Redo parser project](https://github.com/Kotatsu-Redo/kotatsu-parsers-redo) and its contributors for parser adapters used by this desktop application.
- Translators, source maintainers, and other upstream community contributors acknowledged by the respective upstream repositories.

## Scope of this fork

Kon adapts the reader lineage for Linux PC. The desktop client is a Kotlin/JVM application and its primary interface and platform services are implemented with GTK4, Libadwaita, XDG desktop portals, Linux Secret Service, GDK, desktop launchers, and Linux packages. It does not include or build the Futon Android application module. Some Android workflows are still being ported or remain outside the desktop scope; consult [PORTING_STATUS.md](PORTING_STATUS.md).

Kon is an independent project. It is not published by, affiliated with, sponsored by, or endorsed by AppFuton or Kotatsu. Trademarks and project names belong to their respective owners. References to Futon in the source tree are limited to upstream attribution and compatibility interfaces/keys kept so existing data, links, credentials, and signed extension JARs are not unnecessarily broken.

## License and modification notice

The initial Kon-specific desktop modifications were made and marked on **December 18, 2026**. This notice will be updated as the fork continues to change.

This distribution is licensed under **GNU General Public License version 3.0 only (GPL-3.0-only)**. The full license text remains in [LICENSE](LICENSE). This is a modified, independently maintained Linux desktop fork/port; the Kon name, application identity, desktop integration, Linux-native UI and services, packaging, documentation, and related changes are Kon-specific work. Upstream copyright notices and license obligations remain applicable to code retained or adapted from upstream projects and dependencies.


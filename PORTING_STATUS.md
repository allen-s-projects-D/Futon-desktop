# Desktop platform and integration status

Futon Desktop is a standalone PC application. This file records boundaries that depend on physical hardware, external runtimes, upstream services, or intentionally unsupported behavior.

| Area | Current behavior | What is required |
| --- | --- | --- |
| E-Ink hardware | Software rendering is available; hardware waveform refresh is optional. | A device-specific FBInk build and a physical reader are required to validate refresh modes, ghosting, and readability. |
| HEIC/HEIF and JPEG XL | Bundled ImageIO readers are used where registered; FFmpeg is the fallback for unsupported formats. | Install FFmpeg on the host when a format has no bundled ImageIO provider. |
| Mihon/Tachiyomi APK/DEX | Supported only through the external Suwayomi-Server API. Futon does not load APK/DEX files. | Install Suwayomi separately and run it with its own Java 21+ runtime. |
| Source authentication | Per-source headers/cookies and manual challenge completion are supported. | Automated CAPTCHA bypass remains intentionally unsupported. |
| Tracking metadata | Provider and exact-title supplemental data are displayed when available. | Provider-specific fields remain unavailable when neither source returns them; missing values are not fabricated. |

These are external or deliberate integration boundaries. They do not imply that Futon Desktop shares Android application components or requires an Android runtime.

package io.github.landwarderer.kon.desktop.extensions

import io.github.landwarderer.futon.desktop.extensions.FutonDesktopChapter
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopExtension
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopFilter
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopManga
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopPage
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopSource
import io.github.landwarderer.futon.desktop.extensions.FutonMihonCatalogueSource
import io.github.landwarderer.futon.desktop.extensions.FutonMihonChapter
import io.github.landwarderer.futon.desktop.extensions.FutonMihonExtension
import io.github.landwarderer.futon.desktop.extensions.FutonMihonManga
import io.github.landwarderer.futon.desktop.extensions.FutonMihonPage

/**
 * Source-level Kon names for the legacy v1 extension JVM ABI.
 *
 * These aliases keep binary compatibility with existing Futon extension JARs. The generated
 * JVM type and ServiceLoader service descriptor remain the original Futon v1 interface; new
 * extension source code can use these Kon names without depending on Android modules.
 */
typealias KonDesktopExtension = FutonDesktopExtension
typealias KonDesktopSource = FutonDesktopSource
typealias KonDesktopManga = FutonDesktopManga
typealias KonDesktopChapter = FutonDesktopChapter
typealias KonDesktopPage = FutonDesktopPage
typealias KonDesktopFilter = FutonDesktopFilter
typealias KonMihonExtension = FutonMihonExtension
typealias KonMihonCatalogueSource = FutonMihonCatalogueSource
typealias KonMihonManga = FutonMihonManga
typealias KonMihonChapter = FutonMihonChapter
typealias KonMihonPage = FutonMihonPage

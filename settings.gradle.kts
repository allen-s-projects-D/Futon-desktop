pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
        maven("https://jitpack.io")
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        // The parser bundle is published by JitPack, not Maven Central. Restrict its
        // group to JitPack so transient Central throttling cannot break dependency lookup.
        exclusiveContent {
            forRepository {
                maven("https://jitpack.io")
            }
            filter {
                includeGroup("com.github.clquwu")
            }
        }
    }
}

rootProject.name = "Kon Desktop"
rootProject.buildFileName = "build.gradle.kts"

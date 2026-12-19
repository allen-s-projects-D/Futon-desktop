import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.compose") version "2.3.0"
    kotlin("plugin.serialization") version "2.3.0"
    id("org.jetbrains.compose") version "1.10.0"
}

group = "io.github.landwarderer"
version = "10.0.0"

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

    // Native GTK4 and Libadwaita widget toolkit.
    implementation("io.github.gardencompose:core:1.0.1")
    implementation("io.github.gardencompose:gtk:1.0.1")
    implementation("io.github.gardencompose:adw:1.0.1")

    // D-Bus for XDG portals, desktop notifications, and Linux keyring discovery.
    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
    runtimeOnly("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("com.squareup.okhttp3:okhttp:5.2.1")
    implementation("com.github.clquwu:kotatsu-parsers-redo:22e1c623c9")
    implementation("org.openjdk.nashorn:nashorn-core:15.6")

    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("com.github.luben:zstd-jni:1.5.7-6")

    implementation("org.apache.pdfbox:pdfbox:3.0.5")
    implementation("org.jsoup:jsoup:1.21.1")

    // Needed by browser cookie database import and native-independent ImageIO codecs.
    implementation("org.xerial:sqlite-jdbc:3.53.2.0")
    // TwelveMonkeys readers provide bundled codecs without external native dependencies.
    implementation("com.twelvemonkeys.imageio:imageio-bmp:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-hdr:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-icns:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-iff:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-jpeg:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-pcx:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-pict:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-pnm:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-psd:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-sgi:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-tga:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-tiff:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-webp:3.15.3")
    implementation("com.twelvemonkeys.imageio:imageio-xwd:3.15.3")
    implementation("org.adelheid:leblon-imageio-avif:0.3.0")

    testImplementation("org.jetbrains.kotlin:kotlin-test:2.3.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
}

compose.desktop {
    application {
        mainClass = "io.github.landwarderer.futon.desktop.MainKt"
        javaHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
        }.get().metadata.installationPath.asFile.absolutePath
        jvmArgs("--enable-native-access=ALL-UNNAMED")

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "futon"
            fileAssociation(
                mimeType = "application/pdf",
                extension = "pdf",
                description = "PDF document",
                linuxIconFile = project.file("resources/linux/futon.png"),
            )
            fileAssociation(
                mimeType = "application/epub+zip",
                extension = "epub",
                description = "EPUB ebook",
                linuxIconFile = project.file("resources/linux/futon.png"),
            )
            fileAssociation(
                mimeType = "application/vnd.comicbook+zip",
                extension = "cbz",
                description = "Comic book archive",
                linuxIconFile = project.file("resources/linux/futon.png"),
            )
            packageVersion = "10.0.0"
            description = "Futon manga and light novel reader"
            vendor = "Futon"
            includeAllModules = false
            // Include the custom Freedesktop launcher template and bundled Linux assets.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            linux {
                menuGroup = "Office"
                iconFile.set(project.file("resources/linux/futon.png"))
            }
        }
    }
}


tasks.withType<JavaExec>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    useJUnitPlatform()
    // Keep the Compose desktop worker's runtime identical to the resolved JVM test runtime.
    classpath += configurations.getByName("testRuntimeClasspath")
}

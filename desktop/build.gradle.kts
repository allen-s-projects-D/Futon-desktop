import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.compose") version "1.13.0"
}

apply(plugin = "org.jetbrains.kotlin.jvm")
apply(plugin = "org.jetbrains.kotlin.plugin.compose")
apply(plugin = "org.jetbrains.kotlin.plugin.serialization")

group = "io.github.landwarderer"
version = "10.0.0"

dependencies {
    add("implementation", compose.desktop.currentOs)
    add("implementation", compose.material3)

    add("implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    add("implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    add("implementation", "org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    add("implementation", "com.squareup.okhttp3:okhttp:5.2.1")
    add("implementation", "com.github.clquwu:kotatsu-parsers-redo:22e1c623c9")
    add("implementation", "org.openjdk.nashorn:nashorn-core:15.6")

    add("implementation", "org.bouncycastle:bcprov-jdk18on:1.87")
    add("implementation", "com.github.luben:zstd-jni:1.5.7-6")

    add("implementation", "org.apache.pdfbox:pdfbox:3.0.5")
    add("implementation", "org.jsoup:jsoup:1.21.1")
    add("implementation", "org.xerial:sqlite-jdbc:3.53.2.0")
    add("runtimeOnly", "org.xerial:sqlite-jdbc:3.53.2.0")
    add("testRuntimeOnly", "org.xerial:sqlite-jdbc:3.53.2.0")
    add("testImplementation", "org.xerial:sqlite-jdbc:3.53.2.0")
    add("implementation", "com.twelvemonkeys.imageio:imageio-bmp:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-hdr:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-icns:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-iff:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-jpeg:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-pcx:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-pict:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-pnm:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-psd:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-sgi:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-tga:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-tiff:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-webp:3.15.3")
    add("implementation", "com.twelvemonkeys.imageio:imageio-xwd:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-bmp:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-bmp:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-hdr:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-hdr:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-icns:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-icns:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-iff:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-iff:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-jpeg:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-jpeg:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-pcx:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-pcx:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-pict:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-pict:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-pnm:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-pnm:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-psd:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-psd:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-sgi:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-sgi:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-tga:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-tga:3.15.3")
    add("runtimeOnly", "com.twelvemonkeys.imageio:imageio-xwd:3.15.3")
    add("testRuntimeOnly", "com.twelvemonkeys.imageio:imageio-xwd:3.15.3")
    add("implementation", "org.adelheid:leblon-imageio-avif:0.3.0")
    add("runtimeOnly", "org.adelheid:leblon-imageio-avif:0.3.0")
    add("testRuntimeOnly", "org.adelheid:leblon-imageio-avif:0.3.0")
    add("testImplementation", "org.adelheid:leblon-imageio-avif:0.3.0")

    add("testImplementation", "com.twelvemonkeys.imageio:imageio-bmp:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-hdr:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-icns:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-iff:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-jpeg:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-pcx:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-pict:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-pnm:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-psd:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-sgi:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-tga:3.15.3")
    add("testImplementation", "com.twelvemonkeys.imageio:imageio-xwd:3.15.3")
    add("testImplementation", "org.jetbrains.kotlin:kotlin-test:2.2.10")
    add("testImplementation", "org.junit.jupiter:junit-jupiter:5.12.2")
}

compose.desktop {
    application {
        mainClass = "io.github.landwarderer.futon.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "futon"
            packageVersion = "10.0.0"
            description = "Futon manga and light novel reader"
            vendor = "Futon"
            includeAllModules = true
        }
    }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    useJUnitPlatform()
    // Compose Desktop customizes Test workers; include the resolved JVM test runtime explicitly.
    val desktopTestRuntime = configurations.getByName("testRuntimeClasspath")
    classpath += desktopTestRuntime
    doFirst {
        logger.lifecycle("Desktop testRuntimeClasspath: " + desktopTestRuntime.files.joinToString { it.name })
        logger.lifecycle("Desktop Test worker classpath: " + classpath.files.joinToString { it.name })
    }
}

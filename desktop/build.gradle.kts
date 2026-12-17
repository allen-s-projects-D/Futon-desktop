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
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)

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

    testImplementation("org.jetbrains.kotlin:kotlin-test:2.2.10")
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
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
            licenseFile.set(rootProject.file("LICENSE"))
            includeAllModules = true
        }
    }
}


tasks.test {
    useJUnitPlatform()
}

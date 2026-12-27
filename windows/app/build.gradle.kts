import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
}

// Runs the image model that spots football (iptv/football). The published library carries every
// system's native code; only 64-bit Windows' goes in the app.
val onnxruntime: Configuration by configurations.creating { isTransitive = false }
dependencies { onnxruntime(libs.onnxruntime) }
val onnxruntimeWindows by tasks.registering(Jar::class) {
    archiveFileName = "onnxruntime-windows.jar"
    destinationDirectory = layout.buildDirectory.dir("onnxruntime")
    from({ onnxruntime.map(::zipTree) }) {
        exclude("ai/onnxruntime/native/linux*/**", "ai/onnxruntime/native/osx*/**", "ai/onnxruntime/native/win-arm64/**", "**/*.pdb", "META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.RSA")
    }
}

kotlin {
    jvmToolchain(17)
    jvm()
    sourceSets {
        // The Res class (fonts, icons, sounds) is only generated with this in commonMain.
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.components.resources)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation(libs.compose.icons.extended)
            implementation(libs.navigation.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.coroutines.swing)
            implementation(libs.datastore.preferences.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.okhttp)
            implementation(project(":shared"))
            implementation(libs.okhttp)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.sqlite.jdbc)
            implementation(libs.kxml2)
            implementation(libs.jna)
            implementation(files(onnxruntimeWindows))
            implementation(libs.jna.platform)
            // Watch together: Open Watch Party keeps players in different homes in step.
            implementation(libs.openwatchparty)
            implementation(libs.ktor.client.okhttp)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Tests keep their settings and database in the build folder, never in the real app's.
tasks.withType<Test>().configureEach {
    val home = layout.buildDirectory.dir("test-home").get().asFile
    environment("APPDATA", home.path)
    environment("LOCALAPPDATA", home.path)
    doFirst { home.deleteRecursively() }
}

compose.resources {
    packageOfResClass = "com.logan.shieldmedia.resources"
    publicResClass = true
}

compose.desktop {
    application {
        mainClass = "com.logan.shieldmedia.MainKt"
        jvmArgs += listOf("-Xmx2g", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Plex Reforged"
            packageVersion = "1.5.23"
            description = "Plex and live TV for Windows"
            vendor = "Logan"
            // libmpv (the video engine) ships next to the app; see native/README.
            appResourcesRootDir.set(rootProject.layout.projectDirectory.dir("native"))
            modules("java.sql", "java.naming", "jdk.unsupported")
            windows {
                menu = true
                menuGroup = "Plex Reforged"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "6f1c4a52-7a1e-4f63-9b0a-3c2d5e8f9a41"
                iconFile.set(project.file("icon.ico"))
            }
        }
        buildTypes.release.proguard {
            isEnabled.set(false)
        }
    }
}

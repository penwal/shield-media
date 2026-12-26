// Code both apps use, written once: the TV app (repo root build) and the Windows app
// (windows/ build, which includes this folder) both build it. Plain Kotlin on the JVM, so
// nothing here may use Android or Windows APIs: each app passes those in (see PlexSession).
// Both builds' version catalogs must name these libraries and plugins the same way.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Two builds compile this folder: the Windows one keeps its output under windows/build, so the
// two never overwrite each other's compiled files.
if (rootProject.name != "PlexReforged") {
    layout.buildDirectory = rootProject.layout.buildDirectory.dir("shared")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    // QR codes for typing on a phone (PhoneTyping).
    implementation(libs.zxing.core)
    api(libs.datastore.preferences.core)
    // Only the XmlPullParser interface, to compile against: Android has it built in, and the
    // Windows app ships kxml2. Each app passes its own parser in (IptvRepository).
    compileOnly(libs.kxml2)
    // Runs the image model that spots football (iptv/football); the same classes on both. Each app
    // ships the build for its own system.
    compileOnly(libs.onnxruntime)
}

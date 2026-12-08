plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.logan.shieldmedia.iptv.data"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The live TV code itself is in shared/ (both apps build it). This module adds the TV's side:
// its SQLite database, SharedPreferences and XML reader (AndroidIptv.kt, AndroidIptvStore.kt).
dependencies {
    api(project(":shared"))
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
}

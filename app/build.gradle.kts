import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.logan.shieldmedia"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.logan.shieldmedia"
        minSdk = 28
        targetSdk = 36
        versionCode = 29
        versionName = "1.5.20"
    }
    // The release key lives outside the repo (~/.android/shieldmedia-release.properties). Builds
    // on machines without it fall back to the debug key, so anyone can still build the app.
    val releaseKey = File(System.getProperty("user.home"), ".android/shieldmedia-release.properties")
        .takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = file(releaseKey.getProperty("storeFile"))
                storePassword = releaseKey.getProperty("storePassword")
                keyAlias = releaseKey.getProperty("keyAlias")
                keyPassword = releaseKey.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            // Optimized (R8) build. Every published APK must be signed with the same release key,
            // or it won't install over the last one.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        // Compressed native code: the football check's library would add 60 MB to the download.
        jniLibs.useLegacyPackaging = true
    }
}

// The football check's library is only for real TVs' processors; -PallAbis adds the emulator's.
if (!providers.gradleProperty("allAbis").isPresent) {
    androidComponents.onVariants { it.packaging.jniLibs.excludes.addAll("lib/x86/libonnxruntime*.so", "lib/x86_64/libonnxruntime*.so") }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:player"))
    implementation(project(":plex:data"))
    implementation(project(":plex:ui"))
    implementation(project(":iptv:data"))
    implementation(project(":iptv:ui"))

    val bom = platform(libs.androidx.compose.bom)
    implementation(bom)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    // Runs the image model that spots football (shared: iptv/football).
    implementation(libs.onnxruntime.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "shield-media-desktop"
include(":app")
// The code both apps share (Plex), in the repo's shared/ folder; the TV app builds it too.
include(":shared")
project(":shared").projectDir = file("../shared")

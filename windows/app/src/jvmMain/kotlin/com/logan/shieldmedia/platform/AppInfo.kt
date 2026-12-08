package com.logan.shieldmedia.platform

/**
 * This build's version, as the About screen, the updater and other apps (watch-together rooms)
 * see it. The installed app reads it from its installer's own version (packageVersion in
 * build.gradle.kts), so it can't fall behind: 1.5.6 shipped with this still saying 1.5.5, and
 * kept offering itself as an update. The fallback is only for running from the code.
 */
val APP_VERSION: String = System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() } ?: "dev"

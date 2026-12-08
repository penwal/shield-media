package com.logan.shieldmedia.plex

import com.logan.shieldmedia.platform.AppDirs
import com.logan.shieldmedia.platform.Log
import okhttp3.OkHttpClient

/**
 * The Windows app's [PlexSession] (the Plex code itself is shared with the TV app, in the repo's
 * shared/ folder): the sign-in is kept in %APPDATA%\Shield Media, and the PC shows up in Plex
 * under its computer name.
 */
fun PlexSession(okHttp: OkHttpClient): PlexSession = PlexSession(
    store = AppDirs.preferences("plex"),
    okHttp = okHttp,
    device = PlexDevice(
        platform = "Windows",
        platformVersion = System.getProperty("os.version").orEmpty(),
        device = "Windows PC",
        deviceName = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: "Windows PC",
        model = "PC",
        clientVersion = "1.0.0",
        possessive = "this PC's",
    ),
    logWarning = { tag, message, error -> Log.w(tag, message, error) },
)

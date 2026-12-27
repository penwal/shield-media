package com.logan.shieldmedia

import com.logan.shieldmedia.downloads.DownloadManager
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.IptvVodRepository
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.settings.SettingsRepository
import com.logan.shieldmedia.platform.APP_VERSION
import com.logan.shieldmedia.together.WatchTogether
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** App-wide singletons. Small enough that a hand-written container beats a DI framework. */
class AppContainer {
    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    val settings = SettingsRepository()
    val plexSession = PlexSession(okHttp)
    val plexLibrary = PlexLibrary(plexSession)
    val downloads = DownloadManager(okHttp, plexSession, plexLibrary)
    val iptv = IptvRepository(okHttp).also { it.art.lookup = plexLibrary::backdropFor }
    val footballVision = com.logan.shieldmedia.iptv.football.FootballVision(
        okHttp,
        java.io.File(com.logan.shieldmedia.platform.AppDirs.data, "football-clip.onnx"),
        threads = 2,
        log = { com.logan.shieldmedia.platform.Log.w("Football", it) },
    )
    val setup = com.logan.shieldmedia.setup.AppSetup(plexSession, plexLibrary, iptv, log = { com.logan.shieldmedia.platform.Log.i("Setup", it) })
    val iptvVod = IptvVodRepository(iptv)
    val together = WatchTogether(plexSession, plexLibrary, APP_VERSION)
    val updater = com.logan.shieldmedia.update.AppUpdater(okHttp)
}

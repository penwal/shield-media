package com.logan.shieldmedia.iptv

import com.logan.shieldmedia.platform.Log
import com.logan.shieldmedia.platform.SimplePrefs
import okhttp3.OkHttpClient
import org.kxml2.io.KXmlParser

/**
 * The Windows app's [IptvRepository] (the live TV code itself is shared with the TV app, in the
 * repo's shared/ folder): its own database and settings files in %APPDATA%\Shield Media, as before.
 */
fun IptvRepository(okHttp: OkHttpClient): IptvRepository = IptvRepository(
    okHttp = okHttp,
    store = WindowsIptvStore(),
    prefs = SimplePrefs("iptv"),
    newXmlParser = { KXmlParser() },
    logWarning = { tag, message, error -> Log.w(tag, message, error) },
    artFile = java.io.File(com.logan.shieldmedia.platform.AppDirs.data, "live-art.tsv"),
)

/** The Windows app's [IptvVodRepository]: where movies and episodes were stopped, kept as before. */
fun IptvVodRepository(iptv: IptvRepository): IptvVodRepository = IptvVodRepository(iptv, SimplePrefs("iptv_vod_progress"))

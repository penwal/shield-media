package com.logan.shieldmedia.iptv

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.util.Xml
import okhttp3.OkHttpClient
import java.io.File

/**
 * The TV app's [IptvRepository] (the live TV code itself is shared with the Windows app): its
 * own SQLite database and SharedPreferences, as before, so sources and settings carry over.
 */
fun IptvRepository(context: Context, okHttp: OkHttpClient): IptvRepository = IptvRepository(
    okHttp = okHttp,
    store = AndroidIptvStore(context),
    prefs = SharedPrefs(context, "iptv"),
    newXmlParser = { Xml.newPullParser() },
    logWarning = { tag, message, error -> Log.w(tag, message, error) },
    artFile = File(context.filesDir, "live-art.tsv"),
)

/** The TV app's [IptvVodRepository]: where movies and episodes were stopped, kept as before. */
fun IptvVodRepository(context: Context, iptv: IptvRepository): IptvVodRepository =
    IptvVodRepository(iptv, SharedPrefs(context, "iptv_vod_progress"))

/** [KeyValuePrefs] on Android's SharedPreferences. */
private class SharedPrefs(context: Context, name: String) : KeyValuePrefs {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override val all: Map<String, *> get() = prefs.all
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? = prefs.getStringSet(key, default)
    override fun edit(): KeyValuePrefs.Editor = Editor(prefs.edit())

    private class Editor(private val editor: SharedPreferences.Editor) : KeyValuePrefs.Editor {
        override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
        override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
        override fun putStringSet(key: String, value: Set<String>?) = apply { editor.putStringSet(key, value) }
        override fun remove(key: String) = apply { editor.remove(key) }
        override fun apply() = editor.apply()
    }
}

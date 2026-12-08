package com.logan.shieldmedia.plex

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import okhttp3.OkHttpClient

// The only copy of this store: DataStore allows one per file in a process.
private val Context.plexStore: DataStore<Preferences> by preferencesDataStore(name = "plex")

/**
 * The TV app's [PlexSession] (the Plex code itself is shared with the Windows app): the sign-in
 * is kept in the app's "plex" store, and the TV shows up in Plex under its model name.
 */
fun PlexSession(context: Context, okHttp: OkHttpClient): PlexSession = PlexSession(
    store = context.applicationContext.plexStore,
    okHttp = okHttp,
    device = PlexDevice(
        platform = "Android",
        platformVersion = Build.VERSION.RELEASE,
        device = Build.MODEL,
        deviceName = Build.MODEL,
        model = Build.MODEL,
        clientVersion = "0.1.0",
        possessive = "the Shield's",
    ),
    logWarning = { tag, message, error -> android.util.Log.w(tag, message, error) },
)

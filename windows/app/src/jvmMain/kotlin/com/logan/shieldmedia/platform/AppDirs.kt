package com.logan.shieldmedia.platform

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Where the app keeps its settings, sign-ins, TV guide and caches: %APPDATA%\Shield Media. The
 * folder keeps the app's old name, so everything carries over from before it was Plex Reforged.
 */
object AppDirs {
    val data: File by lazy {
        val base = System.getenv("APPDATA")?.let(::File) ?: File(System.getProperty("user.home"), ".shieldmedia")
        File(base, "Shield Media").apply { mkdirs() }
    }

    val cache: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.let(::File) ?: data
        File(base, "Shield Media/cache").apply { mkdirs() }
    }

    private val stores = HashMap<String, DataStore<Preferences>>()

    /** A preferences file in [data]; one DataStore per name for the whole app. */
    @Synchronized
    fun preferences(name: String): DataStore<Preferences> = stores.getOrPut(name) {
        PreferenceDataStoreFactory.createWithPath(produceFile = { File(data, "$name.preferences_pb").toOkioPath() })
    }
}

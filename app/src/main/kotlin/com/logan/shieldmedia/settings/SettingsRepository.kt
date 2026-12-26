package com.logan.shieldmedia.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class PlayerSettings(
    val autoFrameRate: Boolean = true,
    val audioPassthrough: Boolean = false,
    val showStatsOverlay: Boolean = false,
    val liveBuffer: LiveBuffer = LiveBuffer.Balanced,
    val uiSize: UiSize = UiSize.Standard,
    /** Audio track to start on when a file has several (e.g. English over an Italian default). */
    val audioLanguage: AudioLanguage = AudioLanguage.English,
    /** Home's movie rows keep to major releases; the Movies section still shows everything. */
    val homeMajorTitles: Boolean = false,
    /** Live TV: covers the commercials during football games. */
    val hideFootballAds: Boolean = false,
)

/** [codes]: ISO 639-1 and 639-2 forms, as files and Plex tag them. Empty: the file's own default. */
enum class AudioLanguage(val label: String, val codes: List<String>) {
    English("English", listOf("en", "eng")),
    Original("The file's default", emptyList()),
    Spanish("Spanish", listOf("es", "spa")),
    French("French", listOf("fr", "fra", "fre")),
    Italian("Italian", listOf("it", "ita")),
    German("German", listOf("de", "deu", "ger")),
    Japanese("Japanese", listOf("ja", "jpn")),
    Portuguese("Portuguese", listOf("pt", "por")),
}

/** Overall interface size. Everything (text, cards, menus) scales together. */
enum class UiSize(val label: String, val scale: Float) {
    Compact("Compact", 0.75f),
    Standard("Standard", 0.85f),
    Large("Large", 1.0f),
}

enum class LiveBuffer(val label: String, val millis: Int, val detail: String) {
    Fast("Fast", 1_000, "Quickest channel changes; may stutter on weaker streams"),
    Balanced("Balanced", 3_000, "Good for most providers"),
    Stable("Stable", 6_000, "Slower channel changes; rides out unreliable streams"),
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val AutoFrameRate = booleanPreferencesKey("auto_frame_rate")
        val AudioPassthrough = booleanPreferencesKey("audio_passthrough")
        val StatsOverlay = booleanPreferencesKey("stats_overlay")
        val LiveBufferKey = intPreferencesKey("live_buffer")
        val UiSizeKey = intPreferencesKey("ui_size")
        val AudioLanguageKey = intPreferencesKey("audio_language")
        val HomeMajorTitles = booleanPreferencesKey("home_major_titles")
        val HideFootballAds = booleanPreferencesKey("hide_football_ads")
    }

    val playerSettings: Flow<PlayerSettings> = context.dataStore.data.map { p ->
        PlayerSettings(
            autoFrameRate = p[Keys.AutoFrameRate] ?: true,
            audioPassthrough = p[Keys.AudioPassthrough] ?: false,
            showStatsOverlay = p[Keys.StatsOverlay] ?: false,
            liveBuffer = LiveBuffer.entries.getOrNull(p[Keys.LiveBufferKey] ?: -1) ?: LiveBuffer.Balanced,
            uiSize = UiSize.entries.getOrNull(p[Keys.UiSizeKey] ?: -1) ?: UiSize.Standard,
            audioLanguage = AudioLanguage.entries.getOrNull(p[Keys.AudioLanguageKey] ?: -1) ?: AudioLanguage.English,
            homeMajorTitles = p[Keys.HomeMajorTitles] ?: false,
            hideFootballAds = p[Keys.HideFootballAds] ?: false,
        )
    }

    suspend fun setAutoFrameRate(value: Boolean) {
        context.dataStore.edit { it[Keys.AutoFrameRate] = value }
    }

    suspend fun setAudioPassthrough(value: Boolean) {
        context.dataStore.edit { it[Keys.AudioPassthrough] = value }
    }

    suspend fun setUiSize(value: UiSize) {
        context.dataStore.edit { it[Keys.UiSizeKey] = value.ordinal }
    }

    suspend fun setLiveBuffer(value: LiveBuffer) {
        context.dataStore.edit { it[Keys.LiveBufferKey] = value.ordinal }
    }


    suspend fun setHideFootballAds(value: Boolean) {
        context.dataStore.edit { it[Keys.HideFootballAds] = value }
    }

    suspend fun setHomeMajorTitles(value: Boolean) {
        context.dataStore.edit { it[Keys.HomeMajorTitles] = value }
    }

    suspend fun setAudioLanguage(value: AudioLanguage) {
        context.dataStore.edit { it[Keys.AudioLanguageKey] = value.ordinal }
    }

    suspend fun setShowStatsOverlay(value: Boolean) {
        context.dataStore.edit { it[Keys.StatsOverlay] = value }
    }
}

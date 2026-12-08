package com.logan.shieldmedia.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.logan.shieldmedia.platform.AppDirs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class PlayerSettings(
    /** Sends Dolby/DTS audio to a receiver untouched instead of decoding it on the PC. */
    val audioPassthrough: Boolean = false,
    val showStatsOverlay: Boolean = false,
    /** Upscales videos smaller than the screen with NVIDIA RTX Video Super Resolution. */
    val rtxUpscaling: Boolean = true,
    /** Audio track to start on when a file has several (e.g. English over an Italian default). */
    val audioLanguage: AudioLanguage = AudioLanguage.English,
    val liveBuffer: LiveBuffer = LiveBuffer.Balanced,
    val uiSize: UiSize = UiSize.Standard,
    /** Home's movie rows keep to major releases; the Movies section still shows everything. */
    val homeMajorTitles: Boolean = false,
    /** Live TV: covers commercial breaks it recognises by their sound. */
    val hideCommercials: Boolean = false, // beta: off until it has been tried more
)

/** Overall interface size, on top of Windows' own display scaling. */
enum class UiSize(val label: String, val scale: Float) {
    Compact("Compact", 0.85f),
    Standard("Standard", 1.0f),
    Large("Large", 1.15f),
}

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

enum class LiveBuffer(val label: String, val millis: Int, val detail: String) {
    Fast("Fast", 1_000, "Quickest channel changes; may stutter on weaker streams"),
    Balanced("Balanced", 3_000, "Good for most providers"),
    Stable("Stable", 6_000, "Slower channel changes; rides out unreliable streams"),
}

class SettingsRepository {
    private val store = AppDirs.preferences("settings")

    private object Keys {
        val AudioPassthrough = booleanPreferencesKey("audio_passthrough")
        val StatsOverlay = booleanPreferencesKey("stats_overlay")
        val RtxUpscaling = booleanPreferencesKey("rtx_upscaling")
        val AudioLanguageKey = intPreferencesKey("audio_language")
        val LiveBufferKey = intPreferencesKey("live_buffer")
        val UiSizeKey = intPreferencesKey("ui_size")
        val HomeMajorTitles = booleanPreferencesKey("home_major_titles")
        val HideCommercials = booleanPreferencesKey("hide_commercials")
    }

    val playerSettings: Flow<PlayerSettings> = store.data.map { p ->
        PlayerSettings(
            audioPassthrough = p[Keys.AudioPassthrough] ?: false,
            showStatsOverlay = p[Keys.StatsOverlay] ?: false,
            rtxUpscaling = p[Keys.RtxUpscaling] ?: true,
            audioLanguage = AudioLanguage.entries.getOrNull(p[Keys.AudioLanguageKey] ?: -1) ?: AudioLanguage.English,
            liveBuffer = LiveBuffer.entries.getOrNull(p[Keys.LiveBufferKey] ?: -1) ?: LiveBuffer.Balanced,
            uiSize = UiSize.entries.getOrNull(p[Keys.UiSizeKey] ?: -1) ?: UiSize.Standard,
            homeMajorTitles = p[Keys.HomeMajorTitles] ?: false,
            hideCommercials = p[Keys.HideCommercials] ?: false,
        )
    }

    suspend fun setAudioPassthrough(value: Boolean) {
        store.edit { it[Keys.AudioPassthrough] = value }
    }

    suspend fun setUiSize(value: UiSize) {
        store.edit { it[Keys.UiSizeKey] = value.ordinal }
    }

    suspend fun setLiveBuffer(value: LiveBuffer) {
        store.edit { it[Keys.LiveBufferKey] = value.ordinal }
    }

    suspend fun setShowStatsOverlay(value: Boolean) {
        store.edit { it[Keys.StatsOverlay] = value }
    }

    suspend fun setHomeMajorTitles(value: Boolean) {
        store.edit { it[Keys.HomeMajorTitles] = value }
    }

    suspend fun setAudioLanguage(value: AudioLanguage) {
        store.edit { it[Keys.AudioLanguageKey] = value.ordinal }
    }

    suspend fun setHideCommercials(value: Boolean) {
        store.edit { it[Keys.HideCommercials] = value }
    }

    suspend fun setRtxUpscaling(value: Boolean) {
        store.edit { it[Keys.RtxUpscaling] = value }
    }
}

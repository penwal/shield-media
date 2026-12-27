package com.logan.shieldmedia.iptv

/**
 * Where live TV keeps sources, channels, favorites and the guide. Each app has its own
 * database (Android's SQLite on the TV, sqlite-jdbc on Windows) behind this, both with the same
 * tables, so everything above it is shared.
 */
interface IptvStore {
    fun playlists(): List<Playlist>
    fun insertPlaylist(p: Playlist): Long
    fun deletePlaylist(id: Long)
    fun setPassword(id: Long, password: String)
    fun markSynced(id: Long, epg: Boolean)

    fun replaceChannels(playlistId: Long, channels: List<ParsedChannel>)
    fun channels(playlistId: Long, filter: ChannelFilter): List<Channel>

    /** Channels whose name contains [query] (names that start with it first), or whose number is it. */
    fun searchChannels(playlistId: Long, query: String, limit: Int): List<Channel>

    /**
     * Programmes ending after [from] whose title contains [query], then those whose description
     * does, soonest first. Each comes with the channel that carries it (the first in playlist
     * order, when several channels share one guide).
     */
    fun searchPrograms(playlistId: Long, query: String, from: Long, limit: Int): List<Pair<Channel, Program>>

    /** Groups in playlist order (the order of each group's first channel). */
    fun groups(playlistId: Long): List<String>
    fun epgIds(playlistId: Long): Set<String>

    /** Channels without a tvg-id, by [normalizedName], so the guide can match them on display name. */
    fun unmatchedNames(playlistId: Long): Map<String, Long>
    fun assignEpgIds(ids: Map<Long, String>)
    fun setFavorite(playlistId: Long, key: String, favorite: Boolean)

    /** Opens a bulk guide import; [ProgramWriter.finish] swaps the new guide in at once. */
    fun programWriter(playlistId: Long): ProgramWriter
    fun programs(playlistId: Long, epgIds: Collection<String>, from: Long, to: Long): Map<String, List<Program>>
}

/** Writes a whole guide in one transaction: [finish] keeps it, [abort] leaves the old one. */
interface ProgramWriter {
    val count: Int
    fun add(epgId: String, start: Long, stop: Long, title: String, description: String?)
    fun finish()
    fun abort()
}

/**
 * Small saved settings, shaped like Android's SharedPreferences (which the TV app uses; Windows
 * keeps a properties file).
 */
interface KeyValuePrefs {
    val all: Map<String, *>
    fun getString(key: String, default: String?): String?
    fun getLong(key: String, default: Long): Long
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getStringSet(key: String, default: Set<String>?): Set<String>?
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putLong(key: String, value: Long): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putStringSet(key: String, value: Set<String>?): Editor
        fun remove(key: String): Editor
        fun apply()
    }
}

/** A channel name reduced for matching against guide names ("ESPN HD" and "espn" match). */
fun String.normalizedName(): String =
    lowercase().replace(Regex("""\b(hd|fhd|uhd|4k|sd)\b"""), "").replace(Regex("[^a-z0-9]"), "")

/** LIKE patterns for user text (with ESCAPE '!'): %, _ and ! match themselves. */
fun String.likeContains(): String = "%${likeEscaped()}%"
fun String.likeStartsWith(): String = "${likeEscaped()}%"
private fun String.likeEscaped() = replace("!", "!!").replace("%", "!%").replace("_", "!_")

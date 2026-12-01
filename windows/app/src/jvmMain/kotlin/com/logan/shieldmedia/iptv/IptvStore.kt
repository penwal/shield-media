package com.logan.shieldmedia.iptv

import com.logan.shieldmedia.platform.AppDirs
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types

/**
 * Plain SQLite (JDBC): the EPG import is a bulk insert of up to millions of rows, which is
 * fastest with one prepared statement inside a transaction. Two connections in WAL mode: a long
 * guide import on the writer never blocks the guide being read.
 */
internal class IptvStore(file: File = File(AppDirs.data, "iptv.db")) {

    private val url = "jdbc:sqlite:${file.absolutePath}"
    private val writer: Connection = DriverManager.getConnection(url).apply {
        createStatement().use { s ->
            s.execute("PRAGMA journal_mode=WAL")
            s.execute("PRAGMA synchronous=NORMAL")
        }
        busyTimeout()
        createSchema(this)
    }
    private val reader: Connection = DriverManager.getConnection(url).apply { busyTimeout() }

    private fun Connection.busyTimeout() = createStatement().use { it.execute("PRAGMA busy_timeout=60000") }

    private fun createSchema(db: Connection) = db.createStatement().use { s ->
        s.execute(
            """CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, type TEXT NOT NULL, url TEXT NOT NULL,
                username TEXT, password TEXT, epg_url TEXT, user_agent TEXT,
                last_sync INTEGER NOT NULL DEFAULT 0, last_epg_sync INTEGER NOT NULL DEFAULT 0)""",
        )
        s.execute(
            """CREATE TABLE IF NOT EXISTS channels (
                id INTEGER PRIMARY KEY AUTOINCREMENT, playlist_id INTEGER NOT NULL, channel_key TEXT NOT NULL,
                number INTEGER NOT NULL, name TEXT NOT NULL, logo TEXT, group_name TEXT NOT NULL,
                stream_url TEXT NOT NULL, epg_id TEXT, catchup_days INTEGER NOT NULL DEFAULT 0,
                sort_index INTEGER NOT NULL)""",
        )
        s.execute("CREATE INDEX IF NOT EXISTS channels_order ON channels(playlist_id, sort_index)")
        s.execute("CREATE INDEX IF NOT EXISTS channels_group ON channels(playlist_id, group_name, sort_index)")
        s.execute("CREATE INDEX IF NOT EXISTS channels_epg ON channels(playlist_id, epg_id)")
        s.execute(
            """CREATE TABLE IF NOT EXISTS favorites (playlist_id INTEGER NOT NULL, channel_key TEXT NOT NULL,
                PRIMARY KEY (playlist_id, channel_key))""",
        )
        s.execute(
            """CREATE TABLE IF NOT EXISTS programs (playlist_id INTEGER NOT NULL, epg_id TEXT NOT NULL, start INTEGER NOT NULL,
                stop INTEGER NOT NULL, title TEXT NOT NULL, description TEXT)""",
        )
        s.execute("CREATE INDEX IF NOT EXISTS programs_lookup ON programs(playlist_id, epg_id, start)")
    }

    private fun <T> read(sql: String, vararg args: Any?, mapRow: (ResultSet) -> T): List<T> = synchronized(reader) {
        reader.prepareStatement(sql).use { st ->
            st.bind(args)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(mapRow(rs)) } }
        }
    }

    private fun <T> write(block: Connection.() -> T): T = synchronized(writer) { writer.block() }

    private fun <T> transaction(block: Connection.() -> T): T = write {
        autoCommit = false
        try {
            block().also { commit() }
        } catch (e: Throwable) {
            rollback()
            throw e
        } finally {
            autoCommit = true
        }
    }

    private fun Connection.exec(sql: String, vararg args: Any?): Int =
        prepareStatement(sql).use { it.bind(args); it.executeUpdate() }

    // ---- playlists ----

    fun playlists(): List<Playlist> = read(
        """SELECT p.*, (SELECT COUNT(*) FROM channels c WHERE c.playlist_id = p.id) AS channel_count
           FROM playlists p ORDER BY p.id""",
    ) { c ->
        Playlist(
            id = c.getLong("id"),
            name = c.getString("name"),
            type = PlaylistType.valueOf(c.getString("type")),
            url = c.getString("url"),
            username = c.getString("username"),
            password = c.getString("password"),
            epgUrl = c.getString("epg_url"),
            userAgent = c.getString("user_agent"),
            lastSync = c.getLong("last_sync"),
            lastEpgSync = c.getLong("last_epg_sync"),
            channelCount = c.getInt("channel_count"),
        )
    }

    fun insertPlaylist(p: Playlist): Long = write {
        prepareStatement(
            "INSERT INTO playlists (name, type, url, username, password, epg_url, user_agent) VALUES (?,?,?,?,?,?,?)",
        ).use { st ->
            st.bind(arrayOf<Any?>(p.name, p.type.name, p.url, p.username, p.password, p.epgUrl, p.userAgent))
            st.executeUpdate()
        }
        createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); it.getLong(1) } }
    }

    fun deletePlaylist(id: Long) = transaction {
        exec("DELETE FROM programs WHERE playlist_id = ?", id)
        exec("DELETE FROM channels WHERE playlist_id = ?", id)
        exec("DELETE FROM favorites WHERE playlist_id = ?", id)
        exec("DELETE FROM playlists WHERE id = ?", id)
    }

    fun markSynced(id: Long, epg: Boolean) = write {
        exec("UPDATE playlists SET ${if (epg) "last_epg_sync" else "last_sync"} = ? WHERE id = ?", System.currentTimeMillis(), id)
    }

    // ---- channels ----

    fun replaceChannels(playlistId: Long, channels: List<ParsedChannel>) = transaction {
        exec("DELETE FROM channels WHERE playlist_id = ?", playlistId)
        prepareStatement(
            """INSERT INTO channels (playlist_id, channel_key, number, name, logo, group_name, stream_url,
               epg_id, catchup_days, sort_index) VALUES (?,?,?,?,?,?,?,?,?,?)""",
        ).use { st ->
            channels.forEachIndexed { i, ch ->
                st.bind(arrayOf<Any?>(playlistId, ch.key, (ch.number ?: (i + 1)).toLong(), ch.name, ch.logo, ch.group, ch.url, ch.epgId, ch.catchupDays.toLong(), i.toLong()))
                st.addBatch()
                if (i % 2000 == 1999) st.executeBatch()
            }
            st.executeBatch()
        }
    }

    fun channels(playlistId: Long, filter: ChannelFilter): List<Channel> {
        val (where, args) = when (filter) {
            ChannelFilter.All -> "c.playlist_id = ?" to arrayOf<Any?>(playlistId)
            ChannelFilter.Favorites -> "c.playlist_id = ? AND f.channel_key IS NOT NULL" to arrayOf<Any?>(playlistId)
            is ChannelFilter.Group -> "c.playlist_id = ? AND c.group_name = ?" to arrayOf<Any?>(playlistId, filter.name)
        }
        return read(
            """SELECT c.*, f.channel_key IS NOT NULL AS fav FROM channels c
               LEFT JOIN favorites f ON f.playlist_id = c.playlist_id AND f.channel_key = c.channel_key
               WHERE $where ORDER BY c.sort_index""",
            *args,
        ) { it.toChannel() }
    }

    /** Channels whose name contains [query] (names that start with it first), or whose number is it. */
    fun searchChannels(playlistId: Long, query: String, limit: Int): List<Channel> = read(
        """SELECT c.*, f.channel_key IS NOT NULL AS fav FROM channels c
           LEFT JOIN favorites f ON f.playlist_id = c.playlist_id AND f.channel_key = c.channel_key
           WHERE c.playlist_id = ? AND (c.name LIKE ? ESCAPE '!' OR c.number = ?)
           ORDER BY c.number = ? DESC, c.name LIKE ? ESCAPE '!' DESC, c.sort_index
           LIMIT ?""",
        playlistId, query.containsPattern(), query.toLongOrNull() ?: -1L, query.toLongOrNull() ?: -1L, query.startsWithPattern(), limit,
    ) { it.toChannel() }

    /**
     * Programmes ending after [from] whose title contains [query], then those whose description
     * does, soonest first. Each comes with the channel that carries it (the first in playlist
     * order, when several channels share one guide).
     */
    fun searchPrograms(playlistId: Long, query: String, from: Long, limit: Int): List<Pair<Channel, Program>> {
        val pattern = query.containsPattern()
        return read(
            """SELECT c.*, f.channel_key IS NOT NULL AS fav, p.epg_id AS p_epg, p.start, p.stop, p.title, p.description
               FROM programs p
               JOIN channels c ON c.playlist_id = p.playlist_id AND c.epg_id = p.epg_id
               LEFT JOIN favorites f ON f.playlist_id = c.playlist_id AND f.channel_key = c.channel_key
               WHERE p.playlist_id = ? AND p.stop > ? AND (p.title LIKE ? ESCAPE '!' OR p.description LIKE ? ESCAPE '!')
               ORDER BY p.title LIKE ? ESCAPE '!' DESC, p.start, c.sort_index
               LIMIT ?""",
            playlistId, from, pattern, pattern, pattern, limit * 3,
        ) { c ->
            c.toChannel() to Program(c.getString("p_epg"), c.getLong("start"), c.getLong("stop"), c.getString("title"), c.getString("description"))
        }.distinctBy { (_, p) -> p.epgId to p.start }.take(limit)
    }

    private fun ResultSet.toChannel() = Channel(
        id = getLong("id"),
        playlistId = getLong("playlist_id"),
        key = getString("channel_key"),
        number = getInt("number"),
        name = getString("name"),
        logo = getString("logo"),
        group = getString("group_name"),
        streamUrl = getString("stream_url"),
        epgId = getString("epg_id"),
        catchupDays = getInt("catchup_days"),
        favorite = getInt("fav") == 1,
    )

    /** Groups in playlist order (the order of each group's first channel). */
    fun groups(playlistId: Long): List<String> = read(
        "SELECT group_name FROM channels WHERE playlist_id = ? GROUP BY group_name ORDER BY MIN(sort_index)",
        playlistId,
    ) { it.getString(1) }

    fun epgIds(playlistId: Long): Set<String> = read(
        "SELECT DISTINCT epg_id FROM channels WHERE playlist_id = ? AND epg_id IS NOT NULL",
        playlistId,
    ) { it.getString(1) }.toSet()

    /** Channels without a tvg-id, by lower-cased name, so the guide can match them on display name. */
    fun unmatchedNames(playlistId: Long): Map<String, Long> = read(
        "SELECT id, name FROM channels WHERE playlist_id = ? AND (epg_id IS NULL OR epg_id = '')",
        playlistId,
    ) { it.getString(2).normalizedName() to it.getLong(1) }.toMap()

    fun assignEpgIds(ids: Map<Long, String>) = transaction {
        prepareStatement("UPDATE channels SET epg_id = ? WHERE id = ?").use { st ->
            ids.forEach { (channelId, epgId) ->
                st.setString(1, epgId)
                st.setLong(2, channelId)
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    fun setFavorite(playlistId: Long, key: String, favorite: Boolean) = write {
        if (favorite) {
            exec("INSERT OR IGNORE INTO favorites (playlist_id, channel_key) VALUES (?,?)", playlistId, key)
        } else {
            exec("DELETE FROM favorites WHERE playlist_id = ? AND channel_key = ?", playlistId, key)
        }
    }

    // ---- programs ----

    /**
     * Opens a bulk import on its own connection; [ProgramWriter.finish] swaps the new guide in
     * atomically. Other writes wait (busy timeout) while it runs, as they would on one connection.
     */
    fun programWriter(playlistId: Long): ProgramWriter =
        ProgramWriter(DriverManager.getConnection(url).apply { busyTimeout() }, playlistId)

    fun programs(playlistId: Long, epgIds: Collection<String>, from: Long, to: Long): Map<String, List<Program>> {
        if (epgIds.isEmpty()) return emptyMap()
        val result = HashMap<String, MutableList<Program>>()
        // Chunked to stay under SQLite's bound-parameter limit.
        epgIds.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            read(
                """SELECT epg_id, start, stop, title, description FROM programs
                   WHERE playlist_id = ? AND epg_id IN ($placeholders) AND stop > ? AND start < ?
                   ORDER BY start""",
                playlistId, *chunk.toTypedArray(), from, to,
            ) { c -> Program(c.getString(1), c.getLong(2), c.getLong(3), c.getString(4), c.getString(5)) }
                .forEach { p -> result.getOrPut(p.epgId) { mutableListOf() }.add(p) }
        }
        return result
    }
}

/** Writes a whole guide in one transaction on its own connection, closed by [finish] or [abort]. */
internal class ProgramWriter(private val db: Connection, private val playlistId: Long) {
    private val stmt: PreparedStatement
    var count = 0
        private set

    init {
        db.autoCommit = false
        db.prepareStatement("DELETE FROM programs WHERE playlist_id = ?").use { it.setLong(1, playlistId); it.executeUpdate() }
        stmt = db.prepareStatement("INSERT INTO programs VALUES (?,?,?,?,?,?)")
    }

    fun add(epgId: String, start: Long, stop: Long, title: String, description: String?) {
        stmt.bind(arrayOf<Any?>(playlistId, epgId, start, stop, title, description))
        stmt.addBatch()
        count++
        if (count % 5000 == 0) stmt.executeBatch()
    }

    fun finish() {
        try {
            stmt.executeBatch()
            db.commit()
        } finally {
            close()
        }
    }

    fun abort() {
        runCatching { db.rollback() }
        close()
    }

    private fun close() {
        runCatching { stmt.close() }
        runCatching { db.close() }
    }
}

private fun PreparedStatement.bind(args: Array<out Any?>) {
    args.forEachIndexed { i, v ->
        val idx = i + 1
        when (v) {
            null -> setNull(idx, Types.NULL)
            is Long -> setLong(idx, v)
            is Int -> setLong(idx, v.toLong())
            is String -> setString(idx, v)
            else -> setString(idx, v.toString())
        }
    }
}

/** LIKE patterns for user text (with ESCAPE '!'): %, _ and ! match themselves. */
private fun String.likeEscaped() = replace("!", "!!").replace("%", "!%").replace("_", "!_")
private fun String.containsPattern() = "%${likeEscaped()}%"
private fun String.startsWithPattern() = "${likeEscaped()}%"

internal fun String.normalizedName(): String =
    lowercase().replace(Regex("""\b(hd|fhd|uhd|4k|sd)\b"""), "").replace(Regex("[^a-z0-9]"), "")

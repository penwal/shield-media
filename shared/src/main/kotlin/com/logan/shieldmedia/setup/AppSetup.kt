package com.logan.shieldmedia.setup

import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.PlaylistType
import com.logan.shieldmedia.iptv.Playlist
import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.plex.PlexState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.security.MessageDigest

/**
 * Sets the app up from Plex: a library named "App Configurations" on the server, whose video has the
 * live TV login and TMDB key in its description. Checked each time the app connects to a server, so
 * a change there reaches every device. What someone set or removed on this device stays that way
 * until the details in Plex change or they sign in again.
 */
class AppSetup(
    private val session: PlexSession,
    private val library: PlexLibrary,
    private val iptv: IptvRepository,
    private val log: (String) -> Unit = {},
    private val tmdbKeyWorks: suspend (String) -> Boolean = library::checkTmdbKey,
) {
    /** Runs for as long as the app does. */
    suspend fun run(): Nothing = session.state.collect { state ->
        if (state !is PlexState.Ready) return@collect
        for (wait in listOf(0L, 15_000L, 60_000L)) {
            delay(wait)
            if (session.state.value != state) break
            try {
                if (apply(state.server)) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The kind of error only: messages can hold addresses.
                log("Couldn't read the setup from Plex: ${e.javaClass.simpleName}")
            }
        }
    }

    /** False if something didn't work and is worth another try. */
    suspend fun apply(server: ActiveServer): Boolean {
        val texts = library.setupTexts(server) ?: return true
        val found = texts.map(SetupText::parse)
        val sources = found.flatMap { it.sources }.distinctBy { it.identity() }
        val key = found.firstNotNullOfOrNull { it.tmdbKey }
        log("Setup library: ${texts.size} video(s) with a description, ${sources.size} live TV source(s), TMDB key ${if (key != null) "found" else "not found"}")
        var done = true
        if (key != null) done = applyKey(key)
        for (source in sources) done = applySource(source) && done
        return done
    }

    private suspend fun applyKey(key: String): Boolean {
        val mark = mark("tmdb", key)
        val current = session.tmdbKey()
        if (current == key || mark in session.setupDone()) return true
        if (!tmdbKeyWorks(key)) return false.also { log("TMDB didn't accept the key from Plex") }
        // A key typed in here stays, unless it has stopped working.
        if (current == null || !tmdbKeyWorks(current)) session.setTmdbKey(key)
        session.addSetupDone(mark)
        return true
    }

    private suspend fun applySource(source: Playlist): Boolean {
        val mark = mark(source.type.name, source.identity(), source.password.orEmpty())
        if (mark in session.setupDone()) return true
        iptv.load()
        val same = iptv.playlists.value.firstOrNull { it.identity() == source.identity() }
        val result = when {
            same == null -> {
                val before = iptv.activePlaylistId.value
                iptv.addPlaylist(source).onSuccess { if (iptv.playlists.value.any { p -> p.id == before }) iptv.setActive(before) }
            }
            same.password != source.password -> iptv.changePassword(same, source.password.orEmpty())
            else -> Result.success(Unit)
        }
        result.onFailure { log("Live TV source from Plex didn't work: ${it.javaClass.simpleName}") }
        if (result.isSuccess) session.addSetupDone(mark)
        return result.isSuccess
    }

    private fun Playlist.identity() = "$type|${url.trimEnd('/').lowercase()}|${if (type == PlaylistType.XTREAM) username.orEmpty() else ""}"

    /** Remembers a detail without keeping a second copy of it. */
    private fun mark(vararg parts: String) =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
}

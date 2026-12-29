package com.logan.shieldmedia.setup

import com.logan.shieldmedia.iptv.IptvException
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Playlist
import com.logan.shieldmedia.iptv.PlaylistType
import com.logan.shieldmedia.iptv.SyncState
import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.plex.PlexState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/** What came from the setup library, for Settings. */
sealed interface SetupStatus {
    data object Checking : SetupStatus
    data object NoLibrary : SetupStatus
    data object Unreadable : SetupStatus
    data class Found(val sources: List<SetupSource>, val tmdb: SetupKey?) : SetupStatus
}

/** A live TV source from Plex. [problem]: why it isn't working; [notUpdated]: the old password is still in use. */
data class SetupSource(val source: Playlist, val removed: Boolean = false, val problem: String? = null, val notUpdated: Boolean = false)

enum class SetupKey(val label: String, val detail: String) {
    Checking("Checking…", "Asking TMDB about the key"),
    InUse("Working", "Used for release dates and pictures"),
    OwnKept("Not used", "The key typed in on this device is used instead"),
    Removed("Removed", "Removed on this device. Check again to add it back"),
    NotWorking("Not working", "TMDB didn't accept the key, or this internet connection is blocking it"),
}

/** One line of Settings: a name, what to say under it, and how it's going. */
data class SetupLine(val title: String, val detail: String, val value: String)

/** How [this] is doing right now, in words. Never includes the password. */
fun SetupSource.line(playlists: List<Playlist>, sync: SyncState): SetupLine {
    val now = playlists.firstOrNull { it.identity() == source.identity() }
    val login = listOfNotNull(source.url.substringAfter("://").substringBefore('/').substringAfter('@'), source.username?.takeIf { it.isNotBlank() }).joinToString("  ·  ")
    val (value, more) = when {
        now == null && removed -> "Removed" to "Removed on this device. Check again to add it back"
        now == null -> "Adding…" to null
        now.channelCount > 0 && notUpdated -> "Not updated" to "The new password didn't work: ${problem ?: "try again later"}"
        now.channelCount > 0 -> "Working" to "%,d channels".format(now.channelCount)
        sync is SyncState.Running && sync.playlist == now.name -> "Loading…" to null
        problem != null -> "Not loading" to problem
        else -> "Loading…" to null
    }
    return SetupLine(if (source.name == "Live TV") source.name else "Live TV: ${source.name}", listOfNotNull(login, more).joinToString("\n"), value)
}

private fun Playlist.identity() = "$type|${url.trimEnd('/').lowercase()}|${if (type == PlaylistType.XTREAM) username.orEmpty() else ""}"

/**
 * Sets the app up from Plex: a library named "App Configurations" on the server, whose video has the
 * live TV login and TMDB key in its description. Checked each time the app connects to a server, so
 * a change there reaches every device. Details are kept even while the service can't be reached (some
 * networks block live TV), and tried again. What someone set or removed on this device stays that way
 * until the details in Plex change, they check again in Settings, or they sign in again.
 */
class AppSetup(
    private val session: PlexSession,
    private val library: PlexLibrary,
    private val iptv: IptvRepository,
    private val log: (String) -> Unit = {},
    private val tmdbKeyWorks: suspend (String) -> Boolean = library::checkTmdbKey,
) {
    private val _status = MutableStateFlow<SetupStatus>(SetupStatus.Checking)
    val status: StateFlow<SetupStatus> = _status.asStateFlow()
    private val lock = Mutex()

    /** How many times Settings asked to check again, and the last one dealt with. */
    private val asked = MutableStateFlow(0)
    private var answered = 0

    /** Runs for as long as the app does. */
    suspend fun run() = combine(session.state, asked) { state, n -> state to n }.collectLatest { (state, n) ->
        if (state !is PlexState.Ready) return@collectLatest
        if (n != answered) {
            session.clearSetupDone()
            answered = n
        }
        _status.value = SetupStatus.Checking
        for (wait in listOf(0L, 15_000L, 60_000L)) {
            delay(wait)
            if (attempt(state.server)) break
        }
    }

    /** From Settings: reads the library again, and brings back anything removed on this device. */
    fun checkAgain() {
        asked.value++
    }

    private suspend fun attempt(server: ActiveServer): Boolean = try {
        apply(server)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The kind of error only: messages can hold addresses.
        log("Couldn't read the setup from Plex: ${e.javaClass.simpleName}")
        if (_status.value !is SetupStatus.Found) _status.value = SetupStatus.Unreadable
        false
    }

    /** False if something didn't work and is worth another try. */
    suspend fun apply(server: ActiveServer): Boolean = lock.withLock {
        val texts = library.setupTexts(server)
        if (texts == null) {
            log("No setup library on this server")
            _status.value = SetupStatus.NoLibrary
            return@withLock true
        }
        val found = texts.map(SetupText::parse)
        val sources = found.flatMap { it.sources }.distinctBy { it.identity() }.map { SetupSource(it) }.toMutableList()
        val key = found.firstNotNullOfOrNull { it.tmdbKey }
        log("Setup library: ${texts.size} video(s) with a description, ${sources.size} live TV source(s), TMDB key ${if (key != null) "found" else "not found"}")
        var tmdb = key?.let { SetupKey.Checking }
        // Settings shows each one as it's dealt with. Anything known about a source stays up while it's retried.
        val earlier = (_status.value as? SetupStatus.Found)?.sources.orEmpty()
        sources.replaceAll { s -> earlier.firstOrNull { it.source == s.source } ?: s }
        fun show() { _status.value = SetupStatus.Found(sources.toList(), tmdb) }
        show()
        if (key != null) {
            tmdb = applyKey(key)
            show()
        }
        for (i in sources.indices) {
            sources[i] = applySource(sources[i].source)
            show()
        }
        tmdb != SetupKey.NotWorking && sources.all { it.problem == null }
    }

    private suspend fun applyKey(key: String): SetupKey {
        val mark = mark("tmdb", key)
        val current = session.tmdbKey()
        if (current != key && mark in session.setupDone()) return if (current == null) SetupKey.Removed else SetupKey.OwnKept
        val works = tmdbKeyWorks(key)
        // A key typed in here stays, unless it has stopped working.
        val own = current != null && current != key
        if (own && !works) return SetupKey.NotWorking
        val keepOwn = own && tmdbKeyWorks(current!!)
        if (!keepOwn) session.setTmdbKey(key)
        session.addSetupDone(mark)
        return if (keepOwn) SetupKey.OwnKept else if (works) SetupKey.InUse else SetupKey.NotWorking
    }

    private suspend fun applySource(source: Playlist): SetupSource {
        val mark = mark(source.type.name, source.identity(), source.password.orEmpty())
        val done = mark in session.setupDone()
        iptv.load()
        val same = iptv.playlists.value.firstOrNull { it.identity() == source.identity() }
        if (same == null && done) return SetupSource(source, removed = true)
        val changed = same != null && !done && same.password != source.password
        val result = when {
            same == null -> {
                val before = iptv.playlists.value.firstOrNull { it.id == iptv.activePlaylistId.value }
                val id = iptv.savePlaylist(source)
                session.addSetupDone(mark)
                // The source in use stays in use, unless it has no channels and this one does.
                iptv.sync(id, force = true).onSuccess { if (before?.channelCount == 0) iptv.setActive(id) }
            }
            changed -> iptv.changePassword(same!!, source.password.orEmpty())
            same.channelCount == 0 -> iptv.sync(same.id, force = false)
            else -> Result.success(Unit)
        }
        if (result.isSuccess) session.addSetupDone(mark)
        val problem = result.exceptionOrNull()?.let {
            log("Live TV source from Plex didn't work: ${it.javaClass.simpleName}")
            (it as? IptvException)?.message ?: "Couldn't load its channels"
        }
        return SetupSource(source, problem = problem, notUpdated = changed && problem != null)
    }

    /** Remembers a detail without keeping a second copy of it. */
    private fun mark(vararg parts: String) =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
}

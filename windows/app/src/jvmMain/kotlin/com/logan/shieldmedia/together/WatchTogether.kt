package com.logan.shieldmedia.together

import androidx.compose.runtime.staticCompositionLocalOf
import com.logan.shieldmedia.platform.Log
import com.logan.shieldmedia.player.PlayerSync
import com.logan.shieldmedia.player.SyncedPlayer
import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.plex.PlexState
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import party.openwatch.Candidate
import party.openwatch.Connection
import party.openwatch.Control
import party.openwatch.EndReason
import party.openwatch.MatchState
import party.openwatch.Media
import party.openwatch.MediaKind
import party.openwatch.Participant
import party.openwatch.PartyEvent
import party.openwatch.PartyException
import party.openwatch.PartyState
import party.openwatch.PlayerAdapter
import party.openwatch.PlayerState
import party.openwatch.Relays
import party.openwatch.Resolver
import party.openwatch.Series
import party.openwatch.WatchParty
import party.openwatch.checkMedia
import java.security.MessageDigest
import kotlin.math.abs

/** The app's watch-together rooms, for screens that show or start them. */
val LocalWatchTogether = staticCompositionLocalOf<WatchTogether?> { null }

/** A Plex friend (or Home member) who could be hosting a room. */
data class TogetherFriend(val uuid: String, val name: String, val thumb: String?)

/** Someone in the room, as the room screen lists them. */
data class TogetherPerson(val name: String, val isHost: Boolean, val isMe: Boolean, val activity: String)

sealed interface TogetherStatus {
    data object Off : TogetherStatus
    /** Opening a room ([joining] null: hosting one) or joining a friend's. */
    data class Connecting(val joining: String?) : TogetherStatus
    data class InRoom(
        val hosting: Boolean,
        val hostName: String,
        val people: List<TogetherPerson>,
        /** The title the room is watching, if the host has picked one. */
        val nowWatching: String?,
        /** This person's copy, when it's found: what to open. */
        val ratingKey: String?,
        /** Why this person can't watch along (their libraries don't have it...). */
        val problem: String?,
        /** Their copy is a different length: offered, waiting for a yes or no. */
        val mismatchSeconds: Long?,
        val reconnecting: Boolean,
    ) : TogetherStatus
    /** A room that ended, or couldn't be joined; [message] says why. */
    data class Ended(val message: String) : TogetherStatus
}

/**
 * Watch together, over Open Watch Party's relays. A host opens a room tied to their Plex account;
 * their Plex friends (with this app) join it by picking the host from their friends list. No codes:
 * each side works the room out from the host's account. The host's app turns away anyone who
 * isn't on the host's friends list or isn't using this app. The host picks what to watch; anyone
 * can pause, skip or rewind; each person streams their own copy at their own quality.
 */
class WatchTogether(
    private val session: PlexSession,
    private val library: PlexLibrary,
    appVersion: String,
) {
    // The party calls back on this scope, so it must be one thread: the UI thread.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val http = HttpClient(OkHttp) { install(WebSockets) }
    private val relays = Relays.public(http)
    private val client = "$APP_NAME/$appVersion"

    private var party: WatchParty<String>? = null
    private var partyJobs: List<Job> = emptyList()
    /** Names (lower case) of the host's friends and Home members: who may stay in the room. */
    private var allowedNames: Set<String> = emptySet()
    private var hostName: String = ""
    /** This person asked to leave, so the end isn't news to them. */
    private var leaving = false

    private val _status = MutableStateFlow<TogetherStatus>(TogetherStatus.Off)
    val status: StateFlow<TogetherStatus> = _status.asStateFlow()

    private val _guestChoice = MutableStateFlow<String?>(null)
    /** For guests: the room's title as their own Plex rating key, to open (and follow) it. */
    val guestChoice: StateFlow<String?> = _guestChoice.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val _label = MutableStateFlow<String?>(null)

    /** A Plex player is showing (guests are then moved by it, not navigated to it). */
    var playerOpen: Boolean = false

    val inRoom: Boolean get() = party != null

    /** Friends who could be hosting: Plex friends, plus the other people in this Plex Home. */
    suspend fun friends(): List<TogetherFriend> {
        val me = session.user()?.uuid
        val friends = session.friends().map { TogetherFriend(it.uuid, it.title ?: it.username ?: "Plex friend", it.thumb) }
        val home = session.homeUsers().map { TogetherFriend(it.uuid, it.title, it.thumb) }
        // Both sides work the room out from these ids, so they must be the same kind as the account's own.
        val sameFormat = me != null && friends.all { it.uuid.length == me.length && it.uuid.all(Char::isLetterOrDigit) }
        Log.i(TAG, "Plex friends: ${friends.size}, Home: ${home.size}, ids match the account format: $sameFormat")
        return (friends + home)
            .filter { it.uuid.isNotBlank() && it.uuid != me }
            .distinctBy { it.uuid }
            .sortedBy { it.name.lowercase() }
    }

    fun host() = start(null)

    fun join(friend: TogetherFriend) = start(friend)

    /** Hosts end the room for everyone; guests just leave it. */
    fun leave() {
        val p = party ?: return
        leaving = true
        runCatching { if (p.state.value.isHost) p.end() else p.leave() }.onFailure { finish(TogetherStatus.Off) }
        // The room confirms with an Ended event; don't hang on if it never comes.
        scope.launch {
            kotlinx.coroutines.delay(3_000)
            if (party === p) finish(TogetherStatus.Off)
        }
    }

    fun acceptMismatch() = runCatching { party?.acceptMismatch() }
    fun declineMismatch() = runCatching { party?.declineMismatch() }

    private fun start(friend: TogetherFriend?) {
        if (party != null) return
        leaving = false
        _status.value = TogetherStatus.Connecting(friend?.name)
        scope.launch {
            val me = session.user()
            val myUuid = me?.uuid
            if (me == null || myUuid.isNullOrBlank()) {
                _status.value = TogetherStatus.Ended("Sign in to Plex to watch together.")
                return@launch
            }
            val myName = cleanText(me.title?.takeIf(String::isNotBlank) ?: me.username ?: "Plex friend").take(32).ifBlank { "Plex friend" }
            hostName = friend?.name ?: myName
            val p = try {
                WatchParty(relays, client = client, name = myName, resolver = resolver, scope = scope)
            } catch (e: PartyException) {
                _status.value = TogetherStatus.Ended(messageFor(e.code, friend?.name))
                return@launch
            }
            party = p
            partyJobs = listOf(
                launch { p.state.collect { onState(p, it) } },
                launch { p.events.collect { onEvent(p, it) } },
            )
            if (friend == null) {
                // Only the host's friends may stay: their names, checked as people arrive.
                allowedNames = (session.friends().flatMap { listOfNotNull(it.title, it.username) } +
                    session.homeUsers().map { it.title })
                    .map { cleanText(it).take(32).lowercase() }.toSet()
            }
            try {
                val code = roomCodeFor(friend?.uuid ?: myUuid)
                Log.i(TAG, if (friend == null) "Hosting room $code" else "Joining ${friend.name}'s room $code")
                if (friend == null) {
                    p.join(code, create = true)
                    // Everyone can pause, skip and rewind, not just the host.
                    if (p.state.value.isHost) p.setControl(Control.EVERYONE)
                } else {
                    p.join(code)
                }
            } catch (e: PartyException) {
                Log.w(TAG, "Couldn't ${if (friend == null) "open" else "join"} the room: ${e.code}")
                finish(TogetherStatus.Ended(messageFor(e.code, friend?.name)))
            }
        }
    }

    private fun finish(status: TogetherStatus) {
        partyJobs.forEach { it.cancel() }
        partyJobs = emptyList()
        party?.close()
        party = null
        allowedNames = emptySet()
        _guestChoice.value = null
        _label.value = null
        _status.value = status
    }

    private fun onState(p: WatchParty<String>, s: PartyState<String>) {
        if (party !== p) return
        val room = s.room
        if (room == null || s.connection == Connection.CONNECTING || s.connection == Connection.IDLE) return
        val host = room.participants.firstOrNull { it.host }
        if (host != null) hostName = host.name
        val title = s.media?.let(::displayTitle)
        val problem = when {
            s.media == null || s.isHost -> null
            s.match?.state == MatchState.UNAVAILABLE -> "$title isn't in your Plex libraries, so you can't watch this one along."
            else -> null
        }
        _status.value = TogetherStatus.InRoom(
            hosting = s.isHost,
            hostName = hostName,
            people = room.participants.map { person(it, s) },
            nowWatching = title,
            ratingKey = s.choice?.ref,
            problem = problem,
            mismatchSeconds = s.mismatch?.deltaMs?.let { (it / 1000.0).let(Math::round) },
            reconnecting = s.connection == Connection.RECONNECTING,
        )
        _guestChoice.value = if (s.isHost) null else s.choice?.ref
        val others = room.participants.filter { it.peerId != s.peerId }.map { it.name }
        _label.value = when {
            others.isEmpty() -> "Watch together · waiting for friends"
            else -> "Watching with " + others.joinToString(", ")
        }
    }

    private fun onEvent(p: WatchParty<String>, e: PartyEvent) {
        if (party !== p) return
        when (e) {
            is PartyEvent.ParticipantJoined -> {
                val who = e.participant
                if (p.state.value.isHost && !allowed(who)) {
                    Log.i(TAG, "Turning away ${who.client}: not a friend on this app")
                    runCatching { p.kick(who.peerId) }
                } else {
                    _notices.tryEmit("${who.name} joined")
                }
            }
            is PartyEvent.ParticipantLeft -> _notices.tryEmit("${e.participant.name} left")
            is PartyEvent.Action -> if (e.byMe) {
                Log.i(TAG, "Room: I sent ${e.kind} (at ${e.room.positionMs / 1000}s)")
            } else {
                val name = e.by?.name ?: "Someone"
                Log.i(TAG, "Room: ${e.kind} from someone else (at ${e.room.positionMs / 1000}s)")
                when (e.kind) {
                    "play" -> "$name pressed play"
                    "pause" -> "$name paused"
                    "seek" -> "$name skipped to ${clock(e.room.positionMs)}"
                    "media" -> p.state.value.media?.let { "$name picked ${displayTitle(it)}" }
                    "host" -> e.room.participants.firstOrNull { it.host }?.let { "${it.name} is now the host" }
                    else -> null
                }?.let { _notices.tryEmit(it) }
            }
            is PartyEvent.Ended -> finish(if (leaving) TogetherStatus.Off else TogetherStatus.Ended(endMessage(e.reason)))
            is PartyEvent.Error -> Log.w(TAG, "Room refused a command: ${e.error.code}")
            is PartyEvent.ResolveFailed -> Log.w(TAG, "Couldn't look up the room's title", e.error)
            else -> Unit
        }
    }

    /** Only this app, and only the host's friends (when their list could be loaded). */
    private fun allowed(p: Participant): Boolean {
        if (p.client.substringBefore('/') != APP_NAME) return false
        return allowedNames.isEmpty() || p.name.lowercase() in allowedNames
    }

    private fun person(p: Participant, s: PartyState<String>): TogetherPerson {
        val activity = when {
            !p.connected -> "Reconnecting"
            s.media == null -> "In the room"
            p.match?.state == MatchState.UNAVAILABLE -> "Doesn't have it"
            p.match?.state == MatchState.MISMATCHED -> "Deciding"
            p.player == PlayerState.BUFFERING -> "Buffering"
            p.player == PlayerState.LOADING -> "Loading"
            p.player == PlayerState.READY -> "Watching"
            else -> "Not watching yet"
        }
        return TogetherPerson(p.name, p.host, p.peerId == s.peerId, activity)
    }

    // ---- Playback ----

    /**
     * The link for a Plex player about to play [item] from [startMs]. A host's pick becomes the
     * room's title; a guest's player links only when it's showing the room's title. Null when not
     * watching together.
     */
    fun syncFor(server: ActiveServer, item: PlexItem, startMs: Long): PlayerSync? {
        val p = party ?: return null
        val s = p.state.value
        if (s.room == null) return null
        if (s.isHost) {
            if (s.choice?.ref != item.ratingKey) {
                val media = describe(server, item) ?: return null
                try {
                    p.setMedia(media, item.ratingKey, startMs.coerceAtLeast(0))
                } catch (e: PartyException) {
                    Log.w(TAG, "Couldn't share ${item.ratingKey}: ${e.code}")
                    return null
                }
            }
        } else if (s.choice?.ref != item.ratingKey) {
            return null
        }
        return Link(p, item.ratingKey)
    }

    private inner class Link(private val p: WatchParty<String>, private val ref: String) : PlayerSync {
        private var adapter: Adapter? = null
        override val label: StateFlow<String?> get() = _label
        override val notices: Flow<String> get() = _notices.asSharedFlow()
        override val active: Boolean get() = party === p
        override val canAdvance: Boolean get() = party !== p || p.state.value.isHost

        override fun roomPositionMs(): Long? = runCatching { p.roomPositionMs() }.getOrNull()?.plus(p.state.value.offsetMs)

        override fun attach(player: SyncedPlayer) {
            if (party !== p) return
            val a = Adapter(player).also { adapter = it }
            runCatching { p.attachPlayer(a, ref) }.onFailure { Log.w(TAG, "Couldn't link the player", it) }
        }

        override fun detach() {
            val a = adapter ?: return
            adapter = null
            if (party === p) runCatching { p.detachPlayer(a) }
        }

        override fun changed() {
            if (party === p && adapter != null) runCatching { p.playerChanged() }
        }

        override fun play() = command { p.play() }
        override fun pause() = command { p.pause() }
        override fun seek(positionMs: Long) = command { p.seek(positionMs.coerceAtLeast(0)) }

        private fun command(block: () -> Unit) {
            if (party !== p) return
            try {
                block()
            } catch (e: PartyException) {
                Log.w(TAG, "Room command refused: ${e.code}")
                if (e.code == PartyException.NOT_IN_ROOM) _notices.tryEmit("Reconnecting to the room…")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Room command after the room closed", e)
            }
        }
    }

    private class Adapter(private val player: SyncedPlayer) : PlayerAdapter {
        override val positionMs: Long get() = player.positionMs
        override val durationMs: Long? get() = player.durationMs
        override val paused: Boolean get() = player.paused
        override val buffering: Boolean get() = player.buffering
        override val firstFrameShown: Boolean get() = player.ready
        override val canSetRate: Boolean get() = player.canSetRate
        override val seekAccuracyMs: Long get() = 300
        override suspend fun play() = player.play()
        override suspend fun pause() = player.pause()
        override suspend fun seek(positionMs: Long) = player.seek(positionMs)
        override suspend fun setRate(rate: Double) = player.setRate(rate)
    }

    // ---- Finding the room's title in this person's Plex ----

    private val resolver = Resolver<String> { media -> resolve(media) }

    private suspend fun resolve(media: Media): List<Candidate<String>> {
        val server = (session.state.value as? PlexState.Ready)?.server ?: return emptyList()
        val found = linkedMapOf<String, Candidate<String>>()
        fun add(item: PlexItem) {
            val length = item.lengthMs() ?: return
            if (item.ratingKey.isNotEmpty()) found.getOrPut(item.ratingKey) { Candidate(item.ratingKey, item.ratingKey, durationMs = length) }
        }
        // Same server as the host (the usual case): their exact item. Only ever looked up here.
        val ext = media.ext?.get(EXT_KEY) as? JsonObject
        val extServer = (ext?.get("server") as? JsonPrimitive)?.contentOrNull
        val extItem = (ext?.get("item") as? JsonPrimitive)?.contentOrNull
        if (extServer == server.id && extItem != null && extItem.length <= 12 && extItem.all(Char::isDigit)) {
            runCatching { library.item(server, extItem) }.getOrNull()
                ?.takeIf { kindOf(it) == media.kind && !conflicts(media, it) }
                ?.let(::add)
        }
        if (found.isNotEmpty()) return found.values.toList()
        // Another server: the same title and year, or the same show, season and episode.
        val text = (if (media.kind == MediaKind.EPISODE) media.series?.title else media.title)?.take(100) ?: return emptyList()
        val results = runCatching { library.search(server, text) }.getOrDefault(emptyList()).flatMap { it.items }
        when (media.kind) {
            MediaKind.MOVIE -> results
                .filter { it.type == "movie" && fold(it.title) == fold(media.title) && closeYears(media.year, it.year) && !conflicts(media, it) }
                .forEach(::add)
            MediaKind.EPISODE -> {
                val series = media.series ?: return emptyList()
                val season = media.season ?: return emptyList()
                val episode = media.episode ?: return emptyList()
                val show = results.firstOrNull {
                    it.type == "show" && fold(it.title) == fold(series.title) &&
                        (series.ids["plex"] == null || it.guid == null || it.guid == series.ids["plex"])
                } ?: return emptyList()
                val seasonItem = library.children(server, show.ratingKey).firstOrNull { it.index?.toLong() == season }
                    ?: return emptyList()
                library.children(server, seasonItem.ratingKey).firstOrNull { it.index?.toLong() == episode }?.let(::add)
            }
            else -> Unit
        }
        return found.values.toList()
    }

    /** What the host's pick looks like to the room: names and catalogue ids, never a file or address. */
    private fun describe(server: ActiveServer, item: PlexItem): Media? {
        val kind = kindOf(item) ?: return null
        val length = item.lengthMs() ?: return null
        val ids = buildMap {
            item.guid?.takeIf { it.startsWith("plex://") }?.let { put("plex", it) }
            for (g in item.externalIds) {
                val parts = g.id.split("://", limit = 2)
                if (parts.size == 2 && parts[0] in setOf("imdb", "tmdb", "tvdb") && parts[1].isNotBlank()) put(parts[0], parts[1])
            }
        }
        val media = Media(
            kind = kind,
            title = cleanText(item.title).ifBlank { item.index?.let { "Episode $it" } ?: "Untitled" },
            durationMs = length,
            year = item.year?.toLong(),
            ids = ids,
            series = if (kind == MediaKind.EPISODE) {
                Series(
                    title = cleanText(item.grandparentTitle.orEmpty()).ifBlank { "Unknown show" },
                    ids = listOfNotNull(item.grandparentGuid?.takeIf { it.startsWith("plex://") }?.let { "plex" to it }).toMap(),
                )
            } else {
                null
            },
            season = if (kind == MediaKind.EPISODE) item.parentIndex?.toLong() else null,
            episode = if (kind == MediaKind.EPISODE) item.index?.toLong() else null,
            ext = buildJsonObject { putJsonObject(EXT_KEY) { put("server", server.id); put("item", item.ratingKey) } },
        )
        val problem = checkMedia(media) ?: return media
        Log.w(TAG, "Descriptor for ${item.ratingKey} refused ($problem); sending a plain one")
        val plain = media.copy(ids = emptyMap(), series = media.series?.copy(ids = emptyMap()))
        return plain.takeIf { checkMedia(it) == null }
    }

    companion object {
        private const val TAG = "WatchTogether"
        private const val APP_NAME = "PlexReforged"
        /** This app's part of a title's description: the host's server and item, for same-server matches. */
        private const val EXT_KEY = "com.logan.plexreforged"
        private const val CODE_SYMBOLS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        /** Codes starting with these live on the North American relay. */
        private const val NA_PREFIXES = "2345678"

        /**
         * The room a host's account always uses. Both sides work it out from the host's Plex
         * account id, which only the host and the people on their friends list know.
         */
        internal fun roomCodeFor(hostUuid: String): String {
            val d = MessageDigest.getInstance("SHA-256").digest("plex-reforged/watch-together/v1/${hostUuid.lowercase()}".toByteArray())
            fun at(i: Int) = d[i].toInt() and 0xff
            return buildString {
                append(NA_PREFIXES[at(0) % NA_PREFIXES.length])
                for (i in 1..5) append(CODE_SYMBOLS[at(i) % CODE_SYMBOLS.length])
            }
        }

        private fun kindOf(item: PlexItem): MediaKind? = when (item.type) {
            "movie" -> MediaKind.MOVIE
            "episode" -> MediaKind.EPISODE
            else -> null
        }

        private fun PlexItem.lengthMs(): Long? = (duration ?: media.firstOrNull()?.duration)?.takeIf { it > 0 }

        private fun displayTitle(m: Media): String {
            val series = m.series ?: return m.title
            val number = listOfNotNull(m.season?.let { "S$it" }, m.episode?.let { "E$it" }).joinToString(" · ")
            return "${series.title} $number".trim()
        }

        private val separators = Regex("[^\\p{L}\\p{N}]+")
        private fun fold(s: String) = s.lowercase().replace(separators, " ").trim()
        private fun closeYears(a: Long?, b: Int?) = a == null || b == null || abs(a - b) <= 1

        /** The room's ids say it's a different title from [item]. */
        private fun conflicts(media: Media, item: PlexItem): Boolean {
            val plex = media.ids["plex"] ?: return false
            val guid = item.guid ?: return false
            return guid.startsWith("plex://") && guid != plex
        }

        /** Room text: one line, no control characters. */
        private fun cleanText(s: String): String =
            s.map { if (it == '\n' || it == '\r' || it == '\t') ' ' else it }
                .filter { !it.isISOControl() && it !in '‪'..'‮' && it !in '⁦'..'⁩' && it != '‎' && it != '‏' && it != '؜' }
                .joinToString("").trim().take(200)

        private fun clock(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        private fun messageFor(code: String, friend: String?): String = when (code) {
            PartyException.ROOM_NOT_FOUND -> "${friend ?: "Your friend"} isn't hosting a room right now."
            PartyException.UNREACHABLE -> "Couldn't reach the watch-together service. Check your internet connection and try again."
            "room_full" -> "That room is full."
            "room_locked" -> "That room isn't letting anyone else in."
            PartyException.CLIENT_BLOCKED -> "Watch together isn't available right now."
            PartyException.RELAY_FULL -> "The watch-together service is busy. Try again in a few minutes."
            else -> "Something went wrong with watch together ($code). Try again."
        }

        private fun endMessage(reason: EndReason): String = when (reason) {
            EndReason.LEFT -> "You left the room."
            EndReason.ENDED -> "The host ended the room."
            EndReason.KICKED -> "You were removed from the room."
            EndReason.EXPIRED -> "The room closed after 24 hours."
            EndReason.REPLACED -> "You joined this room from another device."
            else -> "Lost the connection to the room."
        }
    }
}

package com.logan.shieldmedia.plex.ui

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexStream
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.PlaybackReport
import com.logan.shieldmedia.player.PlaybackSession
import com.logan.shieldmedia.player.PlayerScreen
import com.logan.shieldmedia.player.SkipMarker
import com.logan.shieldmedia.player.UpNext
import com.logan.shieldmedia.together.LocalWatchTogether
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/** Reports run here so the final "stopped" still reaches the server after the player closes. */
private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal class PlexPlaybackSession(
    private val env: PlexEnv,
    private val item: PlexItem,
    /** Preferred audio language codes, for a converted stream (direct play picks with ExoPlayer). */
    private val audioLanguages: List<String>,
    private val onPlayNext: (PlexItem) -> Unit,
) : PlaybackSession {
    private var next: PlexItem? = null
    private val sessionId = UUID.randomUUID().toString()

    override val markers: List<SkipMarker> = item.markers.mapNotNull { m ->
        when (m.type) {
            "intro" -> SkipMarker("Skip Intro", m.startTimeOffset, m.endTimeOffset, isCredits = false)
            "credits" -> SkipMarker("Skip Credits", m.startTimeOffset, m.endTimeOffset, isCredits = true)
            else -> null
        }
    }.sortedBy { it.startMs }

    override fun report(state: PlaybackReport, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        // Plex rejects (HTTP 400) a position beyond the duration, e.g. after seeking past the end.
        val time = positionMs.coerceIn(0, durationMs)
        val plexState = when (state) {
            PlaybackReport.Playing -> "playing"
            PlaybackReport.Paused -> "paused"
            PlaybackReport.Stopped -> "stopped"
        }
        reportScope.launch {
            runCatching { env.library.timeline(env.server, item, plexState, time, durationMs) }
                .onFailure { Log.w("PlexPlayback", "Timeline report failed", it) }
        }
    }

    override suspend fun loadUpNext(): UpNext? {
        if (item.type != "episode") return null
        val episode = runCatching { env.library.nextEpisode(env.server, item) }.getOrNull() ?: return null
        next = episode
        return UpNext(
            title = listOfNotNull(episode.episodeLabel, episode.title).joinToString("  ·  "),
            subtitle = episode.grandparentTitle,
            imageUrl = env.landscape(episode),
        )
    }

    override fun playUpNext() {
        next?.let(onPlayNext)
    }

    override suspend fun fallbackUri(positionMs: Long): String? {
        Log.i("PlexPlayback", "Direct play failed for ${item.ratingKey}; asking Plex to convert from ${positionMs}ms")
        preferAudioLanguage()
        return env.library.transcodeUrl(env.server, item, positionMs, sessionId)
    }

    /**
     * A converted stream carries one audio track, the one the server has selected: make that a
     * track in the preferred language, if the file has one and it isn't selected already.
     */
    private suspend fun preferAudioLanguage() {
        val part = item.media.firstOrNull()?.parts?.firstOrNull() ?: return
        val audio = part.streams.filter { it.streamType == PlexStream.AUDIO }
        val match = audio.firstOrNull { it.languageCode?.lowercase() in audioLanguages } ?: return
        if (match.selected == true) return
        runCatching { env.library.selectAudioStream(env.server, part.id, match.id) }
            .onFailure { Log.w("PlexPlayback", "Couldn't choose audio track ${match.id}", it) }
    }
}

/**
 * Plays a Plex item by rating key: loads it with its intro/credits markers, direct-plays the
 * original file, keeps the server informed, and chains straight into the next episode.
 */
@Composable
fun PlexPlayerRoute(
    env: PlexEnv,
    ratingKey: String,
    fromStart: Boolean,
    config: PlaybackConfig,
    onExit: () -> Unit,
    theater: Boolean = false,
) {
    var currentKey by remember { mutableStateOf(ratingKey) }
    var startFromBeginning by remember { mutableStateOf(fromStart) }

    // Watching together as a guest: when the host moves on (the next episode, another film), so
    // does this player. Only changes count, so a guest's own pick isn't swapped straight away.
    val together = LocalWatchTogether.current
    if (together != null) {
        val roomKey by together.guestChoice.collectAsState()
        var lastRoomKey by remember { mutableStateOf(together.guestChoice.value) }
        LaunchedEffect(roomKey) {
            val k = roomKey
            if (k != lastRoomKey) {
                lastRoomKey = k
                if (k != null && k != currentKey) {
                    startFromBeginning = false
                    currentKey = k
                }
            }
        }
        DisposableEffect(together) {
            together.playerOpen = true
            onDispose { together.playerOpen = false }
        }
    }

    key(currentKey) {
        val item by produceState<Result<PlexItem>?>(null, currentKey) {
            value = runCatching { env.library.item(env.server, currentKey) ?: error("This item is no longer on the server.") }
        }
        val loaded = item
        when {
            loaded == null -> Box(Modifier.fillMaxSize().background(Color.Black))
            loaded.isFailure -> MessageState("Can't play this", loaded.exceptionOrNull()?.message)
            else -> {
                val plexItem = loaded.getOrThrow()
                val part = plexItem.media.firstOrNull()?.parts?.firstOrNull()
                if (part == null) {
                    MessageState("Can't play this", "Plex has no playable file for this item.")
                } else {
                    val session = remember(plexItem) {
                        PlexPlaybackSession(env, plexItem, config.audioLanguages) { nextItem ->
                            startFromBeginning = (nextItem.viewOffset ?: 0) == 0L
                            currentKey = nextItem.ratingKey
                        }
                    }
                    val ownStart = if (startFromBeginning) 0L else plexItem.viewOffset ?: 0L
                    // Together: a host's pick becomes the room's; a guest opens where the room is.
                    val sync = remember(plexItem) { together?.syncFor(env.server, plexItem, ownStart) }
                    val startAt = remember(plexItem) {
                        if (sync != null && !sync.canAdvance) sync.roomPositionMs() ?: ownStart else ownStart
                    }
                    PlayerScreen(
                        uri = env.library.directPlayUrl(env.server, part),
                        title = plexItem.playerTitle(),
                        config = config,
                        onExit = onExit,
                        startPositionMs = startAt,
                        sourceLabel = "Direct Play · Original",
                        session = session,
                        theater = theater,
                        sync = sync,
                    )
                }
            }
        }
    }
}

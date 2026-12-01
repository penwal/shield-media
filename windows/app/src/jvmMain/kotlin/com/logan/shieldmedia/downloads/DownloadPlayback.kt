package com.logan.shieldmedia.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.logan.shieldmedia.AppContainer
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.platform.Log
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexState
import com.logan.shieldmedia.plex.ui.reportScope
import com.logan.shieldmedia.plex.ui.toSkipMarkers
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.PlaybackReport
import com.logan.shieldmedia.player.PlaybackSession
import com.logan.shieldmedia.player.PlayerScreen
import com.logan.shieldmedia.player.SkipMarker
import com.logan.shieldmedia.player.UpNext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A downloaded file in the player: resume and Skip Intro work offline, the next downloaded
 * episode plays next, and when the server is reachable progress goes to Plex as well, so
 * Continue Watching and watched status stay in step with other devices.
 */
internal class DownloadPlaybackSession(
    private val container: AppContainer,
    private val download: Download,
    private val onPlayNext: (Download) -> Unit,
) : PlaybackSession {
    private var next: Download? = null

    override val markers: List<SkipMarker> = download.markers.toSkipMarkers()

    override fun report(state: PlaybackReport, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val time = positionMs.coerceIn(0, durationMs)
        // Finished (or nearly): next time it starts from the beginning.
        container.downloads.savePosition(download.id, if (time > durationMs * 0.95) 0 else time)
        val server = (container.plexSession.state.value as? PlexState.Ready)?.server?.takeIf { it.id == download.serverId } ?: return
        val plexState = when (state) {
            PlaybackReport.Playing -> "playing"
            PlaybackReport.Paused -> "paused"
            PlaybackReport.Stopped -> "stopped"
        }
        reportScope.launch {
            runCatching { container.plexLibrary.timeline(server, PlexItem(ratingKey = download.ratingKey), plexState, time, durationMs) }
                .onFailure { Log.w("Downloads", "Timeline report failed", it) }
        }
    }

    override suspend fun loadUpNext(): UpNext? {
        if (download.type != "episode") return null
        val order = compareBy<Download>({ it.season ?: 0 }, { it.episode ?: 0 })
        val candidate = container.downloads.downloads.value
            .filter { it.state == DownloadState.Done && it.type == "episode" && it.serverId == download.serverId && it.showTitle == download.showTitle }
            .filter { order.compare(it, download) > 0 }
            .minWithOrNull(order) ?: return null
        next = candidate
        val poster = container.downloads.poster(candidate)
        return UpNext(
            title = listOfNotNull(candidate.season?.let { "S$it" }, candidate.episode?.let { "E$it" }, candidate.title).joinToString("  ·  "),
            subtitle = candidate.showTitle,
            imageUrl = poster.takeIf { it.exists() }?.toURI()?.toString(),
        )
    }

    override fun playUpNext() {
        next?.let(onPlayNext)
    }

    // The file is already here; there's nothing to convert it from.
    override suspend fun fallbackUri(positionMs: Long): String? = null
}

/** Plays a downloaded file with the saved player settings, chaining into the next downloaded episode. */
@Composable
fun DownloadPlayRoute(container: AppContainer, id: String, onExit: () -> Unit) {
    val config by produceState<PlaybackConfig?>(initialValue = null) {
        val s = container.settings.playerSettings.first()
        value = PlaybackConfig(audioPassthrough = s.audioPassthrough, showStats = s.showStatsOverlay, rtxUpscaling = s.rtxUpscaling, audioLanguages = s.audioLanguage.codes)
    }
    var currentId by remember { mutableStateOf(id) }
    val loaded = config
    if (loaded == null) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    key(currentId) {
        val download = remember { container.downloads.find(currentId) }
        val file = download?.let(container.downloads::file)
        when {
            download == null || file == null -> MessageState("Can't play this", "This download was deleted.")
            download.state != DownloadState.Done || !file.exists() ->
                MessageState("Can't play this yet", "${download.label} hasn't finished downloading, or its file was moved.")
            else -> {
                val session = remember(download) { DownloadPlaybackSession(container, download) { currentId = it.id } }
                PlayerScreen(
                    uri = file.absolutePath,
                    title = download.label,
                    config = loaded,
                    onExit = onExit,
                    startPositionMs = download.positionMs,
                    sourceLabel = "Downloaded · Original",
                    session = session,
                )
            }
        }
    }
}

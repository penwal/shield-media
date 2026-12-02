package com.logan.shieldmedia.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.LocalWindowControls
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.SpecBadge
import com.logan.shieldmedia.designsystem.shieldClickable
import com.logan.shieldmedia.player.mpv.MpvEnd
import com.logan.shieldmedia.player.mpv.MpvPlayer
import com.logan.shieldmedia.player.mpv.VideoOverlay
import com.logan.shieldmedia.player.mpv.VideoSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private enum class TrackPanel { Audio, Subtitles, Settings }
private enum class SubtitleSize(val label: String, val scale: Double) {
    Small("Small", 0.8), Normal("Normal", 1.0), Large("Large", 1.3)
}

/** Controls hide after this long without the mouse moving or a key (even while paused). */
private const val OSD_TIMEOUT_MS = 4_000L
private const val REPORT_INTERVAL_MS = 10_000L
private const val UP_NEXT_SECONDS = 10
private const val SEEK_BACK_MS = 10_000L
private const val SEEK_FORWARD_MS = 30_000L
private const val MAX_NETWORK_RETRIES = 6
/** Seconds of waiting for data, within any minute of playback, before stepping quality down. */
private const val STALL_SECONDS_PER_MINUTE = 8
/** A freshly started stream fills its buffer before stalls count against it. */
private const val STALL_GRACE_MS = 20_000L
private val AUDIO_DELAY_STEPS = listOf(-300, -200, -100, -50, 0, 50, 100, 200, 300)

/** What the player shows and does for one title (Plex supplies a [session]). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    uri: String,
    title: String,
    config: PlaybackConfig,
    onExit: () -> Unit,
    startPositionMs: Long = 0L,
    /** What is being played, e.g. "Direct Play · Original"; shown under the title and in stats. */
    sourceLabel: String? = null,
    /** Progress reporting, skip markers, Up Next and fallback for library content (Plex). */
    session: PlaybackSession? = null,
    /** Start with the controls hidden, full screen, like a cinema. */
    theater: Boolean = false,
    /** Watching together: play, pause and seek go through the room, which moves this player. */
    sync: PlayerSync? = null,
) {
    val player = remember { MpvPlayer(config.mpvOptions(), rtxUpscale = config.rtxUpscaling) }
    val scope = rememberCoroutineScope()
    val window = LocalWindowControls.current

    val paused by player.paused.collectAsState()
    val buffering by player.buffering.collectAsState()
    val loaded by player.loaded.collectAsState()
    val position by player.position.collectAsState()
    val duration by player.duration.collectAsState()
    val buffered by player.buffered.collectAsState()
    val tracks by player.tracks.collectAsState()

    var error by remember { mutableStateOf<String?>(null) }
    var osdVisible by remember { mutableStateOf(!theater) }
    var lastInteraction by remember { mutableLongStateOf(System.nanoTime()) }
    var lastPointer by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var panel by remember { mutableStateOf<TrackPanel?>(null) }
    var statsVisible by remember { mutableStateOf(config.showStats) }
    var statsSnapshot by remember { mutableStateOf<PlaybackStats?>(null) }
    var subtitleSize by remember { mutableStateOf(SubtitleSize.Normal) }
    var audioDelayMs by remember { mutableIntStateOf(0) }
    var zoomFill by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(100) }
    var muted by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf(sourceLabel) }
    var triedFallback by remember { mutableStateOf(false) }
    // A fallback stream starts at the resume point, so its timeline is offset from the file's.
    var timelineOffsetMs by remember { mutableLongStateOf(0L) }
    var upNext by remember { mutableStateOf<UpNext?>(null) }
    var upNextRequested by remember { mutableStateOf(false) }
    var upNextDismissed by remember { mutableStateOf(false) }
    var upNextCountdown by remember { mutableIntStateOf(UP_NEXT_SECONDS) }
    var networkRetries by remember { mutableIntStateOf(0) }
    var currentUri by remember { mutableStateOf(uri) }
    var quality by remember { mutableStateOf(StreamQuality.Original) }
    /** Playing a stream the server converted (a quality step or the fallback), not the file. */
    var converted by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var stallGraceUntil by remember { mutableLongStateOf(System.currentTimeMillis() + STALL_GRACE_MS) }
    // Theater (Blu-Ray): nothing on screen, not even the spinner or controls, until the film is
    // actually playing; then it just starts, like a cinema.
    var started by remember { mutableStateOf(!theater) }

    // A converted stream started part-way in still reports the whole film's length, so the
    // item's own length (from the session) is used for it.
    fun fileDuration() = if (timelineOffsetMs > 0) session?.durationMs?.takeIf { it > 0 } ?: (duration + timelineOffsetMs) else duration
    fun filePosition() = player.position.value + timelineOffsetMs
    fun showOsd() {
        osdVisible = true
        lastInteraction = System.nanoTime()
    }
    /** A converted stream (a quality step, or the fallback) starting at [atMs] in the file. */
    suspend fun convertedUri(atMs: Long): String? =
        if (quality.isOriginal) session?.fallbackUri(atMs) else session?.streamUri(quality, atMs)

    /** When watching together, a reload keeps the room's paused state instead of starting to play. */
    fun keepPaused() = sync != null && player.paused.value

    /** Starts the converted stream again at [atMs] (after a seek back, or with other audio). */
    suspend fun restartConverted(atMs: Long) {
        val restarted = convertedUri(atMs) ?: return
        timelineOffsetMs = atMs
        currentUri = restarted
        stallGraceUntil = System.currentTimeMillis() + STALL_GRACE_MS
        player.load(restarted, startPaused = keepPaused())
    }

    /**
     * Moves this player to [fileMs] on the file's timeline. A converted stream only covers from
     * where it was started, so going back before that asks the server to start it again from there.
     */
    fun moveTo(fileMs: Long) {
        val target = fileMs.coerceAtLeast(0)
        if (target >= timelineOffsetMs) {
            player.seekTo(target - timelineOffsetMs)
            return
        }
        scope.launch { restartConverted(target) }
    }

    /** The viewer's seek: together, it goes to the room (which then moves everyone). */
    fun seekToFile(fileMs: Long) {
        if (sync?.active == true) sync.seek(fileMs.coerceAtLeast(0)) else moveTo(fileMs)
    }

    /** The viewer's play/pause: together, it goes to the room. */
    fun togglePause() {
        when {
            sync?.active != true -> player.togglePause()
            player.paused.value -> sync.play()
            else -> sync.pause()
        }
    }

    /** Going from the file to a converted stream: keep the audio track that was playing. */
    suspend fun carryAudioOver() {
        if (converted) return
        val n = player.tracks.value.filter { it.type == "audio" }.indexOfFirst { it.selected }
        if (n >= 0) session?.setAudio(n)
    }

    fun seekBy(deltaMs: Long) {
        val max = fileDuration().takeIf { it > 0 } ?: Long.MAX_VALUE
        seekToFile((filePosition() + deltaMs).coerceAtMost(max))
        showOsd()
    }

    /** Plays on at [q] from the current spot: the original file, or converted by the server. */
    fun switchQuality(q: StreamQuality, automatic: Boolean) {
        val s = session ?: return
        val resumeAt = if (loaded) filePosition() else startPositionMs
        scope.launch {
            if (!q.isOriginal && loaded) carryAudioOver()
            val next = s.streamUri(q, resumeAt) ?: return@launch
            quality = q
            converted = !q.isOriginal
            error = null
            currentUri = next
            stallGraceUntil = System.currentTimeMillis() + STALL_GRACE_MS
            if (q.isOriginal) {
                timelineOffsetMs = 0
                label = sourceLabel
                player.load(next, resumeAt, startPaused = keepPaused())
            } else {
                timelineOffsetMs = resumeAt
                label = "Converted by Plex · ${q.label}"
                player.load(next, startPaused = keepPaused())
            }
            if (automatic) notice = "Switched to ${q.label} to stop buffering"
        }
    }

    /** Original file failed here: ask the session for a converted stream once. */
    fun tryFallback(cause: String): Boolean {
        val s = session ?: return false
        if (triedFallback) return false
        triedFallback = true
        val resumeAt = filePosition().takeIf { loaded } ?: startPositionMs
        scope.launch {
            if (loaded) carryAudioOver()
            val fallback = s.fallbackUri(resumeAt)
            if (fallback == null) {
                error = cause
                return@launch
            }
            converted = true
            error = null
            timelineOffsetMs = resumeAt
            stallGraceUntil = System.currentTimeMillis() + STALL_GRACE_MS
            label = "Transcoding · converted by Plex"
            currentUri = fallback
            player.load(fallback, startPaused = keepPaused())
        }
        return true
    }

    // Leaving the player (Back, the back arrow, the end of the film) puts the window back how it
    // was, so full screen never outlives the video. (Theater playback no longer goes full screen
    // by itself: F or a double-click does.)
    DisposableEffect(window) {
        val wasFullscreen = window.isFullscreen
        onDispose { if (!wasFullscreen && window.isFullscreen) window.setFullscreen(false) }
    }

    DisposableEffect(player) {
        // Together, the room says when to start playing.
        player.load(uri, startPositionMs, startPaused = sync != null)
        onDispose {
            sync?.detach()
            session?.report(PlaybackReport.Stopped, filePosition(), fileDuration())
            player.release()
        }
    }

    // Watching together: once the file is open, the room drives this player.
    if (sync != null) {
        val synced = remember(player) {
            object : SyncedPlayer {
                override val positionMs: Long get() = filePosition()
                override val durationMs: Long? get() = fileDuration().takeIf { it > 0 }
                override val paused: Boolean get() = player.paused.value
                override val buffering: Boolean get() = player.loaded.value && player.buffering.value
                override val ready: Boolean get() = player.loaded.value
                // Passthrough sends the audio untouched, so it can't be sped up or slowed down.
                override val canSetRate: Boolean get() = !config.audioPassthrough
                override suspend fun play() = player.play()
                override suspend fun pause() = player.pause()
                override suspend fun setRate(rate: Double) = player.setProperty("speed", rate.toString())
                override suspend fun seek(positionMs: Long) {
                    moveTo(positionMs)
                    // Returns once it has landed (or a restarted stream is open again).
                    withTimeoutOrNull(10_000) {
                        delay(60)
                        while (!player.loaded.value || player.getProperty("seeking") == "yes") delay(60)
                    }
                }
            }
        }
        LaunchedEffect(player, sync) {
            player.loaded.first { it }
            sync.attach(synced)
        }
        LaunchedEffect(player, sync) {
            combine(player.paused, player.buffering, player.loaded) { a, b, c -> Triple(a, b, c) }.collect { sync.changed() }
        }
        LaunchedEffect(sync) { sync.notices.collect { notice = it } }
    }
    val togetherLabel = sync?.label?.collectAsState()?.value

    LaunchedEffect(player) {
        player.ended.collect { end ->
            when (end) {
                // Together, a guest stays at the end: the host moves the room on.
                MpvEnd.Finished -> if (sync?.active == true && !sync.canAdvance) {
                    Unit
                } else if (session != null) {
                    // Finished: roll into the next episode, or go back to where playback started.
                    if (upNext != null && !upNextDismissed) session.playUpNext() else onExit()
                } else {
                    onExit()
                }
                is MpvEnd.Failed -> when {
                    // A dropped connection resumes where it left off after a short wait.
                    player.loaded.value && networkRetries < MAX_NETWORK_RETRIES -> {
                        networkRetries++
                        val at = player.position.value
                        delay(1_500L * networkRetries)
                        player.load(currentUri, at, startPaused = keepPaused())
                    }
                    tryFallback(end.message) -> Unit
                    else -> error = end.message
                }
            }
        }
    }

    LaunchedEffect(paused) {
        if (loaded) session?.report(if (paused) PlaybackReport.Paused else PlaybackReport.Playing, filePosition(), fileDuration())
    }
    LaunchedEffect(player) {
        while (true) {
            delay(REPORT_INTERVAL_MS)
            if (!player.paused.value && player.loaded.value) {
                networkRetries = 0
                session?.report(PlaybackReport.Playing, filePosition(), fileDuration())
            }
        }
    }

    // Keeps buffering: step down one quality at a time (always starting from the original).
    LaunchedEffect(player, session) {
        val steps = session?.qualities.orEmpty()
        if (steps.size < 2) return@LaunchedEffect
        val stalls = ArrayDeque<Long>()
        while (true) {
            delay(1_000)
            val now = System.currentTimeMillis()
            val stalled = player.loaded.value && !player.paused.value && player.getProperty("paused-for-cache") == "yes"
            if (stalled && now > stallGraceUntil) stalls.addLast(now)
            while (stalls.isNotEmpty() && stalls.first() < now - 60_000) stalls.removeFirst()
            if (stalls.size >= STALL_SECONDS_PER_MINUTE) {
                stalls.clear()
                val lower = steps.getOrNull(steps.indexOf(quality) + 1) ?: continue
                switchQuality(lower, automatic = true)
            }
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(6_000)
            notice = null
        }
    }

    LaunchedEffect(player) {
        if (started) return@LaunchedEffect
        player.loaded.first { it }
        player.buffering.first { !it }
        delay(400)
        started = true
    }

    LaunchedEffect(subtitleSize) { player.setProperty("sub-scale", subtitleSize.scale.toString()) }
    LaunchedEffect(audioDelayMs) { player.setProperty("audio-delay", (-audioDelayMs / 1000.0).toString()) }
    LaunchedEffect(zoomFill) { player.setProperty("panscan", if (zoomFill) "1.0" else "0.0") }
    LaunchedEffect(volume) { player.setVolume(volume) }
    LaunchedEffect(muted) { player.setProperty("mute", if (muted) "yes" else "no") }
    // Lift subtitles clear of the controls while they're up.
    LaunchedEffect(osdVisible) { player.setProperty("sub-margin-y", if (osdVisible) "160" else "36") }

    // Skip Intro / Skip Credits: whichever marker the playhead is inside.
    val filePos = position + timelineOffsetMs
    val fileDur = fileDuration()
    val activeMarker = session?.markers?.firstOrNull { filePos in it.startMs until it.endMs }
    val creditsStart = session?.markers?.firstOrNull { it.isCredits }?.startMs
    // Up Next shows at the credits, or 30 s from the end when the server found no credits.
    val nearEnd = fileDur > 0 && (
        (creditsStart != null && filePos >= creditsStart) || (creditsStart == null && fileDur - filePos <= 30_000)
        )
    LaunchedEffect(fileDur > 0 && fileDur - filePos < 4 * 60_000) {
        if (session != null && sync?.canAdvance != false && !upNextRequested && fileDur > 0 && fileDur - filePos < 4 * 60_000) {
            upNextRequested = true
            upNext = session.loadUpNext()
        }
    }
    val showUpNext = nearEnd && upNext != null && !upNextDismissed && error == null
    LaunchedEffect(showUpNext) {
        if (!showUpNext) {
            upNextCountdown = UP_NEXT_SECONDS
            return@LaunchedEffect
        }
        while (upNextCountdown > 0) {
            delay(1_000)
            if (!player.paused.value) upNextCountdown--
        }
        session?.playUpNext()
    }

    LaunchedEffect(statsVisible) {
        while (statsVisible) {
            val snap = mpvStats(player)
            statsSnapshot = label?.let { PlaybackStats(listOf("Source" to it) + snap.lines) } ?: snap
            delay(1_000)
        }
    }

    LaunchedEffect(osdVisible, lastInteraction, paused, panel) {
        if (osdVisible && panel == null) {
            delay(OSD_TIMEOUT_MS)
            osdVisible = false
        }
    }

    BackHandler {
        when {
            error != null -> onExit()
            showUpNext -> upNextDismissed = true
            panel != null -> panel = null
            window.isFullscreen -> window.setFullscreen(false)
            else -> onExit()
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        lastInteraction = System.nanoTime()
        when (event.key) {
            Key.Spacebar, Key.K, Key.MediaPlayPause -> { togglePause(); showOsd() }
            Key.DirectionLeft, Key.J -> seekBy(-SEEK_BACK_MS)
            Key.DirectionRight, Key.L -> seekBy(SEEK_FORWARD_MS)
            Key.DirectionUp -> { volume = (volume + 5).coerceAtMost(100); muted = false; showOsd() }
            Key.DirectionDown -> { volume = (volume - 5).coerceAtLeast(0); showOsd() }
            Key.M -> { muted = !muted; showOsd() }
            Key.F -> window.toggleFullscreen()
            Key.S -> activeMarker?.let { seekToFile(it.endMs) } ?: return false
            Key.N -> if (showUpNext) session?.playUpNext() else return false
            Key.I -> statsVisible = !statsVisible
            else -> return false
        }
        return true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoSurface(player, Modifier.fillMaxSize())
    }

    VideoOverlay(onKeyEvent = ::onKey) {
        Box(
            Modifier
                .fillMaxSize()
                .onPointerEvent(PointerEventType.Move) { e ->
                    // Only real movement counts: Windows also reports a "move" when the window
                    // goes full screen or the cursor hides, which kept the controls up for good.
                    val at = e.changes.first().position
                    val last = lastPointer
                    if (last == null || (at - last).getDistance() > 3f) {
                        lastPointer = at
                        if (started) showOsd()
                    }
                }
                // A click (on a button or anywhere) is activity too: the controls stay up after it.
                .onPointerEvent(PointerEventType.Press) { if (started) showOsd() }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            if (panel != null) panel = null else {
                                togglePause()
                                showOsd()
                            }
                        },
                        onDoubleTap = { window.toggleFullscreen() },
                    )
                }
                .then(if (!osdVisible && panel == null) Modifier.pointerHoverIcon(HiddenPointer) else Modifier),
        ) {
            if ((buffering || !loaded) && error == null && started) Spinner(Modifier.align(Alignment.Center))

            AnimatedVisibility(
                visible = notice != null,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(400)),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 110.dp),
            ) {
                Text(
                    notice.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(50))
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }

            AnimatedVisibility(osdVisible && error == null, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) {
                Osd(
                    title = title,
                    sourceLabel = label,
                    together = togetherLabel,
                    paused = paused,
                    // The file's own timeline, so a converted stream still shows the whole film.
                    position = position + timelineOffsetMs,
                    duration = fileDuration(),
                    buffered = buffered + timelineOffsetMs,
                    volume = volume,
                    muted = muted,
                    fullscreen = window.isFullscreen,
                    onBack = onExit,
                    onTogglePlay = { togglePause() },
                    onSeek = { seekToFile(it) },
                    onSeekBack = { seekBy(-SEEK_BACK_MS) },
                    onSeekForward = { seekBy(SEEK_FORWARD_MS) },
                    onVolume = { volume = it; muted = false },
                    onToggleMute = { muted = !muted },
                    onAudio = { panel = TrackPanel.Audio },
                    onSubtitles = { panel = TrackPanel.Subtitles },
                    onSettings = { panel = TrackPanel.Settings },
                    onStats = { statsVisible = !statsVisible },
                    onFullscreen = { window.toggleFullscreen() },
                    onInteract = ::showOsd,
                )
            }

            val snapshot = statsSnapshot
            if (statsVisible && snapshot != null) {
                StatsOverlay(snapshot, Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 32.dp))
            }

            AnimatedVisibility(
                visible = panel != null,
                enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
                exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                val kind = panel ?: TrackPanel.Audio
                val rows: List<PanelRow> = when (kind) {
                    // A converted stream has one audio track: offer the file's, and convert again with the choice.
                    TrackPanel.Audio -> if (converted && session?.sourceAudio.orEmpty().isNotEmpty()) {
                        session!!.sourceAudio.map { o ->
                            PanelRow.Option(o.title, o.detail, o.selected) {
                                panel = null
                                if (!o.selected) {
                                    val at = filePosition()
                                    scope.launch {
                                        session.setAudio(o.id!!)
                                        restartConverted(at)
                                    }
                                }
                            }
                        }
                    } else {
                        tracks.audioOptions().map { o ->
                            PanelRow.Option(o.title, o.detail, o.selected) {
                                o.id?.let(player::selectAudio)
                                panel = null
                            }
                        }
                    }
                    TrackPanel.Subtitles -> tracks.subtitleOptions().map { o ->
                        PanelRow.Option(o.title, o.detail, o.selected) {
                            player.selectSubtitle(o.id)
                            panel = null
                        }
                    }
                    TrackPanel.Settings -> buildList {
                        add(PanelRow.Header("Quality"))
                        val steps = session?.qualities.orEmpty()
                        if (steps.isEmpty()) {
                            add(PanelRow.Option(if (triedFallback) "Converted by Plex" else "Original", label ?: "Plays the stream as-is", true) {})
                        } else {
                            // Starts on the original; steps down by itself if the stream keeps buffering.
                            steps.forEach { q ->
                                val detail = when {
                                    q.isOriginal && triedFallback && quality.isOriginal -> "Converted, as the file can't play here"
                                    q.isOriginal -> "The untouched file"
                                    else -> "Converted by Plex"
                                }
                                add(PanelRow.Option(q.label, detail, q == quality) {
                                    panel = null
                                    if (q != quality) switchQuality(q, automatic = false)
                                })
                            }
                        }
                        add(PanelRow.Header("Audio delay"))
                        AUDIO_DELAY_STEPS.forEach { ms ->
                            add(PanelRow.Option(if (ms == 0) "Off" else "%+d ms".format(ms), null, audioDelayMs == ms) { audioDelayMs = ms })
                        }
                        add(PanelRow.Header("Zoom"))
                        add(PanelRow.Option("Fit", null, !zoomFill) { zoomFill = false })
                        add(PanelRow.Option("Fill screen", null, zoomFill) { zoomFill = true })
                        add(PanelRow.Header("Subtitle size"))
                        SubtitleSize.entries.forEach { size ->
                            add(PanelRow.Option(size.label, null, subtitleSize == size) { subtitleSize = size })
                        }
                    }
                }
                OptionsPanel(
                    title = when (kind) {
                        TrackPanel.Audio -> "Audio"
                        TrackPanel.Subtitles -> "Subtitles"
                        TrackPanel.Settings -> "Playback"
                    },
                    rows = rows,
                    emptyText = "No tracks available",
                )
            }

            // Skip and Up Next sit bottom-right, above where the controls appear.
            val promptModifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (osdVisible) 170.dp else 48.dp)
            val next = upNext
            AnimatedVisibility(
                visible = showUpNext && next != null && panel == null,
                enter = fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 4 },
                exit = fadeOut(tween(150)),
                modifier = promptModifier,
            ) {
                if (next != null) UpNextCard(next, upNextCountdown, onPlay = { session?.playUpNext() }, onDismiss = { upNextDismissed = true })
            }
            AnimatedVisibility(
                visible = activeMarker != null && !showUpNext && panel == null && error == null,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150)),
                modifier = promptModifier,
            ) {
                SkipPrompt(activeMarker?.label ?: "") { activeMarker?.let { seekToFile(it.endMs) } }
            }

            error?.let { ErrorOverlay(it, onExit, Modifier.align(Alignment.Center)) }
        }
    }
}

@Composable
private fun Osd(
    title: String,
    sourceLabel: String?,
    together: String?,
    paused: Boolean,
    position: Long,
    duration: Long,
    buffered: Long,
    volume: Int,
    muted: Boolean,
    fullscreen: Boolean,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onVolume: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onSettings: () -> Unit,
    onStats: () -> Unit,
    onFullscreen: () -> Unit,
    onInteract: () -> Unit,
) {
    // Hovering the controls keeps them up.
    val keepUp = Modifier.hoverable(remember { MutableInteractionSource() })
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)))
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .then(keepUp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OsdVectorButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Color.White)
                if (sourceLabel != null) SpecBadge(sourceLabel)
            }
            Spacer(Modifier.weight(1f))
            if (together != null) {
                Text(
                    together,
                    style = MaterialTheme.typography.titleSmall,
                    color = ShieldColors.Accent,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(start = 40.dp, end = 40.dp, top = 64.dp, bottom = 20.dp)
                .pointerInput(Unit) { detectTapGestures { onInteract() } },
        ) {
            SeekBar(position, duration, buffered, onSeek = { onSeek(it); onInteract() })
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(position), style = MaterialTheme.typography.labelLarge, color = Color.White)
                Spacer(Modifier.weight(1f))
                Text(
                    if (duration > 0) "-${formatTime(duration - position)}" else "LIVE",
                    style = MaterialTheme.typography.labelLarge,
                    color = ShieldColors.OnSurfaceMuted,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OsdButton(ShieldIcons.Back10, "Back 10 seconds", onSeekBack)
                OsdButton(if (paused) ShieldIcons.Play else ShieldIcons.Pause, if (paused) "Play" else "Pause", onTogglePlay, size = 56, iconSize = 30)
                OsdButton(ShieldIcons.Forward30, "Forward 30 seconds", onSeekForward)
                Spacer(Modifier.width(8.dp))
                VolumeControl(volume, muted, onVolume, onToggleMute)
                Spacer(Modifier.weight(1f))
                OsdButton(ShieldIcons.Audio, "Audio", onAudio)
                OsdButton(ShieldIcons.Subtitles, "Subtitles", onSubtitles)
                OsdButton(ShieldIcons.Tune, "Playback settings", onSettings)
                OsdButton(ShieldIcons.Info, "Playback stats", onStats)
                OsdVectorButton(if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Full screen", onFullscreen)
            }
        }
    }
}

@Composable
private fun SkipPrompt(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = ShieldColors.Background)
        Text("S", style = MaterialTheme.typography.labelSmall, color = ShieldColors.OnSurfaceFaint)
    }
}

@Composable
private fun UpNextCard(next: UpNext, secondsLeft: Int, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .width(460.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(ShieldColors.Surface.copy(alpha = 0.95f))
            .hoverable(interaction)
            .shieldClickable(interaction, onPlay, onSecondaryClick = onDismiss)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(150.dp).aspectRatio(16f / 9f).background(ShieldColors.SurfaceHigh, RoundedCornerShape(10.dp))) {
            AsyncImage(
                model = next.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("UP NEXT  ·  ${secondsLeft}s", style = MaterialTheme.typography.labelSmall, color = ShieldColors.Accent)
            Text(next.title, style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurface, maxLines = 1)
            next.subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = ShieldColors.OnSurfaceMuted, maxLines = 1)
            }
            Text("Click to play now · Esc to keep watching", style = MaterialTheme.typography.labelSmall, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

@Composable
private fun ErrorOverlay(message: String, onExit: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(ShieldColors.Surface, RoundedCornerShape(16.dp))
            .padding(32.dp)
            .width(560.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Can't play this", style = MaterialTheme.typography.headlineSmall, color = ShieldColors.OnSurface)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceMuted, maxLines = 6)
        Spacer(Modifier.height(8.dp))
        com.logan.shieldmedia.designsystem.SecondaryButton("Go back", onClick = onExit)
    }
}

/** The stats overlay's lines, read from mpv. */
internal fun mpvStats(player: MpvPlayer): PlaybackStats {
    fun p(name: String) = player.getProperty(name)
    val w = p("video-params/w")
    val h = p("video-params/h")
    val gamma = p("video-params/gamma")
    val range = when (gamma) {
        "pq" -> "HDR10 (PQ)"
        "hlg" -> "HLG"
        null -> null
        else -> "SDR"
    }
    val dv = p("video-params/colormatrix")?.contains("dolbyvision") == true
    return PlaybackStats(
        listOfNotNull(
            "Video" to listOfNotNull(codecName(p("video-codec-name") ?: p("video-format")), w?.let { "${it}×$h" }, p("container-fps")?.toDoubleOrNull()?.let { "%.3f fps".format(it) }).joinToString(" · "),
            (if (dv) "Dolby Vision" else range)?.let { "Range" to it },
            "Decoder" to (p("hwdec-current")?.takeIf { it != "no" }?.let { "Hardware ($it)" } ?: "Software"),
            player.upscaleFactor.takeIf { it > 1.0 }?.let { f ->
                "Upscaling" to listOfNotNull("NVIDIA RTX ×%.2f".format(f), p("video-out-params/w")?.let { "${it}×${p("video-out-params/h")}" }).joinToString(" · ")
            },
            "Output" to listOfNotNull(p("current-vo"), p("display-fps")?.toDoubleOrNull()?.let { "%.2f Hz".format(it) }).joinToString(" · "),
            "Audio" to listOfNotNull(codecName(p("audio-codec-name")), p("audio-params/channel-count")?.toIntOrNull()?.let(::channelsLabel), p("audio-params/samplerate")?.let { "$it Hz" }).joinToString(" · "),
            p("audio-out-params/format")?.let { "Audio out" to it },
            p("video-bitrate")?.toDoubleOrNull()?.let { "Bitrate" to "%.1f Mbps".format(it / 1_000_000) },
            p("demuxer-cache-duration")?.toDoubleOrNull()?.let { "Buffer" to "%.0f s".format(it) },
            "Dropped" to "${p("frame-drop-count") ?: 0} frames",
        ),
    )
}

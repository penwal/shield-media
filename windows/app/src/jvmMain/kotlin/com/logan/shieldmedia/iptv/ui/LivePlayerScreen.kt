package com.logan.shieldmedia.iptv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.LocalWindowControls
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.channelLogo
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.ShieldListItem
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Program
import com.logan.shieldmedia.iptv.football.FootballVision
import com.logan.shieldmedia.platform.formatClock
import com.logan.shieldmedia.player.HiddenPointer
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.OsdButton
import com.logan.shieldmedia.player.OsdVectorButton
import com.logan.shieldmedia.player.PanelRow
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.PlaybackStats
import com.logan.shieldmedia.player.StatsOverlay
import com.logan.shieldmedia.player.mpvStats
import com.logan.shieldmedia.player.Spinner
import com.logan.shieldmedia.player.VolumeControl
import com.logan.shieldmedia.player.audioOptions
import com.logan.shieldmedia.player.mpv.MpvEnd
import com.logan.shieldmedia.player.mpv.MpvPlayer
import com.logan.shieldmedia.player.mpv.VideoOverlay
import com.logan.shieldmedia.player.mpv.VideoSurface
import com.logan.shieldmedia.player.mpvOptions
import com.logan.shieldmedia.player.subtitleOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far in from the left and bottom the Live page's picture is faded, as a part of its size. */
internal const val EDGE_LEFT = 0.34f
internal const val EDGE_BOTTOM = 0.14f
private const val REVEAL_MS = 320
private const val CONTROLS_MS = 4_000L
private const val NUMBER_ENTRY_MS = 1_400L
private const val MAX_RETRIES = 6
private val AUDIO_DELAY_STEPS = listOf(-300, -200, -100, -50, 0, 50, 100, 200, 300)

/** The shader that fades the picture's left and bottom edges into the app's background, as a file for mpv (LiveHomeScreen's artwork fades the same way). `reveal` brings the picture up from that background. */
private fun edgeFadeShader(): String {
    val file = java.io.File(com.logan.shieldmedia.platform.AppDirs.data, "live-fade.glsl")
    val text = """
        //!PARAM reveal
        //!TYPE float
        //!MINIMUM 0.0
        //!MAXIMUM 1.0
        1.0

        //!HOOK OUTPUT
        //!BIND HOOKED
        //!DESC edge fade
        vec4 hook() {
            vec4 c = HOOKED_tex(HOOKED_pos);
            float a = reveal * smoothstep(0.0, $EDGE_LEFT, HOOKED_pos.x) * smoothstep(0.0, $EDGE_BOTTOM, 1.0 - HOOKED_pos.y);
            c.rgb = mix(vec3(0.0392, 0.0431, 0.0588), c.rgb, a);
            return c;
        }
    """.trimIndent() + "\n"
    runCatching { if (!file.exists() || file.readText() != text) file.writeText(text) }
    return file.absolutePath
}

private enum class LiveOverlay { None, Channels, Options }

/**
 * Full-screen live TV. One player for the whole session, so changing channel only swaps the
 * stream — the fastest zap there is.
 *
 * Mouse: move to see what's on and the controls · the list button (or Enter) opens the channel
 * list · right-click for audio and subtitles · double-click for full screen.
 * Keyboard: ↑/↓ or Page Up/Down change channel · digits jump to a channel number · Backspace goes
 * to the last channel · F full screen · M mute · +/- or the wheel set the volume.
 * Pause and rewind: Space pauses (the channel keeps recording) · ←/→ go back 10 s / ahead 30 s ·
 * End goes back to live.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LivePlayerScreen(
    repo: IptvRepository,
    footballVision: FootballVision,
    playlistId: Long,
    filter: ChannelFilter,
    startChannelId: Long,
    config: PlaybackConfig,
    onExit: () -> Unit,
    /** Changes with each new [startChannelId] for the same player (LiveSession). */
    tuneSeq: Int = 0,
    /** Shrunk into the guide's window (LiveSession): just the picture, no controls or keys. */
    minimized: Boolean = false,
) {
    val player = remember { MpvPlayer(config.mpvOptions(live = true), rtxUpscale = config.rtxUpscaling) }
    val window = LocalWindowControls.current
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var index by remember { mutableIntStateOf(-1) }
    var lastIndex by remember { mutableIntStateOf(-1) }
    val nowNext = remember { mutableStateMapOf<String, List<Program>>() }

    val buffering by player.buffering.collectAsState()
    val loaded by player.loaded.collectAsState()
    val tracks by player.tracks.collectAsState()
    val paused by player.paused.collectAsState()
    val position by player.position.collectAsState()
    val cacheEnd by player.buffered.collectAsState()
    // Paused or rewound since tuning in (or going back to live): playing from the recording.
    var timeshifted by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var retries by remember { mutableIntStateOf(0) }
    var controlsUntil by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastPointer by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var numberEntry by remember { mutableStateOf("") }
    var overlay by remember { mutableStateOf(LiveOverlay.None) }
    var statsVisible by remember { mutableStateOf(config.showStats) }
    var statsSnapshot by remember { mutableStateOf<PlaybackStats?>(null) }
    var audioDelayMs by remember { mutableIntStateOf(0) }
    var volume by remember { mutableIntStateOf(100) }
    var muted by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val upStep = remember { if (repo.upIsNextChannel) 1 else -1 }
    val scope = rememberCoroutineScope()
    var reconnectJob by remember { mutableStateOf<Job?>(null) }
    // Counts stream opens (tunes and reconnects).
    var loadGeneration by remember { mutableIntStateOf(0) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }

    fun openStream(url: String) {
        loadGeneration++
        timeshifted = false
        player.load(url)
    }

    fun showControls() {
        controlsUntil = System.currentTimeMillis() + CONTROLS_MS
        controlsVisible = true
    }

    /** Back to the guide, where the channel carries on in its window (LiveSession). */
    fun exitToGuide() = onExit()

    /** Back to live: the newest of the stream, with the usual start buffer. */
    fun goLive() {
        timeshifted = false
        player.seekTo((cacheEnd - config.liveBufferMs).coerceAtLeast(0))
        if (paused) player.play()
        showControls()
    }

    /** Back or ahead in what's been recorded since tuning in; ahead as far as live. */
    fun seekBy(deltaMs: Long) {
        if (deltaMs > 0 && !timeshifted) return showControls()
        val target = position + deltaMs
        if (deltaMs > 0 && target >= cacheEnd - config.liveBufferMs - 1_000) return goLive()
        val start = player.seekableStartMs()
        player.seekTo(if (start != null) maxOf(target, start + 500) else target)
        timeshifted = true
        showControls()
    }

    fun togglePause() {
        if (!paused) timeshifted = true
        player.togglePause()
        showControls()
    }

    /** Reopens the current channel's stream with a fresh connection, after [afterMs]. */
    fun reconnect(afterMs: Long) {
        val channel = channels.getOrNull(index) ?: return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(afterMs)
            openStream(channel.streamUrl)
        }
    }

    /** Live streams hiccup: reconnect quietly, backing off a little each time, before giving up. */
    fun retryOrFail() {
        if (retries < MAX_RETRIES) {
            retries++
            reconnect(minOf(1_000L * retries, 4_000L))
        } else {
            failed = "This channel isn't available right now."
        }
    }

    fun tune(newIndex: Int) {
        if (channels.isEmpty()) return
        reconnectJob?.cancel()
        val wrapped = (newIndex + channels.size) % channels.size
        if (wrapped != index) lastIndex = index
        index = wrapped
        failed = null
        retries = 0
        openStream(channels[wrapped].streamUrl)
        showControls()
    }

    // The channel list for this filter; null until it's loaded.
    var listFilter by remember { mutableStateOf<ChannelFilter?>(null) }
    LaunchedEffect(playlistId, filter) {
        val list = repo.channels(playlistId, filter)
        val playingId = channels.getOrNull(index)?.id
        channels = list
        listFilter = filter
        val start = list.indexOfFirst { it.id == startChannelId }.coerceAtLeast(0)
        // Another group in the guide, same channel: it carries on.
        if (list.getOrNull(start)?.id == playingId) index = start else tune(start)
        val ids = list.mapNotNull { it.epgId }
        val t = System.currentTimeMillis()
        nowNext.putAll(repo.programs(playlistId, ids, t, t + 6 * 60 * 60_000L))
    }

    // Another channel picked in the guide (the list effect above handles a new filter).
    LaunchedEffect(tuneSeq) {
        if (listFilter != filter) return@LaunchedEffect
        val i = channels.indexOfFirst { it.id == startChannelId }
        if (i >= 0 && i != index) tune(i)
    }

    // mpv lets go of the video window when the screen leaves (VideoSurface), then it's freed.
    DisposableEffect(player) { onDispose { player.release() } }

    LaunchedEffect(player) {
        // A live stream never really ends: the server closed the connection. Reconnect.
        player.ended.collect { end ->
            when (end) {
                MpvEnd.Finished -> retryOrFail()
                is MpvEnd.Failed -> retryOrFail()
            }
        }
    }
    LaunchedEffect(loaded, buffering) { if (loaded && !buffering) retries = 0 }
    LaunchedEffect(audioDelayMs) { player.setProperty("audio-delay", (-audioDelayMs / 1000.0).toString()) }
    LaunchedEffect(volume) { player.setVolume(volume) }

    LaunchedEffect(controlsUntil, overlay, paused) {
        // Paused: the controls stay up, showing how far behind live it is.
        if (overlay != LiveOverlay.None || paused) return@LaunchedEffect
        delay((controlsUntil - System.currentTimeMillis()).coerceAtLeast(0))
        if (System.currentTimeMillis() >= controlsUntil) controlsVisible = false
    }
    LaunchedEffect(numberEntry) {
        if (numberEntry.isEmpty()) return@LaunchedEffect
        delay(NUMBER_ENTRY_MS)
        val target = numberEntry.toIntOrNull()
        numberEntry = ""
        val i = channels.indexOfFirst { it.number == target }
        if (i >= 0) tune(i)
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }

    // Leaving live TV puts the window back how it was, so full screen never outlives the video.
    val wasFullscreen = remember { window.isFullscreen }
    DisposableEffect(window) {
        onDispose { if (!wasFullscreen && window.isFullscreen) window.setFullscreen(false) }
    }
    LaunchedEffect(minimized) {
        if (minimized) {
            overlay = LiveOverlay.None
            numberEntry = ""
            if (!wasFullscreen && window.isFullscreen) window.setFullscreen(false)
        } else {
            showControls()
        }
    }

    BackHandler(enabled = !minimized) {
        when {
            overlay != LiveOverlay.None -> overlay = LiveOverlay.None
            else -> exitToGuide()
        }
    }

    val current = channels.getOrNull(index)
    LaunchedEffect(current) { LiveSession.playing = current }
    LaunchedEffect(loadGeneration) { LiveSession.ready = false }
    LaunchedEffect(loaded, buffering, failed) {
        if (failed != null) LiveSession.ready = false else if (loaded && !buffering) LiveSession.ready = true
    }
    // Watched for a while, full screen: it goes in Recently watched.
    LaunchedEffect(current?.id, minimized) {
        if (minimized || current == null) return@LaunchedEffect
        delay(8_000)
        repo.markWatched(current)
    }
    // On the Live page the picture dissolves into it. Nothing can be drawn over the native window,
    // so mpv does the fading itself.
    val fade = minimized && LiveSession.faded
    LaunchedEffect(fade, loaded) { player.setProperty("glsl-shaders", if (fade) edgeFadeShader() else "") }
    // The show's artwork gives way to it gently.
    val shown = !LiveSession.slotHidden
    LaunchedEffect(fade, shown) {
        if (!fade) return@LaunchedEffect
        if (!shown) player.setProperty("glsl-shader-opts", "reveal=0")
        else animate(0f, 1f, animationSpec = tween(REVEAL_MS)) { v, _ -> player.setProperty("glsl-shader-opts", "reveal=%.3f".format(java.util.Locale.ROOT, v)) }
    }
    val programs = current?.epgId?.let { nowNext[it] }.orEmpty()
    val onNow = programs.firstOrNull { it.isAiring(now) }
    val upNext = programs.firstOrNull { it.start >= (onNow?.stop ?: now) }

    // Commercials during football (FootballBreaks.kt): cover the picture and mute until the game is
    // back, with the live picture small in a corner. Enter ("show the game") uncovers it, and it
    // stays that way until the game has been on for a while.
    val football = rememberFootballStatus(
        vision = footballVision,
        enabled = config.hideFootballAds,
        channelKey = current?.let { "${it.playlistId}:${it.key}" },
        generation = loadGeneration,
        player = player,
    )
    var showAnyway by remember(current?.id) { mutableStateOf(false) }
    LaunchedEffect(football.commercial, showAnyway) {
        if (football.commercial || !showAnyway) return@LaunchedEffect
        delay(20_000)
        showAnyway = false
    }
    val covered = football.commercial && !showAnyway && !minimized && failed == null && current != null
    LaunchedEffect(muted, covered, fade) { player.setProperty("mute", if (muted || covered || fade) "yes" else "no") }
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(covered, overlaySize) {
        val margins = if (covered) with(density) { previewMargins(overlaySize) } else null
        listOf("left", "right", "top", "bottom").forEachIndexed { i, side ->
            player.setProperty("video-margin-ratio-$side", "%.4f".format(java.util.Locale.ROOT, margins?.get(i) ?: 0.0))
        }
    }
    fun showGame() {
        com.logan.shieldmedia.platform.Log.i("Football", "Shown again by hand")
        showAnyway = true
    }

    fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (overlay != LiveOverlay.None) return false
        val ch = event.utf16CodePoint.toChar()
        when {
            covered && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> showGame()
            ch.isDigit() -> if (numberEntry.length < 5) numberEntry += ch
            event.key == Key.DirectionUp -> tune(index + upStep)
            event.key == Key.DirectionDown -> tune(index - upStep)
            event.key == Key.PageUp || event.key == Key.ChannelUp -> tune(index + 1)
            event.key == Key.PageDown || event.key == Key.ChannelDown -> tune(index - 1)
            event.key == Key.Backspace || event.key == Key.LastChannel -> if (lastIndex >= 0) tune(lastIndex)
            event.key == Key.Enter || event.key == Key.NumPadEnter -> overlay = LiveOverlay.Channels
            event.key == Key.Spacebar || event.key == Key.K || event.key == Key.MediaPlayPause -> togglePause()
            event.key == Key.MediaPlay -> if (paused) togglePause() else showControls()
            event.key == Key.MediaPause -> if (!paused) togglePause() else showControls()
            event.key == Key.DirectionLeft || event.key == Key.J || event.key == Key.MediaRewind -> seekBy(-10_000)
            event.key == Key.DirectionRight || event.key == Key.L || event.key == Key.MediaFastForward -> seekBy(30_000)
            event.key == Key.MoveEnd -> if (timeshifted) goLive() else showControls()
            event.key == Key.I -> statsVisible = !statsVisible
            event.key == Key.F -> window.toggleFullscreen()
            event.key == Key.M -> { muted = !muted; showControls() }
            ch == '+' || ch == '=' -> { volume = (volume + 5).coerceAtMost(100); muted = false; showControls() }
            ch == '-' -> { volume = (volume - 5).coerceAtLeast(0); showControls() }
            else -> return false
        }
        return true
    }

    val footballInfo by androidx.compose.runtime.rememberUpdatedState(football.info)
    LaunchedEffect(statsVisible) {
        while (statsVisible) {
            val snap = mpvStats(player)
            val more = listOfNotNull(channels.getOrNull(index)?.let { "Channel" to "${it.number}  ${it.name}" }, footballInfo?.let { "Football" to it })
            statsSnapshot = PlaybackStats(more + snap.lines)
            delay(1_000)
        }
    }

    // Full screen, or in the guide's window (off to the side while a panel covers that: the
    // picture is a native window, and nothing can be drawn over it), zooming between the two.
    val placement = livePlacement(minimized)
    Box(placement.background(Color.Black)) {
        VideoSurface(player, Modifier.fillMaxSize())
    }

    if (!minimized) VideoOverlay(onKeyEvent = ::onKey) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { overlaySize = it }
                .onPointerEvent(PointerEventType.Move) { e ->
                    // Only real movement counts (Windows also reports a "move" on going full
                    // screen or hiding the cursor, which kept the controls up).
                    val at = e.changes.first().position
                    val last = lastPointer
                    if (last == null || (at - last).getDistance() > 3f) {
                        lastPointer = at
                        showControls()
                    }
                }
                // A click (on a button or anywhere) is activity too: the controls stay up after it.
                .onPointerEvent(PointerEventType.Press) { showControls() }
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val dy = e.changes.first().scrollDelta.y
                    volume = (volume - (dy * 5).toInt()).coerceIn(0, 100)
                    muted = false
                    showControls()
                }
                .onPointerEvent(PointerEventType.Press) { e ->
                    if (e.button == PointerButton.Secondary) overlay = LiveOverlay.Options
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (overlay != LiveOverlay.None) overlay = LiveOverlay.None else showControls() },
                        onDoubleTap = { window.toggleFullscreen() },
                    )
                }
                .then(if (!controlsVisible && overlay == LiveOverlay.None) Modifier.pointerHoverIcon(HiddenPointer) else Modifier),
        ) {
            AnimatedVisibility(visible = covered, enter = fadeIn(tween(350)), exit = fadeOut(tween(300))) {
                current?.let { CommercialCover(it, onNow?.title, onShowGame = ::showGame) }
            }
            if ((buffering || !loaded) && failed == null && current != null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(channelLogo(current.logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(160.dp, 90.dp))
                    Spinner(Modifier.padding(top = 20.dp))
                }
            }
            failed?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.titleMedium,
                    color = ShieldColors.OnSurfaceMuted,
                    modifier = Modifier.align(Alignment.Center).background(ShieldColors.Surface, RoundedCornerShape(12.dp)).padding(24.dp),
                )
            }

            AnimatedVisibility(
                visible = controlsVisible && overlay == LiveOverlay.None,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(300)),
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OsdVectorButton(Icons.AutoMirrored.Filled.ArrowBack, "Back to the guide", ::exitToGuide)
                    Text(filter.label, style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Spacer(Modifier.weight(1f))
                    VolumeControl(volume, muted, onVolume = { volume = it; muted = false }, onToggleMute = { muted = !muted })
                    OsdVectorButton(Icons.AutoMirrored.Filled.List, "Channels", { overlay = LiveOverlay.Channels })
                    OsdButton(ShieldIcons.Subtitles, "Audio and subtitles", { overlay = LiveOverlay.Options })
                    OsdButton(ShieldIcons.Info, "Stream info", { statsVisible = !statsVisible })
                    OsdVectorButton(if (window.isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Full screen", { window.toggleFullscreen() })
                }
            }

            val snapshot = statsSnapshot
            if (statsVisible && snapshot != null && overlay == LiveOverlay.None) {
                StatsOverlay(snapshot, Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 32.dp))
            }

            AnimatedVisibility(
                visible = controlsVisible && current != null && overlay == LiveOverlay.None,
                enter = slideInVertically(tween(220)) { it / 4 } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(160)) { it / 4 } + fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                if (current != null) {
                    InfoBanner(current, onNow, upNext, now) {
                        TimeshiftBar(
                            paused = paused,
                            timeshifted = timeshifted,
                            behindMs = (cacheEnd - position - config.liveBufferMs).coerceAtLeast(0),
                            onPause = ::togglePause,
                            onBack = { seekBy(-10_000) },
                            onForward = { seekBy(30_000) },
                            onLive = ::goLive,
                        )
                    }
                }
            }

            if (numberEntry.isNotEmpty()) {
                Text(
                    numberEntry,
                    fontSize = 56.sp,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(40.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }

            AnimatedVisibility(
                visible = overlay == LiveOverlay.Channels,
                enter = slideInHorizontally(tween(250)) { -it / 3 } + fadeIn(tween(200)),
                exit = slideOutHorizontally(tween(200)) { -it / 3 } + fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                MiniGuide(
                    channels = channels,
                    currentIndex = index,
                    nowNext = nowNext,
                    now = now,
                    filterLabel = filter.label,
                    onPick = {
                        tune(it)
                        overlay = LiveOverlay.None
                    },
                )
            }

            AnimatedVisibility(
                visible = overlay == LiveOverlay.Options,
                enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
                exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                OptionsPanel(
                    title = "Audio & subtitles",
                    rows = buildList {
                        add(PanelRow.Header("Audio"))
                        tracks.audioOptions().forEach { o ->
                            add(PanelRow.Option(o.title, o.detail, o.selected) { o.id?.let(player::selectAudio); overlay = LiveOverlay.None })
                        }
                        add(PanelRow.Header("Audio delay"))
                        AUDIO_DELAY_STEPS.forEach { ms ->
                            add(PanelRow.Option(if (ms == 0) "Off" else "%+d ms".format(ms), null, audioDelayMs == ms) { audioDelayMs = ms })
                        }
                        add(PanelRow.Header("Subtitles"))
                        tracks.subtitleOptions().forEach { o ->
                            add(PanelRow.Option(o.title, o.detail, o.selected) { player.selectSubtitle(o.id); overlay = LiveOverlay.None })
                        }
                    },
                    emptyText = "No tracks",
                )
            }
        }
    }
}

/**
 * Pause and rewind: back 10 s, play/pause, ahead 30 s, and where playback is: LIVE, or how far
 * behind live (with Go live).
 */
@Composable
private fun TimeshiftBar(
    paused: Boolean,
    timeshifted: Boolean,
    behindMs: Long,
    onPause: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onLive: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OsdVectorButton(Icons.Filled.Replay10, "Back 10 seconds (←)", onBack)
        OsdVectorButton(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (paused) "Play (Space)" else "Pause (Space)", onPause)
        OsdVectorButton(Icons.Filled.Forward30, "Ahead 30 seconds (→)", onForward)
        Spacer(Modifier.width(12.dp))
        if (!timeshifted) {
            Box(Modifier.size(10.dp).background(Color(0xFFE53935), androidx.compose.foundation.shape.CircleShape))
            Text("LIVE", style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.padding(start = 6.dp))
        } else {
            val behind = if (behindMs >= 5_000) "${formatBehind(behindMs)} behind live" else "Just behind live"
            Text(
                if (paused) "Paused  ·  $behind" else behind,
                style = MaterialTheme.typography.labelLarge,
                color = ShieldColors.OnSurfaceMuted,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "Go live",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                modifier = Modifier
                    .background(Color(0xFFE53935).copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                    .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                    .pointerInput(Unit) { detectTapGestures { onLive() } }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

private fun formatBehind(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun InfoBanner(channel: Channel, onNow: Program?, upNext: Program?, now: Long, extra: @Composable () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .padding(start = 48.dp, end = 48.dp, top = 80.dp, bottom = 36.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Box(
            Modifier.size(width = 150.dp, height = 84.dp).background(ShieldColors.Surface.copy(alpha = 0.8f), RoundedCornerShape(10.dp)).padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(channelLogo(channel.logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${channel.number}", style = MaterialTheme.typography.titleLarge, color = ShieldColors.Accent)
                Text(channel.name, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (channel.favorite) ShieldIcon(ShieldIcons.Heart, contentDescription = "Favorite", size = 18.dp, tint = ShieldColors.Accent)
            }
            if (onNow != null) {
                Text(onNow.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(formatClock(onNow.start), style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceMuted)
                    Box(Modifier.weight(1f).height(4.dp).background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(onNow.progress(now)).height(4.dp).background(ShieldColors.Accent, RoundedCornerShape(2.dp)))
                    }
                    Text(formatClock(onNow.stop), style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceMuted)
                }
            } else {
                Text("No guide information", style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurfaceMuted)
            }
            upNext?.let {
                Text(
                    "Next  ${formatClock(it.start)}  ${it.title}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ShieldColors.OnSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            extra()
        }
    }
}

/** Channel list over the picture: what's on everywhere, without leaving the channel. */
@Composable
private fun MiniGuide(
    channels: List<Channel>,
    currentIndex: Int,
    nowNext: Map<String, List<Program>>,
    now: Long,
    filterLabel: String,
    onPick: (Int) -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 3).coerceAtLeast(0))
    Column(
        Modifier
            .fillMaxHeight()
            .width(480.dp)
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.94f), Color.Black.copy(alpha = 0.8f))))
            // Clicks inside the list stay in the list.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(top = 32.dp, start = 20.dp, end = 12.dp),
    ) {
        Text(filterLabel, style = MaterialTheme.typography.titleLarge, color = ShieldColors.OnSurface, modifier = Modifier.padding(start = 16.dp, bottom = 12.dp))
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(channels, key = { _, ch -> ch.id }) { i, ch ->
                val onNow = ch.epgId?.let { nowNext[it] }?.firstOrNull { it.isAiring(now) }
                ShieldListItem(
                    selected = i == currentIndex,
                    onClick = { onPick(i) },
                    leadingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${ch.number}", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, modifier = Modifier.width(38.dp))
                            AsyncImage(channelLogo(ch.logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(48.dp, 30.dp))
                        }
                    },
                    headlineContent = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(onNow?.title ?: "No guide information", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                )
            }
        }
    }
}

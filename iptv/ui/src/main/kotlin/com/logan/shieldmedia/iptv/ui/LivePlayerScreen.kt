package com.logan.shieldmedia.iptv.ui

import android.text.format.DateFormat
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.logan.shieldmedia.designsystem.ShieldListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Program
import com.logan.shieldmedia.player.AudioDelay
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.AudioTap
import com.logan.shieldmedia.player.LiveTimeshift
import com.logan.shieldmedia.player.PlayerFactory
import com.logan.shieldmedia.player.audioOptions
import com.logan.shieldmedia.player.selectTrack
import com.logan.shieldmedia.player.subtitleOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Date

private const val BANNER_MS = 4_000L
private const val REVEAL_MS = 500
private const val NUMBER_ENTRY_MS = 1_400L
private const val MAX_RETRIES = 6
/** After "watch anyway", how long OK again means "not a commercial". */
private const val NOT_COMMERCIAL_WINDOW_MS = 6_000L

private enum class LiveOverlay { None, Channels, Options }

/**
 * Full-screen live TV. One player instance for the whole session so changing channel only swaps
 * the media item — the fastest zap the hardware allows.
 *
 * Remote: Up/Down or CH+/CH- change channel · OK opens the channel list · hold OK for audio and
 * subtitles · digits jump to a channel number · Left/Right show what's on.
 *
 * Pause and rewind: the channel is recorded as it plays ([LiveTimeshift]). Play/Pause pauses (the
 * recording carries on) · Rewind / Fast forward, or Left/Right while the banner is up, go back
 * 10 s / ahead 30 s · ahead past live goes back to live.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LivePlayerScreen(
    repo: IptvRepository,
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
    val context = LocalContext.current
    val audioDelay = remember { AudioDelay() }
    var audioDelayMs by remember { mutableIntStateOf(0) }
    // A copy of the audio, for commercial detection (CommercialBreaks.kt).
    val audioTap = remember { AudioTap() }
    val player = remember { PlayerFactory.create(context, config.copy(autoFrameRate = false), live = true, audioDelay = audioDelay, audioTap = audioTap) }
    // The channel as it's recorded, for pause and rewind: up to 2 GB, or a third of the free space.
    val timeshift = remember {
        val dir = java.io.File(context.cacheDir, "timeshift")
        LiveTimeshift(dir, config.userAgent, maxBytes = minOf(2L shl 30, context.cacheDir.usableSpace / 3))
    }
    // Where the player's current source starts in the recording, and where playback is now.
    var openedAt by remember { mutableStateOf(LiveTimeshift.Point(0, 0)) }
    var playingMs by remember { mutableLongStateOf(0L) }
    var liveMs by remember { mutableLongStateOf(0L) }
    var heardUpToMs by remember { mutableLongStateOf(0L) }
    var paused by remember { mutableStateOf(false) }
    // Paused or rewound since tuning in (or going back to live).
    var timeshifted by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var index by remember { mutableIntStateOf(-1) }
    var lastIndex by remember { mutableIntStateOf(-1) }
    val nowNext = remember { mutableStateMapOf<String, List<Program>>() }

    var buffering by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var retries by remember { mutableIntStateOf(0) }
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    var bannerUntil by remember { mutableLongStateOf(0L) }
    var bannerVisible by remember { mutableStateOf(true) }
    var numberEntry by remember { mutableStateOf("") }
    var overlay by remember { mutableStateOf(LiveOverlay.None) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var longPressHandled by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val rootFocus = remember { FocusRequester() }
    val upStep = remember { if (repo.upIsNextChannel) 1 else -1 }
    val scope = rememberCoroutineScope()
    var reconnectJob by remember { mutableStateOf<Job?>(null) }
    var peeking by remember { mutableStateOf(false) }
    var peekedAt by remember { mutableLongStateOf(0L) }
    // Counts stream opens (tunes and reconnects): commercial detection starts over on each.
    var loadGeneration by remember { mutableIntStateOf(0) }

    fun showBanner() {
        bannerUntil = System.currentTimeMillis() + BANNER_MS
        bannerVisible = true
    }

    /** Plays the recording from [point]. */
    fun playFrom(point: LiveTimeshift.Point) {
        openedAt = point
        loadGeneration++
        buffering = true
        player.setMediaSource(timeshift.mediaSource(point))
        player.prepare()
        player.playWhenReady = true
    }

    /**
     * After [afterMs]: carries on from where playback was, or, if the recording itself gave up,
     * connects to the channel again (a new recording).
     */
    fun reconnect(afterMs: Long) {
        val channel = channels.getOrNull(index) ?: return
        reconnectJob?.cancel()
        buffering = true
        reconnectJob = scope.launch {
            delay(afterMs)
            if (timeshift.failed) {
                timeshift.start(channel.streamUrl)
                timeshifted = false
                heardUpToMs = 0
                playFrom(timeshift.startPoint())
            } else {
                playFrom(timeshift.pointAt(playingMs) ?: timeshift.startPoint())
            }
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
        buffering = true
        LiveSession.ready = false
        val channel = channels[wrapped]
        timeshift.start(channel.streamUrl)
        timeshifted = false
        heardUpToMs = 0
        playingMs = 0
        playFrom(timeshift.startPoint())
        showBanner()
    }

    /** Back to live: the newest of the recording, with the usual start buffer. */
    fun goLive() {
        timeshifted = false
        playFrom(timeshift.pointBehindLive(config.liveBufferMs.toLong()) ?: timeshift.startPoint())
        showBanner()
    }

    /** Back or ahead in what's been recorded since tuning in; ahead as far as live. */
    fun seekBy(deltaMs: Long) {
        if (deltaMs > 0 && !timeshifted) return showBanner()
        val target = playingMs + deltaMs
        if (deltaMs > 0 && target >= timeshift.liveMs - config.liveBufferMs - 1_000) return goLive()
        timeshifted = true
        playFrom(timeshift.pointAt(target) ?: timeshift.startPoint())
        showBanner()
    }

    fun togglePause() {
        if (player.playWhenReady) {
            timeshifted = true
            player.pause()
        } else {
            player.play()
        }
        showBanner()
    }

    /** The end of what one connection recorded: carry on into the next (after a reconnect). */
    fun onRecordingEnded() {
        val next = timeshift.nextRunAfter(openedAt.offset)
        when {
            next != null -> playFrom(next)
            else -> retryOrFail()
        }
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

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) retries = 0
                // A live stream never really ends; the server closed the connection. Without this the
                // picture would sit frozen on the last frame.
                if (state == Player.STATE_ENDED) onRecordingEnded()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                paused = !playWhenReady
            }

            override fun onRenderedFirstFrame() {
                LiveSession.ready = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) videoAspect = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                tracksVersion++
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                } else {
                    retryOrFail()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            timeshift.stop()
        }
    }

    // Where playback is in the recording, and how much has been heard (a rewind replays it).
    LaunchedEffect(player) {
        while (true) {
            playingMs = openedAt.timeMs + player.currentPosition
            liveMs = timeshift.liveMs
            if (playingMs > heardUpToMs) heardUpToMs = playingMs
            delay(500)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val isMinimized by androidx.compose.runtime.rememberUpdatedState(minimized)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // Full screen pauses (and keeps recording); the guide's window just ends.
                if (isMinimized) {
                    LiveSession.close()
                } else {
                    timeshifted = true
                    player.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(bannerUntil, paused) {
        // Paused: the banner stays up, showing how far behind live it is.
        if (paused) return@LaunchedEffect
        delay((bannerUntil - System.currentTimeMillis()).coerceAtLeast(0))
        if (System.currentTimeMillis() >= bannerUntil) bannerVisible = false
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
    LaunchedEffect(overlay, minimized) {
        if (overlay == LiveOverlay.None && !minimized) {
            withFrameNanos { }
            runCatching { rootFocus.requestFocus() }
        }
    }
    LaunchedEffect(minimized) {
        if (minimized) {
            overlay = LiveOverlay.None
            numberEntry = ""
        } else {
            showBanner()
        }
    }

    BackHandler(enabled = !minimized) {
        if (overlay != LiveOverlay.None) overlay = LiveOverlay.None else onExit()
    }

    val current = channels.getOrNull(index)
    LaunchedEffect(current) { LiveSession.playing = current }
    LaunchedEffect(failed) { if (failed != null) LiveSession.ready = false }
    // Watched for a while: it leads "Continue watching live".
    LaunchedEffect(current?.id, minimized) {
        if (minimized || current == null) return@LaunchedEffect
        delay(8_000)
        repo.markWatched(current)
    }
    // On the Live page the picture fades in from the show's artwork and dissolves into the page.
    val onLivePage = minimized && LiveSession.faded
    val reveal = remember { Animatable(1f) }
    LaunchedEffect(onLivePage, LiveSession.slotHidden) {
        when {
            !onLivePage -> reveal.snapTo(1f)
            LiveSession.slotHidden -> reveal.snapTo(0f)
            else -> reveal.animateTo(1f, tween(REVEAL_MS))
        }
    }
    val programs = current?.epgId?.let { nowNext[it] }.orEmpty()
    val onNow = programs.firstOrNull { it.isAiring(now) }
    val upNext = programs.firstOrNull { it.start >= (onNow?.stop ?: now) }

    // Commercial breaks (CommercialBreaks.kt): cover the picture and mute until the show is back.
    // OK during a break ("watch anyway") uncovers it until the next one; OK again soon after
    // says it wasn't a commercial, and it's never hidden again.
    // Not while replaying something already heard after a rewind: a repeat it has just heard
    // would look like a commercial.
    val replaying = playingMs < heardUpToMs - 2_000
    val breakAds = rememberCommercialBreak(
        enabled = config.hideCommercials && !replaying,
        channelKey = current?.let { "${it.playlistId}:${it.key}" },
        generation = loadGeneration,
        tap = audioTap,
    )
    val inBreak = breakAds.isNotEmpty()
    LaunchedEffect(inBreak) { if (!inBreak) peeking = false }
    val covered = inBreak && !peeking && failed == null
    var hintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(peeking, peekedAt) {
        hintVisible = peeking
        if (peeking) {
            delay(NOT_COMMERCIAL_WINDOW_MS)
            hintVisible = false
        }
    }
    LaunchedEffect(covered, onLivePage) { player.volume = if (covered || onLivePage) 0f else 1f }

    // Full screen, or in the guide's window (off to the side while a panel covers that),
    // zooming between the two.
    val placement = livePlacement(minimized)
    Box(
        placement
            // The video surface "punches a hole" through everything drawn before it, as far as
            // its clip goes: unclipped, the whole guide went black around the window.
            .clipToBounds()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (minimized || overlay != LiveOverlay.None) return@onPreviewKeyEvent false
                val isCenter = event.key == Key.DirectionCenter || event.key == Key.Enter
                if (isCenter) {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 1) {
                        overlay = LiveOverlay.Options
                        longPressHandled = true
                    }
                    if (event.type == KeyEventType.KeyUp) {
                        if (!longPressHandled) {
                            when {
                                covered -> {
                                    peeking = true
                                    peekedAt = System.currentTimeMillis()
                                }
                                hintVisible && inBreak -> {
                                    val ids = breakAds
                                    scope.launch(Dispatchers.Default) { Commercials.detector(context).notCommercial(ids) }
                                    hintVisible = false
                                }
                                else -> overlay = LiveOverlay.Channels
                            }
                        }
                        longPressHandled = false
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val digit = event.nativeKeyEvent.number.takeIf { it.isDigit() }
                when {
                    digit != null -> {
                        if (numberEntry.length < 5) numberEntry += digit
                        true
                    }
                    event.key == Key.DirectionUp -> { tune(index + upStep); true }
                    event.key == Key.DirectionDown -> { tune(index - upStep); true }
                    // Dedicated channel keys always mean what they say.
                    event.key == Key.ChannelUp -> { tune(index + 1); true }
                    event.key == Key.ChannelDown -> { tune(index - 1); true }
                    event.key == Key.LastChannel -> { if (lastIndex >= 0) tune(lastIndex); true }
                    event.key == Key.MediaPlayPause -> { togglePause(); true }
                    event.key == Key.MediaPlay -> { if (paused) togglePause() else showBanner(); true }
                    event.key == Key.MediaPause -> { if (!paused) togglePause() else showBanner(); true }
                    event.key == Key.MediaRewind -> { seekBy(-10_000); true }
                    event.key == Key.MediaFastForward -> { seekBy(30_000); true }
                    // Left/Right show what's on; while it's showing, they go back and ahead.
                    event.key == Key.DirectionLeft -> { if (bannerVisible) seekBy(-10_000) else showBanner(); true }
                    event.key == Key.DirectionRight -> { if (bannerVisible) seekBy(30_000) else showBanner(); true }
                    event.key == Key.Info -> {
                        showBanner()
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable(enabled = !minimized),
    ) {
        // During a covered break the picture keeps playing (muted) as a small preview; the cover
        // leaves a window over exactly this spot (CommercialBreaks.kt).
        Box(
            if (covered && current != null && !minimized) {
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = PreviewMargin, bottom = PreviewMargin)
                    .size(PreviewWidth, PreviewHeight)
            } else {
                Modifier.fillMaxSize()
            },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        keepScreenOn = true
                        player.setVideoSurfaceView(this)
                    }
                },
                modifier = Modifier.aspectRatio(videoAspect),
            )
        }

        if (onLivePage) {
            Box(Modifier.fillMaxSize().liveEdges()) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - reveal.value }.background(ShieldColors.Background)) {
                    AsyncImage(LiveSession.artwork, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
        }

        AnimatedVisibility(visible = covered && current != null && !minimized, enter = fadeIn(tween(350)), exit = fadeOut(tween(700))) {
            current?.let { CommercialCover(it, onNow?.title) }
        }
        if (minimized && covered) {
            Text(
                "Commercial",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        AnimatedVisibility(
            visible = hintVisible && inBreak && !minimized,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp),
        ) {
            NotCommercialHint()
        }

        if (buffering && failed == null && current != null && minimized) {
            if (!onLivePage) Spinner(Modifier.align(Alignment.Center))
        } else if (buffering && failed == null && current != null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                AsyncImage(current.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(160.dp, 90.dp))
                Spinner(Modifier.padding(top = 20.dp))
            }
        }
        failed?.let {
            Text(
                if (minimized) "Not available" else it,
                style = if (minimized) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.align(Alignment.Center).background(ShieldColors.Surface, RoundedCornerShape(12.dp)).padding(24.dp),
            )
        }

        AnimatedVisibility(
            visible = bannerVisible && current != null && overlay == LiveOverlay.None && !minimized,
            enter = slideInVertically(tween(220)) { it / 4 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(160)) { it / 4 } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            if (current != null) {
                InfoBanner(current, onNow, upNext, now) {
                    TimeshiftStatus(paused, timeshifted, behindMs = (liveMs - playingMs - config.liveBufferMs).coerceAtLeast(0))
                }
            }
        }

        if (numberEntry.isNotEmpty() && !minimized) {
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
            val audio = remember(tracksVersion) { player.audioOptions() }
            val subs = remember(tracksVersion) { player.subtitleOptions() }
            OptionsPanel(
                title = "Audio & subtitles",
                rows = buildList {
                    add(PanelRow.Header("Audio"))
                    audio.forEach { o ->
                        add(PanelRow.Option(o.title, o.detail, o.selected) { player.selectTrack(C.TRACK_TYPE_AUDIO, o); overlay = LiveOverlay.None })
                    }
                    add(PanelRow.Header("Audio delay"))
                    AudioDelay.STEPS.forEach { ms ->
                        add(
                            PanelRow.Option(if (ms == 0) "Off" else "%+d ms".format(ms), null, audioDelayMs == ms) {
                                audioDelayMs = ms
                                audioDelay.millis = ms
                            },
                        )
                    }
                    add(PanelRow.Header("Subtitles"))
                    subs.forEach { o ->
                        add(PanelRow.Option(o.title, o.detail, o.selected) { player.selectTrack(C.TRACK_TYPE_TEXT, o); overlay = LiveOverlay.None })
                    }
                },
                emptyText = "No tracks",
            )
        }
    }
}

/** LIVE, or paused / how far behind live (Fast forward catches up). */
@Composable
private fun TimeshiftStatus(paused: Boolean, timeshifted: Boolean, behindMs: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!timeshifted) {
            Box(Modifier.size(10.dp).background(Color(0xFFE53935), androidx.compose.foundation.shape.CircleShape))
            Text("LIVE", style = MaterialTheme.typography.labelLarge, color = Color.White)
        } else {
            val s = behindMs / 1000
            val behind = when {
                s < 5 -> "Just behind live"
                s >= 3600 -> "%d:%02d:%02d behind live".format(s / 3600, s / 60 % 60, s % 60)
                else -> "%d:%02d behind live".format(s / 60, s % 60)
            }
            Text(
                (if (paused) "Paused  ·  $behind" else behind) + "  ·  Fast forward to catch up",
                style = MaterialTheme.typography.labelLarge,
                color = ShieldColors.OnSurfaceMuted,
            )
        }
    }
}

@Composable
private fun InfoBanner(channel: Channel, onNow: Program?, upNext: Program?, now: Long, extra: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val timeFormat = remember { DateFormat.getTimeFormat(context) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .padding(start = 56.dp, end = 56.dp, top = 80.dp, bottom = 40.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Box(
            Modifier.size(width = 150.dp, height = 84.dp).background(ShieldColors.Surface.copy(alpha = 0.8f), RoundedCornerShape(10.dp)).padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(channel.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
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
                    Text(timeFormat.format(Date(onNow.start)), style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceMuted)
                    Box(Modifier.weight(1f).height(4.dp).background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(onNow.progress(now)).height(4.dp).background(ShieldColors.Accent, RoundedCornerShape(2.dp)))
                    }
                    Text(timeFormat.format(Date(onNow.stop)), style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceMuted)
                }
            } else {
                Text("No guide information", style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurfaceMuted)
            }
            upNext?.let {
                Text(
                    "Next  ${timeFormat.format(Date(it.start))}  ${it.title}",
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
@OptIn(ExperimentalTvMaterial3Api::class)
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
    val currentFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { currentFocus.requestFocus() }
    }
    Column(
        Modifier
            .fillMaxHeight()
            .width(520.dp)
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Black.copy(alpha = 0.75f))))
            .padding(top = 36.dp, start = 24.dp, end = 16.dp)
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup(),
    ) {
        Text(filterLabel, style = MaterialTheme.typography.titleLarge, color = ShieldColors.OnSurface, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(channels, key = { _, ch -> ch.id }) { i, ch ->
                val onNow = ch.epgId?.let { nowNext[it] }?.firstOrNull { it.isAiring(now) }
                ShieldListItem(
                    selected = i == currentIndex,
                    onClick = { onPick(i) },
                    leadingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${ch.number}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(34.dp))
                            AsyncImage(ch.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(48.dp, 30.dp))
                        }
                    },
                    headlineContent = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(onNow?.title ?: "No guide information", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    modifier = if (i == currentIndex) Modifier.focusRequester(currentFocus) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun Spinner(modifier: Modifier = Modifier) {
    val angle by rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing)),
        label = "angle",
    )
    Canvas(modifier.size(44.dp)) {
        drawArc(Color.White.copy(alpha = 0.85f), angle, 270f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}

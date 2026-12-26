package com.logan.shieldmedia.player.mpv

import com.logan.shieldmedia.player.mpv.Libmpv.Companion.END_EOF
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.END_ERROR
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_END_FILE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_FILE_LOADED
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_PLAYBACK_RESTART
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_PROPERTY_CHANGE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_SHUTDOWN
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.EVENT_START_FILE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.FORMAT_DOUBLE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.FORMAT_FLAG
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.FORMAT_INT64
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.FORMAT_NONE
import com.logan.shieldmedia.iptv.football.shrinkFrame
import com.sun.jna.Memory
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** An audio or subtitle (or video) track as mpv lists it. */
data class MpvTrack(
    val id: Int,
    val type: String,
    val title: String?,
    val lang: String?,
    val codec: String?,
    val channels: Int?,
    val selected: Boolean,
    val isDefault: Boolean,
    val external: Boolean,
)

/** Where the picture goes. */
enum class MpvOutput {
    /** Into a native window ([VideoSurface]): full quality, HDR, hardware decoding. */
    Window,
    /** Into Compose images ([VideoFrameImage]): for video under other content. */
    Frames,
    /** No picture at all (music, narration). */
    Audio,
}

sealed interface MpvEnd {
    data object Finished : MpvEnd
    data class Failed(val message: String) : MpvEnd
}

/** How long a pause/play request outranks mpv's reports of the state from before it. */
private const val PAUSE_CONFIRM_NS = 1_500_000_000L

/**
 * One libmpv instance, wrapped for Compose: everything the UI shows is a [StateFlow], updated
 * from mpv's event thread. Video goes into a native window handle given to [attach] (mpv draws
 * with Direct3D 11 straight into it, which is what makes HDR and smooth 4K possible); an
 * audio-only player never attaches and runs with no video output at all.
 *
 * Calls made before the player is attached are queued and run once it is.
 */
class MpvPlayer(
    /** Extra mpv options for this player, applied before it starts (e.g. "user-agent"). */
    private val options: Map<String, String> = emptyMap(),
    private val output: MpvOutput = MpvOutput.Window,
    /** [MpvOutput.Window] only: upscale videos smaller than the screen with NVIDIA RTX Video Super Resolution. */
    private val rtxUpscale: Boolean = false,
) {
    private val lib get() = Libmpv.instance
    @Volatile private var ctx: Pointer? = null
    private var windowHandle: Long? = null
    /** The RTX upscaling factor in use; 1 means off. */
    @Volatile var upscaleFactor = 1.0
        private set
    private var eventThread: Thread? = null
    private val pending = ArrayList<(Pointer) -> Unit>()

    private val _position = MutableStateFlow(0L)
    private val _duration = MutableStateFlow(0L)
    private val _buffered = MutableStateFlow(0L)
    private val _paused = MutableStateFlow(false)
    private val _buffering = MutableStateFlow(true)
    private val _loaded = MutableStateFlow(false)
    private val _videoSize = MutableStateFlow<Pair<Int, Int>?>(null)
    private val _tracks = MutableStateFlow<List<MpvTrack>>(emptyList())
    private val _ended = MutableSharedFlow<MpvEnd>(extraBufferCapacity = 4)
    private var renderer: MpvFrames? = null
    private val _frames = MutableStateFlow<StateFlow<VideoFrame?>?>(null)

    /** Playback position in milliseconds. */
    val position: StateFlow<Long> = _position.asStateFlow()
    val duration: StateFlow<Long> = _duration.asStateFlow()
    /** How far ahead is downloaded (position + cache), in milliseconds. */
    val buffered: StateFlow<Long> = _buffered.asStateFlow()
    val paused: StateFlow<Boolean> = _paused.asStateFlow()
    /** Waiting for data: opening, seeking or the cache ran dry. */
    val buffering: StateFlow<Boolean> = _buffering.asStateFlow()
    /** A file has been opened and its first frame decoded. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()
    val videoSize: StateFlow<Pair<Int, Int>?> = _videoSize.asStateFlow()
    val tracks: StateFlow<List<MpvTrack>> = _tracks.asStateFlow()
    /** Fires when a file plays to the end or fails to open/play. */
    val ended: SharedFlow<MpvEnd> = _ended.asSharedFlow()

    /** Decoded pictures, for [MpvOutput.Frames] players. */
    val frames: StateFlow<StateFlow<VideoFrame?>?> = _frames.asStateFlow()

    init {
        if (output != MpvOutput.Window) attach(null)
    }

    /** Starts mpv; a [MpvOutput.Window] player draws into [windowHandle] (an HWND). */
    @Synchronized
    fun attach(windowHandle: Long?) {
        if (ctx != null || disposed) return
        val c = lib.mpv_create() ?: error("libmpv could not be created")
        fun opt(name: String, value: String) = lib.mpv_set_option_string(c, name, value)
        if (output == MpvOutput.Frames) {
            opt("vo", "libmpv")
            opt("hwdec", "auto-copy")
        } else if (windowHandle != null) {
            this.windowHandle = windowHandle
            upscaleFactor = 1.0
            opt("wid", windowHandle.toString())
            opt("vo", "gpu-next")
            opt("gpu-api", "d3d11")
            // RTX upscaling works on Direct3D 11 decoded frames, so ask for those first.
            opt("hwdec", if (rtxUpscale) "d3d11va,auto-safe" else "auto-safe")
            // With Windows HDR turned on, HDR and Dolby Vision go out as HDR; otherwise tone-mapped.
            opt("target-colorspace-hint", "yes")
            opt("video-sync", if (background) "audio" else "display-resample")
            opt("keepaspect", "yes")
            opt("background-color", "#000000")
        } else {
            opt("vo", "null")
            opt("vid", "no")
        }
        opt("idle", "yes")
        opt("keep-open", "no")
        opt("terminal", "no")
        opt("osc", "no")
        opt("osd-level", "0")
        opt("input-default-bindings", "no")
        opt("input-vo-keyboard", "no")
        opt("input-cursor", "no")
        opt("cursor-autohide", "no")
        opt("ytdl", "no")
        opt("cache", "yes")
        opt("demuxer-max-bytes", "400MiB")
        opt("demuxer-max-back-bytes", "100MiB")
        opt("demuxer-readahead-secs", "60")
        opt("network-timeout", "20")
        opt("sub-font", "Segoe UI Semibold")
        opt("sub-font-size", "44")
        opt("sub-border-size", "2.5")
        opt("sub-shadow-offset", "1")
        opt("sub-ass-override", "no")
        options.forEach { (k, v) -> opt(k, v) }
        // Troubleshooting: SHIELD_MPV_LOG=1 prints mpv's own log to the console.
        if (System.getenv("SHIELD_MPV_LOG") != null) {
            opt("terminal", "yes")
            opt("msg-level", "all=v")
        }
        check(lib.mpv_initialize(c) >= 0) { "libmpv failed to start" }

        observe(c, "time-pos", FORMAT_DOUBLE)
        observe(c, "duration", FORMAT_DOUBLE)
        observe(c, "demuxer-cache-time", FORMAT_DOUBLE)
        observe(c, "pause", FORMAT_FLAG)
        observe(c, "paused-for-cache", FORMAT_FLAG)
        observe(c, "seeking", FORMAT_FLAG)
        observe(c, "dwidth", FORMAT_INT64)
        observe(c, "dheight", FORMAT_INT64)
        observe(c, "track-list", FORMAT_NONE)

        if (output == MpvOutput.Frames) {
            renderer = MpvFrames(c) { _videoSize.value }.also { _frames.value = it.frames }
        }
        ctx = c
        eventThread = Thread({ eventLoop(c) }, "mpv-events").apply { isDaemon = true; start() }
        pending.forEach { it(c) }
        pending.clear()
        // Re-attached after the window was rebuilt (e.g. going full screen): carry on where it was.
        resumeAfterAttach?.let { (source, at) -> load(source.url, at, source.headers, source.startPaused || _paused.value) }
        resumeAfterAttach = null
    }

    private data class Source(val url: String, val headers: Map<String, String>, val startPaused: Boolean)
    private var lastSource: Source? = null
    private var resumeAfterAttach: Pair<Source, Long>? = null
    @Volatile private var disposed = false

    /**
     * The video window is going away but the player isn't done (Windows rebuilds windows when
     * switching to full screen): stop mpv now, and pick up at the same spot on the next [attach].
     */
    @Synchronized
    fun detach() {
        if (ctx == null || disposed) return
        resumeAfterAttach = lastSource?.let { it to _position.value }
        shutdown()
    }

    @Synchronized
    private fun withMpv(block: (Pointer) -> Unit) {
        ctx?.let(block) ?: pending.add(block)
    }

    private fun observe(c: Pointer, name: String, format: Int) {
        lib.mpv_observe_property(c, 0, name, format)
    }

    fun command(vararg args: String) = withMpv { lib.mpv_command(it, arrayOf(*args, null)) }

    fun setProperty(name: String, value: String) = withMpv { lib.mpv_set_property_string(it, name, value) }

    /** Reads a property right now (null before the player starts or when unavailable). */
    fun getProperty(name: String): String? {
        val c = ctx ?: return null
        val p = lib.mpv_get_property_string(c, name) ?: return null
        return try {
            p.getString(0, "UTF-8")
        } finally {
            lib.mpv_free(p)
        }
    }

    /** Opens [url], starting at [startMs]. [headers] go with every HTTP request. */
    fun load(url: String, startMs: Long = 0, headers: Map<String, String> = emptyMap(), startPaused: Boolean = false) {
        lastSource = Source(url, headers, startPaused)
        _loaded.value = false
        _buffering.value = true
        _position.value = startMs
        val opts = buildList {
            if (startMs > 0) add("start=${startMs / 1000.0}")
            if (headers.isNotEmpty()) {
                // mpv splits this list on commas; escape them inside values.
                add("http-header-fields=" + headers.entries.joinToString(",") { (k, v) -> "$k: ${v.replace(",", "\\,")}" })
            }
        }.joinToString(",")
        setPaused(startPaused)
        if (opts.isEmpty()) command("loadfile", url, "replace") else command("loadfile", url, "replace", "-1", opts)
    }

    fun play() = setPaused(false)
    fun pause() = setPaused(true)
    fun togglePause() = setPaused(!_paused.value)

    /**
     * Pauses or plays, and says so straight away: mpv confirms a moment later, and a watch-together
     * room that read the old state in between took it for the viewer pressing play (or pause) and
     * sent it to everyone, so two players could keep undoing each other.
     */
    private fun setPaused(paused: Boolean) {
        pauseRequest = paused
        pauseRequestedAt = System.nanoTime()
        _paused.value = paused
        setProperty("pause", if (paused) "yes" else "no")
    }

    /** The last pause/play asked for, until mpv agrees (or a moment has passed). */
    @Volatile private var pauseRequest: Boolean? = null
    @Volatile private var pauseRequestedAt = 0L
    fun stop() = command("stop")

    /** Exact seek to [ms]. */
    fun seekTo(ms: Long) {
        _position.value = ms.coerceAtLeast(0)
        command("seek", (ms.coerceAtLeast(0) / 1000.0).toString(), "absolute+exact")
    }

    fun setVolume(percent: Int) = setProperty("volume", percent.toString())

    @Volatile private var background = false
    private var dropsWhenHidden = 0L

    /**
     * Another app is in front (or this one is again). In front, frames are paced to the display
     * for the smoothest motion; behind a game that pacing goes wrong (the game, G-Sync or
     * FreeSync change the display's timing), so frames follow the audio clock instead.
     */
    fun setBackground(background: Boolean) {
        if (output != MpvOutput.Window || this.background == background) return
        this.background = background
        setProperty("video-sync", if (background) "audio" else "display-resample")
        val drops = (getProperty("frame-drop-count")?.toLongOrNull() ?: 0L) + (getProperty("mistimed-frame-count")?.toLongOrNull() ?: 0L)
        if (background) {
            dropsWhenHidden = drops
        } else if (ctx != null) {
            com.logan.shieldmedia.platform.Log.i("Player", "While in the background: ${drops - dropsWhenHidden} frames dropped or late")
        }
    }

    /**
     * The earliest point (ms) the cache can go back to from where playback is now, for live
     * streams (which can only be rewound within what's cached). Null when unknown.
     */
    fun seekableStartMs(): Long? {
        val state = getProperty("demuxer-cache-state") ?: return null
        return runCatching {
            val ranges = kotlinx.serialization.json.Json.parseToJsonElement(state)
                .let { it as kotlinx.serialization.json.JsonObject }["seekable-ranges"] as? kotlinx.serialization.json.JsonArray
                ?: return null
            val now = _position.value / 1000.0
            val spans = ranges.mapNotNull { r ->
                val o = r as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val start = (o["start"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
                val end = (o["end"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
                start to end
            }
            val span = spans.firstOrNull { (s, e) -> now in s..e } ?: spans.firstOrNull() ?: return null
            (span.first * 1000).toLong()
        }.getOrNull()
    }

    /** Held while mpv hands over a picture, so it isn't shut down in the middle of that. */
    private val pictureLock = Any()

    /** The video frame on now, made small ([shrinkFrame]); null when there isn't one. Not on the UI thread. */
    fun smallPicture(): ByteArray? = synchronized(pictureLock) {
        val c = ctx ?: return null
        val node = Memory(16).apply { clear() }
        // The video alone, at its own size: no subtitles, and no margins or fading from the window.
        if (lib.mpv_command_ret(c, arrayOf("screenshot-raw", "video", null), node) < 0) return null
        try {
            val entries = mpvNodeMap(node)
            val width = entries["w"]?.getLong(0)?.toInt() ?: return null
            val height = entries["h"]?.getLong(0)?.toInt() ?: return null
            val stride = entries["stride"]?.getLong(0) ?: return null
            val data = entries["data"]?.takeIf { it.getInt(8) == Libmpv.FORMAT_BYTE_ARRAY }?.getPointer(0) ?: return null
            val pixels = data.getPointer(0)
            if (width < 2 || height < 2 || data.getLong(8) < stride * (height - 1) + width * 4L) return null
            shrinkFrame(width, height) { row, into -> pixels.read(row * stride, into, 0, width * 4) }
        } finally {
            lib.mpv_free_node_contents(node)
        }
    }

    /** Picks an audio track by mpv id. */
    fun selectAudio(id: Int) = setProperty("aid", id.toString())

    /** Picks a subtitle track by mpv id; null turns subtitles off. */
    fun selectSubtitle(id: Int?) = setProperty("sid", id?.toString() ?: "no")

    /**
     * Stops playback and frees mpv. Blocks briefly: mpv has to let go of the video window
     * before that window is destroyed.
     */
    @Synchronized
    fun release() {
        disposed = true
        shutdown()
    }

    @Synchronized
    private fun shutdown() {
        val c = ctx ?: run {
            pending.clear()
            return
        }
        ctx = null
        renderer?.release()
        renderer = null
        lib.mpv_wakeup(c)
        eventThread?.join(2_000)
        synchronized(pictureLock) { }
        lib.mpv_terminate_destroy(c)
    }

    private fun eventLoop(c: Pointer) {
        // Ends once shutdown() has cleared ctx (it wakes this loop up).
        while (ctx === c) {
            val e = MpvEvent(lib.mpv_wait_event(c, -1.0))
            when (e.id) {
                EVENT_SHUTDOWN -> return
                EVENT_START_FILE -> {
                    _loaded.value = false
                    _buffering.value = true
                }
                EVENT_FILE_LOADED -> _loaded.value = true
                EVENT_PLAYBACK_RESTART -> _buffering.value = false
                EVENT_END_FILE -> e.data?.let { d ->
                    when (d.getInt(0)) {
                        END_EOF -> _ended.tryEmit(MpvEnd.Finished)
                        END_ERROR -> _ended.tryEmit(MpvEnd.Failed(lib.mpv_error_string(d.getInt(4))))
                    }
                }
                EVENT_PROPERTY_CHANGE -> e.data?.let { onProperty(MpvPropertyEvent(it)) }
            }
        }
    }

    private fun onProperty(p: MpvPropertyEvent) {
        val d = p.data
        fun double() = d?.takeIf { p.format == FORMAT_DOUBLE }?.getDouble(0)
        fun flag() = d?.takeIf { p.format == FORMAT_FLAG }?.getInt(0) == 1
        fun long() = d?.takeIf { p.format == FORMAT_INT64 }?.getLong(0)
        when (p.name) {
            "time-pos" -> double()?.let { _position.value = (it * 1000).toLong() }
            "duration" -> _duration.value = double()?.let { (it * 1000).toLong() } ?: 0L
            "demuxer-cache-time" -> double()?.let { _buffered.value = (it * 1000).toLong() }
            "pause" -> {
                val now = flag()
                val asked = pauseRequest
                // mpv reports changes in order, so one that disagrees with a fresh request is from
                // before it: not the player's state any more.
                val fresh = asked != null && System.nanoTime() - pauseRequestedAt < PAUSE_CONFIRM_NS
                if (asked == null || asked == now || !fresh) {
                    pauseRequest = null
                    _paused.value = now
                }
            }
            "paused-for-cache", "seeking" -> _buffering.value = flag() || getProperty("paused-for-cache") == "yes"
            "dwidth", "dheight" -> {
                val w = getProperty("dwidth")?.toIntOrNull()
                val h = getProperty("dheight")?.toIntOrNull()
                _videoSize.value = if (w != null && h != null && w > 0 && h > 0) w to h else null
                if (rtxUpscale && output == MpvOutput.Window) updateUpscale()
            }
            "track-list" -> _tracks.value = readTracks()
        }
    }

    /**
     * Has the GPU upscale the picture to fit the screen the video window is on, with NVIDIA's
     * RTX Video Super Resolution. Measured from the decoded size (before filters), so it settles
     * after one change. HDR is left alone: it goes out untouched instead.
     */
    private fun updateUpscale() {
        val w = getProperty("video-params/dw")?.toIntOrNull() ?: return
        val h = getProperty("video-params/dh")?.toIntOrNull() ?: return
        val hdr = getProperty("video-params/gamma") in setOf("pq", "hlg")
        val (sw, sh) = screenSize() ?: return
        val fit = minOf(sw.toDouble() / w, sh.toDouble() / h).coerceAtMost(4.0)
        val factor = if (hdr || fit < 1.05) 1.0 else Math.round(fit * 100) / 100.0
        if (factor == upscaleFactor) return
        upscaleFactor = factor
        setProperty("vf", if (factor > 1.0) "@rtx:d3d11vpp=scaling-mode=nvidia:scale=$factor" else "")
    }

    /** The video window's monitor, in pixels. */
    private fun screenSize(): Pair<Int, Int>? {
        val user32 = com.sun.jna.platform.win32.User32.INSTANCE
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(Pointer(windowHandle ?: return null))
        val info = com.sun.jna.platform.win32.WinUser.MONITORINFO()
        val monitor = user32.MonitorFromWindow(hwnd, com.sun.jna.platform.win32.WinUser.MONITOR_DEFAULTTONEAREST)
        if (!user32.GetMonitorInfo(monitor, info).booleanValue()) return null
        return with(info.rcMonitor) { (right - left) to (bottom - top) }
    }

    private fun readTracks(): List<MpvTrack> {
        val count = getProperty("track-list/count")?.toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { i ->
            fun prop(name: String) = getProperty("track-list/$i/$name")
            MpvTrack(
                id = prop("id")?.toIntOrNull() ?: return@mapNotNull null,
                type = prop("type") ?: return@mapNotNull null,
                title = prop("title"),
                lang = prop("lang"),
                codec = prop("codec"),
                channels = prop("demux-channel-count")?.toIntOrNull(),
                selected = prop("selected") == "yes",
                isDefault = prop("default") == "yes",
                external = prop("external") == "yes",
            )
        }
    }
}

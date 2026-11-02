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
) {
    private val lib get() = Libmpv.instance
    @Volatile private var ctx: Pointer? = null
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
            opt("wid", windowHandle.toString())
            opt("vo", "gpu-next")
            opt("gpu-api", "d3d11")
            opt("hwdec", "auto-safe")
            // With Windows HDR turned on, HDR and Dolby Vision go out as HDR; otherwise tone-mapped.
            opt("target-colorspace-hint", "yes")
            opt("video-sync", "display-resample")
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
        setProperty("pause", if (startPaused) "yes" else "no")
        if (opts.isEmpty()) command("loadfile", url, "replace") else command("loadfile", url, "replace", "-1", opts)
    }

    fun play() = setProperty("pause", "no")
    fun pause() = setProperty("pause", "yes")
    fun togglePause() = setProperty("pause", if (_paused.value) "no" else "yes")
    fun stop() = command("stop")

    /** Exact seek to [ms]. */
    fun seekTo(ms: Long) {
        _position.value = ms.coerceAtLeast(0)
        command("seek", (ms.coerceAtLeast(0) / 1000.0).toString(), "absolute+exact")
    }

    fun setVolume(percent: Int) = setProperty("volume", percent.toString())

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
            "pause" -> _paused.value = flag()
            "paused-for-cache", "seeking" -> _buffering.value = flag() || getProperty("paused-for-cache") == "yes"
            "dwidth", "dheight" -> {
                val w = getProperty("dwidth")?.toIntOrNull()
                val h = getProperty("dheight")?.toIntOrNull()
                _videoSize.value = if (w != null && h != null && w > 0 && h > 0) w to h else null
            }
            "track-list" -> _tracks.value = readTracks()
        }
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

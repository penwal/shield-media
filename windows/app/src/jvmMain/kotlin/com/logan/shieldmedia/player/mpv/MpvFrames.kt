package com.logan.shieldmedia.player.mpv

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_PARAM_API_TYPE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_PARAM_SW_FORMAT
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_PARAM_SW_POINTER
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_PARAM_SW_SIZE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_PARAM_SW_STRIDE
import com.logan.shieldmedia.player.mpv.Libmpv.Companion.RENDER_UPDATE_FRAME
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** One decoded picture; [id] changes with every frame so Compose knows to redraw. */
class VideoFrame(val image: ImageBitmap, val id: Long)

/**
 * mpv's software renderer: frames are drawn into memory and handed to Compose as images, so
 * the video can sit *under* other Compose content (the Blu-Ray trailer backdrops). Meant for
 * modest sizes; full-screen playback uses the native window instead.
 */
internal class MpvFrames(private val mpv: Pointer, private val sizeOf: () -> Pair<Int, Int>?) {
    private val lib get() = Libmpv.instance
    private val _frames = MutableStateFlow<VideoFrame?>(null)
    val frames: StateFlow<VideoFrame?> = _frames.asStateFlow()

    private val wake = Semaphore(0)
    // Kept in a field: JNA callbacks must not be garbage collected while mpv holds them.
    private val onUpdate = Libmpv.UpdateCallback { wake.release() }
    private val render: Pointer
    @Volatile private var running = true
    private val thread: Thread

    init {
        val api = Memory(3).apply { setString(0, "sw", "ASCII") }
        val params = Memory(16L * 2).apply {
            setInt(0, RENDER_PARAM_API_TYPE); setPointer(8, api)
            setInt(16, 0); setPointer(24, Pointer.NULL)
        }
        val ref = PointerByReference()
        check(lib.mpv_render_context_create(ref, mpv, params) >= 0) { "mpv software renderer unavailable" }
        render = ref.value
        lib.mpv_render_context_set_update_callback(render, onUpdate, null)
        thread = Thread(::loop, "mpv-frames").apply { isDaemon = true; start() }
    }

    private fun loop() {
        var buffer: Memory? = null
        var frameId = 0L
        val format = Memory(5).apply { setString(0, "bgr0", "ASCII") }
        val size = Memory(8)
        val stride = Memory(8)
        val params = Memory(16L * 5)
        while (running) {
            wake.tryAcquire(250, TimeUnit.MILLISECONDS)
            if (!running) break
            val flags = lib.mpv_render_context_update(render)
            if (flags and RENDER_UPDATE_FRAME == 0L) continue
            val (vw, vh) = sizeOf() ?: continue
            // Render at the video's own aspect (no letterbox), at most 960 wide: it sits behind a scrim.
            val w = minOf(960, vw) / 16 * 16
            val h = (w.toLong() * vh / vw).toInt().coerceAtLeast(2)
            val rowBytes = w * 4
            if (buffer == null || buffer.size() != rowBytes.toLong() * h) buffer = Memory(rowBytes.toLong() * h)
            size.setInt(0, w); size.setInt(4, h)
            stride.setLong(0, rowBytes.toLong())
            params.setInt(0, RENDER_PARAM_SW_SIZE); params.setPointer(8, size)
            params.setInt(16, RENDER_PARAM_SW_FORMAT); params.setPointer(24, format)
            params.setInt(32, RENDER_PARAM_SW_STRIDE); params.setPointer(40, stride)
            params.setInt(48, RENDER_PARAM_SW_POINTER); params.setPointer(56, buffer)
            params.setInt(64, 0); params.setPointer(72, Pointer.NULL)
            if (lib.mpv_render_context_render(render, params) < 0) continue

            // A fresh immutable image per frame: the one on screen is never written while it's drawn.
            val bytes = buffer.getByteArray(0, rowBytes * h)
            // bgr0's fourth byte is padding (mpv leaves it 0), but Skia can still read it as alpha
            // even for an OPAQUE image: the frame then blends into the artwork behind it.
            for (i in 3 until bytes.size step 4) bytes[i] = -1
            val image = Image.makeRaster(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), bytes, rowBytes)
            _frames.value = VideoFrame(image.toComposeImageBitmap(), ++frameId)
        }
    }

    /** Must run before mpv itself is destroyed. */
    fun release() {
        running = false
        wake.release()
        thread.join(1_000)
        lib.mpv_render_context_set_update_callback(render, null, null)
        lib.mpv_render_context_free(render)
        _frames.value = null
    }
}

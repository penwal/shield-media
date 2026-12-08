package com.logan.shieldmedia.player.mpv

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * The parts of libmpv's C client API (mpv/client.h) the app uses, bound with JNA. libmpv-2.dll
 * ships next to the app (see native/README.md); [load] finds it in the packaged app's resources
 * or, when run from Gradle, in the project's native/windows folder.
 */
@Suppress("FunctionName")
internal interface Libmpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_free(data: Pointer)
    fun mpv_error_string(error: Int): String
    fun mpv_request_log_messages(ctx: Pointer, minLevel: String): Int

    // mpv/render.h: drawing frames into memory (the software renderer).
    fun mpv_render_context_create(res: PointerByReference, mpv: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(ctx: Pointer, callback: UpdateCallback?, callbackCtx: Pointer?)
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_free(ctx: Pointer)

    fun interface UpdateCallback : Callback {
        fun invoke(ctx: Pointer?)
    }

    // mpv/stream_cb.h: a protocol whose bytes come from the app (see MpvPlayer.addStreamProtocol).
    fun mpv_client_api_version(): Long
    fun mpv_stream_cb_add_ro(ctx: Pointer, protocol: String, userData: Pointer?, open: StreamOpen): Int

    /** Fills in the mpv_stream_cb_info at [info]; 0 on success. */
    fun interface StreamOpen : Callback {
        fun invoke(userData: Pointer?, uri: String?, info: Pointer): Int
    }

    /** Up to [nbytes] into [buf]: the count, 0 at the end, -1 on error. */
    fun interface StreamRead : Callback {
        fun invoke(cookie: Pointer?, buf: Pointer, nbytes: Long): Long
    }

    /** close_fn and cancel_fn. */
    fun interface StreamCookie : Callback {
        fun invoke(cookie: Pointer?)
    }

    companion object {
        const val FORMAT_NONE = 0
        const val FORMAT_STRING = 1
        const val FORMAT_FLAG = 3
        const val FORMAT_INT64 = 4
        const val FORMAT_DOUBLE = 5

        const val EVENT_SHUTDOWN = 1
        const val EVENT_LOG_MESSAGE = 2
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_VIDEO_RECONFIG = 17
        const val EVENT_SEEK = 20
        const val EVENT_PLAYBACK_RESTART = 21
        const val EVENT_PROPERTY_CHANGE = 22

        const val RENDER_PARAM_API_TYPE = 1
        const val RENDER_PARAM_SW_SIZE = 17
        const val RENDER_PARAM_SW_FORMAT = 18
        const val RENDER_PARAM_SW_STRIDE = 19
        const val RENDER_PARAM_SW_POINTER = 20
        const val RENDER_UPDATE_FRAME = 1L

        const val END_EOF = 0
        const val END_STOP = 2
        const val END_QUIT = 3
        const val END_ERROR = 4

        const val ERROR_LOADING_FAILED = -13

        val instance: Libmpv by lazy { load() }

        private fun load(): Libmpv {
            val candidates = listOfNotNull(
                System.getProperty("compose.application.resources.dir"),
                File("native/windows").absolutePath,
                File("../native/windows").absolutePath,
            )
            candidates.forEach { NativeLibrary.addSearchPath("libmpv-2", it) }
            return Native.load("libmpv-2", Libmpv::class.java)
        }
    }
}

/** Reads the fixed part of an mpv_event (x64 layout: int, int, uint64, pointer). */
internal class MpvEvent(p: Pointer) {
    val id: Int = p.getInt(0)
    val error: Int = p.getInt(4)
    val replyUserdata: Long = p.getLong(8)
    val data: Pointer? = p.getPointer(16)
}

/** mpv_event_property: char* name, int format, void* data. */
internal class MpvPropertyEvent(p: Pointer) {
    val name: String = p.getPointer(0).getString(0, "UTF-8")
    val format: Int = p.getInt(8)
    val data: Pointer? = p.getPointer(16)
}

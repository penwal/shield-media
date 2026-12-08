package com.logan.shieldmedia.platform

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.awt.KeyboardFocusManager

/**
 * Keeping video smooth while another app (a game, say) is in front.
 *
 * Windows favours the app in front: it gets the GPU first, and background processes can be
 * slowed to save power. A video playing behind a game would then miss frames and stutter, so
 * while a video is up the app asks for a little more GPU and CPU priority, and opts out of
 * power throttling altogether. The player also paces frames differently in the background
 * (see MpvPlayer.setBackground).
 */
object BackgroundPlayback {
    private const val ABOVE_NORMAL_PRIORITY_CLASS = 0x8000
    private const val NORMAL_PRIORITY_CLASS = 0x20
    private const val GPU_PRIORITY_NORMAL = 2
    private const val GPU_PRIORITY_ABOVE_NORMAL = 3
    private const val PROCESS_POWER_THROTTLING = 4
    private const val THROTTLE_EXECUTION_SPEED = 0x1
    private const val THROTTLE_IGNORE_TIMER_RESOLUTION = 0x4

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun GetCurrentProcess(): Pointer
        fun SetPriorityClass(process: Pointer, priorityClass: Int): Boolean
        fun SetProcessInformation(process: Pointer, infoClass: Int, info: Pointer, size: Int): Boolean
    }

    @Suppress("FunctionName")
    private interface Gdi32 : Library {
        fun D3DKMTSetProcessSchedulingPriorityClass(process: Pointer, priority: Int): Int
    }

    private val kernel32 by lazy { runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull() }
    private val gdi32 by lazy { runCatching { Native.load("gdi32", Gdi32::class.java) }.getOrNull() }

    private val _foreground = MutableStateFlow(true)

    /** One of the app's windows is in front (has the keyboard). Settles for a moment before changing. */
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    private var videos = 0

    /** At start-up: never slowed down for being in the background (Windows "power throttling"). */
    fun start() {
        runCatching {
            val k = kernel32 ?: return@runCatching
            // PROCESS_POWER_THROTTLING_STATE { Version = 1, ControlMask, StateMask = 0 (off) }
            val state = Memory(12).apply {
                setInt(0, 1)
                setInt(4, THROTTLE_EXECUTION_SPEED or THROTTLE_IGNORE_TIMER_RESOLUTION)
                setInt(8, 0)
            }
            if (!k.SetProcessInformation(k.GetCurrentProcess(), PROCESS_POWER_THROTTLING, state, 12)) {
                Log.w("Playback", "Couldn't opt out of power throttling")
            }
        }
        // Focus moves between the main window and the video controls window (briefly to
        // neither), so a change only counts once it has held for a moment.
        val settle = javax.swing.Timer(300) {
            _foreground.value = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null
        }.apply { isRepeats = false }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("activeWindow") { settle.restart() }
    }

    /** A video is on screen: a little more priority until [videoClosed]. */
    @Synchronized
    fun videoOpened() {
        if (videos++ == 0) setPriority(raised = true)
    }

    @Synchronized
    fun videoClosed() {
        if (videos > 0 && --videos == 0) setPriority(raised = false)
    }

    private fun setPriority(raised: Boolean) {
        runCatching {
            val k = kernel32 ?: return@runCatching
            val self = k.GetCurrentProcess()
            k.SetPriorityClass(self, if (raised) ABOVE_NORMAL_PRIORITY_CLASS else NORMAL_PRIORITY_CLASS)
            gdi32?.D3DKMTSetProcessSchedulingPriorityClass(self, if (raised) GPU_PRIORITY_ABOVE_NORMAL else GPU_PRIORITY_NORMAL)
        }.onFailure { Log.w("Playback", "Couldn't change priority", it) }
    }
}

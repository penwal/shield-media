package com.logan.shieldmedia.designsystem

import androidx.compose.runtime.staticCompositionLocalOf

/** The main window's full-screen switch, for the player (button, F key, double-click). */
interface WindowControls {
    val isFullscreen: Boolean
    fun setFullscreen(fullscreen: Boolean)
    fun toggleFullscreen() = setFullscreen(!isFullscreen)
}

val LocalWindowControls = staticCompositionLocalOf<WindowControls> {
    object : WindowControls {
        override val isFullscreen = false
        override fun setFullscreen(fullscreen: Boolean) = Unit
    }
}

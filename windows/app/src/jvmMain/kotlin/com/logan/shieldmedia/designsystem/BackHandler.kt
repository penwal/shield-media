package com.logan.shieldmedia.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * "Back" on the desktop: Esc, the mouse's back button, or Alt+Left. Screens register handlers
 * with [BackHandler] the way they would on Android; the most recently registered enabled one wins.
 */
class BackDispatcher {
    private class Entry(var enabled: Boolean, var onBack: () -> Unit)

    private val entries = ArrayList<Entry>()

    /** Returns true if some screen handled it. */
    fun dispatch(): Boolean {
        val entry = entries.lastOrNull { it.enabled } ?: return false
        entry.onBack()
        return true
    }

    @Composable
    internal fun Register(enabled: Boolean, onBack: () -> Unit) {
        val entry = remember { Entry(enabled, onBack) }
        SideEffect {
            entry.enabled = enabled
            entry.onBack = onBack
        }
        DisposableEffect(Unit) {
            entries += entry
            onDispose { entries -= entry }
        }
    }
}

val LocalBackDispatcher = staticCompositionLocalOf { BackDispatcher() }

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    LocalBackDispatcher.current.Register(enabled, onBack)
}

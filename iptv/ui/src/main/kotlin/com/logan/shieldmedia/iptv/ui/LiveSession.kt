package com.logan.shieldmedia.iptv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter

/**
 * Live TV that's playing: one player for as long as it's on, full screen or shrunk into the guide's
 * preview window. Back from full screen shrinks it into the guide rather than closing it, so the
 * channel carries on without reconnecting (pause, rewind and commercial detection with it), and
 * going full screen again is instant. It lives over the whole app (AppNavigation), not as a screen.
 *
 * In the guide, OK on another channel changes channel in the window; OK on the channel that's
 * playing goes full screen. Leaving the guide ends it.
 */
object LiveSession {
    /** What to play: changing [channelId] (with a new [seq]) changes channel in the same player. */
    data class Request(val playlistId: Long, val filter: ChannelFilter, val channelId: Long, val seq: Int)

    var request by mutableStateOf<Request?>(null)
        private set
    /** Shrunk into the guide's window. */
    var minimized by mutableStateOf(false)
    /** The guide is on screen, so Back from full screen shrinks into it (rather than ending). */
    var guideShowing by mutableStateOf(false)
    /** Where the guide's window is, in root coordinates (pixels). */
    var slot by mutableStateOf<Rect?>(null)
    /** Something in the guide is open over the window (a side panel): the picture steps aside. */
    var slotHidden by mutableStateOf(false)
    /** Where the live layer itself sits, in root coordinates (pixels). */
    var layerOrigin by mutableStateOf(Offset.Zero)
    /** The channel on now (set by the player). */
    var playing by mutableStateOf<Channel?>(null)

    /** The channel has a picture (it's past connecting). */
    var ready by mutableStateOf(false)
    /** On the Live page: the picture is silent, and its left and bottom edges dissolve into it. */
    var faded by mutableStateOf(false)
    /** The Live page's artwork, which the picture fades in from. */
    var artwork by mutableStateOf<String?>(null)

    private var seq = 0

    /** Full screen on [channelId]; the same player carries on if it's already on this source. */
    fun open(playlistId: Long, filter: ChannelFilter, channelId: Long) {
        request = Request(playlistId, filter, channelId, ++seq)
        minimized = false
    }

    /** Plays [channelId] small, in the Live page's picture. */
    fun preview(playlistId: Long, filter: ChannelFilter, channelId: Long) {
        request = Request(playlistId, filter, channelId, ++seq)
        minimized = true
    }

    /** Another channel, staying in the guide's window. */
    fun change(playlistId: Long, filter: ChannelFilter, channelId: Long) {
        request = Request(playlistId, filter, channelId, ++seq)
    }

    /** Back from full screen: into the guide's window if the guide is there, otherwise off. */
    fun leaveFullScreen() {
        if (guideShowing) minimized = true else close()
    }

    fun close() {
        request = null
        minimized = false
        playing = null
        ready = false
    }
}

private const val ZOOM_MS = 380

/**
 * Where the live player sits: full screen, or in the guide's preview window, zooming between the
 * two when [minimized] changes (out on Back, in on going full screen). Goes off screen while the
 * window is covered by a panel. The animation is read at layout time, so each frame only moves
 * and resizes the picture.
 */
@Composable
internal fun livePlacement(minimized: Boolean): Modifier {
    val zoom = remember { Animatable(if (minimized) 0f else 1f) }
    LaunchedEffect(minimized) { zoom.animateTo(if (minimized) 0f else 1f, tween(ZOOM_MS, easing = FastOutSlowInEasing)) }
    val slot = LiveSession.slot.takeIf { !LiveSession.slotHidden }
    val origin = LiveSession.layerOrigin
    if (slot == null && minimized) {
        return Modifier.layout { measurable, _ ->
            val p = measurable.measure(Constraints.fixed(160, 90))
            layout(p.width, p.height) { p.place(-10_000, -10_000) }
        }
    }
    // The player is exactly the picture's size and place at every step. (Laid out full screen
    // with the picture inside, the TV's video surface blanked the whole screen around it.)
    fun from(fullW: Int, fullH: Int) = slot?.translate(-origin.x, -origin.y) ?: Rect(0f, 0f, fullW.toFloat(), fullH.toFloat())
    return Modifier.layout { measurable, constraints ->
            val fullW = constraints.maxWidth
            val fullH = constraints.maxHeight
            val t = zoom.value
            val r = from(fullW, fullH)
            val w = lerp(r.width, fullW.toFloat(), t).roundToInt().coerceAtLeast(1)
            val h = lerp(r.height, fullH.toFloat(), t).roundToInt().coerceAtLeast(1)
            val p = measurable.measure(Constraints.fixed(w, h))
            layout(w, h) {
                val x = lerp(r.left, 0f, t).roundToInt()
                val y = lerp(r.top, 0f, t).roundToInt()
                p.place(x, y)
            }
        }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

package com.logan.shieldmedia.plex.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.player.mpv.MpvOutput
import com.logan.shieldmedia.player.mpv.MpvPlayer
import com.logan.shieldmedia.player.mpv.VideoFrameImage
import kotlinx.coroutines.delay

private const val SETTLE_MS = 1_200L
private const val BAR_ZOOM = 1.25f

/**
 * Plays the shown title's trailer silently behind the showcase, filling the screen (cropped,
 * never stretched). It fades in over the static artwork once the first frames are showing and
 * fades out before switching titles, so flicking through titles never shows a black flash.
 */
@Composable
fun TrailerBackdrop(env: PlexEnv, item: PlexItem?, modifier: Modifier = Modifier) {
    val player = remember { MpvPlayer(mapOf("mute" to "yes", "loop-file" to "inf"), MpvOutput.Frames) }
    val alpha = remember { Animatable(0f) }
    val size by player.videoSize.collectAsState()

    // mpv takes a moment to shut down; not on the UI thread.
    DisposableEffect(player) { onDispose { Thread { player.release() }.start() } }

    LaunchedEffect(item?.ratingKey) {
        // Fades out in step with the new artwork fading in behind it (same length and curve).
        if (alpha.value > 0f) alpha.animateTo(0f, tween(Motion.BACKDROP_MS, easing = Motion.EaseInOut))
        player.stop()
        val key = item?.ratingKey ?: return@LaunchedEffect
        delay(SETTLE_MS) // only once you stop on a title
        val url = runCatching { env.trailerUrl(key) }.getOrNull() ?: return@LaunchedEffect
        player.load(url)
        // Wait for real frames before revealing.
        while (!(player.loaded.value && !player.buffering.value && player.position.value > 300)) delay(100)
        alpha.animateTo(1f, tween(1200))
    }

    // A 16:9 frame from a widescreen film usually has black bars baked in; zoom past those.
    // Already-wide videos are cropped to fill, so they get no extra zoom.
    val aspect = size?.let { (w, h) -> w.toFloat() / h } ?: (16f / 9f)
    val zoom = if (aspect < 1.9f) BAR_ZOOM else 1f
    Box(modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) {
        VideoFrameImage(
            player,
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
            },
        )
    }
}

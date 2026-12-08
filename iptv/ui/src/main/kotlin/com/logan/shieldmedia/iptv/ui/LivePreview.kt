package com.logan.shieldmedia.iptv.ui

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.PlayerFactory
import kotlinx.coroutines.delay

/**
 * The channel left playing in the guide's preview window after leaving full screen, so the guide
 * can be browsed while it carries on. In the guide, OK on another channel plays it here instead;
 * OK on the channel that's playing here goes back to full screen.
 */
object LivePreview {
    data class Item(
        val channel: Channel,
        val filter: ChannelFilter,
        val userAgent: String,
        val leftAt: Long = System.currentTimeMillis(),
    ) {
        /** Left long ago, or not for the guide (e.g. full screen was opened from a reminder). */
        fun isStale() = System.currentTimeMillis() - leftAt > 10_000
    }

    var item by mutableStateOf<Item?>(null)
}

private const val PREVIEW_RETRIES = 4

private class Retries {
    var channelId = -1L
    var count = 0
}

/** The small live picture in the guide's header. Plays [item] with sound; no pause or rewind. */
@Composable
internal fun LivePreviewWindow(item: LivePreview.Item, hint: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = remember { PlayerFactory.create(context, PlaybackConfig(userAgent = item.userAgent, autoFrameRate = false), live = true) }
    var buffering by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val retries = remember { Retries() }
    var reopen by remember { mutableIntStateOf(0) }

    // Opens (and reopens, after a drop) the channel. A new channel waits a moment first: the
    // full-screen player is still hanging up, and many providers allow one connection at a time.
    LaunchedEffect(item.channel.id, reopen) {
        val fresh = retries.channelId != item.channel.id
        if (fresh) {
            retries.channelId = item.channel.id
            retries.count = 0
        }
        failed = false
        buffering = true
        player.stop()
        delay(if (fresh) 500L else 1_000L * retries.count)
        player.setMediaItem(MediaItem.fromUri(item.channel.streamUrl))
        player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) retries.count = 0
                // A live stream never really ends: the server hung up, so connect again.
                if (state == Player.STATE_ENDED) retry()
            }

            override fun onPlayerError(error: PlaybackException) = retry()

            fun retry() {
                if (retries.count < PREVIEW_RETRIES) {
                    retries.count++
                    reopen++
                } else {
                    failed = true
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // Leaving the app ends the preview (nothing playing in the background).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) LivePreview.item = null
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, ShieldColors.Hairline, shape),
    ) {
        // A TextureView (not a SurfaceView) so the picture is clipped to the rounded corners.
        AndroidView(
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
            modifier = Modifier.fillMaxSize(),
        )
        if (failed) {
            Text(
                "Not available right now",
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (buffering) {
            Text(
                "Loading…",
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                hint ?: "${item.channel.number}  ${item.channel.name}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

package com.logan.shieldmedia.iptv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.shieldClickable
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.player.PlaybackConfig
import com.logan.shieldmedia.player.mpv.MpvEnd
import com.logan.shieldmedia.player.mpv.MpvOutput
import com.logan.shieldmedia.player.mpv.MpvPlayer
import com.logan.shieldmedia.player.mpvOptions
import com.logan.shieldmedia.player.mpv.VideoFrameImage
import kotlinx.coroutines.delay

/**
 * The channel left playing in the guide's preview window after leaving full screen, so the guide
 * can be browsed while it carries on. In the guide, clicking another channel plays it here
 * instead; clicking the channel that's playing here (or the window) goes back to full screen.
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

/**
 * The small live picture in the guide's header. Plays [item] with sound; no pause or rewind.
 * Drawn as Compose images (not a native window), so menus and panels can open over it.
 */
@Composable
internal fun LivePreviewWindow(item: LivePreview.Item, hint: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val player = remember {
        val options = PlaybackConfig(userAgent = item.userAgent).mpvOptions() + mapOf(
            "stream-lavf-o" to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5",
            "sid" to "no",
        )
        MpvPlayer(options, MpvOutput.Frames)
    }
    val loaded by player.loaded.collectAsState()
    val buffering by player.buffering.collectAsState()
    var failed by remember { mutableStateOf(false) }
    val retries = remember { Retries() }
    var reopen by remember { mutableIntStateOf(0) }

    // mpv takes a moment to shut down; not on the UI thread.
    DisposableEffect(player) { onDispose { Thread { player.release() }.start() } }

    // Opens (and reopens, after a drop) the channel. A new channel waits a moment first: the
    // full-screen player is still hanging up, and many providers allow one connection at a time.
    LaunchedEffect(item.channel.id, reopen) {
        val fresh = retries.channelId != item.channel.id
        if (fresh) {
            retries.channelId = item.channel.id
            retries.count = 0
        }
        failed = false
        player.stop()
        delay(if (fresh) 500L else 1_000L * retries.count)
        player.load(item.channel.streamUrl)
    }
    LaunchedEffect(player) {
        player.ended.collect { end ->
            when (end) {
                // A live stream never really ends: the server hung up, so connect again.
                MpvEnd.Finished, is MpvEnd.Failed -> if (retries.count < PREVIEW_RETRIES) {
                    retries.count++
                    reopen++
                } else {
                    failed = true
                }
            }
        }
    }
    LaunchedEffect(loaded, buffering) { if (loaded && !buffering) retries.count = 0 }

    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Color.Black)
            .border(if (hovered) 2.dp else 1.dp, if (hovered) ShieldColors.OnSurface else ShieldColors.Hairline, shape)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
    ) {
        if (loaded && !failed) VideoFrameImage(player, Modifier.fillMaxSize())
        when {
            failed -> Text(
                "Not available right now",
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.align(Alignment.Center),
            )
            !loaded || buffering -> Text(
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
                if (hovered) "Click for full screen" else hint ?: "${item.channel.number}  ${item.channel.name}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

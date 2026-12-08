package com.logan.shieldmedia.iptv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ads.LiveAudioTap
import com.logan.shieldmedia.player.mpv.MpvPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

/**
 * The commercials (by id) on screen now, or none: listens to the channel through a
 * [LiveAudioTap] while [enabled]. Starts over whenever the player opens a stream ([generation]
 * changes on every tune and reconnect).
 */
@Composable
internal fun rememberCommercialBreak(enabled: Boolean, channelKey: String?, generation: Int, player: MpvPlayer): Set<Int> {
    var ads by remember { mutableStateOf(emptySet<Int>()) }
    LaunchedEffect(enabled, channelKey, generation) {
        ads = emptySet()
        if (!enabled || channelKey == null) return@LaunchedEffect
        player.loaded.first { it }
        val tap = LiveAudioTap(player, channelKey)
        tap.start()
        try {
            while (true) {
                // Off the UI thread: the detector can be busy saving for a moment.
                val now = withContext(Dispatchers.Default) { tap.breakAt(player.position.value) }
                if (now != ads) ads = now
                delay(100)
            }
        } finally {
            tap.stop()
        }
    }
    return ads
}

/** The small live preview during a break: bottom-right, 16:9. */
internal val PreviewWidth = 288.dp
internal val PreviewHeight = 162.dp
internal val PreviewMargin = 56.dp
private val PreviewCorner = 12.dp

private fun Density.previewRect(width: Float, height: Float): Rect {
    val w = PreviewWidth.toPx()
    val h = PreviewHeight.toPx()
    val m = PreviewMargin.toPx()
    return Rect(width - m - w, height - m - h, width - m, height - m)
}

/**
 * mpv margins (fractions of the window, as left, right, top, bottom) that put the picture in the
 * preview window of a screen [size] pixels big.
 */
internal fun Density.previewMargins(size: IntSize): List<Double>? {
    if (size.width <= 0 || size.height <= 0) return null
    val r = previewRect(size.width.toFloat(), size.height.toFloat())
    val w = size.width.toDouble()
    val h = size.height.toDouble()
    return listOf(r.left / w, (w - r.right) / w, r.top / h, (h - r.bottom) / h)
}

/** What shows instead of the commercials, with a window onto the muted live picture. */
@Composable
internal fun CommercialCover(
    channel: Channel,
    programTitle: String?,
    onWatchAnyway: () -> Unit,
    onNotCommercial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val since = remember { System.currentTimeMillis() }
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            elapsed = (System.currentTimeMillis() - since) / 1000
            delay(1_000)
        }
    }
    Box(
        modifier.fillMaxSize().drawBehind {
            // Solid everywhere except a window in the corner, where the (muted) live picture
            // keeps playing small: the player shrinks the video into exactly this spot.
            val hole = previewRect(size.width, size.height)
            val corner = CornerRadius(PreviewCorner.toPx())
            drawPath(
                Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addRoundRect(RoundRect(hole, corner))
                },
                ShieldColors.Background,
            )
            drawRoundRect(
                Color.White.copy(alpha = 0.22f),
                topLeft = hole.topLeft,
                size = hole.size,
                cornerRadius = corner,
                style = Stroke(1.dp.toPx()),
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.radialGradient(
                    listOf(ShieldColors.Accent.copy(alpha = 0.07f), Color.Transparent),
                    center = Offset(size.width / 2, size.height * 0.42f),
                    radius = size.width * 0.45f,
                ),
            )
        }
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = PreviewMargin, bottom = PreviewMargin + PreviewHeight + 10.dp)
                .width(PreviewWidth),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(Color(0xFFE5484D), CircleShape))
            Text(
                "STILL ON  ·  ${channel.name}",
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(width = 180.dp, height = 90.dp), contentAlignment = Alignment.Center) {
                AsyncImage(channel.logo, contentDescription = channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(36.dp))
            Text(
                "COMMERCIAL BREAK",
                style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.4.em),
                color = ShieldColors.Accent,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "Taking a short commercial break",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                color = ShieldColors.OnSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                programTitle?.let { "$it will be right back" } ?: "We'll be right back",
                style = MaterialTheme.typography.titleMedium,
                color = ShieldColors.OnSurfaceMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Text(
                "%d:%02d".format(elapsed / 60, elapsed % 60),
                fontFamily = FontFamily.Monospace,
                fontSize = 18.sp,
                color = ShieldColors.OnSurfaceFaint,
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverAction("Enter", "Watch anyway", onWatchAnyway)
            CoverAction("N", "Not a commercial", onNotCommercial)
        }
    }
}

@Composable
private fun CoverAction(key: String, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            key,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = ShieldColors.OnSurfaceMuted,
            modifier = Modifier
                .border(1.dp, ShieldColors.Hairline, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceFaint)
    }
}

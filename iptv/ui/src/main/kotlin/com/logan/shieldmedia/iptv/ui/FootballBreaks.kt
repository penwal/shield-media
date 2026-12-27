package com.logan.shieldmedia.iptv.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.channelLogo
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.football.FootballDetector
import com.logan.shieldmedia.iptv.football.FootballStatus
import com.logan.shieldmedia.iptv.football.FootballVision
import com.logan.shieldmedia.iptv.football.shrinkFrame
import com.logan.shieldmedia.iptv.football.watchFootball
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import kotlin.coroutines.resume

/** Follows the channel for football and its commercials while [enabled] ([watchFootball]). */
@Composable
internal fun rememberFootballStatus(
    vision: FootballVision,
    enabled: Boolean,
    channelKey: String?,
    waiting: () -> Boolean,
    positionMs: () -> Long,
    surface: () -> SurfaceView?,
): FootballStatus {
    var status by remember(channelKey) { mutableStateOf(FootballStatus()) }
    val detector = remember(channelKey) { FootballDetector() }
    LaunchedEffect(enabled, detector) {
        status = FootballStatus()
        if (!enabled || channelKey == null) return@LaunchedEffect
        val grabber = PictureGrabber(surface)
        watchFootball(vision, detector, waiting, positionMs, grabber::smallPicture, log = { Log.i("Football", it) }, onStatus = { status = it })
    }
    return status
}

/**
 * Copies the video's own picture off its surface: whatever size it's shown at, and without
 * anything drawn over it.
 */
private class PictureGrabber(private val surface: () -> SurfaceView?) {
    // Halfway down from full HD, which averages pixels rather than skipping them; [shrinkFrame] does the rest.
    private val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    private val pixels = ByteBuffer.allocate(WIDTH * HEIGHT * 4)
    private val handler = Handler(Looper.getMainLooper())

    suspend fun smallPicture(): ByteArray? {
        val view = surface() ?: return null
        val copied = suspendCancellableCoroutine { done ->
            // Refused (an exception) while there's no surface, as when the app is in the background.
            runCatching { PixelCopy.request(view, bitmap, { result -> done.resume(result == PixelCopy.SUCCESS) }, handler) }
                .onFailure { done.resume(false) }
        }
        if (!copied) return null
        pixels.rewind()
        bitmap.copyPixelsToBuffer(pixels)
        val all = pixels.array()
        return shrinkFrame(WIDTH, HEIGHT, redFirst = true) { row, into -> System.arraycopy(all, row * WIDTH * 4, into, 0, WIDTH * 4) }
    }

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 540
    }
}

/** The small live preview during a break: bottom-right, 16:9. */
internal val PreviewWidth = 288.dp
internal val PreviewHeight = 162.dp
internal val PreviewMargin = 56.dp
private val PreviewCorner = 12.dp

private fun androidx.compose.ui.unit.Density.previewRect(width: Float, height: Float): Rect {
    val w = PreviewWidth.toPx()
    val h = PreviewHeight.toPx()
    val m = PreviewMargin.toPx()
    return Rect(width - m - w, height - m - h, width - m, height - m)
}

/** What shows instead of the ads, with a window onto the muted live picture. */
@Composable
internal fun CommercialCover(channel: Channel, programTitle: String?, modifier: Modifier = Modifier) {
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
            // keeps playing small: LivePlayerScreen shrinks the video into exactly this spot.
            val hole = previewRect(size.width, size.height)
            val corner = CornerRadius(PreviewCorner.toPx())
            val around = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addRoundRect(RoundRect(hole, corner))
            }
            drawPath(around, ShieldColors.Background)
            // A soft glow in the middle, which mustn't run over the picture either.
            drawPath(
                around,
                Brush.radialGradient(
                    listOf(ShieldColors.Accent.copy(alpha = 0.07f), Color.Transparent),
                    center = Offset(size.width / 2, size.height * 0.42f),
                    radius = size.width * 0.45f,
                ),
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
                AsyncImage(channelLogo(channel.logo), contentDescription = channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "OK",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier
                    .border(1.dp, ShieldColors.Hairline, RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
            Text("Show the game", style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

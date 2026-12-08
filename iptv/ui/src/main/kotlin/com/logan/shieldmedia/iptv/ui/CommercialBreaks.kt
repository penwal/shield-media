package com.logan.shieldmedia.iptv.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.platform.LocalContext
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
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ads.CommercialDetector
import com.logan.shieldmedia.iptv.ads.CoverSpan
import com.logan.shieldmedia.player.AudioTap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/*
 * Hiding commercials on live TV, by their sound.
 *
 * The player hands over a copy of its decoded audio (AudioTap). On a background thread it's
 * fingerprinted Olaf-style and compared with everything heard lately (iptv/ads): a commercial is
 * the same 15/30/60 seconds of audio aired again and again, so the app learns them as they
 * repeat, and covers one when it comes on. Nothing to download: what it learns stays on the device.
 *
 * LivePlayerScreen only asks "in a break?" and shows the cover. OK during a break ("watch
 * anyway") uncovers it; OK again soon after says it wasn't a commercial, never to be hidden again.
 */

private const val TAG = "CommercialBreaks"
private const val FPS = 125
/** Roughly how long decoded audio takes to reach the speakers. */
private const val OUTPUT_LATENCY_MS = 200L
private const val SAVE_EVERY_MS = 2 * 60_000L

/** The app's one detector: shared by every channel, kept between runs. */
internal object Commercials {
    @Volatile private var instance: CommercialDetector? = null

    fun detector(context: Context): CommercialDetector = instance ?: synchronized(this) {
        instance ?: CommercialDetector(
            libraryFile = File(context.filesDir, "commercials.bin"),
            recentFile = File(context.filesDir, "commercials-recent.bin"),
            // Half a million fingerprints: a few hours of TV.
            recentCapacityBits = 19,
            maxLibraryFingerprints = 1_000_000,
            log = { Log.i(TAG, it) },
        ).also {
            instance = it
            // Logos saved by the picture-based detector this replaced.
            context.applicationContext.deleteSharedPreferences("commercial_logos")
        }
    }
}

/**
 * Fingerprints one channel's audio on its own thread, and keeps track of where on the
 * detector's clock the sound coming out of the speakers is.
 */
private class AudioListener(private val detector: CommercialDetector, private val channelKey: String) {
    private class Chunk(val samples: FloatArray, val count: Int, val at: Long)

    private val queue = LinkedBlockingQueue<Chunk>(4_000)
    @Volatile private var stopped = false
    private var thread: Thread? = null

    /** The last chunk heard: where it starts and ends on the detector's clock, and when it arrived. */
    @Volatile private var mark = Triple(-1, -1, 0L)

    /** On the playback thread: copy and hand off. */
    fun offer(samples: FloatArray, count: Int) {
        queue.offer(Chunk(samples.copyOf(count), count, SystemClock.uptimeMillis()))
    }

    fun start() {
        thread = Thread({
            try {
                detector.startSegment(channelKey)
                var lastSave = SystemClock.uptimeMillis()
                while (!stopped) {
                    val c = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    val from = detector.clock
                    detector.feed(c.samples, 0, c.count)
                    mark = Triple(from, detector.clock, c.at)
                    if (SystemClock.uptimeMillis() - lastSave > SAVE_EVERY_MS) {
                        lastSave = SystemClock.uptimeMillis()
                        detector.save(withRecent = false)
                    }
                }
            } catch (_: InterruptedException) {
                // stop()
            } catch (e: Exception) {
                Log.w(TAG, "Listening for commercials stopped", e)
            }
        }, "commercials-audio").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
    }

    fun stop() {
        stopped = true
        val t = thread ?: return
        t.interrupt()
        Thread({
            t.join(2_000)
            detector.save(withRecent = true)
        }, "commercials-save").start()
    }

    /**
     * The commercials (by id) being heard now, or none. A gap of up to two and a half seconds
     * between two commercials counts as part of the break.
     */
    fun breakNow(): Set<Int> {
        val (from, to, at) = mark
        if (from < 0) return emptySet()
        val elapsed = SystemClock.uptimeMillis() - at - OUTPUT_LATENCY_MS
        val now = minOf(from + (elapsed * FPS / 1000).toInt(), to + FPS)
        val spans: List<CoverSpan> = detector.coverSpans(from = now - 10 * FPS)
        val on = spans.filter { now >= it.start && now < it.end }.map { it.adId }.toSet()
        if (on.isNotEmpty()) return on
        val bridge = FPS * 5 / 2
        val ended = spans.filter { it.end <= now && it.end > now - bridge }
        val soon = spans.filter { it.start > now && it.start <= now + bridge }
        return if (ended.isNotEmpty() && soon.isNotEmpty()) (ended + soon).map { it.adId }.toSet() else emptySet()
    }
}

/**
 * The commercials (by id) on screen now, or none: listens to [tap] while [enabled]. Starts over
 * whenever the player opens a stream ([generation] changes on every tune and reconnect).
 */
@Composable
internal fun rememberCommercialBreak(enabled: Boolean, channelKey: String?, generation: Int, tap: AudioTap): Set<Int> {
    val context = LocalContext.current
    var ads by remember { mutableStateOf(emptySet<Int>()) }
    LaunchedEffect(enabled, channelKey, generation) {
        ads = emptySet()
        if (!enabled || channelKey == null) return@LaunchedEffect
        val listener = withContext(Dispatchers.IO) { AudioListener(Commercials.detector(context), channelKey) }
        tap.listener = listener::offer
        listener.start()
        try {
            while (true) {
                // Off the main thread: the detector can be busy saving for a moment.
                val now = withContext(Dispatchers.Default) { listener.breakNow() }
                if (now != ads) ads = now
                delay(100)
            }
        } finally {
            tap.listener = null
            listener.stop()
        }
    }
    return ads
}

/** While peeking at a break: OK again says it isn't a commercial. */
@Composable
internal fun NotCommercialHint(modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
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
        Text("Not a commercial? Press OK again and it won't be hidden", style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceMuted)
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
            Text("Watch anyway", style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

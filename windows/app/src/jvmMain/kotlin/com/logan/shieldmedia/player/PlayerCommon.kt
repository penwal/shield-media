package com.logan.shieldmedia.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.ShieldListItem
import com.logan.shieldmedia.designsystem.fadingEdges
import com.logan.shieldmedia.designsystem.shieldClickable
import com.logan.shieldmedia.player.mpv.MpvTrack
import org.jetbrains.compose.resources.DrawableResource
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.util.Locale

/** What a player needs from settings. */
data class PlaybackConfig(
    /** Sends Dolby/DTS audio to a receiver untouched (over HDMI or optical). */
    val audioPassthrough: Boolean = false,
    val showStats: Boolean = false,
    /** NVIDIA RTX Video Super Resolution for videos smaller than the screen. */
    val rtxUpscaling: Boolean = true,
    /** Preferred audio language codes ("en", "eng"), best first; empty: the file's default track. */
    val audioLanguages: List<String> = listOf("en", "eng"),
    val userAgent: String = "ShieldMedia/1.0 (Windows)",
    /** Live TV: how much video to hold before starting. */
    val liveBufferMs: Int = 3_000,
    /** Live TV: cover the commercials during football (iptv/football). */
    val hideFootballAds: Boolean = false,
)

/** mpv options that follow from [PlaybackConfig]. */
private const val LIVE_TIMESHIFT_SECS = "14400"

/** Where live TV's pause/rewind cache goes; mpv deletes its files, and anything left from a crash goes at start-up. */
private val liveCacheDir: java.io.File by lazy {
    java.io.File(com.logan.shieldmedia.platform.AppDirs.cache, "timeshift").apply {
        deleteRecursively()
        mkdirs()
    }
}

fun PlaybackConfig.mpvOptions(live: Boolean = false): Map<String, String> = buildMap {
    put("user-agent", userAgent)
    if (audioPassthrough) put("audio-spdif", "ac3,eac3,dts,dts-hd,truehd")
    // Starts on a track in this language when the file has one; otherwise its default.
    if (audioLanguages.isNotEmpty()) put("alang", audioLanguages.joinToString(","))
    // Subtitles start off, even when the file flags a track as default; only "forced" tracks
    // (lines in another language) still show. The subtitles menu turns them on.
    put("subs-fallback", "no")
    if (live) {
        // Pause and rewind (LivePlayerScreen): the channel keeps coming in while paused, into a
        // cache on disk, and what was already watched stays there to go back to (up to ~3 GB,
        // an hour or two at most channels' bitrates). Starts over on every channel change.
        put("cache", "yes")
        put("cache-on-disk", "yes")
        put("demuxer-cache-dir", liveCacheDir.absolutePath)
        put("demuxer-max-bytes", "3GiB")
        put("demuxer-max-back-bytes", "3GiB")
        put("cache-secs", LIVE_TIMESHIFT_SECS)
        put("demuxer-readahead-secs", LIVE_TIMESHIFT_SECS)
        put("cache-pause-initial", "yes")
        put("cache-pause-wait", (liveBufferMs / 1000.0).toString())
        put("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
        // Channels often carry closed captions flagged to show; start with them off (the
        // audio & subtitles menu turns them on).
        put("sid", "no")
    }
}

/** One row in a side panel: a section heading or a selectable option. */
sealed interface PanelRow {
    data class Header(val text: String) : PanelRow
    data class Option(
        val title: String,
        val detail: String?,
        val selected: Boolean,
        val onLongClick: (() -> Unit)? = null,
        val onClick: () -> Unit,
    ) : PanelRow
}

/** A panel that slides in from the right edge (tracks, playback settings, channel options). */
@Composable
fun OptionsPanel(title: String, rows: List<PanelRow>, emptyText: String, modifier: Modifier = Modifier) {
    val options = rows.filterIsInstance<PanelRow.Option>()
    Column(
        modifier
            .fillMaxHeight()
            .width(400.dp)
            .background(ShieldColors.Surface.copy(alpha = 0.97f))
            // Clicks inside the panel stay in the panel.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(vertical = 32.dp, horizontal = 16.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = ShieldColors.OnSurface,
            modifier = Modifier.padding(start = 16.dp, bottom = 16.dp),
        )
        if (options.isEmpty()) {
            Text(emptyText, color = ShieldColors.OnSurfaceMuted, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fadingEdges(top = 16.dp), contentPadding = PaddingValues(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(rows) { row ->
                when (row) {
                    is PanelRow.Header -> Text(
                        row.text.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ShieldColors.OnSurfaceFaint,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    is PanelRow.Option -> ShieldListItem(
                        selected = row.selected,
                        onClick = row.onClick,
                        onLongClick = row.onLongClick,
                        headlineContent = { Text(row.title) },
                        supportingContent = row.detail?.let { { Text(it) } },
                        trailingContent = if (row.selected) {
                            { ShieldIcon(ShieldIcons.Check, contentDescription = "Selected", size = 20.dp) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

/** Round icon button for the player controls; [size] is the hit area. */
@Composable
fun OsdButton(
    icon: DrawableResource,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Int = 48,
    iconSize: Int = 26,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) Color.White.copy(alpha = 0.18f) else Color.Transparent, tween(Motion.FOCUS_MS))
    Box(
        modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        ShieldIcon(icon, contentDescription = label, size = iconSize.dp, tint = Color.White)
    }
}

/** Same as [OsdButton] for Material icons (fullscreen, volume, back). */
@Composable
fun OsdVectorButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) Color.White.copy(alpha = 0.18f) else Color.Transparent, tween(Motion.FOCUS_MS))
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/**
 * The seek bar: click anywhere to jump, drag to scrub; hovering shows the time under the
 * pointer. [onSeek] gets a position in milliseconds.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var hoverX by remember { mutableFloatStateOf(-1f) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val density = LocalDensity.current

    BoxWithConstraints(modifier.fillMaxWidth().height(36.dp)) {
        val widthPx = with(density) { maxWidth.toPx() }
        fun fractionAt(x: Float) = (x / widthPx).coerceIn(0f, 1f)
        val played = dragFraction ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        val loaded = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
        val active = hovered || dragFraction != null

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .onPointerEvent(PointerEventType.Move) { hoverX = it.changes.first().position.x }
                .onPointerEvent(PointerEventType.Exit) { hoverX = -1f }
                .pointerInput(duration) {
                    detectTapGestures { if (duration > 0) onSeek((fractionAt(it.x) * duration).toLong()) }
                }
                .pointerInput(duration) {
                    detectDragGestures(
                        onDragStart = { dragFraction = fractionAt(it.x) },
                        onDragEnd = {
                            dragFraction?.let { f -> if (duration > 0) onSeek((f * duration).toLong()) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                    ) { change, _ ->
                        dragFraction = fractionAt(change.position.x)
                        hoverX = change.position.x
                    }
                },
        ) {
            val barHeight = if (active) 7.dp.toPx() else 4.dp.toPx()
            val top = (size.height - barHeight) / 2
            val radius = CornerRadius(barHeight / 2)
            drawRoundRect(Color.White.copy(alpha = 0.2f), Offset(0f, top), Size(size.width, barHeight), radius)
            drawRoundRect(Color.White.copy(alpha = 0.4f), Offset(0f, top), Size(size.width * loaded, barHeight), radius)
            drawRoundRect(ShieldColors.Accent, Offset(0f, top), Size(size.width * played, barHeight), radius)
            if (active) drawCircle(Color.White, radius = 8.dp.toPx(), center = Offset(size.width * played, size.height / 2))
        }
        if (active && hoverX >= 0 && duration > 0) {
            val f = fractionAt(hoverX)
            val label = formatTime((f * duration).toLong())
            val x = with(density) { (hoverX).toDp() } - 30.dp
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier
                    .offset(x = x.coerceIn(0.dp, maxWidth - 60.dp), y = (-26).dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** Volume: icon toggles mute, the short bar sets the level (0-100). */
@Composable
fun VolumeControl(volume: Int, muted: Boolean, onVolume: (Int) -> Unit, onToggleMute: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OsdVectorButton(
            icon = when {
                muted || volume == 0 -> Icons.AutoMirrored.Filled.VolumeOff
                volume < 50 -> Icons.AutoMirrored.Filled.VolumeDown
                else -> Icons.AutoMirrored.Filled.VolumeUp
            },
            label = if (muted) "Unmute" else "Mute",
            onClick = onToggleMute,
        )
        val density = LocalDensity.current
        BoxWithConstraints(Modifier.width(110.dp).height(32.dp)) {
            val widthPx = with(density) { maxWidth.toPx() }
            fun level(x: Float) = ((x / widthPx).coerceIn(0f, 1f) * 100).toInt()
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(Unit) { detectTapGestures { onVolume(level(it.x)) } }
                    .pointerInput(Unit) { detectDragGestures { change, _ -> onVolume(level(change.position.x)) } },
            ) {
                val h = 4.dp.toPx()
                val top = (size.height - h) / 2
                val shown = if (muted) 0f else volume / 100f
                drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(0f, top), Size(size.width, h), CornerRadius(h / 2))
                drawRoundRect(Color.White, Offset(0f, top), Size(size.width * shown, h), CornerRadius(h / 2))
                drawCircle(Color.White, 6.dp.toPx(), Offset(size.width * shown, size.height / 2))
            }
        }
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "angle",
    )
    Canvas(modifier.size(56.dp)) {
        drawArc(
            color = Color.White.copy(alpha = 0.9f),
            startAngle = angle,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

data class PlaybackStats(val lines: List<Pair<String, String>>)

@Composable
fun StatsOverlay(stats: PlaybackStats, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        stats.lines.forEach { (label, value) ->
            Row {
                Text(
                    label,
                    color = ShieldColors.OnSurfaceMuted,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(140.dp),
                )
                Text(value, color = Color.White, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A cursor with no pixels, for hiding the pointer while video plays. */
val HiddenPointer: PointerIcon by lazy {
    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "hidden"))
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

// ---- tracks ----

data class TrackOption(val title: String, val detail: String?, val selected: Boolean, val id: Int?)

fun List<MpvTrack>.audioOptions(): List<TrackOption> = filter { it.type == "audio" }.map { it.toOption() }

fun List<MpvTrack>.subtitleOptions(): List<TrackOption> {
    val subs = filter { it.type == "sub" }.map { it.toOption() }
    return listOf(TrackOption("Off", null, subs.none { it.selected }, null)) + subs
}

private fun MpvTrack.toOption(): TrackOption {
    val language = lang?.takeUnless { it == "und" }?.let { Locale.forLanguageTag(it).displayLanguage.ifBlank { it } }
    return TrackOption(
        title = language ?: title ?: "Track $id",
        detail = listOfNotNull(
            codecName(codec),
            channels?.takeIf { it > 0 }?.let(::channelsLabel),
            title?.takeIf { language != null && it != language },
            "External".takeIf { external },
        ).joinToString(" · ").ifEmpty { null },
        selected = selected,
        id = id,
    )
}

internal fun channelsLabel(count: Int): String = when (count) {
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "${count}ch"
}

/** Friendly names for mpv/FFmpeg codec ids. */
internal fun codecName(codec: String?): String = when (codec?.lowercase()) {
    "h264" -> "H.264"
    "hevc" -> "HEVC"
    "vp9" -> "VP9"
    "av1" -> "AV1"
    "mpeg2video" -> "MPEG-2"
    "vc1" -> "VC-1"
    "aac" -> "AAC"
    "ac3" -> "Dolby Digital"
    "eac3" -> "Dolby Digital+"
    "truehd" -> "Dolby TrueHD"
    "dts" -> "DTS"
    "flac" -> "FLAC"
    "alac" -> "ALAC"
    "opus" -> "Opus"
    "vorbis" -> "Vorbis"
    "mp3" -> "MP3"
    "subrip" -> "SRT"
    "ass", "ssa" -> "ASS/SSA"
    "hdmv_pgs_subtitle" -> "PGS"
    "webvtt" -> "WebVTT"
    "dvd_subtitle" -> "VobSub"
    "dvb_subtitle" -> "DVB"
    "mov_text" -> "Timed Text"
    "eia_608" -> "Closed captions"
    null -> "Unknown"
    else -> codec.uppercase()
}

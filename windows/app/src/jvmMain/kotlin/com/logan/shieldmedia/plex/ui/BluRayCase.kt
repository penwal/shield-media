package com.logan.shieldmedia.plex.ui

import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlin.math.min
import kotlin.math.roundToInt

/** The Blu-Ray room's colours: cool ice light and the blue of a Blu-Ray case. */
internal val BluIce = Color(0xFFD8ECFF)
internal val BluIceDeep = Color(0xFF5FA8FF)
private val TrayDark = Color(0xFF07101E)

/** How long the case takes to open before the movie's page; any key or click skips it. */
/** Pace of the whole opening: 1 = the original timing, higher = slower. */
private const val PACE = 1.6f
private const val OPEN_MS = 2350f * PACE
private val Smooth = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val EaseOut = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val EaseIn = CubicBezierEasing(0.5f, 0f, 0.9f, 0.4f)

/** The poster's shape, as everywhere in the Blu-Ray room. */
private val CaseShape = RoundedCornerShape(12.dp)

/** The poster, the way the Blu-Ray room has always shown it: an icy outline and rounded corners. */
@Composable
internal fun BluRayCase(posterUrl: String?, title: String, modifier: Modifier = Modifier) {
    val shape = CaseShape
    Box(
        modifier
            .clip(shape)
            .background(TrayDark)
            .border(1.dp, BluIce.copy(alpha = 0.6f), shape),
    ) {
        AsyncImage(posterUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** Inside an open case: the dark tray and the hub the disc clips onto. */
@Composable
private fun CaseInterior(modifier: Modifier = Modifier) {
    val shape = CaseShape
    Box(modifier.clip(shape).background(TrayDark).border(1.5.dp, BluIceDeep.copy(alpha = 0.4f), shape)) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.width * 0.43f
            drawCircle(BluIceDeep.copy(alpha = 0.10f), radius = r, center = c)
            drawCircle(BluIce.copy(alpha = 0.18f), radius = r, center = c, style = Stroke(1.5f))
            drawCircle(BluIce.copy(alpha = 0.35f), radius = r * 0.18f, center = c, style = Stroke(3f))
            // Moulded ribs along the edges, like a real case.
            for (i in 1..6) {
                val y = size.height * (0.12f + i * 0.11f)
                drawLine(BluIce.copy(alpha = 0.06f), Offset(size.width * 0.03f, y), Offset(size.width * 0.06f, y), strokeWidth = 2f)
            }
        }
    }
}

/**
 * The disc itself, printed the way real discs are: the film's backdrop faded into a dark disc,
 * with its logo (or title) across the top. [spin] turns the print; the light on its surface stays
 * put, the way it does on a real spinning disc.
 */
@Composable
internal fun BluRayDisc(artUrl: String?, logoUrl: String?, title: String, spin: Float, modifier: Modifier = Modifier, blur: Float = 0f) {
    Box(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { rotationZ = spin }.clip(CircleShape).background(Color(0xFF0A0F18))) {
            AsyncImage(
                artUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f },
            )
            // The print: a dark wash, then the logo in the band above the hub.
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.15f), Color.Black.copy(alpha = 0.55f))))
            }
            val d = maxWidth
            Box(
                Modifier.fillMaxSize().padding(start = d * 0.2f, end = d * 0.2f, top = d * 0.12f, bottom = d * 0.64f),
                contentAlignment = Alignment.Center,
            ) {
                if (logoUrl != null) {
                    AsyncImage(logoUrl, contentDescription = title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        title.uppercase(),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = (d.value * 0.07f).sp,
                        letterSpacing = 0.12.em,
                        maxLines = 2,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2
            // Printed label, a little darker toward the edge, then the shiny data side's rim.
            drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)), center = c, radius = r), radius = r, center = c)
            // Spinning too fast to see the print: it smears into soft rings.
            if (blur > 0f) {
                drawCircle(Color(0xFF16202E).copy(alpha = 0.6f * blur), radius = r, center = c)
                var ring = r * 0.32f
                var i = 0
                while (ring < r) {
                    drawCircle(BluIce.copy(alpha = (if (i % 2 == 0) 0.10f else 0.04f) * blur), radius = ring, center = c, style = Stroke(r * 0.035f))
                    ring += r * 0.045f
                    i++
                }
            }
            // Iridescent sheen, fixed in place while the disc turns under it.
            drawCircle(
                Brush.sweepGradient(
                    listOf(
                        Color.Transparent, Color(0x3348C8FF), Color(0x26B070FF), Color.Transparent,
                        Color.Transparent, Color(0x2A70FFD0), Color(0x30FFFFFF), Color.Transparent,
                    ),
                    center = c,
                ),
                radius = r,
                center = c,
            )
            drawCircle(BluIce.copy(alpha = 0.55f), radius = r - 1f, center = c, style = Stroke(2f))
            // The clear inner ring and the hole.
            drawCircle(Color(0xCC1A2230), radius = r * 0.30f, center = c)
            drawCircle(BluIce.copy(alpha = 0.35f), radius = r * 0.30f, center = c, style = Stroke(1.5f))
            drawCircle(Color(0xFF03060B), radius = r * 0.14f, center = c)
            drawCircle(BluIce.copy(alpha = 0.5f), radius = r * 0.14f, center = c, style = Stroke(1.5f))
        }
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Opening a title in the Blu-Ray room: the case lifts out of the shelf toward you and swings
 * open, the disc rises out of it and spins up, then slides into a slot of light, which flashes
 * as the screen goes dark for the movie's page.
 * [from] is where the case sat on screen (window pixels). Any key or click skips to the page.
 */
@Composable
internal fun CaseOpening(posterUrl: String?, artUrl: String?, logoUrl: String?, title: String, from: Rect?, onDone: () -> Unit) {
    val t = remember { Animatable(0f) }
    var finished by remember { mutableStateOf(false) }
    val finish = {
        if (!finished) {
            finished = true
            onDone()
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
        t.animateTo(1f, tween(OPEN_MS.toInt(), easing = LinearEasing))
        finish()
    }
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onKeyEvent { if (it.type == KeyEventType.KeyDown) { finish(); true } else false }
            .pointerInput(Unit) { detectTapGestures { finish() } }
            .focusable(),
    ) {
        val w0 = constraints.maxWidth.toFloat()
        val h0 = constraints.maxHeight.toFloat()
        val ms = t.value * OPEN_MS
        fun stage(start: Float, end: Float, easing: Easing = EaseOut) = easing.transform(((ms - start * PACE) / ((end - start) * PACE)).coerceIn(0f, 1f))
        val lift = stage(0f, 420f)
        val open = stage(320f, 920f, Smooth)
        val rise = stage(860f, 1350f, Smooth)
        val spinUp = stage(1250f, 2000f, EaseIn)
        val slot = stage(1300f, 1650f)
        val insert = stage(1900f, 2180f, EaseIn)
        val flash = stage(2120f, 2260f)
        val black = stage(2180f, 2350f)

        // Where the case starts (on the shelf) and ends (opened, centred).
        val start = from ?: Rect(w0 * 0.64f, h0 * 0.17f, w0 * 0.64f + h0 * 0.51f, h0 * 0.83f)
        val endScale = min(1.2f, h0 * 0.66f / start.height)
        val scale = lerp(1f, endScale, lift)
        val w = start.width * scale
        val h = start.height * scale
        // The hinge (the case's left edge) ends at the centre, so the open case is centred.
        val hingeX = lerp(start.left, w0 / 2f, lift)
        val top = lerp(start.top, (h0 - h) / 2f, lift)
        fun px(v: Float) = with(density) { v.toDp() }

        // The disc: seated in the tray, rising to the centre, spinning up, then into the slot.
        val discSize = w * 0.86f
        val discScale = lerp(1f, 1.3f, rise)
        val radius = discSize * 1.3f / 2f
        val slotY = h0 / 2f + radius + with(density) { 36.dp.toPx() }
        val cx = lerp(hingeX + w / 2f, w0 / 2f, rise)
        val cy = lerp(top + h / 2f, h0 / 2f, rise) + insert * (slotY + radius - h0 / 2f)
        // Upright (logo level) while it comes out and rises; it only turns once it spins up.
        // It keeps speeding up, all the way into the slot.
        val spinTime = ((ms - 1250f * PACE) / (750f * PACE)).coerceAtLeast(0f)
        val spin = spinTime * spinTime * 2200f

        // The room dims around the case.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.82f * lift + 0.18f * rise }.background(Color.Black))

        // A cool glow behind the disc that swells as it spins up.
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = (0.35f * lift + 0.65f * rise) * (1f - insert) }) {
            val c = Offset(cx, cy)
            drawCircle(Brush.radialGradient(listOf(BluIceDeep.copy(alpha = 0.35f + 0.25f * spinUp), Color.Transparent), center = c, radius = h0 * 0.6f), radius = h0 * 0.6f, center = c)
        }

        // Inside of the case (right of the hinge), fading as the disc leaves it.
        CaseInterior(
            Modifier
                .offset { IntOffset(hingeX.roundToInt(), top.roundToInt()) }
                .size(px(w), px(h))
                .graphicsLayer { alpha = (1f - rise) * lift.coerceAtLeast(0.01f) },
        )

        // The disc, cut off at the slot as it slides in.
        Box(Modifier.fillMaxSize().drawWithContent { clipRect(bottom = slotY) { this@drawWithContent.drawContent() } }) {
            BluRayDisc(
                artUrl,
                logoUrl,
                title,
                spin,
                Modifier
                    .offset { IntOffset((cx - discSize / 2f).roundToInt(), (cy - discSize / 2f).roundToInt()) }
                    .size(px(discSize), px(discSize))
                    .graphicsLayer {
                        scaleX = discScale
                        scaleY = discScale
                        alpha = if (open > 0.05f) 1f else 0f
                    },
                blur = (spinUp * 1.4f).coerceAtMost(1f),
            )
        }

        // The slot: a thin line of light that opens under the disc, and flashes as it takes it.
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = slot * (1f - black) }) {
            val half = radius * 1.12f * (0.4f + 0.6f * slot) * (1f + 0.35f * flash)
            val x0 = w0 / 2f - half
            val x1 = w0 / 2f + half
            val glow = 0.45f + 0.55f * insert + 0.6f * flash
            val band = 26.dp.toPx()
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, BluIceDeep.copy(alpha = (0.35f * glow).coerceAtMost(1f)), Color.Transparent),
                    startY = slotY - band,
                    endY = slotY + band,
                ),
                topLeft = Offset(x0, slotY - band),
                size = androidx.compose.ui.geometry.Size(x1 - x0, band * 2),
            )
            drawLine(
                Brush.horizontalGradient(listOf(Color.Transparent, BluIce.copy(alpha = glow.coerceAtMost(1f)), Color.Transparent), startX = x0, endX = x1),
                Offset(x0, slotY),
                Offset(x1, slotY),
                strokeWidth = 3.dp.toPx(),
            )
        }

        // The front cover, swinging open on its left edge. Past halfway it shows its inside.
        val angle = 168f * open
        Box(
            Modifier
                .offset { IntOffset(hingeX.roundToInt(), top.roundToInt()) }
                .size(px(w), px(h))
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    rotationY = -angle
                    cameraDistance = 14f * density.density
                    alpha = 1f - rise
                },
        ) {
            if (angle < 90f) {
                BluRayCase(posterUrl, title, Modifier.fillMaxSize())
            } else {
                CaseInterior(Modifier.fillMaxSize())
            }
        }

        // Down to black for the movie's page.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = black }.background(Color.Black))
    }
}

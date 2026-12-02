package com.logan.shieldmedia.plex.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexStream
import kotlin.math.roundToInt

/**
 * A Blu-Ray title's own page, like the back of its case: big artwork, the story, the disc's
 * specs, the cast and Play, with the case (and its disc, sliding out) beside it. Episodes and
 * anything else that isn't a film use the regular page ([fallback]).
 */
@Composable
fun BluRayDetailsScreen(
    env: PlexEnv,
    ratingKey: String,
    onPlay: PlexPlayHandler,
    fallback: @Composable () -> Unit,
) {
    val loaded by produceState<Result<PlexItem>?>(null, ratingKey, env.key) {
        value = runCatching { env.library.item(env.server, ratingKey) ?: error("This title is no longer on the server.") }
    }
    val result = loaded
    when {
        result == null -> Box(Modifier.fillMaxSize().background(Color.Black))
        result.isFailure -> MessageState("Couldn't load this title", result.exceptionOrNull()?.message)
        result.getOrThrow().type != "movie" -> fallback()
        else -> CaseBack(env, result.getOrThrow(), onPlay)
    }
}

@Composable
private fun CaseBack(env: PlexEnv, item: PlexItem, onPlay: PlexPlayHandler) {
    // Everything arrives in a short stagger; the disc slides out of the case last.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(item.ratingKey) { enter.animateTo(1f, tween(1400, easing = LinearEasing)) }
    val ms = enter.value * 1400f
    fun step(i: Int): Float = ((ms - i * 80f) / 420f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
    val discOut = ((ms - 650f) / 700f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) * (1f - it) }

    val drift by rememberInfiniteTransition(label = "drift").animateFloat(
        initialValue = 1.04f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(28_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift",
    )
    // The disc stands upright (logo level), with only a slow, slight sway.
    val turn by rememberInfiniteTransition(label = "turn").animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(6_000, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse),
        label = "turn",
    )

    // The disc gets a different background from the one behind the page (null: just the logo).
    val discArt by produceState<String?>(null, item.ratingKey) { value = runCatching { env.secondaryBackdrop(item) }.getOrNull() }

    // Play: the case opens and the disc loads into the player (CaseOpening), then the narrator
    // and the film. Holds "from the start" once Play is picked.
    var loading by remember { mutableStateOf<Boolean?>(null) }
    var caseBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val play: (Boolean) -> Unit = { fromStart -> if (loading == null) loading = fromStart }

    val playFocus = remember { FocusRequester() }
    LaunchedEffect(item.ratingKey) {
        withFrameNanos { }
        runCatching { playFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // The artwork, slowly drifting closer, under a dark wash so the words always read.
        AsyncImage(
            env.backdrop(item),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = drift
                scaleY = drift
                alpha = 0.6f * step(0)
            },
        )
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Black.copy(alpha = 0.55f), Color.Transparent), endX = size.width * 0.75f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)), startY = size.height * 0.55f))
            drawCircle(
                Brush.radialGradient(listOf(BluIceDeep.copy(alpha = 0.18f), Color.Transparent), center = Offset(size.width * 0.78f, size.height * 0.5f), radius = size.height * 0.7f),
                radius = size.height * 0.7f,
                center = Offset(size.width * 0.78f, size.height * 0.5f),
            )
        }

        Row(Modifier.fillMaxSize().padding(start = 64.dp, end = 56.dp, top = 40.dp, bottom = 40.dp)) {
            // The words step back while the case opens.
            Column(
                Modifier.weight(1f).fillMaxHeight().graphicsLayer { alpha = if (loading != null) 0f else 1f },
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                fun Modifier.arrive(i: Int) = graphicsLayer {
                    val p = step(i)
                    alpha = p
                    translationY = (1f - p) * 28.dp.toPx()
                }
                Text(
                    "BLU-RAY  ·  COLLECTION",
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.32.em),
                    color = ShieldColors.Accent,
                    modifier = Modifier.arrive(0),
                )
                Box(Modifier.arrive(1)) { TitleOrLogo(env, item, maxLogoHeight = 150.dp) }
                Box(Modifier.arrive(2)) { FactsAndBadges(item) }
                item.tagline?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.9f), modifier = Modifier.arrive(3))
                }
                item.summary?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyLarge,
                        color = ShieldColors.OnSurfaceMuted,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 680.dp).arrive(4),
                    )
                }
                TechSheet(item, Modifier.arrive(5))
                Row(Modifier.padding(top = 6.dp).arrive(6), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val resumeAt = item.viewOffset?.takeIf { it > 0 }
                    PrimaryButton(
                        text = if (resumeAt != null) "Resume  ${formatTimestamp(resumeAt)}" else "Play",
                        icon = Icons.Filled.PlayArrow,
                        onClick = { play(false) },
                        modifier = Modifier.focusRequester(playFocus),
                    )
                    if (resumeAt != null) {
                        SecondaryButton(text = "From the start", icon = Icons.Filled.Replay, onClick = { play(true) })
                    }
                }
                Cast(env, item, Modifier.padding(top = 10.dp).arrive(7))
            }

            // The case, with its disc sliding out of the side and slowly turning.
            BoxWithConstraints(Modifier.fillMaxHeight().width(520.dp), contentAlignment = Alignment.Center) {
                val caseH = maxHeight * 0.72f
                val caseW = caseH * 2f / 3f
                val density = LocalDensity.current
                val disc = caseW * 0.9f
                val slide = with(density) { (caseW * 0.42f * discOut).toPx() }
                BluRayDisc(
                    discArt,
                    env.logo(item),
                    item.title,
                    turn,
                    Modifier
                        .offset { IntOffset(slide.roundToInt(), 0) }
                        .size(disc)
                        .graphicsLayer { alpha = if (loading != null) 0f else discOut },
                )
                val caseIn = step(1)
                BluRayCase(
                    env.posterLarge(item),
                    item.title,
                    Modifier
                        .size(caseW, caseH)
                        .graphicsLayer {
                            alpha = if (loading != null) 0f else caseIn
                            translationX = (1f - caseIn) * 60.dp.toPx() - slide * 0.35f
                        }
                        .onGloballyPositioned { caseBounds = it.boundsInRoot() },
                )
            }
        }

        loading?.let { fromStart ->
            CaseOpening(
                posterUrl = env.posterLarge(item),
                artUrl = discArt,
                logoUrl = env.logo(item),
                title = item.title,
                from = caseBounds,
                onDone = { env.play(item, fromStart, onPlay) },
            )
        }
    }
}

/** The disc's specs, the way the back of a case lists them. */
@Composable
private fun TechSheet(item: PlexItem, modifier: Modifier = Modifier) {
    val media = item.media.firstOrNull() ?: return
    val part = media.parts.firstOrNull()
    val streams = part?.streams.orEmpty()
    val video = streams.firstOrNull { it.streamType == PlexStream.VIDEO }
    val audio = streams.filter { it.streamType == PlexStream.AUDIO }.let { a -> a.firstOrNull { it.selected == true } ?: a.firstOrNull() }
    val rows = listOfNotNull(
        video?.let { "VIDEO" to (it.extendedDisplayTitle ?: it.displayTitle ?: media.videoResolution.orEmpty()) },
        audio?.let { "AUDIO" to (it.extendedDisplayTitle ?: it.displayTitle ?: media.audioCodec.orEmpty()) },
        media.bitrate?.takeIf { it > 0 }?.let { "BITRATE" to "%.1f Mbps".format(it / 1000.0) },
        part?.size?.takeIf { it > 0 }?.let { "SIZE" to "%.1f GB".format(it / 1e9) },
    ).filter { it.second.isNotBlank() }
    if (rows.isEmpty()) return
    Column(
        modifier
            .widthIn(max = 680.dp)
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .border(1.dp, Brush.horizontalGradient(listOf(BluIce.copy(alpha = 0.45f), BluIce.copy(alpha = 0.08f))), RoundedCornerShape(10.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.2.em),
                    color = BluIce,
                    modifier = Modifier.width(96.dp),
                )
                Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.88f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Cast(env: PlexEnv, item: PlexItem, modifier: Modifier = Modifier) {
    val people = item.roles.take(7)
    if (people.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        people.forEach { person ->
            Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(ShieldColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                    Text(person.tag.take(1), style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurfaceMuted)
                    AsyncImage(env.person(person.thumb), contentDescription = person.tag, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(6.dp))
                Text(person.tag, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                person.role?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = ShieldColors.OnSurfaceFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

package com.logan.shieldmedia.plex.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import kotlinx.coroutines.delay

/** What For You's loading screen says it's up to, one after another. */
private val ForYouSteps = listOf(
    "Raiding your watch history",
    "Counting how many times you rewatched that one movie",
    "Asking Plex what's similar",
    "Judging your taste (lovingly)",
    "Skipping everything you've already seen",
    "Lining up the sequels",
    "Making the popcorn",
    "Finding your next favorite",
)

/**
 * The first time For You is worked out (it reads the whole library, so it takes a moment):
 * a page in the style of the start-up screen, with a pulsing sparkle and a line that keeps
 * changing. It takes focus, so the remote stays on the page rather than wandering into the menu.
 */
@Composable
internal fun ForYouLoading() {
    val enter = remember { Animatable(0f) }
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        // Picks already worked out arrive within a moment: the page doesn't flash up for those.
        delay(300)
        enter.animateTo(1f, tween(700, easing = Motion.EaseOut))
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_900)
            step = (step + 1) % ForYouSteps.size
        }
    }
    val pulse by rememberInfiniteTransition(label = "sparkle").animateFloat(
        initialValue = 0.82f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(900, easing = Motion.EaseOut), RepeatMode.Reverse),
        label = "pulse",
    )

    Box(Modifier.fillMaxSize().background(ShieldColors.Background).focusable(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = enter.value }) {
            drawRect(
                Brush.radialGradient(
                    listOf(ShieldColors.Accent.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width / 2, size.height * 0.45f),
                    radius = size.width * 0.5f,
                ),
            )
        }
        Column(
            Modifier.graphicsLayer {
                alpha = enter.value
                val s = 0.96f + 0.04f * enter.value
                scaleX = s
                scaleY = s
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ShieldIcon(
                ShieldIcons.Sparkles,
                contentDescription = null,
                size = 46.dp,
                tint = ShieldColors.Accent,
                modifier = Modifier.graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                    alpha = 0.6f + 0.4f * (pulse - 0.82f) / 0.30f
                },
            )
            Spacer(Modifier.height(30.dp))
            Text(
                "Picking movies for you",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                color = ShieldColors.OnSurface,
            )
            Spacer(Modifier.height(14.dp))
            AnimatedContent(
                targetState = ForYouSteps[step],
                transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(250)) },
                label = "step",
            ) { text ->
                Text(
                    text.uppercase(),
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.18.em),
                    color = ShieldColors.OnSurfaceMuted,
                )
            }
            Spacer(Modifier.height(30.dp))
            LoadingRail()
        }
    }
}

/** A thin rail with a soft light running along it, as on the start-up screen. */
@Composable
private fun LoadingRail() {
    val sweep by rememberInfiniteTransition(label = "rail").animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    Canvas(Modifier.width(220.dp).height(2.dp)) {
        drawRect(Color.White.copy(alpha = 0.10f))
        val x = size.width * sweep
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, ShieldColors.Accent, Color.Transparent),
                startX = x - 60.dp.toPx(),
                endX = x + 60.dp.toPx(),
            ),
        )
    }
}

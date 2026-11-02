package com.logan.shieldmedia.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

private val RowShape = RoundedCornerShape(12.dp)
private val ChipShape = RoundedCornerShape(50)

/**
 * The one list row used everywhere (settings, sources, side panels, channel lists). Hover gives
 * a soft lift; keyboard focus a bright outline; "selected" a quiet tint.
 */
@Composable
fun ShieldListItem(
    selected: Boolean,
    onClick: () -> Unit,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused = interaction.collectIsFocusedAsState().value && InputMode.keyboard
    val bg by animateColorAsState(
        when {
            hovered || focused -> Color.White.copy(alpha = 0.12f)
            selected -> Color.White.copy(alpha = 0.06f)
            else -> Color.Transparent
        },
        tween(Motion.FOCUS_MS),
    )
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RowShape)
            .background(bg)
            .then(if (focused) Modifier.border(2.dp, ShieldColors.FocusOutline, RowShape) else Modifier)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick, onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides ShieldColors.OnSurface) {
            if (leadingContent != null) Box(contentAlignment = Alignment.Center, content = leadingContent)
            Column(Modifier.weight(1f)) {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.titleMedium) { headlineContent() }
                if (supportingContent != null) {
                    CompositionLocalProvider(
                        LocalTextStyle provides MaterialTheme.typography.bodySmall,
                        LocalContentColor provides ShieldColors.OnSurfaceMuted,
                    ) { supportingContent() }
                }
            }
            if (trailingContent != null) {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.labelLarge) { trailingContent() }
            }
        }
    }
}

/** Pill filter (library sort, categories, seasons): hairline at rest, tinted when chosen, lit on hover. */
@Composable
fun ShieldChip(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused = interaction.collectIsFocusedAsState().value && InputMode.keyboard
    val active = hovered || focused
    val bg by animateColorAsState(
        when {
            active -> ShieldColors.OnSurface
            selected -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        tween(Motion.FOCUS_MS),
    )
    val fg by animateColorAsState(
        when {
            active -> ShieldColors.Background
            selected -> ShieldColors.OnSurface
            else -> ShieldColors.OnSurfaceMuted
        },
        tween(Motion.FOCUS_MS),
    )
    Box(
        modifier
            .clip(ChipShape)
            .background(bg)
            .then(if (!selected && !active) Modifier.border(1.dp, ShieldColors.Hairline, ChipShape) else Modifier)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides fg,
            LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(color = fg),
        ) { content() }
    }
}

/**
 * Fades content out over [top]/[bottom] at the list's edges, so rows scrolling under a title
 * dissolve instead of being sliced in half.
 */
fun Modifier.fadingEdges(top: androidx.compose.ui.unit.Dp = 28.dp, bottom: androidx.compose.ui.unit.Dp = 28.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val t = top.toPx() / size.height
        val b = 1f - bottom.toPx() / size.height
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                t to Color.Black,
                b to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

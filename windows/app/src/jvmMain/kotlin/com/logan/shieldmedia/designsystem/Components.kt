package com.logan.shieldmedia.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

private val CardShape = RoundedCornerShape(8.dp)

/**
 * Hover, keyboard focus and press for anything clickable: [onActive] fires when the pointer
 * rests on it or it takes keyboard focus (what D-pad focus did on the TV: hero art, previews).
 * Right-click runs [onSecondaryClick] (the TV's long-press).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.shieldClickable(
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
    onSecondaryClick: (() -> Unit)? = null,
): Modifier = this
    .pointerHoverIcon(PointerIcon.Hand)
    .then(if (onSecondaryClick != null) Modifier.onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary), onClick = onSecondaryClick) else Modifier)
    .clickable(interactionSource = interaction, indication = null, onClick = onClick)

@Composable
private fun MutableInteractionSource.isActive(): Boolean {
    val hovered by collectIsHoveredAsState()
    val focused by collectIsFocusedAsState()
    return hovered || (focused && InputMode.keyboard)
}

@Composable
private fun HoverCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val active = interaction.isActive()
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(active) { if (active) onFocused() }
    val scale by animateFloatAsState(
        when {
            pressed -> 1.02f
            active -> 1.05f
            else -> 1f
        },
        tween(Motion.FOCUS_MS, easing = Motion.EaseOut),
        label = "cardScale",
    )
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (active) 18.dp else 0.dp, CardShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CardShape)
            .background(ShieldColors.SurfaceHigh)
            .then(if (active) Modifier.border(2.dp, ShieldColors.FocusOutline, CardShape) else Modifier)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick, onLongClick),
        content = content,
    )
}

/** Shown while an image loads or when there is none: the title, quietly, instead of a blank tile. */
@Composable
private fun BoxScope.ImageOrTitle(imageUrl: String?, title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = ShieldColors.OnSurfaceFaint,
        textAlign = TextAlign.Center,
        maxLines = 3,
        modifier = Modifier.align(Alignment.Center).padding(12.dp),
    )
    if (imageUrl != null) {
        AsyncImage(
            model = imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun BoxScope.ProgressAndBadge(progress: Float?, badge: String?) {
    if (progress != null && progress > 0f) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(4.dp)
                .background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(ShieldColors.Accent))
        }
    }
    if (badge != null) {
        Text(
            text = badge,
            style = MaterialTheme.typography.labelMedium,
            color = ShieldColors.OnAccent,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .background(ShieldColors.Accent, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** 2:3 poster for movies, shows and seasons. Right-click runs [onLongClick]. */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    progress: Float? = null,
    badge: String? = null,
    /** A strip across the bottom of the poster (Coming Soon's "OUT NOW" or "DEC 16"); [ribbonHighlight] fills it with the accent. */
    ribbon: String? = null,
    ribbonHighlight: Boolean = false,
    width: Dp = CardSize.Poster,
    focusModifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit = {},
) {
    Column(modifier.width(width)) {
        HoverCard(
            onClick = onClick,
            onLongClick = onLongClick,
            onFocused = onFocused,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).then(focusModifier),
        ) {
            ImageOrTitle(imageUrl, title)
            ProgressAndBadge(progress, badge)
            if (ribbon != null) PosterRibbon(ribbon, ribbonHighlight)
        }
        CardCaption(title, subtitle)
    }
}

@Composable
private fun BoxScope.PosterRibbon(text: String, highlight: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = if (highlight) ShieldColors.OnAccent else Color.White,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(if (highlight) ShieldColors.Accent else Color.Black.copy(alpha = 0.72f))
            .padding(vertical = 5.dp),
    )
}

/** 16:9 thumbnail for episodes, continue watching and channels. Right-click runs [onLongClick]. */
@Composable
fun LandscapeCard(
    title: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    progress: Float? = null,
    badge: String? = null,
    width: Dp = CardSize.Landscape,
    focusModifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit = {},
) {
    Column(modifier.width(width)) {
        HoverCard(
            onClick = onClick,
            onLongClick = onLongClick,
            onFocused = onFocused,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(focusModifier),
        ) {
            ImageOrTitle(imageUrl, title)
            ProgressAndBadge(progress, badge)
        }
        CardCaption(title, subtitle)
    }
}

@Composable
private fun CardCaption(title: String, subtitle: String?) {
    Column(Modifier.padding(top = 12.dp, start = 2.dp, end = 2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = ShieldColors.OnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The TV app kept the focused card at a fixed spot while rows scrolled under it; with a mouse
 * that's unwanted, so this only passes its content through (kept so screens read the same).
 */
@Composable
fun PivotScroll(pivot: Dp, onlyWhenHidden: Boolean = false, content: @Composable () -> Unit) = content()

/**
 * Titled horizontal row; the building block for home, details and library screens. Hovering
 * the row shows arrows at its ends that page it left and right (a mouse wheel scrolls the page,
 * not the row).
 */
@Composable
fun ContentRow(
    title: String,
    modifier: Modifier = Modifier,
    /** Left/right margin; 0 when the row sits inside something already padded. */
    inset: Dp = Spacing.ScreenH,
    state: LazyListState = rememberLazyListState(),
    /** In place of the plain title (a show's season picker). */
    header: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scope = rememberCoroutineScope()
    Column(modifier.hoverable(interaction)) {
        if (header != null) {
            header()
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = ShieldColors.OnSurface,
                modifier = Modifier.padding(start = inset, bottom = 4.dp),
            )
        }
        Box {
            LazyRow(
                state = state,
                // Vertical padding leaves room for the hovered card's scale and shadow.
                contentPadding = PaddingValues(horizontal = inset, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.CardGap),
                content = content,
            )
            fun page(direction: Int) = scope.launch {
                val viewport = state.layoutInfo.viewportSize.width
                state.animateScrollBy(direction * viewport * 0.8f, tween(450, easing = Motion.EaseInOut))
            }
            RowArrow(
                visible = hovered && state.canScrollBackward,
                icon = Icons.Filled.ChevronLeft,
                onClick = { page(-1) },
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
            )
            RowArrow(
                visible = hovered && state.canScrollForward,
                icon = Icons.Filled.ChevronRight,
                onClick = { page(1) },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
            )
        }
    }
}

@Composable
private fun RowArrow(visible: Boolean, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible, modifier, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
        val interaction = remember { MutableInteractionSource() }
        val active = interaction.isActive()
        val bg by animateColorAsState(if (active) ShieldColors.OnSurface else Color.Black.copy(alpha = 0.7f), tween(120))
        val fg by animateColorAsState(if (active) ShieldColors.Background else ShieldColors.OnSurface, tween(120))
        Box(
            Modifier
                .size(48.dp)
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(bg)
                .hoverable(interaction)
                .shieldClickable(interaction, onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(start = Spacing.ScreenH, end = Spacing.ScreenH, top = Spacing.ScreenV, bottom = 16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge, color = ShieldColors.OnSurface)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: ImageVector?,
    rest: Pair<Color, Color>,
    active: Pair<Color, Color>,
    padding: PaddingValues,
) {
    val interaction = remember { MutableInteractionSource() }
    val isActive = interaction.isActive()
    val pressed by interaction.collectIsPressedAsState()
    val (bgTarget, fgTarget) = if (isActive || pressed) active else rest
    val bg by animateColorAsState(bgTarget, tween(Motion.FOCUS_MS))
    val fg by animateColorAsState(fgTarget, tween(Motion.FOCUS_MS))
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(100), label = "press")
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(50))
            .background(bg)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick)
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) { ButtonContent(text, icon) }
    }
}

/** The main action on a screen (Play, Sign in): gold, brighter on hover. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) = PillButton(
    text, onClick, modifier, icon,
    rest = ShieldColors.Accent to ShieldColors.OnAccent,
    active = Color(0xFFFFC94D) to ShieldColors.OnAccent,
    padding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
)

/** Every other action: a quiet glass pill that turns solid white on hover. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) = PillButton(
    text, onClick, modifier, icon,
    rest = Color.White.copy(alpha = 0.10f) to ShieldColors.OnSurface,
    active = ShieldColors.OnSurface to ShieldColors.Background,
    padding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
)

@Composable
private fun RowScope.ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Box(Modifier.width(8.dp))
    }
    Text(text, style = MaterialTheme.typography.titleSmall, color = LocalContentColor.current)
}

/** Outlined spec tag: 4K, DOLBY VISION, ATMOS, PG-13. */
@Composable
fun SpecBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = ShieldColors.OnSurface.copy(alpha = 0.9f),
        modifier = modifier
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
fun MessageState(
    title: String,
    body: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(Spacing.ScreenH),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = ShieldColors.OnSurface, textAlign = TextAlign.Center)
        if (body != null) {
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp).widthIn(max = 560.dp),
            )
        }
        if (action != null) {
            Box(Modifier.padding(top = 24.dp)) { action() }
        }
    }
}

/** Placeholder row while content loads; a slow, gentle pulse rather than a spinner. */
@Composable
fun SkeletonRow(landscape: Boolean = false, modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0.45f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "alpha",
    )
    Column(modifier) {
        Box(
            Modifier
                .padding(start = Spacing.ScreenH, bottom = 18.dp)
                .size(width = 180.dp, height = 18.dp)
                .graphicsLayer { alpha = pulse }
                .background(ShieldColors.SurfaceHigh, RoundedCornerShape(4.dp)),
        )
        Row(Modifier.padding(start = Spacing.ScreenH), horizontalArrangement = Arrangement.spacedBy(Spacing.CardGap)) {
            repeat(9) {
                Box(
                    Modifier
                        .width(if (landscape) CardSize.Landscape else CardSize.Poster)
                        .aspectRatio(if (landscape) 16f / 9f else 2f / 3f)
                        .graphicsLayer { alpha = pulse }
                        .clip(CardShape)
                        .background(ShieldColors.SurfaceHigh),
                )
            }
        }
    }
}

/** Gradient that keeps text legible over artwork: dark on the left and bottom, clear top-right. */
fun Modifier.backdropScrim(): Modifier = this
    .background(
        Brush.horizontalGradient(
            0f to ShieldColors.Background,
            0.3f to ShieldColors.Background.copy(alpha = 0.9f),
            0.55f to ShieldColors.Background.copy(alpha = 0.6f),
            0.8f to ShieldColors.Background.copy(alpha = 0.15f),
            1f to Color.Transparent,
        ),
    )
    .background(
        Brush.verticalGradient(
            0.35f to Color.Transparent,
            0.75f to ShieldColors.Background.copy(alpha = 0.7f),
            1f to ShieldColors.Background,
        ),
    )

/** A thin vertical divider line. */
@Composable
fun VerticalHairline(modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).fillMaxHeight().background(ShieldColors.Hairline))
}

/** A clickable tile of any shape (avatars, cast photos) that lifts and outlines on hover. */
@Composable
fun HoverSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = CardShape,
    activeScale: Float = 1.06f,
    borderWidth: Dp = 2.dp,
    color: Color = ShieldColors.SurfaceHigh,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val active = interaction.isActive()
    val scale by animateFloatAsState(if (active) activeScale else 1f, tween(Motion.FOCUS_MS, easing = Motion.EaseOut), label = "surfaceScale")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(color)
            .then(if (active) Modifier.border(borderWidth, ShieldColors.FocusOutline, shape) else Modifier)
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

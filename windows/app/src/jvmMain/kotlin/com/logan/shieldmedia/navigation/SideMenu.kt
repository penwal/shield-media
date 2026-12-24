package com.logan.shieldmedia.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.isSecondaryPressed
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import com.logan.shieldmedia.designsystem.InputMode
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.shieldClickable

/** Width of the sidebar when open. */
val SideMenuWidth = 248.dp

/** Width of the sidebar folded down to its icons (each icon sits in the middle of it). */
val SideMenuRailWidth = 84.dp

private val ItemShape = RoundedCornerShape(50)

/**
 * The app's navigation: a sidebar with the brand at the top, grouped sections (the Plex
 * libraries come straight from the server), and the current profile at the bottom. The current
 * section carries a soft tint and a small gold dot.
 *
 * [collapsed]: the sidebar is folded down to its icons, and opens over the screen while the
 * mouse is on it (or the keyboard is in it).
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SideMenu(
    currentSection: String?,
    libraries: List<MenuEntry>,
    profileName: String?,
    profileImage: String?,
    collapsed: Boolean = false,
    /** Movies & Series from the live TV service (not every service has them). */
    showVod: Boolean = true,
    modifier: Modifier = Modifier,
    onSelect: (MenuEntry) -> Unit,
    onProfile: () -> Unit,
    /** Scans a library; returns the line to show in its place for a moment. */
    onScan: (suspend (MenuEntry) -> String)? = null,
) {
    // The mouse is on the menu (after a moment, so just passing over it doesn't open it).
    var pointerInside by remember { mutableStateOf(false) }
    var hoverOpen by remember { mutableStateOf(false) }
    LaunchedEffect(pointerInside) {
        delay(if (pointerInside) 120 else 180)
        hoverOpen = pointerInside
    }
    var focusInside by remember { mutableStateOf(false) }
    // Open until the mouse leaves it, even after picking a section.
    val open = !collapsed || hoverOpen || (focusInside && InputMode.keyboard)
    val openness by animateFloatAsState(if (open) 1f else 0f, tween(220, easing = Motion.EaseOut))
    val select = onSelect

    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .width(SideMenuRailWidth + (SideMenuWidth - SideMenuRailWidth) * openness)
            .onPointerEvent(PointerEventType.Enter) { pointerInside = true }
            .onPointerEvent(PointerEventType.Exit) { pointerInside = false }
            .onFocusChanged { focusInside = it.hasFocus }
            .drawWithContent {
                // Open over a folded menu's screen: a soft shadow on the screen beside it.
                if (collapsed && openness > 0f) {
                    drawRect(
                        Brush.horizontalGradient(
                            listOf(Color.Black.copy(alpha = 0.55f * openness), Color.Transparent),
                            startX = size.width,
                            endX = size.width + 48.dp.toPx(),
                        ),
                        topLeft = Offset(size.width, 0f),
                        size = Size(48.dp.toPx(), size.height),
                    )
                }
                // Deep slate panel with a faint warm glow behind the brand.
                drawRect(Brush.verticalGradient(listOf(Color(0xFF16181F), Color(0xFF0D0F13))))
                drawRect(
                    Brush.radialGradient(
                        listOf(ShieldColors.Accent.copy(alpha = 0.08f), Color.Transparent),
                        center = Offset(0f, 0f),
                        radius = size.width * 1.1f,
                    ),
                )
                drawContent()
                drawRect(ShieldColors.Hairline, topLeft = Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height))
            }
            .clipToBounds(),
    ) {
        CompositionLocalProvider(LocalMenuOpenness provides openness) {
        // In a short window the menu scrolls instead of cutting off what doesn't fit; with room
        // to spare, Account and Settings still sit at the bottom.
        val viewport = maxHeight
        Column(
            Modifier
                .fillMaxHeight()
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .width(SideMenuWidth)
                .verticalScroll(rememberScrollState()),
        ) {
        Column(
            Modifier
                .heightIn(min = viewport)
                .padding(horizontal = 14.dp, vertical = 22.dp),
        ) {
        Brand()
        Spacer(Modifier.height(18.dp))

        MenuItem(Destination.Search.asEntry(), currentSection, select)
        MenuItem(Destination.Home.asEntry(), currentSection, select)
        MenuItem(Destination.ForYou.asEntry(), currentSection, select)
        // Always here, even offline: downloads play with no server.
        MenuItem(Destination.Downloads.asEntry(), currentSection, select)
        MenuItem(Destination.Together.asEntry(), currentSection, select)

        // One entry per Plex library (Blu-Ray, Movies, TV Shows...), straight from the server.
        if (libraries.isNotEmpty()) {
            Section("Library")
            libraries.forEach { MenuItem(it, currentSection, select, onScan) }
        }

        Section("Live TV")
        MenuItem(Destination.LiveTv.asEntry(), currentSection, select)
        if (showVod) MenuItem(Destination.IptvVod.asEntry(), currentSection, select)

        Spacer(Modifier.weight(1f))
        Section("Account")
        ProfileItem(profileName, profileImage, onProfile)
        MenuItem(Destination.Settings.asEntry(), currentSection, select)
        }
        }
        }
    }
}

/** How far open the menu is (0: just its icons, 1: open), for the parts that fade as it folds. */
private val LocalMenuOpenness = compositionLocalOf { 1f }

@Composable
private fun Brand() {
    val openness = LocalMenuOpenness.current
    Row(
        Modifier.padding(start = 14.dp).height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Canvas(Modifier.size(width = 22.dp, height = 24.dp)) {
            val path = Path().apply {
                moveTo(size.width * 0.12f, size.height * 0.08f)
                lineTo(size.width * 0.12f, size.height * 0.92f)
                lineTo(size.width * 0.98f, size.height * 0.5f)
                close()
            }
            drawPath(path, ShieldColors.Accent)
        }
        Column(Modifier.graphicsLayer { alpha = openness }) {
            Text("Plex Reforged", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ShieldColors.OnSurface)
            Text("PLEX · LIVE TV", style = MaterialTheme.typography.labelSmall, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

@Composable
private fun ColumnScope.Section(title: String) {
    val openness = LocalMenuOpenness.current
    Box(Modifier.height(34.dp).padding(start = 18.dp), contentAlignment = Alignment.BottomStart) {
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = ShieldColors.OnSurfaceFaint,
            modifier = Modifier.padding(bottom = 8.dp).graphicsLayer { alpha = openness },
        )
        Box(
            Modifier
                .padding(start = 10.dp, bottom = 12.dp)
                .size(width = 20.dp, height = 1.dp)
                .graphicsLayer { alpha = 1f - openness }
                .background(ShieldColors.Hairline),
        )
    }
}

@Composable
private fun MenuRow(
    selected: Boolean,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    label: String,
    extra: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused = interaction.collectIsFocusedAsState().value && com.logan.shieldmedia.designsystem.InputMode.keyboard
    val bg by animateColorAsState(
        when {
            hovered || focused -> Color.White.copy(alpha = 0.10f)
            selected -> Color.White.copy(alpha = 0.06f)
            else -> Color.Transparent
        },
        tween(Motion.FOCUS_MS),
    )
    val fg = if (selected || hovered || focused) ShieldColors.OnSurface else ShieldColors.OnSurfaceMuted
    val openness = LocalMenuOpenness.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            // Current section: a small gold dot just outside the pill.
            .drawBehind {
                if (selected) drawCircle(ShieldColors.Accent, radius = 3.dp.toPx(), center = Offset(-7.dp.toPx(), size.height / 2))
            }
            .then(extra)
            .clip(ItemShape)
            .drawBehind { drawRect(bg.copy(alpha = bg.alpha * openness)) }
            .hoverable(interaction)
            .shieldClickable(interaction, onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides fg) { leading() }
        }
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { alpha = openness },
        )
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MenuItem(dest: MenuEntry, currentSection: String?, onSelect: (MenuEntry) -> Unit, onScan: (suspend (MenuEntry) -> String)? = null) {
    // After a right-click: what the scan said, in place of the name for a few seconds.
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scan = if (onScan != null && dest.sectionKey != null) {
        Modifier.onPointerEvent(PointerEventType.Press) { e ->
            if (e.buttons.isSecondaryPressed && status == null) {
                status = "Starting a scan…"
                scope.launch {
                    status = onScan(dest)
                    delay(3_500)
                    status = null
                }
            }
        }
    } else {
        Modifier
    }
    MenuRow(
        selected = currentSection == dest.id,
        onClick = { onSelect(dest) },
        leading = { ShieldIcon(dest.icon, contentDescription = null, size = 22.dp) },
        label = status ?: dest.label,
        extra = scan,
    )
}

@Composable
private fun ProfileItem(name: String?, image: String?, onClick: () -> Unit) {
    if (name == null) return
    MenuRow(
        selected = false,
        onClick = onClick,
        leading = {
            Box(
                Modifier
                    .size(26.dp)
                    .background(Brush.linearGradient(listOf(ShieldColors.Accent, Color(0xFFD9822B))), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(name.take(1).uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ShieldColors.OnAccent)
                if (!image.isNullOrBlank()) {
                    AsyncImage(
                        model = image,
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                }
            }
        },
        label = name,
    )
}


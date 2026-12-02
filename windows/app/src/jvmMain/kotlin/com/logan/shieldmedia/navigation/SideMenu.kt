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

/** Width of the sidebar; screens start to its right. */
val SideMenuWidth = 248.dp

private val ItemShape = RoundedCornerShape(50)

/**
 * The app's navigation: an always-open sidebar with the brand at the top, grouped sections
 * (the Plex libraries come straight from the server), and the current profile at the bottom.
 * The current section carries a soft tint and a small gold dot.
 */
@Composable
fun SideMenu(
    currentSection: String?,
    libraries: List<MenuEntry>,
    profileName: String?,
    profileImage: String?,
    modifier: Modifier = Modifier,
    onSelect: (MenuEntry) -> Unit,
    onProfile: () -> Unit,
) {
    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .width(SideMenuWidth)
            .drawWithContent {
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
            },
    ) {
        // In a short window the menu scrolls instead of cutting off what doesn't fit; with room
        // to spare, Account and Settings still sit at the bottom.
        val viewport = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
        Column(
            Modifier
                .heightIn(min = viewport)
                .padding(horizontal = 14.dp, vertical = 22.dp),
        ) {
        Brand()
        Spacer(Modifier.height(18.dp))

        MenuItem(Destination.Search.asEntry(), currentSection, onSelect)
        MenuItem(Destination.Home.asEntry(), currentSection, onSelect)
        // Always here, even offline: downloads play with no server.
        MenuItem(Destination.Downloads.asEntry(), currentSection, onSelect)
        MenuItem(Destination.Together.asEntry(), currentSection, onSelect)

        // One entry per Plex library (Blu-Ray, Movies, TV Shows...), straight from the server.
        if (libraries.isNotEmpty()) {
            Section("Library")
            libraries.forEach { MenuItem(it, currentSection, onSelect) }
        }

        Section("Live TV")
        MenuItem(Destination.LiveTv.asEntry(), currentSection, onSelect)
        MenuItem(Destination.IptvVod.asEntry(), currentSection, onSelect)

        Spacer(Modifier.weight(1f))
        Section("Account")
        ProfileItem(profileName, profileImage, onProfile)
        MenuItem(Destination.Settings.asEntry(), currentSection, onSelect)
        }
        }
    }
}

@Composable
private fun Brand() {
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
        Column {
            Text("Plex Reforged", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ShieldColors.OnSurface)
            Text("PLEX · LIVE TV", style = MaterialTheme.typography.labelSmall, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

@Composable
private fun ColumnScope.Section(title: String) {
    Box(Modifier.height(34.dp).padding(start = 18.dp), contentAlignment = Alignment.BottomStart) {
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = ShieldColors.OnSurfaceFaint,
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun MenuRow(
    selected: Boolean,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    label: String,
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
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            // Current section: a small gold dot just outside the pill.
            .drawBehind {
                if (selected) drawCircle(ShieldColors.Accent, radius = 3.dp.toPx(), center = Offset(-7.dp.toPx(), size.height / 2))
            }
            .clip(ItemShape)
            .background(bg)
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
        )
    }
}

@Composable
private fun MenuItem(dest: MenuEntry, currentSection: String?, onSelect: (MenuEntry) -> Unit) {
    MenuRow(
        selected = currentSection == dest.id,
        onClick = { onSelect(dest) },
        leading = { ShieldIcon(dest.icon, contentDescription = null, size = 22.dp) },
        label = dest.label,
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


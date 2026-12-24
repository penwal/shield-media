package com.logan.shieldmedia.iptv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.ContentRow
import com.logan.shieldmedia.designsystem.HoverSurface
import com.logan.shieldmedia.designsystem.LandscapeCard
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.SkeletonRow
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.designsystem.WideCard
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.LiveCard
import com.logan.shieldmedia.iptv.LiveRows
import com.logan.shieldmedia.iptv.liveRows
import com.logan.shieldmedia.platform.formatClock
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The pointer passes over cards on its way somewhere: the top follows it once it has slowed down. */
private const val HOVER_MS = 200L
/** How long its artwork shows before the channel plays (silently) in its place. */
private const val SETTLE_MS = 2_300L
/** The artwork's fade out, before the picture fades in. */
private const val ART_OUT_MS = 200

/** What Live TV's front page shows, and which channel is at the top. */
class LiveHomeViewModel(private val repo: IptvRepository) : ViewModel() {
    var rows by mutableStateOf<LiveRows?>(null)
        private set
    /** The channel (and programme) at the top. */
    var hero by mutableStateOf<LiveCard?>(null)

    init {
        viewModelScope.launch { repo.art.load() }
        viewModelScope.launch {
            combine(repo.dataVersion, repo.activePlaylistId, repo.art.version) { _, id, _ -> id }.collectLatest { id ->
                // What's on moves along by itself.
                while (true) {
                    if (id != 0L) refresh(id)
                    delay(30_000)
                }
            }
        }
    }

    private suspend fun refresh(id: Long) {
        val fresh = repo.liveRows(id)
        rows = fresh
        val all = fresh.all
        val old = hero?.takeIf { it.channel.playlistId == id }
        val live = LiveSession.playing
        hero = when {
            old == null -> all.firstOrNull { it.channel.id == live?.id } ?: fresh.first
            // The next programme has begun, or a picture or heart has changed.
            else -> all.firstOrNull { it.key == old.key } ?: all.firstOrNull { it.channel.id == old.channel.id && it.isLive(System.currentTimeMillis()) } ?: old
        }
        viewModelScope.launch { repo.art.find(fresh.loops.map { it.channel }) }
    }

    /** Back from watching: "Continue watching live" has changed. */
    fun reload() {
        viewModelScope.launch { repo.activePlaylistId.value.takeIf { it != 0L }?.let { refresh(it) } }
    }

    fun toggleFavorite(card: LiveCard) {
        viewModelScope.launch { repo.setFavorite(card.channel, !card.channel.favorite) }
    }
}

/**
 * Live TV's front page: the channel the pointer rests on plays at the top, over rows of what's on.
 * [covered]: something is open over the page (search), so the picture, a native window, steps aside.
 */
@Composable
internal fun LiveHome(
    vm: LiveHomeViewModel,
    repo: IptvRepository,
    now: Long,
    covered: Boolean,
    onWatch: (LiveCard, ChannelFilter) -> Unit,
    onOpenGuide: () -> Unit,
) {
    val rows = vm.rows
    val hero = vm.hero
    val reminders by repo.reminders.collectAsState()
    var hovered by remember { mutableStateOf<LiveCard?>(null) }
    var menu by remember { mutableStateOf<LiveCard?>(null) }
    fun reminded(card: LiveCard) = reminders.any { it.channelId == card.channel.id && it.start == card.program?.start }
    fun open(card: LiveCard, filter: ChannelFilter = ChannelFilter.All) {
        if (card.isLive(System.currentTimeMillis())) onWatch(card, filter) else card.program?.let { repo.toggleReminder(card.channel, it) }
    }

    DisposableEffect(Unit) {
        LiveSession.faded = true
        onDispose {
            LiveSession.faded = false
            LiveSession.slot = null
        }
    }
    LaunchedEffect(hovered) {
        val card = hovered ?: return@LaunchedEffect
        delay(HOVER_MS)
        vm.hero = card
    }
    // Back from full screen on another channel: that's the one at the top now.
    LaunchedEffect(LiveSession.minimized) {
        if (LiveSession.minimized) vm.reload()
        val playing = LiveSession.playing ?: return@LaunchedEffect
        if (!LiveSession.minimized || playing.id == vm.hero?.channel?.id) return@LaunchedEffect
        hovered = null
        vm.hero = vm.rows?.all?.firstOrNull { it.channel.id == playing.id && it.isLive(System.currentTimeMillis()) }
            ?: LiveCard(playing, null, null, repo.is247(playing.group))
    }
    // The channel at the top plays once the pointer has rested on it.
    val fullScreen = LiveSession.request != null && !LiveSession.minimized
    LaunchedEffect(hero?.channel?.id, hero?.isLive(now), covered, fullScreen) {
        if (hero == null || covered || fullScreen) return@LaunchedEffect
        delay(SETTLE_MS)
        val playing = LiveSession.request?.channelId
        if (!hero.isLive(System.currentTimeMillis()) || !repo.livePreview) {
            if (playing != null && LiveSession.playing?.id != hero.channel.id) LiveSession.close()
        } else if (LiveSession.playing?.id != hero.channel.id || playing == null) {
            LiveSession.preview(hero.channel.playlistId, ChannelFilter.All, hero.channel.id)
        }
    }
    val showing = hero != null && hero.isLive(now) && LiveSession.ready && LiveSession.playing?.id == hero.channel.id
    val video = showing && !covered && menu == null
    LaunchedEffect(video) {
        if (video && LiveSession.slotHidden) delay(ART_OUT_MS.toLong())
        LiveSession.slotHidden = !video
    }

    if (rows == null || hero == null) {
        Column(Modifier.fillMaxSize().padding(top = 200.dp)) { SkeletonRow(landscape = true) }
        return
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pictureHeight = minOf(maxHeight * 0.41f, maxWidth * 0.5f * 9f / 16f)
            val textWidth = maxWidth - pictureHeight * 16f / 9f
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(pictureHeight)) {
                    HeroPicture(hero, video, Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(16f / 9f))
                    HeroText(
                        hero, now, reminded(hero),
                        roomy = pictureHeight >= 300.dp,
                        onOpen = { open(hero) },
                        onFavorite = { vm.toggleFavorite(hero) },
                        modifier = Modifier.width(textWidth).fillMaxHeight().padding(start = Spacing.ScreenH, end = 16.dp),
                    )
                }
                LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                    fun cards(title: String, list: List<LiveCard>, filter: ChannelFilter = ChannelFilter.All, all: Boolean = false) {
                        if (list.isEmpty()) return
                        item(key = title) {
                            ContentRow(title) {
                                items(list, key = { it.key }) { card ->
                                    LandscapeCard(
                                        title = card.title,
                                        imageUrl = card.picture,
                                        logoUrl = card.channel.logo,
                                        subtitle = when {
                                            card.program != null -> "${card.channelName}  ·  until ${formatClock(card.program!!.stop)}"
                                            card.loops -> "On all day"
                                            else -> "Live"
                                        },
                                        progress = card.program?.progress(now),
                                        channel = true,
                                        onFocused = { hovered = card },
                                        onLongClick = { menu = card },
                                        onClick = { open(card, filter) },
                                    )
                                }
                                if (all) {
                                    item(key = "all") {
                                        HoverSurface(onClick = onOpenGuide, activeScale = 1.05f, borderWidth = 1.5.dp, borderColor = ShieldColors.Accent, modifier = Modifier.width(com.logan.shieldmedia.designsystem.CardSize.Landscape).aspectRatio(16f / 9f)) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("All channels", style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurface)
                                                Text("%,d in the guide".format(rows.channelCount), style = MaterialTheme.typography.bodySmall, color = ShieldColors.OnSurfaceMuted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    cards("Favorite channels", rows.favorites, ChannelFilter.Favorites)
                    cards("Continue watching live", rows.recent)
                    cards("On now", rows.now, all = true)
                    cards("Live sports", rows.sports)
                    cards("Movies on now", rows.movies)
                    cards("News", rows.news)
                    if (rows.soon.isNotEmpty()) {
                        item(key = "soon") {
                            ContentRow("Starting soon") {
                                items(rows.soon, key = { it.key }) { card ->
                                    WideCard(
                                        title = card.title,
                                        line = formatClock(card.program!!.start) + if (reminded(card)) "  ·  Reminder set" else "",
                                        subtitle = card.channelName,
                                        imageUrl = card.picture,
                                        logoUrl = card.channel.logo,
                                        onFocused = { hovered = card },
                                        onLongClick = { menu = card },
                                        onClick = { open(card) },
                                    )
                                }
                            }
                        }
                    }
                    cards("24/7 channels", rows.loops)
                }
            }
        }

        if (menu != null) {
            Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { menu = null })
        }
        AnimatedVisibility(
            visible = menu != null,
            enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val card = remember { menu } ?: return@AnimatedVisibility
            OptionsPanel(
                title = card.title,
                rows = buildList {
                    add(PanelRow.Option("Watch ${card.channelName}", "Live", false) { menu = null; onWatch(card, ChannelFilter.All) })
                    if (!card.isLive(now)) {
                        val set = reminded(card)
                        add(PanelRow.Option(if (set) "Cancel reminder" else "Remind me", card.title, set) { menu = null; open(card) })
                    }
                    val liked = card.channel.favorite
                    add(PanelRow.Option(if (liked) "Remove from favorites" else "Add to favorites", card.channelName, liked) { menu = null; vm.toggleFavorite(card) })
                },
                emptyText = "",
            )
        }
        BackHandler(enabled = menu != null) { menu = null }
    }
}

/** The show's picture, dissolving into the page; it fades out once the live channel is there to take its place ([video]). */
@Composable
private fun HeroPicture(card: LiveCard, video: Boolean, modifier: Modifier) {
    val art by animateFloatAsState(if (video) 0f else 1f, tween(if (video) ART_OUT_MS else 0))
    Box(
        modifier
            .onGloballyPositioned { LiveSession.slot = it.boundsInRoot() }
            .drawWithContent {
                drawContent()
                drawRect(Brush.horizontalGradient(*LEFT_EDGE))
                drawRect(Brush.verticalGradient(*BOTTOM_EDGE))
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(card.picture to card.channel.logo, animationSpec = tween(300), modifier = Modifier.graphicsLayer { alpha = art }) { (picture, logo) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (picture != null) {
                    AsyncImage(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    AsyncImage(logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.32f))
                }
            }
        }
    }
}

/** The same soft edges the live picture has (edgeFadeShader). */
private fun edge(size: Float, flip: Boolean): Array<Pair<Float, Color>> = (0..8).map { i ->
    val t = i / 8f
    (if (flip) 1f - t * size else t * size) to ShieldColors.Background.copy(alpha = 1f - t * t * (3f - 2f * t))
}.sortedBy { it.first }.toTypedArray()
private val LEFT_EDGE = edge(EDGE_LEFT, flip = false)
private val BOTTOM_EDGE = edge(EDGE_BOTTOM, flip = true)

/** [roomy]: there's height for a second line of title and description. */
@Composable
private fun HeroText(card: LiveCard, now: Long, reminded: Boolean, roomy: Boolean, onOpen: () -> Unit, onFavorite: () -> Unit, modifier: Modifier) {
    val live = card.isLive(now)
    val program = card.program
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live) Box(Modifier.size(9.dp).background(Color(0xFFE53935), CircleShape))
            Text(
                (if (live) "LIVE" else "STARTS AT ${formatClock(program!!.start)}") + "   •   " + card.channelName.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            card.title,
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = ShieldColors.OnSurface,
            maxLines = if (roomy) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        program?.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = ShieldColors.OnSurfaceMuted, maxLines = if (roomy) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton(if (live) "Watch live" else if (reminded) "Cancel reminder" else "Remind me", onClick = onOpen, icon = if (live) Icons.Filled.PlayArrow else null)
            HoverSurface(onClick = onFavorite, shape = CircleShape, color = Color.White.copy(alpha = 0.10f), modifier = Modifier.size(44.dp)) {
                Icon(
                    if (card.channel.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = if (card.channel.favorite) "Remove from favorites" else "Add to favorites",
                    tint = if (card.channel.favorite) ShieldColors.Accent else ShieldColors.OnSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (live && program != null) {
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(formatClock(program.start), style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceMuted)
                Box(Modifier.width(220.dp).height(4.dp).background(Color.White.copy(alpha = 0.2f), CircleShape)) {
                    Box(Modifier.fillMaxWidth(program.progress(now)).height(4.dp).background(ShieldColors.Accent, CircleShape))
                }
                Text("${((program.stop - now + 59_999) / 60_000).coerceAtLeast(1)} min left", style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceMuted)
            }
        } else {
            Spacer(Modifier.height(4.dp))
        }
    }
}

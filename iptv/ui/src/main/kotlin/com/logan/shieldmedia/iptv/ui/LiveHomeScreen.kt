package com.logan.shieldmedia.iptv.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.ContentRow
import com.logan.shieldmedia.designsystem.LandscapeCard
import com.logan.shieldmedia.designsystem.LocalContentFocusGate
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.PivotScroll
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
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Date

/** Moving along a row passes over cards: the top follows once the remote has slowed down. */
private const val FOCUS_REST_MS = 200L
/** How long its artwork shows before the channel plays (silently) in its place. */
private const val SETTLE_MS = 2_300L

/** What Live TV's front page shows, and which channel is at the top. */
class LiveHomeViewModel(private val repo: IptvRepository) : ViewModel() {
    var rows by mutableStateOf<LiveRows?>(null)
        private set
    /** The channel (and programme) at the top. */
    var hero by mutableStateOf<LiveCard?>(null)
    /** The card the remote is on, or was last: "row/channel". */
    var focusKey by mutableStateOf<String?>(null)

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
        val before = rows?.takeIf { it.all.firstOrNull()?.channel?.playlistId == id }
        rows = if (before == null) fresh else fresh.copy(
            now = settle("now", before.now, fresh.now),
            soon = settle("soon", before.soon, fresh.soon),
            favorites = settle("favorites", before.favorites, fresh.favorites),
            sports = settle("sports", before.sports, fresh.sports),
            movies = settle("movies", before.movies, fresh.movies),
            news = settle("news", before.news, fresh.news),
            recent = settle("recent", before.recent, fresh.recent),
            loops = settle("loops", before.loops, fresh.loops),
        )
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

    /**
     * A row's new cards in the places its channels already had, so nothing moves under the remote.
     * The card it's on stays even if its channel has left the row: without it, focus would be lost.
     */
    private fun settle(row: String, before: List<LiveCard>, fresh: List<LiveCard>): List<LiveCard> {
        val byId = fresh.associateBy { it.channel.id }
        val kept = before.mapNotNull { byId[it.channel.id] ?: it.takeIf { "$row/${it.channel.id}" == focusKey } }
        val ids = kept.mapTo(HashSet()) { it.channel.id }
        return kept + fresh.filter { it.channel.id !in ids }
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
 * Live TV's front page: the channel the remote rests on plays at the top, over rows of what's on.
 * [covered]: search is open over the page.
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
    var focused by remember { mutableStateOf<LiveCard?>(null) }
    var menu by remember { mutableStateOf<LiveCard?>(null) }
    val cardFocus = remember { FocusRequester() }
    val watchFocus = remember { FocusRequester() }
    val gate = LocalContentFocusGate.current
    val timeFormat = rememberTimeFormat()
    fun clock(ms: Long) = timeFormat.format(Date(ms))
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
    LaunchedEffect(focused) {
        val card = focused ?: return@LaunchedEffect
        delay(FOCUS_REST_MS)
        vm.hero = card
    }
    val fullScreen = LiveSession.request != null && !LiveSession.minimized
    // Back from full screen on another channel: that's the one at the top now.
    LaunchedEffect(LiveSession.minimized) {
        if (!LiveSession.minimized) return@LaunchedEffect
        vm.reload()
        val playing = LiveSession.playing ?: return@LaunchedEffect
        if (playing.id == vm.hero?.channel?.id) return@LaunchedEffect
        focused = null
        vm.hero = vm.rows?.all?.firstOrNull { it.channel.id == playing.id && it.isLive(System.currentTimeMillis()) }
            ?: LiveCard(playing, null, null, repo.is247(playing.group))
    }
    // The channel at the top plays once the remote has rested on it.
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
    val video = hero != null && hero.isLive(now) && LiveSession.ready && LiveSession.playing?.id == hero.channel.id && !covered && menu == null
    LaunchedEffect(video) { LiveSession.slotHidden = !video }
    // The player fades from this into the channel.
    SideEffect { LiveSession.artwork = hero?.picture }

    if (rows == null || hero == null) {
        Column(Modifier.fillMaxSize().padding(top = 200.dp)) { SkeletonRow(landscape = true) }
        return
    }

    // The remote's place: the first card to begin with, then wherever it was before the panel,
    // search or full screen.
    val away = covered || menu != null || fullScreen
    var wasAway by remember { mutableStateOf(false) }
    LaunchedEffect(away) {
        if (away) {
            wasAway = true
            return@LaunchedEffect
        }
        // Focus asked for while a panel is still leaving is lost with it.
        if (wasAway) delay(Motion.EXIT_MS + 120L) else withFrameNanos { }
        if (wasAway || gate()) {
            runCatching { cardFocus.requestFocus() }.onFailure { runCatching { watchFocus.requestFocus() } }
        }
    }
    val firstKey = remember(rows) {
        listOf("favorites" to rows.favorites, "recent" to rows.recent, "now" to rows.now, "sports" to rows.sports, "movies" to rows.movies, "news" to rows.news, "soon" to rows.soon, "loops" to rows.loops)
            .firstOrNull { it.second.isNotEmpty() }?.let { (row, list) -> "$row/${list.first().channel.id}" }
    }

    /** What every card needs to have focus given back to it. */
    @Composable
    fun focusModifier(key: String): Modifier {
        val mine by remember(key, firstKey) { derivedStateOf { (vm.focusKey ?: firstKey) == key } }
        return if (mine) Modifier.focusRequester(cardFocus) else Modifier
    }
    fun onFocus(key: String, card: LiveCard) {
        vm.focusKey = key
        focused = card
    }

    // Right at the end of a row stays there, rather than jumping to something up the page.
    val rowEnds = Modifier.focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Right) cancelFocusChange() } }.focusGroup()

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pictureHeight = maxHeight * 0.43f
            val textWidth = maxWidth - pictureHeight * 16f / 9f
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(pictureHeight)) {
                    HeroPicture(hero, Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(16f / 9f))
                    HeroText(
                        hero, now, reminded(hero), ::clock, watchFocus,
                        onOpen = { open(hero) },
                        onFavorite = { vm.toggleFavorite(hero) },
                        modifier = Modifier.width(textWidth).fillMaxHeight().padding(start = Spacing.ScreenH),
                    )
                }
                // Below the row's title, so that stays in view.
                PivotScroll(pivot = 44.dp) {
                    LazyColumn(
                        contentPadding = PaddingValues(top = 6.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            // Up from any card goes to the buttons at the top, not to a tab that happens to be above it.
                            .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up) watchFocus.requestFocus() } }
                            .focusGroup(),
                    ) {
                        fun cards(row: String, title: String, list: List<LiveCard>, filter: ChannelFilter = ChannelFilter.All, all: Boolean = false) {
                            if (list.isEmpty()) return
                            item(key = row) {
                                ContentRow(title, rowEnds) {
                                    items(list, key = { it.channel.id }) { card ->
                                        val key = "$row/${card.channel.id}"
                                        LandscapeCard(
                                            title = card.title,
                                            imageUrl = card.picture,
                                            logoUrl = card.channel.logo,
                                            subtitle = when {
                                                card.program != null -> "${card.channelName}  ·  until ${clock(card.program!!.stop)}"
                                                card.loops -> "On all day"
                                                else -> "Live"
                                            },
                                            progress = card.program?.progress(now),
                                            channel = true,
                                            focusModifier = focusModifier(key),
                                            onFocused = { onFocus(key, card) },
                                            onLongClick = { menu = card },
                                            onClick = { open(card, filter) },
                                        )
                                    }
                                    if (all) {
                                        item(key = "all") {
                                            LandscapeCard(title = "All channels", imageUrl = null, subtitle = "%,d in the guide".format(rows.channelCount), channel = true, onClick = onOpenGuide)
                                        }
                                    }
                                }
                            }
                        }
                        cards("favorites", "Favorite channels", rows.favorites, ChannelFilter.Favorites)
                        cards("recent", "Continue watching live", rows.recent)
                        cards("now", "On now", rows.now, all = true)
                        cards("sports", "Live sports", rows.sports)
                        cards("movies", "Movies on now", rows.movies)
                        cards("news", "News", rows.news)
                        if (rows.soon.isNotEmpty()) {
                            item(key = "soon") {
                                ContentRow("Starting soon", rowEnds) {
                                    items(rows.soon, key = { it.channel.id }) { card ->
                                        val key = "soon/${card.channel.id}"
                                        WideCard(
                                            title = card.title,
                                            line = clock(card.program!!.start) + if (reminded(card)) "  ·  Reminder set" else "",
                                            subtitle = card.channelName,
                                            imageUrl = card.picture,
                                            logoUrl = card.channel.logo,
                                            modifier = focusModifier(key),
                                            onFocused = { onFocus(key, card) },
                                            onLongClick = { menu = card },
                                            onClick = { open(card) },
                                        )
                                    }
                                }
                            }
                        }
                        cards("loops", "24/7 channels", rows.loops)
                    }
                }
            }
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

@Composable
internal fun rememberTimeFormat(): java.text.DateFormat {
    val context = LocalContext.current
    return remember { DateFormat.getTimeFormat(context) }
}

/** The show's picture, dissolving into the page; the live channel is drawn over it (LiveSession). */
@Composable
private fun HeroPicture(card: LiveCard, modifier: Modifier) {
    Box(modifier.onGloballyPositioned { LiveSession.slot = it.boundsInRoot() }.liveEdges(), contentAlignment = Alignment.Center) {
        Crossfade(card.picture to card.channel.logo, animationSpec = tween(300), label = "hero") { (picture, logo) ->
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

/** How far in from the left and bottom the picture is faded, as a part of its size. */
private val LEFT_EDGE = edge(0.34f, flip = false)
private val BOTTOM_EDGE = edge(0.14f, flip = true)

private fun edge(size: Float, flip: Boolean): Array<Pair<Float, Color>> = (0..8).map { i ->
    val t = i / 8f
    (if (flip) 1f - t * size else t * size) to ShieldColors.Background.copy(alpha = 1f - t * t * (3f - 2f * t))
}.sortedBy { it.first }.toTypedArray()

/** Dissolves the left and bottom edges into the page; the artwork and the live picture share it. */
internal fun Modifier.liveEdges(): Modifier = drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(*LEFT_EDGE))
    drawRect(Brush.verticalGradient(*BOTTOM_EDGE))
}

@Composable
private fun HeroText(
    card: LiveCard,
    now: Long,
    reminded: Boolean,
    clock: (Long) -> String,
    watchFocus: FocusRequester,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier,
) {
    val live = card.isLive(now)
    val program = card.program
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live) Box(Modifier.size(8.dp).background(Color(0xFFE53935), CircleShape))
            Text(
                (if (live) "LIVE" else "STARTS AT ${clock(program!!.start)}") + "   •   " + card.channelName.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val description = program?.description?.takeIf { it.isNotBlank() }
        Text(
            card.title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = ShieldColors.OnSurface,
            maxLines = if (description == null) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        description?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceMuted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
        Row(
            Modifier.padding(top = 10.dp).focusProperties { onEnter = { watchFocus.requestFocus() } }.focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PrimaryButton(
                if (live) "Watch live" else if (reminded) "Cancel reminder" else "Remind me",
                onClick = onOpen,
                icon = if (live) Icons.Filled.PlayArrow else null,
                modifier = Modifier.focusRequester(watchFocus),
            )
            val liked = card.channel.favorite
            IconButton(
                onClick = onFavorite,
                colors = IconButtonDefaults.colors(
                    containerColor = Color.White.copy(alpha = 0.10f),
                    contentColor = if (liked) ShieldColors.Accent else ShieldColors.OnSurface,
                    focusedContainerColor = ShieldColors.Accent,
                    focusedContentColor = ShieldColors.OnAccent,
                    pressedContainerColor = ShieldColors.Accent,
                    pressedContentColor = ShieldColors.OnAccent,
                ),
            ) {
                Icon(
                    if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = if (liked) "Remove from favorites" else "Add to favorites",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (live && program != null) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(clock(program.start), style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceMuted)
                Box(Modifier.width(150.dp).height(4.dp).background(Color.White.copy(alpha = 0.2f), CircleShape)) {
                    Box(Modifier.fillMaxWidth(program.progress(now)).height(4.dp).background(ShieldColors.Accent, CircleShape))
                }
                Text("${((program.stop - now + 59_999) / 60_000).coerceAtLeast(1)} min left", style = MaterialTheme.typography.labelMedium, color = ShieldColors.OnSurfaceMuted)
            }
        }
    }
}

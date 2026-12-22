package com.logan.shieldmedia.plex.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.lazy.rememberLazyListState as rememberRowState
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.ShieldChip
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.vector.ImageVector
import com.logan.shieldmedia.downloads.DownloadManager
import com.logan.shieldmedia.downloads.DownloadState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.logan.shieldmedia.designsystem.HoverSurface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.Backdrop
import com.logan.shieldmedia.designsystem.ContentRow
import com.logan.shieldmedia.designsystem.FocusMemory
import com.logan.shieldmedia.designsystem.LandscapeCard
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.PivotScroll
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.RestoreFocus
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.SkeletonRow
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.designsystem.focusMemory
import com.logan.shieldmedia.plex.PlexItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class PlexDetailsViewModel(private val env: PlexEnv, private val ratingKey: String) : ViewModel() {
    private val _item = MutableStateFlow<Loadable<PlexItem>>(Loadable.Loading)
    val item: StateFlow<Loadable<PlexItem>> = _item

    var seasons by mutableStateOf<List<PlexItem>>(emptyList())
        private set
    var selectedSeason by mutableStateOf<PlexItem?>(null)
        private set
    var episodes by mutableStateOf<List<PlexItem>?>(null)
        private set
    /** For shows: the episode "Play" should start (first in-progress or unwatched). */
    var nextEpisode by mutableStateOf<PlexItem?>(null)
        private set
    /** Rating keys on the server's Continue Watching row (in progress, or a show's up-next episode). */
    var continueWatching by mutableStateOf<Set<String>>(emptySet())
        private set
    /** A movie this profile said "Not interested" in: For You leaves it out. */
    var notInterested by mutableStateOf(false)
        private set
    val focus = FocusMemory()
    private var seasonJob: Job? = null

    init {
        load()
    }

    fun load() = viewModelScope.launch {
        // A New & Coming Soon movie isn't on the server: its page comes from Plex's online catalogue.
        if (ratingKey.startsWith(com.logan.shieldmedia.plex.UPCOMING_PREFIX)) {
            val found = runCatching { env.library.upcomingItem(ratingKey) }.getOrNull()
            _item.value = found?.let { Loadable.Ready(it) } ?: Loadable.Failed("Plex has no details for this movie right now.")
            return@launch
        }
        launch {
            env.library.continueWatching(env.server)?.items?.map { it.ratingKey }?.toSet()?.let { continueWatching = it }
        }
        runCatching {
            val loaded = env.library.item(env.server, ratingKey) ?: error("This item is no longer on the server.")
            // A season opens as its show, with that season selected.
            if (loaded.type == "season" && loaded.parentRatingKey != null) {
                val show = env.library.item(env.server, loaded.parentRatingKey!!) ?: loaded
                show to loaded.ratingKey
            } else {
                loaded to null
            }
        }.onSuccess { (item, seasonKey) ->
            _item.value = Loadable.Ready(item)
            if (item.type == "movie") viewModelScope.launch { notInterested = runCatching { env.library.isNotInterested(item) }.getOrDefault(false) }
            // Reloading (back from the player) stays on the season being browsed.
            if (item.type == "show") loadSeasons(item, seasonKey ?: selectedSeason?.ratingKey)
            // An episode's page lists the rest of its season, and its show's other seasons.
            if (item.type == "episode") loadSeasonOf(item)
        }.onFailure { _item.value = Loadable.Failed(it.message ?: "Unknown error") }
    }

    private suspend fun loadSeasons(show: PlexItem, preferredSeasonKey: String?) {
        val list = runCatching { env.library.children(env.server, show.ratingKey) }.getOrDefault(emptyList())
        seasons = list
        val firstUnfinished = list.firstOrNull { !it.isWatched } ?: list.firstOrNull() ?: return
        val unfinishedEpisodes = runCatching { env.library.children(env.server, firstUnfinished.ratingKey) }
            .getOrDefault(emptyList())
        nextEpisode = unfinishedEpisodes.firstOrNull { (it.viewOffset ?: 0) > 0 }
            ?: unfinishedEpisodes.firstOrNull { !it.isWatched }
            ?: unfinishedEpisodes.firstOrNull()

        val initial = list.firstOrNull { it.ratingKey == preferredSeasonKey } ?: firstUnfinished
        seasonJob?.cancel()
        selectedSeason = initial
        // Swap the episodes in place (no loading row), so focus on an episode survives a refresh.
        episodes = if (initial.ratingKey == firstUnfinished.ratingKey) {
            unfinishedEpisodes
        } else {
            runCatching { env.library.children(env.server, initial.ratingKey) }.getOrNull() ?: episodes.orEmpty()
        }
    }

    private suspend fun loadSeasonOf(episode: PlexItem) {
        val showKey = episode.grandparentRatingKey ?: return
        val seasonKey = selectedSeason?.ratingKey ?: episode.parentRatingKey ?: return
        val list = runCatching { env.library.children(env.server, showKey) }.getOrDefault(emptyList())
        val season = list.firstOrNull { it.ratingKey == seasonKey } ?: list.firstOrNull { it.index == episode.parentIndex } ?: return
        seasons = list
        seasonJob?.cancel()
        selectedSeason = season
        episodes = runCatching { env.library.children(env.server, season.ratingKey) }.getOrNull() ?: episodes.orEmpty()
    }

    /** "Not interested" on a movie's page: hides it from For You, or (pressed again) brings it back. */
    fun toggleNotInterested(item: PlexItem) {
        val hidden = !notInterested
        notInterested = hidden
        viewModelScope.launch { runCatching { env.library.setNotInterested(item, hidden) } }
    }

    /**
     * Takes an in-progress title off Continue Watching. The page changes at once (it just says
     * Play); the server is told in the background, then the page quietly refreshes.
     */
    fun removeFromContinueWatching(item: PlexItem) {
        val shown = (_item.value as? Loadable.Ready)?.value
        if (shown?.ratingKey == item.ratingKey) _item.value = Loadable.Ready(shown.copy(viewOffset = null))
        if (nextEpisode?.ratingKey == item.ratingKey) nextEpisode = nextEpisode?.copy(viewOffset = null)
        continueWatching = continueWatching - item.ratingKey
        focus.forget()
        viewModelScope.launch {
            runCatching { env.library.removeFromContinueWatching(env.server, item) }
            load()
        }
    }

    /** Focusing a season shows its episodes; debounced so scrolling across seasons stays smooth. */
    fun showSeason(season: PlexItem, immediate: Boolean = false) {
        if (season.ratingKey == selectedSeason?.ratingKey) return
        selectedSeason = season
        seasonJob?.cancel()
        seasonJob = viewModelScope.launch {
            if (!immediate) delay(250)
            episodes = null
            episodes = runCatching { env.library.children(env.server, season.ratingKey) }.getOrDefault(emptyList())
        }
    }
}

@Composable
fun PlexDetailsScreen(
    env: PlexEnv,
    ratingKey: String,
    downloads: DownloadManager,
    onOpen: (PlexItem) -> Unit,
    onPlay: PlexPlayHandler,
) {
    val vm = viewModel(key = "details-$ratingKey-${env.key}") { PlexDetailsViewModel(env, ratingKey) }
    val state by vm.item.collectAsStateWithLifecycle()
    // Coming back from the player: pick up the new resume point / watched state.
    androidx.compose.runtime.LaunchedEffect(Unit) { if (vm.item.value is Loadable.Ready) vm.load() }
    var seasonPanel by remember { mutableStateOf(false) }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    val seasonFocus = remember { FocusRequester() }
    val heroSeasonFocus = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        when (val s = state) {
            Loadable.Loading -> Box(Modifier.fillMaxSize())
            is Loadable.Failed -> MessageState("Couldn't open this", s.message, action = {
                SecondaryButton("Try again", onClick = { vm.load() })
            })
            is Loadable.Ready -> {
                val item = s.value
                Backdrop(env.backdrop(item))
                val listState = rememberLazyListState()
                val scope = rememberCoroutineScope()
                PivotScroll(pivot = 44.dp, onlyWhenHidden = true) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 80.dp)) {
                        item(key = "hero") {
                            // Coming back up to the buttons shows the whole hero again, title included.
                            Box(Modifier.onFocusChanged { if (it.hasFocus) scope.launch { listState.animateScrollToItem(0) } }) {
                                DetailsHero(env, item, vm, downloads, onPlay, heroSeasonFocus) {
                                    returnTo = heroSeasonFocus
                                    seasonPanel = true
                                }
                            }
                        }
                        // The season being watched, right under Play; its name opens the list of seasons.
                        if ((item.type == "show" || item.type == "episode") && vm.seasons.isNotEmpty()) {
                            item(key = "episodes") {
                                EpisodesRow(env, item, vm, onOpen, onPlay, seasonFocus) {
                                    returnTo = seasonFocus
                                    seasonPanel = true
                                }
                            }
                        }
                        if (item.roles.isNotEmpty()) {
                            item(key = "cast") { CastRow(env, item) }
                        }
                    }
                }
                RestoreFocus(vm.focus, ready = true)
                SeasonPanel(vm, visible = seasonPanel, modifier = Modifier.align(Alignment.CenterEnd)) { seasonPanel = false }
            }
        }
    }
    BackHandler(enabled = seasonPanel) { seasonPanel = false }
    // Once the panel has slid away, focus goes back to the season's name.
    LaunchedEffect(seasonPanel) {
        val target = returnTo
        if (!seasonPanel && target != null) {
            delay(Motion.EXIT_MS + 120L)
            runCatching { target.requestFocus() }
            returnTo = null
        }
    }
}

@Composable
private fun SeasonPanel(vm: PlexDetailsViewModel, visible: Boolean, modifier: Modifier, close: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
        modifier = modifier,
    ) {
        OptionsPanel(
            title = "Seasons",
            rows = vm.seasons.map { season ->
                PanelRow.Option(season.title, seasonDetail(season), season.ratingKey == vm.selectedSeason?.ratingKey) {
                    vm.showSeason(season, immediate = true)
                    close()
                }
            },
            emptyText = "No seasons",
        )
    }
}

/** "8 episodes · 3 unwatched", or "Watched". */
internal fun seasonDetail(season: PlexItem): String? = when {
    season.leafCount == null -> null
    season.isWatched -> "${season.leafCount} episodes  ·  Watched"
    else -> listOfNotNull("${season.leafCount} episodes", season.unwatchedCount?.let { "$it unwatched" }).joinToString("  ·  ")
}

/**
 * "May buffer" when the file's bitrate is more than the last speed test to this server measured
 * (Settings: Test connection speed). Nothing when it fits, or when there's been no test.
 */
@Composable
private fun BufferWarning(env: PlexEnv, item: PlexItem) {
    val speed by env.library.speedMbps.collectAsState()
    val mbps = speed ?: return
    val fileMbps = item.media.firstOrNull()?.bitrate?.div(1000.0) ?: return
    if (fileMbps <= mbps * 0.9) return
    Text(
        "May buffer: this file needs about %.0f Mbps and your connection to the server tested at %.0f Mbps.".format(fileMbps, mbps),
        style = MaterialTheme.typography.bodyMedium,
        color = ShieldColors.Accent,
    )
}

@Composable
private fun DetailsHero(env: PlexEnv, item: PlexItem, vm: PlexDetailsViewModel, downloads: DownloadManager, onPlay: PlexPlayHandler, seasonFocus: FocusRequester, onSeasons: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .height(440.dp)
            .padding(horizontal = Spacing.ScreenH),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
    ) {
        TitleOrLogo(env, item, maxLogoHeight = 130.dp)
        if (item.type == "episode") {
            val season = item.parentIndex
            if (season != null && vm.seasons.isNotEmpty()) {
                // "S1" opens the show's seasons; the rest stays plain text.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShieldChip(
                        selected = true,
                        onClick = onSeasons,
                        modifier = Modifier.focusRequester(seasonFocus).focusMemory(vm.focus, "hero-season"),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("S$season", style = MaterialTheme.typography.titleLarge)
                            Icon(Icons.Filled.ExpandMore, contentDescription = "Choose a season", modifier = Modifier.size(22.dp))
                        }
                    }
                    Text(
                        listOfNotNull(item.index?.let { "E$it" }, item.title).joinToString("  ·  "),
                        style = MaterialTheme.typography.titleLarge,
                        color = ShieldColors.OnSurface,
                    )
                }
            } else {
                Text(
                    listOfNotNull(item.episodeLabel, item.title).joinToString("  ·  "),
                    style = MaterialTheme.typography.titleLarge,
                    color = ShieldColors.OnSurface,
                )
            }
        }
        FactsAndBadges(item)
        BufferWarning(env, item)
        item.tagline?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurface.copy(alpha = 0.9f))
        }
        item.summary?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 640.dp),
            )
        }
        // Not on the server yet: nothing to play, just when it comes out.
        if (item.isUpcoming) ComingSoonBanner(item, vm.focus)
        val playFocus = remember { FocusRequester() }
        if (!item.isUpcoming) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val playable = if (item.type == "show") vm.nextEpisode else item
            val resumeAt = playable?.viewOffset?.takeIf { it > 0 }
            val primaryLabel = buildString {
                append(if (resumeAt != null) "Resume" else "Play")
                if (item.type == "show") playable?.episodeLabel?.let { append("  $it") }
                if (resumeAt != null && item.type != "show") append("  ${formatTimestamp(resumeAt)}")
            }
            PrimaryButton(
                text = primaryLabel,
                icon = Icons.Filled.PlayArrow,
                onClick = { playable?.let { env.play(it, fromStart = false, onPlay) } },
                modifier = Modifier.focusRequester(playFocus).focusMemory(vm.focus, "play", isDefault = true),
            )
            if (resumeAt != null) {
                SecondaryButton(
                    text = "From the start",
                    icon = Icons.Filled.Replay,
                    onClick = { env.play(playable, fromStart = true, onPlay) },
                    modifier = Modifier.focusMemory(vm.focus, "restart"),
                )
            }
            // Also for an episode Plex lists as up next (the next one after a finished season).
            if (playable != null && (resumeAt != null || playable.ratingKey in vm.continueWatching)) {
                SecondaryButton(
                    text = "Remove from Continue Watching",
                    icon = Icons.Filled.Close,
                    onClick = {
                        // Focus moves to Play first, since this button goes away.
                        runCatching { playFocus.requestFocus() }
                        vm.removeFromContinueWatching(playable)
                    },
                    modifier = Modifier.focusMemory(vm.focus, "remove"),
                )
            }
            // Keeps a movie off For You; pressed again, it can come back.
            if (item.type == "movie") {
                SecondaryButton(
                    text = if (vm.notInterested) "Hidden from For You" else "Not interested",
                    icon = if (vm.notInterested) Icons.AutoMirrored.Filled.Undo else Icons.Filled.ThumbDown,
                    onClick = { vm.toggleNotInterested(item) },
                    modifier = Modifier.focusMemory(vm.focus, "not-interested"),
                )
            }
            DownloadButton(downloads, env, item, vm)
        }
        if (!item.isUpcoming) TogetherHint()
        val credits = listOfNotNull(
            item.genres.take(3).joinToString(", ") { it.tag }.ifBlank { null },
            item.directors.firstOrNull()?.let { "Directed by ${it.tag}" },
        ).joinToString("   ·   ")
        if (credits.isNotBlank()) {
            Text(credits, style = MaterialTheme.typography.bodySmall, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

/**
 * Download (a movie or episode) or Download season (a show), as one button that also shows
 * how it's going: click again to pause, resume or retry.
 */
@Composable
private fun DownloadButton(downloads: DownloadManager, env: PlexEnv, item: PlexItem, vm: PlexDetailsViewModel) {
    val all by downloads.downloads.collectAsState()
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    fun mine(key: String) = all.firstOrNull { it.serverId == env.server.id && it.ratingKey == key }
    fun start(items: List<PlexItem>) {
        problem = null
        scope.launch { items.forEach { downloads.add(env, it).onFailure { e -> problem = e.message } } }
    }

    val text: String
    val icon: ImageVector
    val onClick: () -> Unit
    when (item.type) {
        "movie", "episode" -> {
            val d = mine(item.ratingKey)
            val percent = d?.let { (it.progress * 100).toInt() } ?: 0
            when (d?.state) {
                null -> { text = "Download"; icon = Icons.Filled.Download; onClick = { start(listOf(item)) } }
                DownloadState.Done -> { text = "Downloaded"; icon = Icons.Filled.DownloadDone; onClick = {} }
                DownloadState.Downloading -> { text = "Downloading $percent%"; icon = Icons.Filled.Pause; onClick = { downloads.pause(d.id) } }
                DownloadState.Queued -> { text = "Waiting to download"; icon = Icons.Filled.Schedule; onClick = { downloads.pause(d.id) } }
                DownloadState.Paused -> { text = "Paused $percent%"; icon = Icons.Filled.Download; onClick = { downloads.resume(d.id) } }
                DownloadState.Failed -> { text = "Download failed, retry"; icon = Icons.Filled.Refresh; onClick = { downloads.resume(d.id) } }
            }
        }
        "show" -> {
            val episodes = vm.episodes?.takeIf { it.isNotEmpty() } ?: return
            val season = vm.selectedSeason?.title ?: "season"
            val saved = episodes.mapNotNull { mine(it.ratingKey) }
            val done = saved.count { it.state == DownloadState.Done }
            when {
                done == episodes.size -> { text = "$season downloaded"; icon = Icons.Filled.DownloadDone; onClick = {} }
                saved.size == episodes.size -> { text = "Downloading $season ($done of ${episodes.size})"; icon = Icons.Filled.Download; onClick = {} }
                else -> {
                    text = "Download $season"
                    icon = Icons.Filled.Download
                    onClick = { start(episodes.filter { e -> saved.none { it.ratingKey == e.ratingKey } }) }
                }
            }
        }
        else -> return
    }
    SecondaryButton(text = text, icon = icon, onClick = onClick, modifier = Modifier.focusMemory(vm.focus, "download"))
    problem?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = ShieldColors.OnSurfaceMuted, modifier = Modifier.widthIn(max = 360.dp))
    }
}

@Composable
private fun EpisodesRow(
    env: PlexEnv,
    page: PlexItem,
    vm: PlexDetailsViewModel,
    onOpen: (PlexItem) -> Unit,
    onPlay: PlexPlayHandler,
    seasonFocus: FocusRequester,
    onSeasons: () -> Unit,
) {
    val episodes = vm.episodes
    val title = vm.selectedSeason?.title ?: "Episodes"
    val header = @Composable {
        Row(Modifier.padding(start = Spacing.ScreenH, top = 4.dp, bottom = 4.dp)) {
            if (vm.seasons.isNotEmpty()) {
                ShieldChip(
                    selected = true,
                    onClick = onSeasons,
                    modifier = Modifier.focusRequester(seasonFocus).focusMemory(vm.focus, "season"),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(if (vm.seasons.size == 1) "1 season" else "${vm.seasons.size} seasons", style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceFaint)
                        Icon(Icons.Filled.ExpandMore, contentDescription = "Choose a season", modifier = Modifier.size(20.dp))
                    }
                }
            } else {
                Text(title, style = MaterialTheme.typography.titleLarge, color = ShieldColors.OnSurface)
            }
        }
    }
    if (episodes == null) {
        Column(Modifier.padding(top = 20.dp)) {
            header()
            SkeletonRow(landscape = true)
        }
        return
    }
    // Opens at the episode that's up next (or the one this page is about), so the season starts where you are in it.
    key(vm.selectedSeason?.ratingKey) {
        val startKey = if (page.type == "episode") page.ratingKey else vm.nextEpisode?.ratingKey
        val upNext = episodes.indexOfFirst { it.ratingKey == startKey }.coerceAtLeast(0)
        ContentRow(title, Modifier.padding(top = 20.dp), state = rememberRowState(initialFirstVisibleItemIndex = upNext), header = header) {
            items(episodes, key = { it.ratingKey }) { episode ->
                LandscapeCard(
                    title = listOfNotNull(episode.index?.let { "$it." }, episode.title).joinToString(" "),
                    subtitle = listOfNotNull(
                        episode.duration?.let(::formatDuration),
                        "Watched".takeIf { episode.isWatched },
                    ).joinToString(" · "),
                    imageUrl = env.landscape(episode),
                    progress = episode.progress,
                    width = 280.dp,
                    focusModifier = Modifier.focusMemory(vm.focus, "episode-${episode.ratingKey}"),
                    // OK plays (resuming if started); long-press opens the episode's own page.
                    onClick = { if (!env.play(episode, fromStart = false, onPlay)) onOpen(episode) },
                    onLongClick = { onOpen(episode) },
                )
            }
        }
    }
}

@Composable
private fun CastRow(env: PlexEnv, item: PlexItem) {
    ContentRow("Cast", Modifier.padding(top = 12.dp)) {
        items(item.roles.take(20), key = { it.tag + it.role }) { role ->
            Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HoverSurface(
                    onClick = {},
                    modifier = Modifier.size(96.dp),
                    shape = CircleShape,
                    activeScale = 1.08f,
                    borderWidth = 2.dp,
                    color = ShieldColors.SurfaceHigh,
                ) {
                    run {
                        Text(
                            role.tag.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""),
                            style = MaterialTheme.typography.titleLarge,
                            color = ShieldColors.OnSurfaceFaint,
                        )
                        AsyncImage(
                            model = env.person(role.thumb),
                            contentDescription = role.tag,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    role.tag,
                    style = MaterialTheme.typography.titleSmall,
                    color = ShieldColors.OnSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp),
                )
                role.role?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = ShieldColors.OnSurfaceMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * In place of the Play button on a film that isn't out yet. It takes the page's first focus,
 * so the keyboard has somewhere to start when there's nothing to play.
 */
@Composable
private fun ComingSoonBanner(item: PlexItem, focus: FocusMemory) {
    val label = item.releaseLabel()
    Column(
        Modifier.padding(top = 8.dp).focusMemory(focus, "coming-soon", isDefault = true).focusable(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Coming Soon",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = ShieldColors.Accent,
        )
        val released = label?.startsWith("Out ") == true
        // With a TMDB key (Settings), also when it comes home: digital, then Blu-ray.
        val line = listOfNotNull(
            label?.let { if (released) "In theaters since ${it.removePrefix("Out ")}" else "In theaters $it" },
            item.digitalLabel(announced = true),
            item.physicalRelease?.let { if (isFuture(it)) "Blu-ray ${releaseDay(it)}" else "On Blu-ray now" },
        ).joinToString("  ·  ")
        Text(line.ifEmpty { "Not on your server yet" }, style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurfaceMuted)
        if (released && line.isNotEmpty()) {
            Text("Not on your server yet", style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceFaint)
        }
    }
}

/** While hosting a watch-together room: Play here opens it for everyone in the room. */
@Composable
private fun TogetherHint() {
    val together = com.logan.shieldmedia.together.LocalWatchTogether.current ?: return
    val status by together.status.collectAsState()
    val room = status as? com.logan.shieldmedia.together.TogetherStatus.InRoom ?: return
    if (!room.hosting) return
    val others = room.people.count { !it.isMe }
    Text(
        if (others == 0) "Watch together: Play opens this for everyone who joins your room."
        else "Watch together: Play opens this for everyone in your room ($others ${if (others == 1) "friend" else "friends"}).",
        style = MaterialTheme.typography.titleSmall,
        color = ShieldColors.Accent,
    )
}

package com.logan.shieldmedia.plex.ui

import com.logan.shieldmedia.designsystem.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.logan.shieldmedia.designsystem.FocusMemory
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.PosterCard
import com.logan.shieldmedia.designsystem.RestoreFocus
import com.logan.shieldmedia.designsystem.ShieldChip
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.SkeletonRow
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.designsystem.focusMemory
import com.logan.shieldmedia.plex.LibrarySection
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 120

/** Ways to order a library, as Plex sort keys. */
enum class LibrarySort(val label: String, val key: String) {
    Title("Title", "titleSort"),
    Added("Date added", "addedAt:desc"),
    Released("Release date", "originallyAvailableAt:desc"),
    Rating("Rating", "audienceRating:desc"),
    LastWatched("Recently watched", "lastViewedAt:desc"),
}

private enum class LibraryPanel { Sort, Genre }

class PlexLibraryViewModel(
    private val env: PlexEnv,
    private val sectionKey: String,
    /** Movies open newest-released first; shows alphabetically. */
    val defaultSort: LibrarySort = LibrarySort.Title,
) : ViewModel() {
    var items by mutableStateOf<List<PlexItem>?>(null)
        private set
    var total by mutableStateOf<Int?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    // Loaded ahead when the app connects, so the filter bar is complete as soon as this opens.
    var genres by mutableStateOf(env.library.cachedGenres(env.server, sectionKey).orEmpty())
        private set
    var collections by mutableStateOf(env.library.cachedCollections(env.server, sectionKey))
        private set
    /** Showing the library's collections instead of its titles. */
    var showingCollections by mutableStateOf(false)
        private set
    /** The collection opened from [collections], and its titles once they arrive. */
    var collection by mutableStateOf<PlexItem?>(null)
        private set
    var collectionItems by mutableStateOf<List<PlexItem>?>(null)
        private set

    var sort by mutableStateOf(defaultSort)
        private set
    var genre by mutableStateOf<LibrarySection?>(null)
        private set
    var unwatched by mutableStateOf(false)
        private set

    val focus = FocusMemory()
    // Each view keeps its own place: back from a collection lands on that collection's card.
    val collectionsFocus = FocusMemory()
    val collectionFocus = FocusMemory()
    private var loading: Job? = null
    private var opening: Job? = null

    init {
        reload()
        viewModelScope.launch {
            genres = runCatching { env.library.genres(env.server, sectionKey) }.getOrDefault(genres)
        }
        viewModelScope.launch {
            collections = runCatching { env.library.collections(env.server, sectionKey) }.getOrDefault(collections ?: emptyList())
        }
    }

    fun toggleCollections() {
        opening?.cancel()
        showingCollections = !showingCollections
        collection = null
        collectionItems = null
        collectionsFocus.forget()
    }

    /** The collections stay on screen until its titles arrive, so focus never drops out of the grid. */
    fun openCollection(value: PlexItem) {
        if (opening?.isActive == true) return
        opening = viewModelScope.launch {
            val titles = runCatching { env.library.collectionItems(env.server, value.ratingKey) }.getOrDefault(emptyList())
            collectionFocus.forget()
            collectionItems = titles
            collection = value
        }
    }

    fun closeCollection() {
        collection = null
        collectionItems = null
    }

    /** Sort, genre and Unwatched apply to the whole library, so choosing one leaves collections. */
    private fun leaveCollections() {
        if (!showingCollections) return
        opening?.cancel()
        showingCollections = false
        collection = null
        collectionItems = null
    }

    fun chooseSort(value: LibrarySort) {
        leaveCollections()
        if (value == sort) return
        sort = value
        reload()
    }

    fun chooseGenre(value: LibrarySection?) {
        leaveCollections()
        if (value == genre) return
        genre = value
        reload()
    }

    fun toggleUnwatched() {
        if (showingCollections) {
            leaveCollections()
            if (unwatched) return
        }
        unwatched = !unwatched
        reload()
    }

    private fun reload() {
        loading?.cancel()
        loading = null
        items = null
        total = null
        error = null
        focus.forget()
        loadMore()
    }

    /** Called as focus nears the end of what's loaded; big libraries arrive a page at a time. */
    fun loadMore() {
        val loaded = items.orEmpty()
        if (loading?.isActive == true) return
        if (total != null && loaded.size >= total!!) return
        loading = viewModelScope.launch {
            runCatching {
                env.library.sectionItems(env.server, sectionKey, loaded.size, PAGE_SIZE, sort.key, genre?.key, unwatched)
            }.onSuccess { page ->
                items = loaded + page.metadata
                total = page.totalSize ?: (loaded.size + page.metadata.size)
            }.onFailure { if (items == null) error = it.message ?: "Unknown error" }
        }
    }
}

@Composable
fun PlexLibraryScreen(env: PlexEnv, sectionKey: String, title: String, onOpen: (PlexItem) -> Unit, movies: Boolean = false) {
    val vm = viewModel(key = "library-$sectionKey-${env.key}") {
        PlexLibraryViewModel(env, sectionKey, defaultSort = if (movies) LibrarySort.Released else LibrarySort.Title)
    }
    var panel by remember { mutableStateOf<LibraryPanel?>(null) }
    val sortFocus = remember { FocusRequester() }
    val genreFocus = remember { FocusRequester() }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    val items = vm.items
    // What the grid shows: the library, its collections, or one collection's titles.
    val shown: List<PlexItem>? = when {
        !vm.showingCollections -> items
        vm.collection == null -> vm.collections
        else -> vm.collectionItems
    }
    val memory = when {
        !vm.showingCollections -> vm.focus
        vm.collection == null -> vm.collectionsFocus
        else -> vm.collectionFocus
    }
    val count = when {
        !vm.showingCollections -> vm.total?.let { if (it == 1) "1 title" else "$it titles" }
        vm.collection != null -> listOfNotNull(vm.collection?.title, vm.collectionItems?.size?.let { if (it == 1) "1 title" else "$it titles" }).joinToString("  ·  ")
        else -> vm.collections?.size?.let { if (it == 1) "1 collection" else "$it collections" }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.ScreenH, end = Spacing.ScreenH, top = Spacing.ScreenV),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineLarge, color = ShieldColors.OnSurface)
                count?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyLarge,
                        color = ShieldColors.OnSurfaceMuted,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            // Filter bar: what's active reads at a glance ("Date added", "Action"), OK changes it.
            Row(
                Modifier.padding(start = Spacing.ScreenH, end = Spacing.ScreenH, top = 14.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ShieldChip(
                    selected = vm.sort != vm.defaultSort,
                    onClick = {
                        returnTo = sortFocus
                        panel = LibraryPanel.Sort
                    },
                    modifier = Modifier.focusRequester(sortFocus),
                ) { Text("Sort: ${vm.sort.label}") }
                // Always there, so the bar never shifts as the genre list arrives.
                ShieldChip(
                    selected = vm.genre != null,
                    onClick = {
                        returnTo = genreFocus
                        panel = LibraryPanel.Genre
                    },
                    modifier = Modifier.focusRequester(genreFocus),
                ) { Text(vm.genre?.title ?: "All genres") }
                ShieldChip(selected = vm.unwatched && !vm.showingCollections, onClick = { vm.toggleUnwatched() }) { Text("Unwatched") }
                // Hidden once the library is known to have none (they load with the genres, ahead of time).
                if (vm.collections?.isEmpty() != true || vm.showingCollections) {
                    ShieldChip(selected = vm.showingCollections, onClick = { vm.toggleCollections() }) { Text("Collections") }
                }
            }

            when {
                vm.error != null && !vm.showingCollections -> MessageState("Couldn't load this library", vm.error)
                shown == null -> SkeletonRow(modifier = Modifier.padding(top = 24.dp))
                shown.isEmpty() -> when {
                    !vm.showingCollections -> MessageState("Nothing matches", "Try another genre or turn off Unwatched.")
                    vm.collection == null -> MessageState("No collections", "This library doesn't have any collections yet.")
                    else -> MessageState("This collection is empty")
                }
                else -> {
                    // More titles load as the end of the grid comes into view (wheel or keys).
                    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                    val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    LaunchedEffect(lastVisible, shown.size) { if (!vm.showingCollections && lastVisible > shown.size - 40) vm.loadMore() }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(150.dp),
                        contentPadding = PaddingValues(start = Spacing.ScreenH, end = Spacing.ScreenH, top = 16.dp, bottom = 80.dp),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.CardGap),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        val pickingCollection = vm.showingCollections && vm.collection == null
                        itemsIndexed(shown, key = { _, item -> item.ratingKey }) { index, item ->
                            PosterCard(
                                title = item.title,
                                subtitle = if (pickingCollection) item.childCount?.let { if (it == 1) "1 title" else "$it titles" } else subtitleFor(item, vm.sort),
                                imageUrl = env.poster(item),
                                progress = item.progress,
                                badge = item.unwatchedCount?.toString(),
                                modifier = Modifier.fillMaxWidth(),
                                focusModifier = Modifier.focusMemory(memory, item.ratingKey, isDefault = index == 0),
                                onClick = { if (pickingCollection) vm.openCollection(item) else onOpen(item) },
                            )
                        }
                    }
                    // Again whenever the grid switches between the library, collections and a collection.
                    key(vm.showingCollections, vm.collection?.ratingKey) { RestoreFocus(memory, ready = panel == null) }
                }
            }
        }

        AnimatedVisibility(
            visible = panel != null,
            enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            when (panel ?: LibraryPanel.Sort) {
                LibraryPanel.Sort -> OptionsPanel(
                    title = "Sort by",
                    rows = LibrarySort.entries.map { s ->
                        PanelRow.Option(s.label, null, s == vm.sort) {
                            vm.chooseSort(s)
                            panel = null
                        }
                    },
                    emptyText = "",
                )
                LibraryPanel.Genre -> OptionsPanel(
                    title = "Genre",
                    rows = listOf(
                        PanelRow.Option("All genres", null, vm.genre == null) {
                            vm.chooseGenre(null)
                            panel = null
                        },
                    ) + vm.genres.map { g ->
                        PanelRow.Option(g.title, null, g.key == vm.genre?.key) {
                            vm.chooseGenre(g)
                            panel = null
                        }
                    },
                    emptyText = "Loading genres…",
                )
            }
        }
    }

    if (panel != null) BackHandler { panel = null }
    // Back from a collection's titles goes to the list of collections.
    if (panel == null && vm.collection != null) BackHandler { vm.closeCollection() }
    // After the panel closes (and its exit animation ends), put focus back on the chip that opened it.
    LaunchedEffect(panel) {
        if (panel == null) {
            val target = returnTo ?: return@LaunchedEffect
            delay(Motion.EXIT_MS + 120L)
            runCatching { target.requestFocus() }
            returnTo = null
        }
    }
}

/** The caption under each poster reflects the active sort, so the order makes sense. */
private fun subtitleFor(item: PlexItem, sort: LibrarySort): String? = when (sort) {
    LibrarySort.Rating -> item.scores().joinToString("  ").ifEmpty { null } ?: item.year?.toString()
    LibrarySort.Released -> item.originallyAvailableAt?.let(::prettyDate) ?: item.year?.toString()
    else -> item.year?.toString()
}

/** "2018-04-27" -> "Apr 27, 2018" in the device's language. */
private fun prettyDate(iso: String): String = runCatching {
    java.time.LocalDate.parse(iso.take(10))
        .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
}.getOrDefault(iso)

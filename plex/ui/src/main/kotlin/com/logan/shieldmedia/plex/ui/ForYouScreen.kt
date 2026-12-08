package com.logan.shieldmedia.plex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.logan.shieldmedia.designsystem.Backdrop
import com.logan.shieldmedia.designsystem.ContentRow
import com.logan.shieldmedia.designsystem.FocusMemory
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.PivotScroll
import com.logan.shieldmedia.designsystem.PosterCard
import com.logan.shieldmedia.designsystem.RestoreFocus
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.designsystem.focusMemory
import com.logan.shieldmedia.plex.ForYouRow
import com.logan.shieldmedia.plex.PlexItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The For You page: rows picked for the profile from what it watches (PlexLibrary.forYou).
 * They're shuffled differently each time the app starts and stay put while it runs.
 */
class PlexForYouViewModel(private val env: PlexEnv) : ViewModel() {
    private val _rows = MutableStateFlow<Loadable<List<ForYouRow>>>(lastRows[env.key]?.let { Loadable.Ready(it) } ?: Loadable.Loading)
    val rows: StateFlow<Loadable<List<ForYouRow>>> = _rows
    val focus = FocusMemory()
    /** The card with focus and why it was picked, for the hero. */
    var focused by mutableStateOf(lastRows[env.key]?.firstPick())

    init {
        refresh()
    }

    /** Again each time the page is shown, so a movie just finished drops out (once the half-hour cache turns). */
    fun refresh() = viewModelScope.launch {
        val firstTime = _rows.value is Loadable.Loading
        val startedAt = System.currentTimeMillis()
        runCatching {
            val movies = env.library.sections(env.server).filter { it.type == "movie" }
            env.library.forYou(
                env.server,
                historySections = movies.map { it.key },
                candidateSections = movies.filterNot { isPremiumLibrary(it.title) }.map { it.key },
            )
        }.onSuccess { rows ->
            // Usually ready already (worked out in the background after Home): then straight in.
            // Otherwise the loading page stays long enough to read, never a flash.
            val took = System.currentTimeMillis() - startedAt
            if (firstTime && took > READY_MS) delay((MIN_LOADING_MS - took).coerceAtLeast(0))
            lastRows[env.key] = rows
            _rows.value = Loadable.Ready(rows)
            if (focused == null) focused = rows.firstPick()
        }.onFailure {
            if (_rows.value !is Loadable.Ready) _rows.value = Loadable.Failed(it.message ?: "Unknown error")
        }
    }
}

private const val MIN_LOADING_MS = 2_400L
/** Picks that come back this fast were already worked out: no loading page to wait through. */
private const val READY_MS = 400L

private val lastRows = java.util.concurrent.ConcurrentHashMap<String, List<ForYouRow>>()

private fun List<ForYouRow>.firstPick(): Pair<PlexItem, String>? =
    firstOrNull()?.let { row -> row.items.firstOrNull()?.let { it to row.reasonFor(it) } }

@Composable
fun PlexForYouScreen(env: PlexEnv, onOpen: (PlexItem) -> Unit) {
    val vm = viewModel(key = "for-you-${env.key}") { PlexForYouViewModel(env) }
    val state by vm.rows.collectAsStateWithLifecycle()
    // "Not interested" on a movie's page: gone from here as soon as you're back.
    val hidden by env.library.hiddenThisRun.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Box(Modifier.fillMaxSize()) {
        Backdrop(env.backdrop(vm.focused?.first))
        when (val s = state) {
            // The first time takes a moment (it reads the whole library): no rows until they're ready.
            Loadable.Loading -> ForYouLoading()
            is Loadable.Failed -> MessageState(
                "Couldn't load your picks",
                s.message,
                action = { SecondaryButton("Try again", onClick = { vm.refresh() }) },
            )
            is Loadable.Ready -> {
                val rows = remember(s.value, hidden) {
                    s.value.map { r -> r.copy(items = r.items.filter { it.guid !in hidden }) }.filter { it.items.isNotEmpty() }
                }
                // The card focus would go back to may be the one just hidden: start at the first.
                remember(rows) {
                    val keys = rows.flatMap { r -> r.items.map { r.id + it.ratingKey } }.toSet()
                    if (vm.focus.key != null && vm.focus.key !in keys) vm.focus.forget()
                    if (vm.focused?.first?.guid in hidden) vm.focused = rows.firstPick()
                }
                if (rows.isEmpty()) {
                    MessageState(
                        "Nothing to go on yet",
                        "Watch a few movies and this page fills up with picks chosen for you, from what you watch.",
                    )
                } else {
                    ForYouPage(env, rows, vm, onOpen)
                }
            }
        }
    }
}

@Composable
private fun ForYouPage(env: PlexEnv, rows: List<ForYouRow>, vm: PlexForYouViewModel, onOpen: (PlexItem) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Hero(env, vm.focused?.first, Modifier.padding(top = 24.dp).height(222.dp), eyebrow = vm.focused?.second)
        PivotScroll(pivot = 44.dp) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.RowGap - 14.dp),
            ) {
                items(rows, key = { it.id }) { row ->
                    ForYouRowView(env, row, vm, isFirstRow = row == rows.first(), onOpen = onOpen)
                }
            }
        }
        RestoreFocus(vm.focus, ready = true)
    }
}

@Composable
private fun ForYouRowView(env: PlexEnv, row: ForYouRow, vm: PlexForYouViewModel, isFirstRow: Boolean, onOpen: (PlexItem) -> Unit) {
    ContentRow(row.title) {
        items(row.items, key = { it.ratingKey }) { item ->
            val (title, subtitle) = item.cardText()
            PosterCard(
                title = title,
                subtitle = subtitle,
                imageUrl = env.poster(item),
                progress = item.progress,
                focusModifier = Modifier.focusMemory(vm.focus, key = row.id + item.ratingKey, isDefault = isFirstRow && item == row.items.first()),
                onFocused = { vm.focused = item to row.reasonFor(item) },
                onClick = { onOpen(item) },
            )
        }
    }
}

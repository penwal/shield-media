package com.logan.shieldmedia.plex.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.logan.shieldmedia.designsystem.ContentRow
import com.logan.shieldmedia.designsystem.LandscapeCard
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.PivotScroll
import com.logan.shieldmedia.designsystem.PosterCard
import com.logan.shieldmedia.designsystem.SearchField
import com.logan.shieldmedia.plex.PlexHub
import com.logan.shieldmedia.plex.PlexItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val PLAYABLE_TYPES = setOf("movie", "show", "episode", "season")

class PlexSearchViewModel(private val env: PlexEnv) : ViewModel() {
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<List<PlexHub>?>(null)
        private set
    var searching by mutableStateOf(false)
        private set
    private var job: Job? = null

    fun onQueryChange(value: String) {
        query = value
        job?.cancel()
        if (value.isBlank()) {
            results = null
            return
        }
        job = viewModelScope.launch {
            delay(350) // wait for typing to pause
            searching = true
            results = runCatching { env.library.search(env.server, value.trim()) }
                .getOrDefault(emptyList())
                .filter { it.type in PLAYABLE_TYPES }
            searching = false
        }
    }
}

@Composable
fun PlexSearchScreen(env: PlexEnv, onOpen: (PlexItem) -> Unit) {
    val vm = viewModel(key = "search-${env.key}") { PlexSearchViewModel(env) }

    Column(Modifier.fillMaxSize()) {
        SearchField(vm.query, vm::onQueryChange, placeholder = "Search movies and shows")
        val results = vm.results
        when {
            results == null -> MessageState("Search your library", "Movies, shows and episodes on ${env.server.name}.")
            results.isEmpty() && !vm.searching -> MessageState("No results", "Nothing on ${env.server.name} matches “${vm.query}”.")
            else -> PivotScroll(pivot = 0.dp) {
                LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp)) {
                    items(results, key = { it.hubIdentifier + it.title }) { hub ->
                        ContentRow(hub.title) {
                            items(hub.items, key = { it.ratingKey }) { item ->
                                val (title, subtitle) = item.cardText()
                                if (hub.type == "episode") {
                                    LandscapeCard(title, env.landscape(item), subtitle = subtitle, onClick = { onOpen(item) })
                                } else {
                                    PosterCard(title, env.poster(item), subtitle = subtitle, onClick = { onOpen(item) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

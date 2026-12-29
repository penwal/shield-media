package com.logan.shieldmedia.screens

import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexLibrary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.logan.shieldmedia.designsystem.ShieldListItem
import com.logan.shieldmedia.designsystem.fadingEdges
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.logan.shieldmedia.designsystem.PinPad
import com.logan.shieldmedia.designsystem.ScreenTitle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.football.FootballVision
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.logan.shieldmedia.plex.PlexState
import com.logan.shieldmedia.settings.LiveBuffer
import com.logan.shieldmedia.settings.AudioLanguage
import com.logan.shieldmedia.settings.UiSize
import com.logan.shieldmedia.settings.PlayerSettings
import com.logan.shieldmedia.settings.SettingsRepository
import com.logan.shieldmedia.setup.AppSetup
import com.logan.shieldmedia.setup.SetupStatus
import com.logan.shieldmedia.setup.line
import kotlinx.coroutines.launch

@Composable
fun PlaceholderScreen(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(title, subtitle)
    }
}

/** The pages of Settings, listed down its left side. */
private enum class SettingsPage(val label: String, val icon: DrawableResource) {
    Account("Plex account", ShieldIcons.Together),
    LiveTv("Live TV", ShieldIcons.Live),
    Channels("Channels", ShieldIcons.Channels),
    Playback("Playback", ShieldIcons.Play),
    Display("Display", ShieldIcons.Tune),
    About("About", ShieldIcons.Info),
}

@Composable
fun SettingsScreen(
    repository: SettingsRepository,
    plexSession: PlexSession,
    plexLibrary: PlexLibrary,
    onPlexSignIn: () -> Unit,
    onPlexProfiles: () -> Unit,
    onOpenIptvSources: () -> Unit,
    onOpenPlayerTest: () -> Unit,
    iptv: IptvRepository,
    footballVision: FootballVision,
    setup: AppSetup,
) {
    val setupStatus by setup.status.collectAsState()
    val playlists by iptv.playlists.collectAsState()
    val sync by iptv.syncState.collectAsState()
    val footballState by footballVision.state.collectAsState()
    val settings by repository.playerSettings.collectAsState(initial = PlayerSettings())
    val plexState by plexSession.state.collectAsState()
    val plexUser by produceState<String?>(null, plexState) {
        value = if (plexState is PlexState.Ready) plexSession.currentProfileName() ?: plexSession.user()?.let { it.title ?: it.username } else null
    }
    val scope = rememberCoroutineScope()
    // Kept while a page opened from here (Live TV sources) is up.
    var page by rememberSaveable { mutableStateOf(SettingsPage.Account) }

    var hasPin by remember { mutableStateOf(iptv.hasParentalPin) }
    var askPin by remember { mutableStateOf(false) }
    var pinWasAsked by remember { mutableStateOf(false) }
    val parentalRow = remember { FocusRequester() }
    // Coming back from the PIN pad, put focus back on the row that opened it.
    LaunchedEffect(askPin) {
        if (askPin) pinWasAsked = true
        if (!askPin && pinWasAsked) {
            withFrameNanos { }
            runCatching { parentalRow.requestFocus() }
        }
    }
    var pinError by remember { mutableStateOf<String?>(null) }
    var upIsNext by remember { mutableStateOf(iptv.upIsNextChannel) }
    var livePreview by remember { mutableStateOf(iptv.livePreview) }
    // Live TV channel groups: which ones the guide shows.
    var show247 by remember { mutableStateOf(iptv.show247) }
    var groupList by remember { mutableStateOf<Pair<Long, List<String>>?>(null) }
    var hiddenGroups by remember { mutableStateOf(emptySet<String>()) }
    // Again once a source has loaded or changed.
    LaunchedEffect(playlists) {
        iptv.load()
        val id = iptv.activePlaylistId.value
        if (id != 0L) {
            hiddenGroups = iptv.hiddenGroups(id)
            groupList = id to iptv.allGroups(id)
        }
    }

    Box(Modifier.fillMaxSize()) {
        // While the PIN pad is up, the page underneath can't take focus.
        Column(Modifier.fillMaxSize().focusProperties { onEnter = { if (askPin) cancelFocusChange() } }.focusGroup()) {
            ScreenTitle("Settings")
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.padding(start = Spacing.ScreenH - 16.dp).width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()).focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SettingsPage.entries.forEach { p ->
                        val color = if (p == page) ShieldColors.Accent else ShieldColors.OnSurfaceMuted
                        ShieldListItem(
                            selected = p == page,
                            onClick = { page = p },
                            leadingContent = { ShieldIcon(p.icon, contentDescription = null, size = 20.dp, tint = color) },
                            headlineContent = { Text(p.label, color = if (p == page) ShieldColors.OnSurface else ShieldColors.OnSurfaceMuted) },
                        )
                    }
                }
                // Each page starts at its top.
                key(page) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight().fadingEdges(),
                        contentPadding = PaddingValues(start = 28.dp, end = Spacing.ScreenH, bottom = 48.dp),
                    ) {
                        when (page) {
                            SettingsPage.Account -> {
                                val s = plexState
                                if (s is PlexState.Ready) {
                                    card(
                                        "Profile",
                                        {
                                            ActionRow("Switch profile", plexUser?.let { "Watching as $it" } ?: "Plex Home users", onClick = onPlexProfiles)
                                        },
                                        { ActionRow("Sign out of Plex") { scope.launch { plexSession.signOut() } } },
                                    )
                                    card(
                                        "Server",
                                        {
                                            ActionRow("Plex server", "Select to look for your servers again", value = s.server.name) {
                                                scope.launch { plexSession.discoverServers() }
                                            }
                                        },
                                        { SpeedTestRow(plexLibrary, s.server) },
                                    )
                                    val found = setupStatus as? SetupStatus.Found
                                    cardRows(
                                        "From App Configurations",
                                        buildList<@Composable () -> Unit> {
                                            when (val status = setupStatus) {
                                                SetupStatus.Checking -> add { InfoRow("Looking for your App Configurations library…") }
                                                SetupStatus.NoLibrary -> add { InfoRow("No App Configurations library", "This Plex account can't see one on ${s.server.name}") }
                                                SetupStatus.Unreadable -> add { InfoRow("Couldn't read App Configurations", "Plex didn't answer. Check again in a moment") }
                                                is SetupStatus.Found -> {
                                                    status.sources.forEach { source ->
                                                        val line = source.line(playlists, sync)
                                                        add { InfoRow(line.title, line.detail, line.value) }
                                                    }
                                                    status.tmdb?.let { add { InfoRow("TMDB key", it.detail, it.label) } }
                                                    if (status.sources.isEmpty() && status.tmdb == null) {
                                                        add { InfoRow("Nothing to add", "The library is there, but its video's description has no live TV login or TMDB key") }
                                                    }
                                                }
                                            }
                                            add { ActionRow("Check again", "Reads it from Plex again and adds back anything removed here") { setup.checkAgain() } }
                                        },
                                    ) { it() }
                                    card("Release dates", { TmdbKeyRow(plexSession, plexLibrary, found?.tmdb) })
                                } else {
                                    card(
                                        "Profile",
                                        {
                                            if (s == PlexState.SignedOut) {
                                                ActionRow("Sign in with Plex", "Link this PC to your Plex account", onClick = onPlexSignIn)
                                            } else {
                                                ActionRow("Reconnect to Plex") { scope.launch { plexSession.discoverServers() } }
                                            }
                                        },
                                    )
                                }
                            }

                            SettingsPage.LiveTv -> {
                                card(
                                    "Your service",
                                    { ActionRow("Live TV sources", "Xtream Codes accounts and M3U playlists", onClick = onOpenIptvSources) },
                                )
                                card(
                                    "Watching",
                                    {
                                        SwitchRow("Play the channel you stop on", livePreview, "On the Live page, silently, a moment after its picture") {
                                            iptv.livePreview = it
                                            livePreview = it
                                        }
                                    },
                                    {
                                        SwitchRow("Up arrow goes to the next channel", upIsNext, "Off: the up arrow goes to the previous channel") {
                                            iptv.upIsNextChannel = it
                                            upIsNext = it
                                        }
                                    },
                                    {
                                        val detail = when (val s = footballState) {
                                            is FootballVision.State.Downloading -> "Getting ready: ${s.percent}% downloaded"
                                            FootballVision.State.Failed -> "Couldn't get ready. Turn it off and on to try again"
                                            FootballVision.State.TooSlow -> "This PC is too slow for it"
                                            else -> "Covers and mutes commercials during games. Downloads 88 MB the first time"
                                        }
                                        SwitchRow("Hide ads during football (beta)", settings.hideFootballAds, detail) {
                                            if (it) footballVision.prepare()
                                            scope.launch { repository.setHideFootballAds(it) }
                                        }
                                    },
                                    {
                                        // Cycles Fast -> Balanced -> Stable.
                                        ActionRow("Buffer", settings.liveBuffer.detail, value = settings.liveBuffer.label) {
                                            val next = LiveBuffer.entries[(settings.liveBuffer.ordinal + 1) % LiveBuffer.entries.size]
                                            scope.launch { repository.setLiveBuffer(next) }
                                        }
                                    },
                                )
                                card(
                                    "Parental lock",
                                    {
                                        // Turning the lock off needs the PIN, or it wouldn't be much of a lock.
                                        ActionRow(
                                            if (hasPin) "Remove parental PIN" else "No PIN set",
                                            if (hasPin) "Turns the lock off and unlocks every group" else
                                                "In the guide, open Channel groups and right-click a group to lock it",
                                            Modifier.focusRequester(parentalRow),
                                        ) { if (hasPin) askPin = true }
                                    },
                                )
                            }

                            SettingsPage.Channels -> {
                                card(
                                    "24/7 channels",
                                    {
                                        SwitchRow("Show 24/7 channels", show247, "They play one show or movie series nonstop") {
                                            iptv.show247 = it
                                            show247 = it
                                        }
                                    },
                                )
                                val (playlistId, all) = groupList ?: (0L to emptyList())
                                val listed = if (show247) all else all.filterNot(iptv::is247)
                                if (listed.isEmpty()) {
                                    card("Channel groups", { InfoRow("No groups to show", if (playlists.isEmpty()) "Add a live TV source to choose its channel groups here" else "They appear once your live TV source has loaded") })
                                } else {
                                    val shown = listed.count { it !in hiddenGroups }
                                    cardRows("Channel groups  ·  $shown of ${all.size} on", listed) { group ->
                                        SwitchRow(group, group !in hiddenGroups) { on ->
                                            iptv.setGroupHidden(playlistId, group, !on)
                                            hiddenGroups = iptv.hiddenGroups(playlistId)
                                        }
                                    }
                                }
                            }

                            SettingsPage.Playback -> {
                                card(
                                    "Picture",
                                    { InfoRow("Plex quality", "Always plays the original file. Converting is only a last resort.", value = "Original") },
                                    {
                                        SwitchRow("NVIDIA RTX upscaling", settings.rtxUpscaling, "Sharpens videos smaller than your screen") {
                                            scope.launch { repository.setRtxUpscaling(it) }
                                        }
                                    },
                                    {
                                        SwitchRow("Playback stats", settings.showStatsOverlay, "Shows technical details over the video") {
                                            scope.launch { repository.setShowStatsOverlay(it) }
                                        }
                                    },
                                )
                                card(
                                    "Sound",
                                    {
                                        // Cycles through the languages.
                                        ActionRow(
                                            "Preferred audio language",
                                            "Movies and shows start in this language when they have it",
                                            value = settings.audioLanguage.label,
                                        ) {
                                            val all = AudioLanguage.entries
                                            scope.launch { repository.setAudioLanguage(all[(all.indexOf(settings.audioLanguage) + 1) % all.size]) }
                                        }
                                    },
                                    {
                                        SwitchRow("Audio passthrough", settings.audioPassthrough, "Sends Dolby and DTS sound to an AV receiver") {
                                            scope.launch { repository.setAudioPassthrough(it) }
                                        }
                                    },
                                )
                            }

                            SettingsPage.Display -> {
                                card(
                                    "Interface",
                                    {
                                        // Cycles Standard -> Compact -> Large.
                                        ActionRow("Interface size", "Makes text, posters and menus smaller or larger", value = settings.uiSize.label) {
                                            val order = listOf(UiSize.Standard, UiSize.Compact, UiSize.Large)
                                            val next = order[(order.indexOf(settings.uiSize) + 1) % order.size]
                                            scope.launch { repository.setUiSize(next) }
                                        }
                                    },
                                )
                                card(
                                    "Home",
                                    {
                                        SwitchRow("Major titles only", settings.homeMajorTitles, "Home shows big releases. Movies still lists everything.") {
                                            scope.launch { repository.setHomeMajorTitles(it) }
                                        }
                                    },
                                )
                            }

                            SettingsPage.About -> {
                                card("App", { InfoRow("Plex Reforged for Windows", value = com.logan.shieldmedia.platform.APP_VERSION) })
                                cardRows("Shortcuts while watching", SHORTCUTS) { (what, keys) -> InfoRow(what, value = keys) }
                                card(
                                    "Developer",
                                    { ActionRow("Player test streams", "Try codecs, subtitles and streaming formats", onClick = onOpenPlayerTest) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (askPin) {
            Box(Modifier.fillMaxSize().background(ShieldColors.Background), contentAlignment = Alignment.Center) {
                PinPad(
                    title = "Enter the parental PIN to remove it",
                    error = pinError,
                    busy = false,
                    onSubmit = { pin ->
                        if (iptv.unlock(pin)) {
                            iptv.setParentalPin(null)
                            hasPin = false
                            askPin = false
                            pinError = null
                        } else {
                            pinError = "Wrong PIN"
                        }
                    },
                    onCancel = {
                        askPin = false
                        pinError = null
                    },
                )
            }
        }
    }
}

private val SHORTCUTS = listOf(
    "Play or pause" to "Space",
    "Skip back or ahead" to "←  →",
    "Volume" to "↑  ↓",
    "Full screen" to "F",
    "Mute" to "M",
    "Skip intro" to "S",
    "Back" to "Esc",
)

/** A titled card of settings. */
private fun LazyListScope.card(title: String, vararg rows: @Composable () -> Unit) = cardRows(title, rows.asList()) { it() }

/** The same, one row per entry of [entries]. Each row draws its part of the card, so long lists stay quick. */
private fun <T> LazyListScope.cardRows(title: String, entries: List<T>, row: @Composable (T) -> Unit) {
    item { SectionLabel(title) }
    itemsIndexed(entries) { i, entry ->
        val top = if (i == 0) 14.dp else 0.dp
        val bottom = if (i == entries.lastIndex) 14.dp else 0.dp
        Box(
            Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .background(ShieldColors.Surface, RoundedCornerShape(top, top, bottom, bottom))
                .padding(start = 6.dp, end = 6.dp, top = if (i == 0) 6.dp else 1.dp, bottom = if (i == entries.lastIndex) 6.dp else 1.dp),
        ) { row(entry) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = ShieldColors.OnSurfaceMuted,
        modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
    )
}

/** A setting that does something, or steps to its next [value], when chosen. */
@Composable
private fun ActionRow(label: String, detail: String? = null, modifier: Modifier = Modifier, value: String? = null, onClick: () -> Unit) {
    ShieldListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(label) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = value?.let { { Text(it, color = ShieldColors.Accent) } },
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    ShieldListItem(
        selected = false,
        onClick = { onChange(!checked) },
        headlineContent = { Text(label) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ShieldColors.OnAccent,
                    checkedTrackColor = ShieldColors.Accent,
                    uncheckedThumbColor = ShieldColors.OnSurfaceMuted,
                    uncheckedTrackColor = ShieldColors.SurfaceHigh,
                    uncheckedBorderColor = ShieldColors.Hairline,
                ),
            )
        },
    )
}

/** Something to read, with nothing to choose. */
@Composable
private fun InfoRow(label: String, detail: String? = null, value: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurface)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = ShieldColors.OnSurfaceMuted)
        }
        if (value != null) Text(value, style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceMuted)
    }
}

@Composable
private fun TmdbKeyRow(session: PlexSession, library: PlexLibrary, fromPlex: Any?) {
    var key by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    // Again when a key arrives from Plex.
    LaunchedEffect(fromPlex) { key = session.tmdbKey().orEmpty() }
    val current = key ?: return
    // Saved and checked shortly after typing stops.
    LaunchedEffect(current) {
        kotlinx.coroutines.delay(700)
        if (current.trim() != session.tmdbKey().orEmpty()) session.setTmdbKey(current)
        status = when {
            current.isBlank() -> null
            library.checkTmdbKey(current) -> "Key works: New & Coming Soon shows streaming and Blu-ray dates."
            else -> "TMDB didn't accept this key. Check it was copied in full."
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        com.logan.shieldmedia.designsystem.ShieldTextField(
            label = "TMDB API key (optional)",
            value = current,
            onValueChange = { key = it },
            placeholder = "From themoviedb.org: Settings, then API",
            password = true,
        )
        Text(
            status ?: "Adds when New & Coming Soon movies come to streaming and Blu-ray.",
            style = MaterialTheme.typography.bodySmall,
            color = if (status?.startsWith("TMDB didn't") == true) ShieldColors.Accent else ShieldColors.OnSurfaceMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * Measures how fast movies come from the Plex server to this PC, and what that means for which
 * files will play smoothly. Movie pages warn about files bigger than the result.
 */
@Composable
private fun SpeedTestRow(library: PlexLibrary, server: ActiveServer) {
    val scope = rememberCoroutineScope()
    val last by library.speedMbps.collectAsState()
    var testing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    ShieldListItem(
        selected = false,
        onClick = {
            if (testing) return@ShieldListItem
            testing = true
            problem = null
            scope.launch {
                runCatching { library.speedTest(server) }.onFailure { problem = it.message ?: "The test didn't finish." }
                testing = false
            }
        },
        headlineContent = {
            Text(
                when {
                    testing -> "Testing connection to ${server.name}…"
                    last != null -> "Connection to ${server.name}: %.0f Mbps".format(last)
                    else -> "Test connection speed to ${server.name}"
                },
            )
        },
        supportingContent = {
            Text(
                when {
                    testing -> "Downloading part of a movie for a few seconds"
                    problem != null -> "Couldn't test: $problem"
                    last != null -> "${speedVerdict(last!!)}. Click to test again."
                    else -> "Shows which movies will play smoothly from your server"
                },
            )
        },
    )
}

/** Typical bitrates: 1080p 8-20 Mbps, 4K streaming copies 25-40, 4K remuxes 60-80+. */
private fun speedVerdict(mbps: Double): String = when {
    mbps >= 100 -> "Plays everything, including 4K remuxes"
    mbps >= 60 -> "Plays almost everything; the biggest 4K remuxes (80+ Mbps) may buffer"
    mbps >= 25 -> "Fine for 1080p and most 4K; 4K remuxes (60-80 Mbps) may buffer"
    mbps >= 10 -> "Fine for 1080p; 4K files may buffer"
    else -> "HD files may buffer at this speed"
}

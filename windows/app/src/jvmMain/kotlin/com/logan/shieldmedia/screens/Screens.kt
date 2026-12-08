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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.logan.shieldmedia.plex.PlexState
import com.logan.shieldmedia.settings.LiveBuffer
import com.logan.shieldmedia.settings.AudioLanguage
import com.logan.shieldmedia.settings.UiSize
import com.logan.shieldmedia.settings.PlayerSettings
import com.logan.shieldmedia.settings.SettingsRepository
import kotlinx.coroutines.launch

@Composable
fun PlaceholderScreen(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(title, subtitle)
    }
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
    iptv: IptvRepository? = null,
) {
    val settings by repository.playerSettings.collectAsState(initial = PlayerSettings())
    val plexState by plexSession.state.collectAsState()
    val plexUser by produceState<String?>(null, plexState) {
        value = if (plexState is PlexState.Ready) plexSession.currentProfileName() ?: plexSession.user()?.let { it.title ?: it.username } else null
    }
    val scope = rememberCoroutineScope()

    var hasPin by remember { mutableStateOf(iptv?.hasParentalPin == true) }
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
    Box(Modifier.fillMaxSize()) {
        // While the PIN pad is up, the list underneath can't take focus.
        Column(Modifier.fillMaxSize().focusProperties { onEnter = { if (askPin) cancelFocusChange() } }.focusGroup()) {
            ScreenTitle("Settings")
            LazyColumn(
                Modifier.width(640.dp).fadingEdges(),
                contentPadding = PaddingValues(start = Spacing.ScreenH, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item { SectionLabel("Plex") }
                when (val s = plexState) {
                    is PlexState.Ready -> {
                        item {
                            ShieldListItem(
                                selected = false,
                                onClick = { scope.launch { plexSession.discoverServers() } },
                                headlineContent = { Text("Server: ${s.server.name}") },
                                supportingContent = { Text(listOfNotNull(plexUser, "Select to switch servers").joinToString("  ·  ")) },
                            )
                        }
                        item { SpeedTestRow(plexLibrary, s.server) }
                        item { TmdbKeyRow(plexSession, plexLibrary) }
                        item {
                            ShieldListItem(
                                selected = false,
                                onClick = onPlexProfiles,
                                headlineContent = { Text("Switch profile") },
                                supportingContent = { Text(plexUser?.let { "Watching as $it" } ?: "Plex Home users") },
                            )
                        }
                        item {
                            ShieldListItem(
                                selected = false,
                                onClick = { scope.launch { plexSession.signOut() } },
                                headlineContent = { Text("Sign out of Plex") },
                            )
                        }
                    }
                    PlexState.SignedOut -> item {
                        ShieldListItem(
                            selected = false,
                            onClick = onPlexSignIn,
                            headlineContent = { Text("Sign in with Plex") },
                            supportingContent = { Text("Link this PC to your Plex account") },
                        )
                    }
                    else -> item {
                        ShieldListItem(
                            selected = false,
                            onClick = { scope.launch { plexSession.discoverServers() } },
                            headlineContent = { Text("Reconnect to Plex") },
                        )
                    }
                }

                item { SectionLabel("Live TV") }
                item {
                    ShieldListItem(
                        selected = false,
                        onClick = onOpenIptvSources,
                        headlineContent = { Text("Live TV sources") },
                        supportingContent = { Text("Xtream Codes accounts and M3U playlists") },
                    )
                }
                item {
                    // Cycles Fast -> Balanced -> Stable.
                    ShieldListItem(
                        selected = false,
                        onClick = {
                            val next = LiveBuffer.entries[(settings.liveBuffer.ordinal + 1) % LiveBuffer.entries.size]
                            scope.launch { repository.setLiveBuffer(next) }
                        },
                        headlineContent = { Text("Live TV buffer: ${settings.liveBuffer.label}") },
                        supportingContent = { Text(settings.liveBuffer.detail) },
                    )
                }

                if (iptv != null) {
                    item {
                        var upIsNext by remember { mutableStateOf(iptv.upIsNextChannel) }
                        SettingRow("Up arrow goes to the next channel", upIsNext) {
                            iptv.upIsNextChannel = it
                            upIsNext = it
                        }
                    }
                    item {
                        ShieldListItem(
                            selected = false,
                            // Turning the lock off needs the PIN, or it wouldn't be much of a lock.
                            onClick = { if (hasPin) askPin = true },
                            modifier = Modifier.focusRequester(parentalRow),
                            headlineContent = { Text(if (hasPin) "Remove parental PIN" else "Parental lock") },
                            supportingContent = {
                                Text(
                                    if (hasPin) "Turns the lock off and unlocks every group." else
                                        "In the guide, open Channel groups and right-click a group to lock it.",
                                )
                            },
                        )
                    }
                }

                item { SectionLabel("Display") }
                item {
                    // Cycles Standard -> Compact -> Large.
                    ShieldListItem(
                        selected = false,
                        onClick = {
                            val order = listOf(UiSize.Standard, UiSize.Compact, UiSize.Large)
                            val next = order[(order.indexOf(settings.uiSize) + 1) % order.size]
                            scope.launch { repository.setUiSize(next) }
                        },
                        headlineContent = { Text("Interface size: ${settings.uiSize.label}") },
                        supportingContent = { Text("Makes text, posters and menus smaller or larger") },
                    )
                }

                item {
                    SettingRow("Home shows major titles only (big releases; Movies still lists everything)", settings.homeMajorTitles) {
                        scope.launch { repository.setHomeMajorTitles(it) }
                    }
                }

                item { SectionLabel("Playback") }
                item {
                    ShieldListItem(
                        selected = false,
                        onClick = {},
                        headlineContent = { Text("Plex quality: Original") },
                        supportingContent = { Text("Always direct play the original file. Transcoding is only a last resort.") },
                    )
                }
                item {
                    SettingRow("Audio passthrough (sends Dolby/DTS to an AV receiver)", settings.audioPassthrough) {
                        scope.launch { repository.setAudioPassthrough(it) }
                    }
                }
                item {
                    // Cycles through the languages.
                    ShieldListItem(
                        selected = false,
                        onClick = {
                            val all = AudioLanguage.entries
                            scope.launch { repository.setAudioLanguage(all[(all.indexOf(settings.audioLanguage) + 1) % all.size]) }
                        },
                        headlineContent = { Text("Preferred audio language: ${settings.audioLanguage.label}") },
                        supportingContent = { Text("Movies and shows start in this language when they have it (Plex conversions too)") },
                    )
                }
                item {
                    SettingRow("NVIDIA RTX upscaling (sharpens videos smaller than your screen)", settings.rtxUpscaling) {
                        scope.launch { repository.setRtxUpscaling(it) }
                    }
                }
                item {
                    SettingRow("Hide commercials on live TV (beta: learns them as they repeat)", settings.hideCommercials) {
                        scope.launch { repository.setHideCommercials(it) }
                    }
                }
                item {
                    SettingRow("Show playback stats overlay", settings.showStatsOverlay) {
                        scope.launch { repository.setShowStatsOverlay(it) }
                    }
                }

                item { SectionLabel("About") }
                item {
                    ShieldListItem(
                        selected = false,
                        onClick = {},
                        headlineContent = { Text("Plex Reforged for Windows ${com.logan.shieldmedia.platform.APP_VERSION}") },
                        supportingContent = { Text("Shortcuts while watching: Space play/pause, ← → skip, ↑ ↓ volume, F full screen, M mute, S skip intro, Esc back") },
                    )
                }

                item { SectionLabel("Developer") }
                item {
                    ShieldListItem(
                        selected = false,
                        onClick = onOpenPlayerTest,
                        headlineContent = { Text("Player test streams") },
                        supportingContent = { Text("Try codecs, subtitles and streaming formats") },
                    )
                }
            }
        }
        if (askPin && iptv != null) {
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
@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = ShieldColors.OnSurfaceFaint,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ShieldListItem(
        selected = false,
        onClick = { onChange(!checked) },
        headlineContent = { Text(label) },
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

/**
 * Measures how fast movies come from the Plex server to this PC, and what that means for which
 * files will play smoothly. Movie pages warn about files bigger than the result.
 */
@Composable
private fun TmdbKeyRow(session: PlexSession, library: PlexLibrary) {
    var key by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { key = session.tmdbKey().orEmpty() }
    val current = key ?: return
    // Saved and checked shortly after typing stops.
    LaunchedEffect(current) {
        kotlinx.coroutines.delay(700)
        session.setTmdbKey(current)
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

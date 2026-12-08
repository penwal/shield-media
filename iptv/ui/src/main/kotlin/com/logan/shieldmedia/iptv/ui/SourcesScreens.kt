package com.logan.shieldmedia.iptv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.logan.shieldmedia.designsystem.ShieldChip
import com.logan.shieldmedia.designsystem.ShieldListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.ScreenTitle
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.designsystem.TvTextField
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Playlist
import com.logan.shieldmedia.iptv.PlaylistType
import com.logan.shieldmedia.iptv.SyncState
import com.logan.shieldmedia.phone.PhoneTyping
import com.logan.shieldmedia.phone.QrMatrix
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun IptvSourcesScreen(repo: IptvRepository, onAdd: () -> Unit) {
    val playlists by repo.playlists.collectAsStateWithLifecycle()
    val active by repo.activePlaylistId.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Live TV sources", syncLine(sync) ?: "Xtream Codes accounts and M3U playlists")
        LazyColumn(
            Modifier.width(720.dp),
            contentPadding = PaddingValues(start = Spacing.ScreenH, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                ShieldListItem(
                    selected = false,
                    onClick = onAdd,
                    headlineContent = { Text("Add a source") },
                    supportingContent = { Text("Xtream Codes login or M3U playlist URL") },
                    modifier = Modifier.focusRequester(first),
                )
            }
            items(playlists, key = { it.id }) { p ->
                ShieldListItem(
                    selected = p.id == active,
                    onClick = { repo.setActive(p.id) },
                    onLongClick = { scope.launch { repo.sync(p.id, force = true) } },
                    headlineContent = { Text(p.name) },
                    supportingContent = {
                        Text(
                            listOfNotNull(
                                if (p.type == PlaylistType.XTREAM) "Xtream Codes" else "M3U",
                                "${p.channelCount} channels",
                                p.lastSync.takeIf { it > 0 }?.let { "updated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}" },
                            ).joinToString("  ·  "),
                        )
                    },
                    trailingContent = if (p.id == active) {
                        { ShieldIcon(ShieldIcons.Check, contentDescription = "In use", size = 20.dp) }
                    } else {
                        null
                    },
                )
            }
            if (playlists.isNotEmpty()) {
                item {
                    Text(
                        "Select a source to use it for Live TV. Long-press to refresh it now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ShieldColors.OnSurfaceFaint,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp),
                    )
                }
                item {
                    Row(Modifier.padding(start = 8.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        playlists.firstOrNull { it.id == active }?.let { current ->
                            SecondaryButton("Refresh now", onClick = { scope.launch { repo.sync(current.id, force = true) } })
                            SecondaryButton("Remove \"${current.name}\"", onClick = { scope.launch { repo.deletePlaylist(current.id) } })
                        }
                    }
                }
            }
        }
    }
}

private fun syncLine(sync: SyncState): String? = when (sync) {
    SyncState.Idle -> null
    is SyncState.Running -> "${sync.playlist}: ${sync.step}…"
    is SyncState.Failed -> "${sync.playlist}: ${sync.message}"
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AddIptvSourceScreen(repo: IptvRepository, onDone: () -> Unit) {
    var type by remember { mutableStateOf(PlaylistType.XTREAM) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var epgUrl by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var fromPhone by remember { mutableStateOf(false) }
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val addFocus = remember { FocusRequester() }
    val phone = remember { PhoneTyping.start() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }

    fun save() {
        val cleanUrl = url.trim().let { if (it.startsWith("http")) it else "http://$it" }
        val playlist = Playlist(
            name = name.trim().ifEmpty { if (type == PlaylistType.XTREAM) "Xtream" else "Playlist" },
            type = type,
            url = cleanUrl,
            username = username.trim().takeIf { type == PlaylistType.XTREAM },
            password = password.takeIf { type == PlaylistType.XTREAM },
            epgUrl = epgUrl.trim().ifEmpty { null },
        )
        busy = true
        error = null
        scope.launch {
            repo.addPlaylist(playlist)
                .onSuccess { onDone() }
                .onFailure { error = it.message ?: "Couldn't add this source." }
            busy = false
        }
    }

    // Details typed on a phone (the QR code) fill the form in and connect straight away.
    LaunchedEffect(phone) {
        phone.messages().collect { f ->
            if (f["kind"] != "iptv-source") return@collect
            type = if (f["type"] == "m3u") PlaylistType.M3U else PlaylistType.XTREAM
            name = f["name"].orEmpty()
            url = f["url"].orEmpty()
            username = f["username"].orEmpty()
            password = f["password"].orEmpty()
            epgUrl = f["epg"].orEmpty()
            fromPhone = true
            if (!busy && url.isNotBlank()) save()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 64.dp),
    ) {
        item { ScreenTitle("Add a source", "Your provider's details are stored only on this device.") }
        item {
            Row(Modifier.padding(horizontal = Spacing.ScreenH, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShieldChip(
                    selected = type == PlaylistType.XTREAM,
                    onClick = { type = PlaylistType.XTREAM },
                    modifier = Modifier.focusRequester(first),
                ) { Text("Xtream Codes") }
                ShieldChip(selected = type == PlaylistType.M3U, onClick = { type = PlaylistType.M3U }) { Text("M3U playlist") }
            }
        }
        item {
            Row(Modifier.padding(horizontal = Spacing.ScreenH, vertical = 12.dp)) {
                Column(
                    Modifier.width(500.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    TvTextField("Name", name, { name = it }, placeholder = "e.g. My provider")
                    if (type == PlaylistType.XTREAM) {
                        TvTextField("Server", url, { url = it }, placeholder = "http://example.com:8080", keyboardType = KeyboardType.Uri)
                        TvTextField("Username", username, { username = it })
                        TvTextField("Password", password, { password = it }, password = true)
                    } else {
                        TvTextField("Playlist URL", url, { url = it }, placeholder = "http://…/playlist.m3u", keyboardType = KeyboardType.Uri)
                    }
                    TvTextField(
                        "TV guide URL (optional)",
                        epgUrl,
                        { epgUrl = it },
                        placeholder = "Uses the source's own guide when left empty",
                        keyboardType = KeyboardType.Uri,
                    )
                    val status = error ?: (sync as? SyncState.Running)?.step?.takeIf { busy }
                    if (status != null) {
                        Text(
                            status,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (error != null) ShieldColors.Accent else ShieldColors.OnSurfaceMuted,
                        )
                    }
                    // Moving down out of the form lands on the main action, never on Cancel.
                    Row(
                        Modifier.focusProperties { onEnter = { addFocus.requestFocus() } }.focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PrimaryButton(
                            text = if (busy) "Connecting…" else "Add source",
                            onClick = { if (!busy && url.isNotBlank()) save() },
                            modifier = Modifier.focusRequester(addFocus),
                        )
                        SecondaryButton("Cancel", onClick = onDone)
                    }
                }
                Spacer(Modifier.width(40.dp))
                PhonePanel(phone, received = fromPhone)
            }
        }
    }
}

/** The QR code for typing the details on a phone instead. */
@Composable
private fun PhonePanel(phone: PhoneTyping, received: Boolean) {
    Column(
        Modifier
            .width(240.dp)
            .background(ShieldColors.Surface, RoundedCornerShape(16.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Easier on your phone", style = MaterialTheme.typography.titleMedium, color = ShieldColors.OnSurface)
        QrCode(phone.qr, Modifier.size(184.dp))
        Text(
            if (received) "Got your details from your phone." else "Scan with your phone's camera, fill in the form there and tap Send. Works on Wi-Fi or mobile data.",
            style = MaterialTheme.typography.bodySmall,
            color = if (received) ShieldColors.Accent else ShieldColors.OnSurfaceMuted,
            textAlign = TextAlign.Center,
        )
    }
}

/** Black on white with a margin, as phone cameras expect. */
@Composable
internal fun QrCode(qr: QrMatrix, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(14.dp)) {
        val cell = size.minDimension / qr.size
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                // A hair bigger than the cell, so no seams show between modules.
                if (qr[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}

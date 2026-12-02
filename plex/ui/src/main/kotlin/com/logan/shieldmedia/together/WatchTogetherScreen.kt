package com.logan.shieldmedia.together

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.ScreenTitle
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.Spacing

/**
 * Watch together: host a room, or join a Plex friend who is hosting. Once in a room it lists who's
 * there and what's on; the host picks something from the libraries and it opens for everyone.
 */
@Composable
fun WatchTogetherScreen(together: WatchTogether, onOpen: (ratingKey: String) -> Unit) {
    val status by together.status.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(
            "Watch together",
            "Watch the same thing at the same time as your Plex friends. Anyone can pause, skip or rewind, " +
                "and each person picks their own quality.",
        )
        Column(
            Modifier.padding(horizontal = Spacing.ScreenH).padding(bottom = Spacing.ScreenV).widthIn(max = 860.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            when (val s = status) {
                TogetherStatus.Off -> Lobby(together, message = null)
                is TogetherStatus.Ended -> Lobby(together, message = s.message)
                is TogetherStatus.Connecting -> Connecting(s, onCancel = together::leave)
                is TogetherStatus.InRoom -> RoomView(s, together, onOpen)
            }
        }
    }
}

/** Puts the D-pad on [requester] once the screen is laid out. */
@Composable
private fun FocusOnShow(requester: FocusRequester, key: Any?) {
    LaunchedEffect(key) {
        withFrameNanos { }
        runCatching { requester.requestFocus() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lobby(together: WatchTogether, message: String?) {
    val friends by produceState<List<TogetherFriend>?>(null) { value = runCatching { together.friends() }.getOrDefault(emptyList()) }
    val hostFocus = remember { FocusRequester() }
    FocusOnShow(hostFocus, message)
    message?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = ShieldColors.Accent) }
    Section("Host a room") {
        Text(
            "Your Plex friends with Plex Reforged can join you. Then pick something from your libraries and it opens for everyone.",
            style = MaterialTheme.typography.bodyLarge,
            color = ShieldColors.OnSurfaceMuted,
        )
        PrimaryButton(
            "Host a room",
            onClick = together::host,
            icon = Icons.Filled.PlayArrow,
            modifier = Modifier.padding(top = 4.dp).focusRequester(hostFocus),
        )
    }
    Section("Join a friend") {
        val list = friends
        when {
            list == null -> Text("Loading your Plex friends…", style = MaterialTheme.typography.bodyLarge, color = ShieldColors.OnSurfaceMuted)
            list.isEmpty() -> Text(
                "No Plex friends found. People you share a Plex server with show up here.",
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
            )
            else -> {
                Text("Pick the friend who's hosting.", style = MaterialTheme.typography.bodyLarge, color = ShieldColors.OnSurfaceMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    list.forEach { friend -> FriendTile(friend) { together.join(friend) } }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FriendTile(friend: TogetherFriend, onClick: () -> Unit) {
    Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Card(
            onClick = onClick,
            modifier = Modifier.size(84.dp),
            shape = CardDefaults.shape(CircleShape),
            scale = CardDefaults.scale(focusedScale = 1.1f),
            border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, ShieldColors.FocusOutline), shape = CircleShape)),
            colors = CardDefaults.colors(containerColor = ShieldColors.SurfaceBright),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(friend.name.take(1).uppercase(), style = MaterialTheme.typography.headlineMedium, color = ShieldColors.OnSurfaceMuted)
                if (!friend.thumb.isNullOrBlank()) {
                    AsyncImage(friend.thumb, contentDescription = friend.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
        }
        Text(
            friend.name,
            style = MaterialTheme.typography.titleSmall,
            color = ShieldColors.OnSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun Connecting(s: TogetherStatus.Connecting, onCancel: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    FocusOnShow(cancelFocus, s)
    Text(
        s.joining?.let { "Joining $it's room…" } ?: "Opening your room…",
        style = MaterialTheme.typography.titleLarge,
        color = ShieldColors.OnSurface,
    )
    SecondaryButton("Cancel", onClick = onCancel, modifier = Modifier.focusRequester(cancelFocus))
}

@Composable
private fun RoomView(s: TogetherStatus.InRoom, together: WatchTogether, onOpen: (String) -> Unit) {
    val mainFocus = remember { FocusRequester() }
    FocusOnShow(mainFocus, Triple(s.hosting, s.ratingKey, s.mismatchSeconds))
    Section(if (s.hosting) "Your room" else "${s.hostName}'s room") {
        if (s.reconnecting) {
            Text("Reconnecting…", style = MaterialTheme.typography.titleMedium, color = ShieldColors.Accent)
        }
        val now = s.nowWatching
        when {
            now == null && s.hosting -> Text(
                "Pick something from your libraries and press Play. It opens for everyone here.",
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
            )
            now == null -> Text(
                "Waiting for ${s.hostName} to pick something. It opens here by itself.",
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurfaceMuted,
            )
            else -> {
                Text("Now watching", style = MaterialTheme.typography.labelLarge, color = ShieldColors.OnSurfaceFaint)
                Text(now, style = MaterialTheme.typography.headlineSmall, color = ShieldColors.OnSurface)
            }
        }
        s.problem?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = ShieldColors.Accent) }
        val delta = s.mismatchSeconds
        if (delta != null) {
            val diff = if (delta > 0) "${delta}s longer" else "${-delta}s shorter"
            Text(
                "Your copy is $diff than ${s.hostName}'s, so it may drift a little. Play it anyway?",
                style = MaterialTheme.typography.bodyLarge,
                color = ShieldColors.OnSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Play anyway", onClick = { together.acceptMismatch() }, modifier = Modifier.focusRequester(mainFocus))
                SecondaryButton("Skip this one", onClick = { together.declineMismatch() })
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val key = s.ratingKey
            val canWatch = now != null && key != null && delta == null
            if (canWatch) {
                PrimaryButton(
                    if (s.hosting) "Back to it" else "Watch",
                    onClick = { onOpen(key!!) },
                    icon = Icons.Filled.PlayArrow,
                    modifier = Modifier.focusRequester(mainFocus),
                )
            }
            SecondaryButton(
                if (s.hosting) "End the room" else "Leave the room",
                onClick = together::leave,
                icon = Icons.AutoMirrored.Filled.Logout,
                modifier = if (!canWatch && delta == null) Modifier.focusRequester(mainFocus) else Modifier,
            )
        }
    }
    Section("In the room") {
        s.people.forEach { p ->
            Row(
                Modifier.fillMaxWidth().background(ShieldColors.Surface, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(36.dp).background(ShieldColors.SurfaceBright, CircleShape), contentAlignment = Alignment.Center) {
                    Text(p.name.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = ShieldColors.OnSurfaceMuted)
                }
                Text(
                    p.name + if (p.isMe) " (you)" else "",
                    style = MaterialTheme.typography.titleMedium,
                    color = ShieldColors.OnSurface,
                    modifier = Modifier.weight(1f),
                )
                if (p.isHost) Text("HOST", style = MaterialTheme.typography.labelMedium, color = ShieldColors.Accent)
                Text(p.activity, style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceMuted)
            }
        }
        if (s.people.size < 2 && s.hosting) {
            Text(
                "Tell your friends to open Watch together in Plex Reforged and pick you.",
                style = MaterialTheme.typography.bodyMedium,
                color = ShieldColors.OnSurfaceFaint,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(ShieldColors.SurfaceHigh.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = ShieldColors.OnSurface)
        content()
    }
}

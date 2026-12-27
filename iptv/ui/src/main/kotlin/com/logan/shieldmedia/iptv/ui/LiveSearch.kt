package com.logan.shieldmedia.iptv.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.SearchField
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.channelLogo
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.ShieldListItem
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.Program
import java.text.DateFormat as JavaDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/**
 * Search over the whole source: channel names and numbers, and every programme in the guide
 * (titles first, then descriptions). A channel plays; a programme plays if it's on now, plays
 * from the start if it has ended and has catch-up, or sets a reminder if it's still to come.
 * Hold OK on a programme to watch its channel live instead.
 */
@Composable
internal fun LiveSearch(
    vm: GuideViewModel,
    now: Long,
    onPlay: LivePlayHandler,
    onPlayArchive: ArchivePlayHandler,
) {
    val results = vm.searchResults
    val reminders by vm.reminders.collectAsState()
    val context = LocalContext.current
    val timeFormat = remember { DateFormat.getTimeFormat(context) }

    Column(Modifier.fillMaxSize().background(ShieldColors.Background)) {
        SearchField(vm.searchQuery, vm::search, placeholder = "Search channels and the TV guide", autoFocus = true)
        when {
            results == null -> MessageState("Search Live TV", "Find a channel by name or number, or a show anywhere in the TV guide.")
            results.channels.isEmpty() && results.programs.isEmpty() ->
                MessageState("No results", "No channel or show in the guide matches “${vm.searchQuery.trim()}”.")
            else -> LazyColumn(
                contentPadding = PaddingValues(start = Spacing.ScreenH, end = Spacing.ScreenH, bottom = 80.dp),
                modifier = Modifier.widthIn(max = 1100.dp),
            ) {
                if (results.channels.isNotEmpty()) {
                    item { SectionLabel("Channels") }
                    items(results.channels, key = { (ch, _) -> "c${ch.id}" }) { (channel, onNow) ->
                        ShieldListItem(
                            selected = false,
                            onClick = { onPlay(channel, ChannelFilter.All) },
                            leadingContent = { ChannelLogo(channel) },
                            headlineContent = { Text("${channel.number}   ${channel.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(onNow?.let { "Now: ${it.title}" } ?: channel.group, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = if (channel.favorite) {
                                { ShieldIcon(ShieldIcons.Heart, contentDescription = "Favorite", size = 14.dp, tint = ShieldColors.Accent) }
                            } else null,
                        )
                    }
                }
                if (results.programs.isNotEmpty()) {
                    item { SectionLabel("In the TV guide") }
                    items(results.programs, key = { (ch, p) -> "p${ch.id}-${p.start}" }) { (channel, program) ->
                        val archive = if (program.stop <= now) vm.catchupUrl(channel, program) else null
                        val reminder = reminders.any { it.channelId == channel.id && it.start == program.start }
                        ShieldListItem(
                            selected = reminder,
                            onClick = {
                                when {
                                    program.start > now -> vm.toggleReminder(channel, program)
                                    archive != null -> onPlayArchive(archive, "${channel.name}  ·  ${program.title}")
                                    else -> onPlay(channel, ChannelFilter.All)
                                }
                            },
                            onLongClick = { onPlay(channel, ChannelFilter.All) },
                            leadingContent = { ChannelLogo(channel) },
                            headlineContent = { Text(program.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text("${channel.name}  ·  ${whenLabel(program, now, timeFormat)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = {
                                when {
                                    program.isAiring(now) -> LiveBadge()
                                    archive != null -> Text("Watch from the start")
                                    reminder -> Text("Reminder set")
                                    else -> Text("Remind me")
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelLogo(channel: Channel) {
    Box(Modifier.size(width = 52.dp, height = 34.dp), contentAlignment = Alignment.Center) {
        AsyncImage(model = channelLogo(channel.logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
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
private fun LiveBadge() {
    Text(
        "LIVE",
        style = MaterialTheme.typography.labelSmall,
        color = ShieldColors.OnAccent,
        modifier = Modifier.background(ShieldColors.Accent, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** "On now, until 11:00 PM", "Today 9:30 PM – 11:00 PM", "Tomorrow …", "Friday …". */
private fun whenLabel(program: Program, now: Long, time: JavaDateFormat): String {
    fun clock(ms: Long) = time.format(Date(ms))
    if (program.isAiring(now)) return "On now, until ${clock(program.stop)}"
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(program.start).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val dayLabel = when (day) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
    return "$dayLabel ${clock(program.start)} – ${clock(program.stop)}"
}

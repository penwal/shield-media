package com.logan.shieldmedia.downloads

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.ScreenTitle
import com.logan.shieldmedia.designsystem.ShieldChip
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldListItem
import com.logan.shieldmedia.designsystem.Spacing

/**
 * Everything saved for offline viewing. Works with no server: a finished download plays
 * straight from the PC. Click a row to play it (or pause/resume it while it downloads).
 */
@Composable
fun DownloadsScreen(manager: DownloadManager, onPlay: (Download) -> Unit) {
    val downloads by manager.downloads.collectAsState()
    // Delete asks once: the first click turns the chip into "Delete?".
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val used = downloads.sumOf { it.downloadedBytes }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Downloads", "Saved in ${manager.folder.path}" + if (used > 0) "  ·  ${formatBytes(used)}" else "")
        if (downloads.isEmpty()) {
            MessageState(
                "No downloads yet",
                "Open a movie or episode and choose Download (or Download season on a show) to watch it without internet.",
            )
            return@Column
        }
        // Movies and shows A to Z, episodes in order.
        val sorted = downloads.sortedWith(compareBy<Download>({ (it.showTitle ?: it.title).lowercase() }, { it.season ?: 0 }, { it.episode ?: 0 }))
        LazyColumn(
            contentPadding = PaddingValues(start = Spacing.ScreenH, end = Spacing.ScreenH, top = 12.dp, bottom = 80.dp),
            modifier = Modifier.widthIn(max = 1100.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(sorted, key = { it.id }) { d ->
                ShieldListItem(
                    selected = false,
                    onClick = {
                        when (d.state) {
                            DownloadState.Done -> onPlay(d)
                            DownloadState.Queued, DownloadState.Downloading -> manager.pause(d.id)
                            DownloadState.Paused, DownloadState.Failed -> manager.resume(d.id)
                        }
                    },
                    leadingContent = {
                        Box(
                            Modifier.size(width = 56.dp, height = 84.dp).clip(RoundedCornerShape(6.dp)).background(ShieldColors.SurfaceHigh),
                        ) {
                            AsyncImage(manager.poster(d), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    },
                    headlineContent = { Text(d.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(status(d), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (d.state != DownloadState.Done && d.totalBytes > 0) {
                                LinearProgressIndicator(
                                    progress = { d.progress },
                                    color = if (d.state == DownloadState.Failed) ShieldColors.OnSurfaceFaint else ShieldColors.Accent,
                                    trackColor = ShieldColors.SurfaceHigh,
                                    modifier = Modifier.fillMaxWidth(0.6f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                                )
                            }
                        }
                    },
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            when (d.state) {
                                DownloadState.Done -> ShieldChip(selected = false, onClick = { onPlay(d) }) {
                                    Text(if (d.positionMs > 0) "Resume" else "Play")
                                }
                                DownloadState.Queued, DownloadState.Downloading -> ShieldChip(selected = false, onClick = { manager.pause(d.id) }) { Text("Pause") }
                                DownloadState.Paused -> ShieldChip(selected = false, onClick = { manager.resume(d.id) }) { Text("Resume") }
                                DownloadState.Failed -> ShieldChip(selected = false, onClick = { manager.resume(d.id) }) { Text("Retry") }
                            }
                            val confirming = confirmDelete == d.id
                            ShieldChip(selected = confirming, onClick = {
                                if (confirming) {
                                    confirmDelete = null
                                    manager.remove(d.id)
                                } else {
                                    confirmDelete = d.id
                                }
                            }) { Text(if (confirming) "Delete?" else "Delete") }
                        }
                    },
                )
            }
        }
    }
}

private fun status(d: Download): String {
    val size = d.totalBytes.takeIf { it > 0 }?.let(::formatBytes)
    return when (d.state) {
        DownloadState.Done -> listOfNotNull(
            size,
            d.durationMs.takeIf { it > 0 }?.let { "${it / 60_000} min" },
            d.positionMs.takeIf { it > 0 && d.durationMs > 0 }?.let { "${it * 100 / d.durationMs}% watched" },
        ).joinToString("  ·  ")
        DownloadState.Downloading -> "Downloading  ·  ${(d.progress * 100).toInt()}%" + (size?.let { "  ·  ${formatBytes(d.downloadedBytes)} of $it" } ?: "")
        DownloadState.Queued -> if (d.downloadedBytes > 0) "Waiting to continue  ·  ${(d.progress * 100).toInt()}%" else "Waiting  ·  starts when the server is connected"
        DownloadState.Paused -> "Paused  ·  ${(d.progress * 100).toInt()}%" + (size?.let { "  ·  $it" } ?: "")
        DownloadState.Failed -> "Didn't finish: ${d.error ?: "unknown error"}"
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1e6)
    else -> "%.0f KB".format(bytes / 1e3)
}

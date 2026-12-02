package com.logan.shieldmedia.update

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.SecondaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface Phase {
    data object Offer : Phase
    data class Downloading(val progress: Float) : Phase
    data object Installing : Phase
    data object Failed : Phase
}

/**
 * Offers a newer version from GitHub: Update now downloads the installer (with progress), then
 * the app closes, installs it and reopens on the new version. Later (or Esc) closes it until the
 * next start.
 */
@Composable
fun UpdatePrompt(updater: AppUpdater, release: AppRelease, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<Phase>(Phase.Offer) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun start() {
        phase = Phase.Downloading(0f)
        job = scope.launch {
            try {
                val file = updater.download(release) { p -> phase = Phase.Downloading(p) }
                phase = Phase.Installing
                updater.installAndRestart(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phase = Phase.Failed
            }
        }
    }

    fun dismiss() {
        if (phase == Phase.Installing) return
        job?.cancel()
        onDismiss()
    }

    BackHandler { dismiss() }

    // A dim veil over the app; clicks on it don't reach what's underneath.
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(560.dp)
                .background(ShieldColors.SurfaceHigh, RoundedCornerShape(20.dp))
                .padding(horizontal = 36.dp, vertical = 32.dp),
        ) {
            Text("UPDATE AVAILABLE", style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.18.em), color = ShieldColors.Accent)
            Spacer(Modifier.height(10.dp))
            Text(
                "Plex Reforged ${release.version}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = ShieldColors.OnSurface,
            )
            Spacer(Modifier.height(4.dp))
            val size = if (release.size > 0) " · %.0f MB".format(release.size / 1_048_576.0) else ""
            Text("You have version ${updater.installedVersion}$size", style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceMuted)
            if (release.whatsNew.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    release.whatsNew.forEach { line ->
                        Row {
                            Text("•  ", style = MaterialTheme.typography.bodyMedium, color = ShieldColors.Accent)
                            Text(line, style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurface.copy(alpha = 0.88f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))

            when (val p = phase) {
                Phase.Offer -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Update now", onClick = ::start)
                    SecondaryButton("Later", onClick = ::dismiss)
                }
                is Phase.Downloading -> {
                    ProgressRail(p.progress)
                    Spacer(Modifier.height(10.dp))
                    Text("Downloading… ${(p.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceMuted)
                    Spacer(Modifier.height(18.dp))
                    SecondaryButton("Cancel", onClick = ::dismiss)
                }
                Phase.Installing -> Text(
                    "Installing… Plex Reforged will close and reopen on the new version in a few seconds.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ShieldColors.OnSurfaceMuted,
                )
                Phase.Failed -> {
                    Text(
                        "Couldn't download the update. Check your internet connection and try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ShieldColors.OnSurfaceMuted,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PrimaryButton("Try again", onClick = ::start)
                        SecondaryButton("Later", onClick = ::dismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressRail(progress: Float) {
    // A spring keeps its speed when the target moves again, so the bar keeps up with the download.
    val shown by animateFloatAsState(progress, spring(stiffness = Spring.StiffnessMediumLow), label = "progress")
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color.White.copy(alpha = 0.10f)),
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(ShieldColors.Accent))
    }
}

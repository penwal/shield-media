package com.logan.shieldmedia

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.logan.shieldmedia.designsystem.BackDispatcher
import com.logan.shieldmedia.designsystem.LocalBackDispatcher
import com.logan.shieldmedia.designsystem.LocalWindowControls
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldTheme
import com.logan.shieldmedia.designsystem.WindowControls
import com.logan.shieldmedia.navigation.AppNavigation
import com.logan.shieldmedia.platform.AppDirs
import com.logan.shieldmedia.player.mpv.LocalMainWindow
import com.logan.shieldmedia.resources.Res
import com.logan.shieldmedia.resources.app_icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import java.awt.Dimension

fun main() {
    val container = AppContainer()
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    appScope.launch { container.plexSession.start() }

    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttp })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(AppDirs.cache.resolve("images"))
                    .maxSizeBytes(500L * 1024 * 1024)
                    .build()
            }
            .crossfade(180)
            .build()
    }

    application {
        val state = rememberWindowState(width = 1600.dp, height = 940.dp, position = WindowPosition.Aligned(androidx.compose.ui.Alignment.Center))
        val back = remember { BackDispatcher() }
        // Placement before going full screen, so leaving it restores a maximized window as maximized.
        val controls = remember(state) {
            object : WindowControls {
                private var before = WindowPlacement.Floating
                override val isFullscreen get() = state.placement == WindowPlacement.Fullscreen
                override fun setFullscreen(fullscreen: Boolean) {
                    if (fullscreen == isFullscreen) return
                    if (fullscreen) before = state.placement
                    state.placement = if (fullscreen) WindowPlacement.Fullscreen else before
                }
            }
        }
        Window(
            onCloseRequest = ::exitApplication,
            state = state,
            title = "Shield Media",
            icon = painterResource(Res.drawable.app_icon),
            onPreviewKeyEvent = { e ->
                if (e.key == Key.Tab || e.key == Key.DirectionUp || e.key == Key.DirectionDown ||
                    e.key == Key.DirectionLeft || e.key == Key.DirectionRight
                ) {
                    com.logan.shieldmedia.designsystem.InputMode.keyboard = true
                }
                // Esc and Alt+Left go back, like a browser.
                e.type == KeyEventType.KeyDown && (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) &&
                    back.dispatch()
            },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(1024, 640)
                window.background = java.awt.Color(0x0A, 0x0B, 0x0F)
                // Channels and the guide refresh at start (channels every 12 h, guide every 8 h).
                launch(Dispatchers.IO) { container.iptv.syncAllIfStale() }
            }
            val settings by container.settings.playerSettings.collectAsState(initial = null)
            // Wait for the saved interface size (a few ms) so the first frame isn't drawn at the wrong scale.
            val size = settings?.uiSize ?: return@Window
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density * size.scale, density.fontScale),
                LocalMainWindow provides window,
                LocalBackDispatcher provides back,
                LocalWindowControls provides controls,
            ) {
                ShieldTheme {
                    AppNavigation(container)
                }
            }
        }
    }
}

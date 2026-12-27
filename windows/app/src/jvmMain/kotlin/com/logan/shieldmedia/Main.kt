package com.logan.shieldmedia

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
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
import com.logan.shieldmedia.designsystem.CleanLogos
import com.logan.shieldmedia.designsystem.BackDispatcher
import com.logan.shieldmedia.designsystem.LocalBackDispatcher
import com.logan.shieldmedia.designsystem.LocalWindowControls
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldTheme
import com.logan.shieldmedia.designsystem.WindowControls
import com.logan.shieldmedia.navigation.AppNavigation
import com.logan.shieldmedia.platform.AppDirs
import com.logan.shieldmedia.platform.BorderlessFullscreen
import com.logan.shieldmedia.player.mpv.LocalMainWindow
import com.logan.shieldmedia.resources.Res
import com.logan.shieldmedia.resources.app_icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import java.awt.Dimension

fun main() {
    // Anything the app doesn't handle goes into the log file with its stack trace.
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        com.logan.shieldmedia.platform.Log.crash(thread.name, error)
        previousHandler?.uncaughtException(thread, error)
    }
    com.logan.shieldmedia.platform.Log.i("App", "Plex Reforged ${com.logan.shieldmedia.platform.APP_VERSION} on ${System.getProperty("os.name")} ${System.getProperty("os.version")}")
    com.logan.shieldmedia.platform.BackgroundPlayback.start()
    val container = AppContainer()
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    appScope.launch { container.plexSession.start() }
    // Live TV and the TMDB key, from the "App Configurations" library in Plex.
    appScope.launch { container.setup.run() }
    // What commercial hiding (removed after 1.5.18) left behind.
    appScope.launch(Dispatchers.IO) {
        listOf("commercials.bin", "commercials-recent.bin", "commercial-check").forEach { AppDirs.data.resolve(it).deleteRecursively() }
        AppDirs.cache.resolve("live-audio").deleteRecursively()
    }

    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context)
            .components { add(CleanLogos()); add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttp })) }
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
        var borderless by remember { mutableStateOf<BorderlessFullscreen?>(null) }
        // State, so the player's full-screen button follows it.
        var fullscreenOn by remember { mutableStateOf(false) }
        val controls = remember {
            object : WindowControls {
                override val isFullscreen get() = fullscreenOn
                override fun setFullscreen(fullscreen: Boolean) {
                    val b = borderless ?: return
                    if (fullscreen) b.enter() else b.exit()
                    fullscreenOn = b.isOn
                }
            }
        }
        Window(
            onCloseRequest = ::exitApplication,
            state = state,
            title = "Plex Reforged",
            icon = painterResource(Res.drawable.app_icon),
            onPreviewKeyEvent = { e ->
                if (e.key == Key.Tab || e.key == Key.DirectionUp || e.key == Key.DirectionDown ||
                    e.key == Key.DirectionLeft || e.key == Key.DirectionRight
                ) {
                    com.logan.shieldmedia.designsystem.InputMode.keyboard = true
                }
                // Esc and Alt+Left go back, like a browser. With nothing to go back to, Esc still
                // leaves full screen, so the window can always be closed.
                e.type == KeyEventType.KeyDown && (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) &&
                    (back.dispatch() || (e.key == Key.Escape && fullscreenOn).also { if (it) controls.setFullscreen(false) })
            },
        ) {
            LaunchedEffect(Unit) {
                borderless = BorderlessFullscreen(window)
                window.minimumSize = Dimension(1024, 640)
                window.background = java.awt.Color(0x0A, 0x0B, 0x0F)
                // Channels refresh every 12 h and the guide every 6 h: checked at start, then every
                // half hour for as long as the app is open.
                launch(Dispatchers.IO) {
                    while (true) {
                        runCatching { container.iptv.syncAllIfStale() }
                        delay(30 * 60_000L)
                    }
                }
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

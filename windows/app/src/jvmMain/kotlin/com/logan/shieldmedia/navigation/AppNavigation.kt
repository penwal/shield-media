package com.logan.shieldmedia.navigation

import kotlinx.coroutines.flow.first
import androidx.compose.runtime.CompositionLocalProvider
import com.logan.shieldmedia.together.LocalWatchTogether
import com.logan.shieldmedia.together.WatchTogetherScreen
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import com.logan.shieldmedia.downloads.Download
import com.logan.shieldmedia.downloads.DownloadPlayRoute
import com.logan.shieldmedia.downloads.DownloadsScreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.zIndex
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.logan.shieldmedia.iptv.ui.LiveSession
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.read
import com.logan.shieldmedia.AppContainer
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.LocalBackDispatcher
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.DEFAULT_USER_AGENT
import com.logan.shieldmedia.iptv.ui.AddIptvSourceScreen
import com.logan.shieldmedia.iptv.ui.IptvSourcesScreen
import com.logan.shieldmedia.iptv.ui.IptvVodDetailsScreen
import com.logan.shieldmedia.iptv.ui.IptvVodScreen
import com.logan.shieldmedia.iptv.ui.LiveGuideScreen
import com.logan.shieldmedia.iptv.ui.LivePlayHandler
import com.logan.shieldmedia.iptv.ui.ReminderHost
import com.logan.shieldmedia.iptv.ui.VodPlayHandler
import com.logan.shieldmedia.iptv.ui.VodPlayRequest
import com.logan.shieldmedia.plex.PlexState
import com.logan.shieldmedia.plex.ui.FeatureIntroScreen
import com.logan.shieldmedia.plex.ui.PlexDetailsScreen
import com.logan.shieldmedia.plex.ui.PlexEnv
import com.logan.shieldmedia.plex.ui.PlexGate
import com.logan.shieldmedia.plex.ui.PlexForYouScreen
import com.logan.shieldmedia.plex.ui.PlexHomeScreen
import com.logan.shieldmedia.plex.ui.PlexLibraryScreen
import com.logan.shieldmedia.plex.ui.PlexPlayHandler
import com.logan.shieldmedia.plex.ui.PlexProfilesScreen
import com.logan.shieldmedia.plex.ui.PlexSearchScreen
import com.logan.shieldmedia.plex.ui.PlexShowcaseScreen
import com.logan.shieldmedia.plex.ui.PlexSignInScreen
import com.logan.shieldmedia.plex.ui.PlexVaultScreen
import com.logan.shieldmedia.plex.ui.VaultMusicEffect
import com.logan.shieldmedia.plex.ui.isPremiumLibrary
import com.logan.shieldmedia.screens.LiveRoute
import com.logan.shieldmedia.screens.PlayerRoute
import com.logan.shieldmedia.screens.PlayerTestScreen
import com.logan.shieldmedia.screens.PlexPlayRoute
import com.logan.shieldmedia.screens.SettingsScreen
import com.logan.shieldmedia.screens.VodPlayRoute
import com.logan.shieldmedia.screens.WelcomeScreen
import kotlinx.coroutines.delay
import java.net.URLEncoder

private const val MAIN_ROUTE = "main"
private const val PLAYER_ROUTE = "player?uri={uri}&title={title}&start={start}&ua={ua}"
private const val PLEX_SIGN_IN_ROUTE = "plex_sign_in"
private const val PLEX_PROFILES_ROUTE = "plex_profiles"
private const val VAULT_ROUTE = "vault/{key}?title={title}"
private const val VAULT_ITEM_ROUTE = "vault_item/{ratingKey}"
private const val PLEX_PLAY_ROUTE = "plex_play/{ratingKey}?fromStart={fromStart}&theater={theater}"
private const val FEATURE_ROUTE = "feature/{ratingKey}?fromStart={fromStart}"
private const val PLAYER_TEST_ROUTE = "player_test"
private const val PLEX_ITEM_ROUTE = "plex/item/{ratingKey}"
private const val LIBRARY_ROUTE = "library/{key}?title={title}&type={type}"
private const val IPTV_SOURCES_ROUTE = "iptv/sources"
private const val IPTV_ADD_ROUTE = "iptv/add"
private const val VOD_DETAILS_ROUTE = "iptv/vod/details"
private const val VOD_PLAY_ROUTE = "vod_play?kind={kind}&id={id}&ext={ext}&title={title}&series={series}&seriesTitle={seriesTitle}&fromStart={fromStart}"
private const val DOWNLOAD_PLAY_ROUTE = "download_play?id={id}"

typealias PlayHandler = (uri: String, title: String, startMs: Long) -> Unit

/** Route arguments are percent-encoded so titles and URLs survive the trip. */
private fun enc(value: String?): String = URLEncoder.encode(value.orEmpty(), Charsets.UTF_8).replace("+", "%20")

private fun NavBackStackEntry.str(name: String): String? = arguments?.read { if (contains(name)) getStringOrNull(name) else null }
private fun NavBackStackEntry.long(name: String): Long = arguments?.read { if (contains(name)) getLong(name) else 0L } ?: 0L
private fun NavBackStackEntry.bool(name: String): Boolean = arguments?.read { if (contains(name)) getBoolean(name) else false } ?: false

/** Root graph: the app with its sidebar, plus full-screen routes (players, sign-in, the Blu-Ray room). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AppNavigation(container: AppContainer) {
    val rootNav = rememberNavController()
    val back = LocalBackDispatcher.current
    // Welcome screen on a fresh start, over the app as it loads underneath.
    var welcomed by rememberSaveable { mutableStateOf(false) }
    // "Who's watching?" at start-up shows instead; after the pick the welcome screen is back
    // (greeting that profile) until its Home has loaded. welcomeSince: when it was picked.
    var pickingProfile by remember { mutableStateOf(false) }
    var welcomeSince by remember { mutableStateOf<Long?>(null) }
    val inApp = welcomed || pickingProfile
    // Full-screen routes go back to where they came from (screens with their own Back win over this).
    BackHandler(enabled = inApp) { if (rootNav.previousBackStackEntry != null) rootNav.popBackStack() }
    // Keys wait until the welcome screen is gone, so nothing moves behind it.
    Box(
        Modifier
            .fillMaxSize()
            .background(ShieldColors.Background)
            .onPreviewKeyEvent { !inApp }
            // The mouse's back button works everywhere, like in a browser.
            .onPointerEvent(PointerEventType.Press) { e -> if (e.buttons.isBackPressed) back.dispatch() }
            .onPointerEvent(PointerEventType.Move) { com.logan.shieldmedia.designsystem.InputMode.keyboard = false },
    ) {
        ReminderHost(
            repo = container.iptv,
            onWatch = { r ->
                rootNav.popBackStack(MAIN_ROUTE, inclusive = false)
                LiveSession.open(r.playlistId, ChannelFilter.All, r.channelId)
            },
        ) {
            CompositionLocalProvider(LocalWatchTogether provides container.together) {
                RootGraph(
                    container,
                    rootNav,
                    onStartupPick = { pickingProfile = true },
                    onProfilePicked = {
                        if (pickingProfile) {
                            welcomeSince = System.nanoTime()
                            welcomed = false
                            pickingProfile = false
                        }
                    },
                )
            }
        }
        AnimatedVisibility(
            visible = !inApp,
            enter = EnterTransition.None,
            exit = fadeOut(tween(700)),
        ) {
            WelcomeScreen(container, since = welcomeSince, onDone = { welcomed = true })
        }
        // A newer version on GitHub is offered once the welcome screen is gone (installed app only).
        val update by produceState<com.logan.shieldmedia.update.AppRelease?>(null) { value = container.updater.check() }
        var updateDismissed by rememberSaveable { mutableStateOf(false) }
        val release = update
        if (welcomed && release != null && !updateDismissed) {
            com.logan.shieldmedia.update.UpdatePrompt(container.updater, release, onDismiss = { updateDismissed = true })
        }
    }
}

@Composable
private fun RootGraph(
    container: AppContainer,
    rootNav: NavHostController,
    onStartupPick: () -> Unit,
    onProfilePicked: () -> Unit,
) {
    // An account with more than one Home profile asks who's watching, every time the app starts.
    androidx.compose.runtime.LaunchedEffect(container.plexSession) {
        container.plexSession.state.first { it is com.logan.shieldmedia.plex.PlexState.Ready || it is com.logan.shieldmedia.plex.PlexState.SignedOut }
        if (container.plexSession.state.value is com.logan.shieldmedia.plex.PlexState.Ready &&
            runCatching { container.plexSession.homeUsers() }.getOrDefault(emptyList()).size > 1
        ) {
            // The welcome screen steps aside for "Who's watching?", and comes back once one is picked.
            onStartupPick()
            rootNav.navigate(PLEX_PROFILES_ROUTE)
        }
    }
    // Watching together as a guest: what the host picks opens here by itself. (A Plex player that's
    // already up follows the room on its own.)
    LaunchedEffect(container.together) {
        container.together.guestChoice.collect { key ->
            if (key != null && !container.together.playerOpen) rootNav.navigate("plex_play/$key?fromStart=false")
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { LiveSession.layerOrigin = it.positionInRoot() }) {
        NavHost(
            navController = rootNav,
            startDestination = MAIN_ROUTE,
            enterTransition = { fadeIn(tween(200)) },
            exitTransition = { fadeOut(tween(150)) },
        ) {
            composable(MAIN_ROUTE) {
                MainScaffold(
                    container = container,
                    onPlay = { uri, title, startMs ->
                        rootNav.navigate("player?uri=${enc(uri)}&title=${enc(title)}&start=$startMs")
                    },
                    // Catch-up: the provider sees the same user agent as its live streams.
                    onPlayArchive = { uri, title, userAgent ->
                        rootNav.navigate("player?uri=${enc(uri)}&title=${enc(title)}&ua=${enc(userAgent)}")
                    },
                    onPlexSignIn = { rootNav.navigate(PLEX_SIGN_IN_ROUTE) },
                    onPlexProfiles = { rootNav.navigate(PLEX_PROFILES_ROUTE) },
                    onOpenVault = { target -> rootNav.navigate(target) },
                    onPlayPlex = { ratingKey, fromStart -> rootNav.navigate("plex_play/$ratingKey?fromStart=$fromStart") },
                    onPlayVod = { r ->
                        rootNav.navigate(
                            "vod_play?kind=${r.kind}&id=${enc(r.id)}&ext=${enc(r.extension)}&title=${enc(r.title)}" +
                                "&series=${enc(r.seriesId)}&seriesTitle=${enc(r.seriesTitle)}&fromStart=${r.fromStart}",
                        )
                    },
                    onPlayLive = { channel, filter -> LiveSession.open(channel.playlistId, filter, channel.id) },
                    onPlayDownload = { d -> rootNav.navigate("download_play?id=${enc(d.id)}") },
                )
            }
            composable(DOWNLOAD_PLAY_ROUTE, arguments = listOf(navArgument("id") { type = NavType.StringType; defaultValue = "" })) { entry ->
                DownloadPlayRoute(container, entry.str("id").orEmpty(), onExit = { rootNav.popBackStack() })
            }
            composable(
                VOD_PLAY_ROUTE,
                arguments = listOf("kind", "id", "ext", "title", "series", "seriesTitle").map { name ->
                    navArgument(name) { type = NavType.StringType; defaultValue = "" }
                } + navArgument("fromStart") { type = NavType.BoolType; defaultValue = false },
            ) { entry ->
                VodPlayRoute(
                    container = container,
                    request = VodPlayRequest(
                        kind = entry.str("kind").orEmpty(),
                        id = entry.str("id").orEmpty(),
                        extension = entry.str("ext").orEmpty(),
                        title = entry.str("title").orEmpty(),
                        seriesId = entry.str("series")?.ifEmpty { null },
                        seriesTitle = entry.str("seriesTitle")?.ifEmpty { null },
                        fromStart = entry.bool("fromStart"),
                    ),
                    onExit = { rootNav.popBackStack() },
                )
            }
            composable(
                PLAYER_ROUTE,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                    navArgument("start") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("ua") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { entry ->
                PlayerRoute(
                    uri = entry.str("uri").orEmpty(),
                    title = entry.str("title").orEmpty(),
                    startMs = entry.long("start"),
                    userAgent = entry.str("ua")?.ifEmpty { null },
                    settingsRepository = container.settings,
                    onExit = { rootNav.popBackStack() },
                )
            }
            composable(
                PLEX_PLAY_ROUTE,
                arguments = listOf(
                    navArgument("ratingKey") { type = NavType.StringType },
                    navArgument("fromStart") { type = NavType.BoolType; defaultValue = false },
                    navArgument("theater") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                PlexPlayRoute(
                    container = container,
                    ratingKey = entry.str("ratingKey").orEmpty(),
                    fromStart = entry.bool("fromStart"),
                    onExit = { rootNav.popBackStack() },
                    theater = entry.bool("theater"),
                )
            }
            // Blu-Ray pre-show: narration, then the film in theater mode (it replaces this screen).
            composable(
                FEATURE_ROUTE,
                arguments = listOf(
                    navArgument("ratingKey") { type = NavType.StringType },
                    navArgument("fromStart") { type = NavType.BoolType; defaultValue = false },
                ),
                enterTransition = { fadeIn(tween(700)) },
                exitTransition = { fadeOut(tween(300)) },
            ) { entry ->
                val ratingKey = entry.str("ratingKey").orEmpty()
                val fromStart = entry.bool("fromStart")
                PlexGate(container.plexSession, container.plexLibrary, onSignIn = { rootNav.navigate(PLEX_SIGN_IN_ROUTE) }) { env ->
                    FeatureIntroScreen(
                        env = env,
                        ratingKey = ratingKey,
                        onStart = {
                            rootNav.navigate("plex_play/$ratingKey?fromStart=$fromStart&theater=true") {
                                popUpTo(FEATURE_ROUTE) { inclusive = true }
                            }
                        },
                        onCancel = { rootNav.popBackStack() },
                    )
                }
            }
            // Premium libraries (Blu-Ray) run full window, outside the sidebar, with their own intro.
            composable(
                VAULT_ROUTE,
                arguments = listOf(
                    navArgument("key") { type = NavType.StringType },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                ),
                enterTransition = { fadeIn(tween(400)) },
                exitTransition = { fadeOut(tween(200)) },
            ) { entry ->
                val key = entry.str("key").orEmpty()
                val title = entry.str("title").orEmpty()
                PlexGate(container.plexSession, container.plexLibrary, onSignIn = { rootNav.navigate(PLEX_SIGN_IN_ROUTE) }) { env ->
                    PlexVaultScreen(
                        env = env,
                        sectionKey = key,
                        title = title,
                        onOpen = { rootNav.navigate("vault_item/${it.ratingKey}") },
                        onExit = { rootNav.popBackStack() },
                    )
                }
            }
            composable(VAULT_ITEM_ROUTE, arguments = listOf(navArgument("ratingKey") { type = NavType.StringType })) { entry ->
                val ratingKey = entry.str("ratingKey").orEmpty()
                VaultMusicEffect() // still in the vault: keep the music going
                PlexGate(container.plexSession, container.plexLibrary, onSignIn = { rootNav.navigate(PLEX_SIGN_IN_ROUTE) }) { env ->
                    val playFeature: (String, Boolean) -> Unit = { key, fromStart -> rootNav.navigate("feature/$key?fromStart=$fromStart") }
                    // Films get the Blu-Ray page (the back of the case); anything else, the regular one.
                    com.logan.shieldmedia.plex.ui.BluRayDetailsScreen(
                        env,
                        ratingKey,
                        onPlay = playFeature,
                        fallback = {
                            PlexDetailsScreen(
                                env,
                                ratingKey,
                                container.downloads,
                                onOpen = { rootNav.navigate("vault_item/${it.ratingKey}") },
                                onPlay = playFeature,
                            )
                        },
                    )
                }
            }
            composable(PLEX_PROFILES_ROUTE) {
                PlexProfilesScreen(container.plexSession, onDone = {
                    onProfilePicked()
                    rootNav.popBackStack()
                })
            }
            composable(PLEX_SIGN_IN_ROUTE) {
                PlexSignInScreen(
                    session = container.plexSession,
                    onDone = { rootNav.popBackStack() },
                    onBack = { rootNav.popBackStack() },
                )
            }
        }
        LiveLayer(container, rootNav)
    }
}

@Composable
private fun MainScaffold(
    container: AppContainer,
    onPlay: PlayHandler,
    onPlayArchive: (uri: String, title: String, userAgent: String) -> Unit,
    onPlexSignIn: () -> Unit,
    onPlexProfiles: () -> Unit,
    onOpenVault: (String) -> Unit,
    onPlayPlex: PlexPlayHandler,
    onPlayVod: VodPlayHandler,
    onPlayLive: LivePlayHandler,
    onPlayDownload: (Download) -> Unit,
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    // Library screens share one route pattern; identify them by their section key.
    val currentRoute = backStack?.destination?.route?.let { route ->
        if (route == LIBRARY_ROUTE) "library/${backStack?.str("key")}" else route
    }

    // Sub-screens (details, player test) keep highlighting the section they were opened from.
    var lastSection by rememberSaveable { mutableStateOf(Destination.Home.route) }
    val isTopLevel = currentRoute != null &&
        (Destination.entries.any { it.route == currentRoute } || currentRoute.startsWith("library/"))
    LaunchedEffect(currentRoute) { if (isTopLevel) lastSection = currentRoute!! }

    // Movies & Series is only in the menu when the live TV source has some.
    val showVod by container.iptvVod.hasTitles.collectAsState()
    val iptvSources by container.iptv.playlists.collectAsState()
    val iptvActive by container.iptv.activePlaylistId.collectAsState()
    val iptvSource = iptvSources.firstOrNull { it.id == iptvActive }
    LaunchedEffect(iptvSource?.id, iptvSource?.lastSync) { container.iptvVod.checkTitles() }
    val plexState by container.plexSession.state.collectAsState()
    // Current profile's name and avatar for the menu (Home profile if switched, else the account).
    // Like the libraries, the last one found stays put through reconnects and failed requests.
    val profile by produceState<Pair<String, String?>?>(null, plexState) {
        when (plexState) {
            is PlexState.SignedOut -> value = null
            is PlexState.Ready -> {
                val session = container.plexSession
                val account = session.user()
                val name = session.currentProfileName() ?: account?.let { it.title ?: it.username }
                if (name != null) value = name to (session.homeUsers().firstOrNull { it.title == name }?.thumb ?: account?.thumb)
            }
            else -> Unit
        }
    }
    // Plex libraries for the menu. The last good list is kept while the session reconnects or a
    // request fails, so the menu never collapses to just Home and Live TV; it only clears on sign-out.
    var libraries by remember { mutableStateOf(emptyList<MenuEntry>()) }
    LaunchedEffect(plexState) {
        if (plexState is PlexState.SignedOut) libraries = emptyList()
        val server = (plexState as? PlexState.Ready)?.server ?: return@LaunchedEffect
        var attempt = 0
        while (true) {
            val fetched = runCatching {
                // Order: regular movie libraries, then premium ones (Blu-Ray/4K), then TV.
                container.plexLibrary.sections(server)
                    .filter { it.type == "movie" || it.type == "show" }
                    // Genres and collections load now, so each library's filter bar is ready when it opens.
                    .also { libs -> launch { container.plexLibrary.prefetchFilters(server, libs.map { it.key }) } }
                    .sortedBy { s -> if (s.type == "show") 2 else if (isPremiumLibrary(s.title)) 1 else 0 }
                    .map { s ->
                        MenuEntry(
                            sectionKey = s.key,
                            id = "library/${s.key}",
                            label = s.title,
                            icon = when {
                                s.type == "show" -> ShieldIcons.Shows
                                isPremiumLibrary(s.title) -> ShieldIcons.Disc
                                else -> ShieldIcons.Movies
                            },
                            target = if (s.type == "movie" && isPremiumLibrary(s.title)) {
                                "vault/${s.key}?title=${enc(s.title)}"
                            } else {
                                "library/${s.key}?title=${enc(s.title)}&type=${s.type}"
                            },
                        )
                    }
            }.getOrNull()
            if (fetched != null) {
                libraries = fetched
                break
            }
            delay(2_000L shl attempt.coerceAtMost(4))
            attempt++
        }
    }

    val openItem: (com.logan.shieldmedia.plex.PlexItem) -> Unit = { navController.navigate("plex/item/${it.ratingKey}") }
    val plex: @Composable (@Composable (PlexEnv) -> Unit) -> Unit = { screen ->
        PlexGate(container.plexSession, container.plexLibrary, onSignIn = onPlexSignIn, content = screen)
    }

    // Back: a sub-screen goes back to its section; any other section goes back to Home.
    BackHandler(enabled = !isTopLevel && navController.previousBackStackEntry != null) { navController.popBackStack() }
    BackHandler(enabled = isTopLevel && currentRoute != Destination.Home.route) {
        lastSection = Destination.Home.route
        navController.showSection(Destination.Home.route)
    }

    // Like Plex: the menu is just its icons, and opens over the screen while the mouse is on it.
    Box(Modifier.fillMaxSize().background(ShieldColors.Background)) {
        SideMenu(
            currentSection = lastSection,
            libraries = libraries,
            profileName = profile?.first,
            profileImage = profile?.second,
            collapsed = true,
            showVod = showVod,
            // Over the screen, so it can open across it.
            modifier = Modifier.zIndex(1f),
            onSelect = { dest ->
                if (dest.target.startsWith("vault/")) {
                    // The Blu-Ray room opens over the app; leaving it lands on Home.
                    lastSection = Destination.Home.route
                    if (currentRoute != Destination.Home.route) navController.showSection(Destination.Home.route)
                    onOpenVault(dest.target)
                } else if (currentRoute != dest.id) {
                    navController.showSection(dest.target)
                }
            },
            // Right-click (long-press on a TV) on a library: the server scans it for new files.
            onScan = { entry ->
                val server = (plexState as? PlexState.Ready)?.server
                val key = entry.sectionKey
                if (server == null || key == null) "Not connected" else container.plexLibrary.scanSection(server, key)
            },
            onProfile = onPlexProfiles,
        )
        Box(Modifier.fillMaxSize().padding(start = SideMenuRailWidth)) {
            NavHost(
                navController = navController,
                startDestination = Destination.Home.route,
                enterTransition = { fadeIn(tween(220)) },
                exitTransition = { fadeOut(tween(150)) },
            ) {
                composable(Destination.Home.route) {
                    val majorOnly by container.settings.playerSettings
                        .map { it.homeMajorTitles }
                        .collectAsState(initial = null)
                    // Waits for the setting, so Home doesn't load one way and then the other.
                    majorOnly?.let { major -> plex { env -> PlexHomeScreen(env, onOpen = openItem, onPlay = onPlayPlex, majorOnly = major) } }
                }
                composable(Destination.ForYou.route) {
                    plex { env -> PlexForYouScreen(env, onOpen = openItem) }
                }
                composable(
                    LIBRARY_ROUTE,
                    arguments = listOf(
                        navArgument("key") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                        navArgument("type") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) { entry ->
                    val key = entry.str("key").orEmpty()
                    val title = entry.str("title").orEmpty()
                    val movies = entry.str("type") == "movie"
                    plex { env ->
                        if (isPremiumLibrary(title)) {
                            PlexShowcaseScreen(env, sectionKey = key, title = title, onOpen = openItem)
                        } else {
                            PlexLibraryScreen(env, sectionKey = key, title = title, onOpen = openItem, movies = movies)
                        }
                    }
                }
                composable(Destination.LiveTv.route) {
                    LiveGuideScreen(
                        container.iptv,
                        onPlay = onPlayLive,
                        onAddSource = { navController.navigate(IPTV_ADD_ROUTE) },
                        onPlayArchive = { uri, title ->
                            val ua = container.iptv.userAgent(container.iptv.activePlaylistId.value)
                            onPlayArchive(uri, title, ua ?: DEFAULT_USER_AGENT)
                        },
                    )
                }
                composable(IPTV_SOURCES_ROUTE) {
                    IptvSourcesScreen(container.iptv, onAdd = { navController.navigate(IPTV_ADD_ROUTE) })
                }
                composable(IPTV_ADD_ROUTE) {
                    AddIptvSourceScreen(container.iptv, onDone = { navController.popBackStack() })
                }
                composable(Destination.IptvVod.route) {
                    IptvVodScreen(
                        container.iptvVod,
                        onOpen = { item ->
                            container.iptvVod.selected = item
                            navController.navigate(VOD_DETAILS_ROUTE)
                        },
                        onPlay = onPlayVod,
                    )
                }
                composable(VOD_DETAILS_ROUTE) {
                    container.iptvVod.selected?.let { IptvVodDetailsScreen(container.iptvVod, it, onPlay = onPlayVod) }
                }
                composable(Destination.Search.route) {
                    plex { env -> PlexSearchScreen(env, onOpen = openItem) }
                }
                composable(Destination.Together.route) {
                    WatchTogetherScreen(container.together, onOpen = { key -> onPlayPlex(key, false) })
                }
                // No Plex gate: downloads play with no server.
                composable(Destination.Downloads.route) {
                    DownloadsScreen(container.downloads, onPlay = onPlayDownload)
                }
                composable(Destination.Settings.route) {
                    SettingsScreen(
                        repository = container.settings,
                        plexSession = container.plexSession,
                        plexLibrary = container.plexLibrary,
                        onPlexSignIn = onPlexSignIn,
                        onPlexProfiles = onPlexProfiles,
                        onOpenIptvSources = { navController.navigate(IPTV_SOURCES_ROUTE) },
                        onOpenPlayerTest = { navController.navigate(PLAYER_TEST_ROUTE) },
                        iptv = container.iptv,
                        footballVision = container.footballVision,
                        setup = container.setup,
                    )
                }
                composable(PLAYER_TEST_ROUTE) { PlayerTestScreen(onPlay) }
                composable(PLEX_ITEM_ROUTE, arguments = listOf(navArgument("ratingKey") { type = NavType.StringType })) { entry ->
                    val ratingKey = entry.str("ratingKey").orEmpty()
                    plex { env -> PlexDetailsScreen(env, ratingKey, container.downloads, onOpen = openItem, onPlay = onPlayPlex) }
                }
            }
        }
    }
}

/**
 * Opens a menu section on its own: everything before it is cleared, so every section starts fresh
 * (at the top, default sort) each time it's chosen, instead of where it was last left.
 */
private fun NavController.showSection(target: String) {
    navigate(target) {
        popUpTo(graph.id) { inclusive = true }
        launchSingleTop = true
    }
}

/** Live TV over everything (LiveSession): full screen, or shrunk into the guide's window. */
@Composable
private fun LiveLayer(container: AppContainer, rootNav: androidx.navigation.NavHostController) {
    val request = LiveSession.request ?: return
    // Anything else opened over the app (a film, catch-up, sign-in) ends live TV.
    val entry by rootNav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    LaunchedEffect(route) { if (route != null && route != MAIN_ROUTE) LiveSession.close() }
    androidx.compose.runtime.key(request.playlistId) {
        LiveRoute(
            repo = container.iptv,
            footballVision = container.footballVision,
            settingsRepository = container.settings,
            playlistId = request.playlistId,
            filter = request.filter,
            channelId = request.channelId,
            tuneSeq = request.seq,
            minimized = LiveSession.minimized,
            onExit = LiveSession::leaveFullScreen,
        )
    }
}

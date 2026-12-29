package com.logan.shieldmedia.iptv.ui

import kotlinx.coroutines.launch
import com.logan.shieldmedia.iptv.SyncState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.logan.shieldmedia.platform.formatClock
import com.logan.shieldmedia.designsystem.BackHandler
import com.logan.shieldmedia.designsystem.shieldClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.logan.shieldmedia.designsystem.ShieldChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import coil3.compose.AsyncImage
import com.logan.shieldmedia.designsystem.MessageState
import com.logan.shieldmedia.designsystem.Motion
import com.logan.shieldmedia.designsystem.PinPad
import com.logan.shieldmedia.designsystem.PrimaryButton
import com.logan.shieldmedia.designsystem.ShieldColors
import com.logan.shieldmedia.designsystem.channelLogo
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.SkeletonRow
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Program
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import kotlinx.coroutines.delay
import java.util.Date

private val RowHeight = 60.dp
private val ChannelColumn = 204.dp
private val GuideStart = 28.dp

/** Plays [channel] with the guide's current filter as the zapping list. */
typealias LivePlayHandler = (channel: Channel, filter: ChannelFilter) -> Unit

/** Plays a recorded programme (catch-up): stream URL and title. */
typealias ArchivePlayHandler = (uri: String, title: String) -> Unit

@Composable
fun LiveGuideScreen(
    repo: IptvRepository,
    onPlay: LivePlayHandler,
    onAddSource: () -> Unit,
    onPlayArchive: ArchivePlayHandler = { _, _ -> },
) {
    val vm = viewModel(key = "guide") { GuideViewModel(repo) }
    val home = viewModel(key = "live-home") { LiveHomeViewModel(repo) }
    var onHome by rememberSaveable { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val channels = vm.channels
    val tab = if (onHome) LiveTab.Live else if (vm.filter == ChannelFilter.Favorites) LiveTab.Favorites else LiveTab.Guide

    // Back from full-screen live TV shrinks it into the page's window; leaving Live TV ends it.
    DisposableEffect(Unit) {
        LiveSession.guideShowing = true
        onDispose {
            LiveSession.guideShowing = false
            LiveSession.slot = null
            if (LiveSession.minimized) LiveSession.close()
        }
    }
    // Clock tick for the now-line, progress bars and "live" states.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }

    // With live TV in the guide's window, clicking another channel plays it there; clicking the
    // channel that's playing goes full screen. Otherwise it goes straight to full screen.
    fun watchLive(ch: Channel, filter: ChannelFilter, fullScreen: Boolean) {
        val inWindow = LiveSession.request != null && LiveSession.minimized
        when {
            inWindow && !fullScreen && LiveSession.playing?.id != ch.id -> LiveSession.change(ch.playlistId, filter, ch.id)
            inWindow -> LiveSession.open(ch.playlistId, filter, ch.id)
            else -> onPlay(ch, filter)
        }
    }
    fun watchArchive(uri: String, title: String) {
        LiveSession.close()
        onPlayArchive(uri, title)
    }
    fun closeSearch() {
        searchOpen = false
        vm.clearSearch()
    }
    fun openTab(to: LiveTab) {
        closeSearch()
        onHome = to == LiveTab.Live
        when (to) {
            LiveTab.Live -> Unit
            LiveTab.Guide -> if (vm.filter == ChannelFilter.Favorites) vm.selectFilter(ChannelFilter.All)
            LiveTab.Favorites -> vm.selectFilter(ChannelFilter.Favorites)
        }
    }

    val sources by repo.playlists.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val syncScope = rememberCoroutineScope()
    val source = sources.firstOrNull { it.id == vm.playlistId }
    if (channels != null && vm.playlistId == 0L) {
        MessageState(
            "Add your Live TV",
            "Sign in with an Xtream Codes account or add an M3U playlist to see channels and the TV guide here.",
            action = { PrimaryButton("Add a source", onClick = onAddSource) },
        )
        return
    }
    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            // Ctrl+F searches, from anywhere in Live TV.
            (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.F).also { if (it) searchOpen = true }
        },
    ) {
        LiveTabs(tab, now, onSelect = ::openTab, onSearch = { searchOpen = true })
        Box(Modifier.weight(1f)) {
            when {
                channels == null -> Column(Modifier.fillMaxSize().padding(top = 200.dp)) { SkeletonRow(landscape = true) }
                // The source is saved, but its channels have never loaded: blocked here, or down.
                channels.isEmpty() && source?.channelCount == 0 -> if (sync is SyncState.Running) {
                    Column(Modifier.fillMaxSize().padding(top = 200.dp)) { SkeletonRow(landscape = true) }
                } else {
                    MessageState(
                        "Couldn't load your channels",
                        (sync as? SyncState.Failed)?.takeIf { it.playlist == source.name }?.message ?: "Your live TV is set up, but the service didn't answer.",
                        action = { PrimaryButton("Try again", onClick = { syncScope.launch { repo.sync(source.id, force = true) } }) },
                    )
                }
                onHome -> LiveHome(
                    home, repo, now, covered = searchOpen,
                    onWatch = { card, filter -> watchLive(card.channel, filter, fullScreen = true) },
                    onOpenGuide = { openTab(LiveTab.Guide) },
                )
                channels.isEmpty() -> MessageState(
                    if (vm.filter == ChannelFilter.Favorites) "No favorites yet" else "No channels",
                    if (vm.filter == ChannelFilter.Favorites) "Right-click a channel in the guide to add it here." else "This source has no channels in \"${vm.filter.label}\".",
                    action = { PrimaryButton("Show all channels", onClick = { vm.selectFilter(ChannelFilter.All) }) },
                )
                else -> Guide(vm, repo, channels, now, searchOpen, ::watchLive, ::watchArchive)
            }
            if (searchOpen) {
                LiveSearch(
                    vm = vm,
                    now = now,
                    onPlay = { ch, filter ->
                        closeSearch()
                        watchLive(ch, filter, fullScreen = true)
                    },
                    onPlayArchive = { uri, title ->
                        closeSearch()
                        watchArchive(uri, title)
                    },
                )
            }
        }
    }
    BackHandler(enabled = searchOpen) { closeSearch() }
}

private enum class LiveTab { Live, Guide, Favorites }

/** Live, Guide and Favorites across the top, with search and the clock. */
@Composable
private fun LiveTabs(tab: LiveTab, now: Long, onSelect: (LiveTab) -> Unit, onSearch: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(60.dp).padding(start = 32.dp, end = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LiveTab.entries.forEach { t ->
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Column(
                Modifier.hoverable(interaction).shieldClickable(interaction, { onSelect(t) }).padding(horizontal = 16.dp).width(IntrinsicSize.Max),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    t.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (t == tab || hovered) ShieldColors.OnSurface else ShieldColors.OnSurfaceMuted,
                    modifier = Modifier.padding(vertical = 5.dp),
                )
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (t == tab) ShieldColors.Accent else Color.Transparent, RoundedCornerShape(2.dp)))
            }
        }
        Spacer(Modifier.weight(1f))
        ShieldChip(selected = false, onClick = onSearch) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ShieldIcon(ShieldIcons.Search, contentDescription = null, size = 16.dp)
                Text("Search")
            }
        }
        Text(formatClock(now), style = MaterialTheme.typography.titleLarge, color = ShieldColors.OnSurface, modifier = Modifier.padding(start = 14.dp))
    }
}

@Composable
private fun Guide(
    vm: GuideViewModel,
    repo: IptvRepository,
    channels: List<Channel>,
    now: Long,
    searchOpen: Boolean,
    onWatch: (Channel, ChannelFilter, Boolean) -> Unit,
    watchArchive: (String, String) -> Unit,
) {
    val gridFocus = remember { FocusRequester() }
    val chipFocus = remember { FocusRequester() }
    var gridFocused by remember { mutableStateOf(false) }
    var groupPanel by remember { mutableStateOf(false) }
    var programMenu by remember { mutableStateOf(false) }
    var pinPrompt by remember { mutableStateOf<PinPrompt?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var longPressHandled by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (vm.windowStart + vm.windowMs < System.currentTimeMillis()) vm.jumpToNow()
        withFrameNanos { }
        runCatching { gridFocus.requestFocus() }
    }
    // Back from full screen: the guide takes the keys again, on the channel that's playing.
    LaunchedEffect(LiveSession.minimized) {
        if (!LiveSession.minimized) return@LaunchedEffect
        LiveSession.playing?.let { p ->
            channels.indexOfFirst { it.id == p.id }.takeIf { it >= 0 }?.let { vm.focusAt(it, System.currentTimeMillis()) }
        }
        withFrameNanos { }
        runCatching { gridFocus.requestFocus() }
    }
    // The picture is a native window that would sit over side panels and search: it steps aside.
    LaunchedEffect(groupPanel, programMenu, pinPrompt, searchOpen) {
        LiveSession.slotHidden = groupPanel || programMenu || pinPrompt != null || searchOpen
    }
    // Arrow keys keep the focused row on screen (the mouse wheel scrolls freely).
    LaunchedEffect(vm.focusedRow) {
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val last = visible.lastOrNull()?.index ?: 0
        if (vm.focusedRow < first || vm.focusedRow > last - 1) listState.scrollToItem((vm.focusedRow - 2).coerceAtLeast(0))
    }
    val firstVisible = listState.firstVisibleItemIndex
    LaunchedEffect(firstVisible, vm.windowStart, channels) {
        vm.ensurePrograms((firstVisible - 6)..(firstVisible + 30))
    }
    fun watchLive(ch: Channel, fullScreen: Boolean = false) = onWatch(ch, vm.filter, fullScreen)

    // Clicking a programme plays it: catch-up from the start if it has ended, otherwise live.
    fun playFocused() {
        val archive = vm.focusedCatchupUrl()
        val ch = vm.focusedChannel()
        val program = vm.focusedProgram()
        if (archive != null && ch != null && program != null) {
            watchArchive(archive, "${ch.name}  ·  ${program.title}")
        } else {
            ch?.let { watchLive(it) }
        }
    }

    DisposableEffect(Unit) { onDispose { LiveSession.slot = null } }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The preview grows with the window.
            val panelWidth = (maxWidth * 0.3f).coerceIn(360.dp, 560.dp)
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = GuideStart, top = 4.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShieldChip(
                            selected = false,
                            onClick = { groupPanel = true },
                            modifier = Modifier.width(ChannelColumn).focusRequester(chipFocus),
                        ) {
                            Text(vm.filter.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(16.dp))
                        TimeRuler(vm.windowStart, vm.windowSlots, Modifier.weight(1f))
                    }
                    BoxWithConstraints(
                        Modifier
                            .fillMaxSize()
                            .onFocusChanged { gridFocused = it.isFocused }
                            .focusRequester(gridFocus)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    // Enter plays; the context-menu key opens options for the programme and channel.
                                    Key.Enter, Key.NumPadEnter -> { playFocused(); true }
                                    Key.Menu -> { programMenu = true; true }
                                    Key.DirectionDown -> { vm.moveRow(1); true }
                                    Key.DirectionUp -> {
                                        if (vm.focusedRow == 0) runCatching { chipFocus.requestFocus() } else vm.moveRow(-1)
                                        true
                                    }
                                    Key.DirectionRight -> { vm.moveTime(forward = true); true }
                                    Key.DirectionLeft -> {
                                        // At the start of the timeline, Left falls through to the menu.
                                        val before = vm.focusedTime
                                        vm.moveTime(forward = false)
                                        before != vm.focusedTime
                                    }
                                    Key.ChannelUp, Key.PageUp -> { vm.moveRow(-6); true }
                                    Key.ChannelDown, Key.PageDown -> { vm.moveRow(6); true }
                                    else -> false
                                }
                            }
                            .focusable(),
                    ) {
                        val stripWidth = maxWidth - ChannelColumn - GuideStart - 16.dp
                        // Beside the preview a narrow window shows an hour instead of two.
                        val slots = if (stripWidth < 420.dp) 2 else 4
                        LaunchedEffect(slots) { vm.fitWindow(slots) }
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(channels, key = { _, ch -> ch.id }) { index, channel ->
                                GuideRow(
                                    vm = vm,
                                    channel = channel,
                                    row = index,
                                    rowFocused = index == vm.focusedRow,
                                    stripWidth = stripWidth,
                                    now = now,
                                    onPlay = ::playFocused,
                                    onOptions = { programMenu = true },
                                )
                            }
                        }
                        NowLine(vm.windowStart, vm.windowMs, now, stripWidth)
                    }
                }
                GuidePanel(
                    vm, repo, now, gridFocused, panelWidth,
                    onFullScreen = { LiveSession.playing?.let { watchLive(it, fullScreen = true) } },
                )
            }
        }

        // Clicking outside an open panel closes it.
        if (groupPanel || programMenu) {
            Box(
                Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    groupPanel = false
                    programMenu = false
                },
            )
        }
        AnimatedVisibility(
            visible = groupPanel,
            enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val filters = listOf(ChannelFilter.All, ChannelFilter.Favorites) + vm.groups.map { ChannelFilter.Group(it) }
            val locked = vm.lockedGroups
            OptionsPanel(
                title = "Channel groups",
                rows = filters.map { f ->
                    val isLocked = f is ChannelFilter.Group && f.name in locked
                    PanelRow.Option(
                        title = f.label,
                        detail = if (isLocked) "Locked" else null,
                        selected = f == vm.filter,
                        // Right-click a group to lock or unlock it (sets up a PIN the first time).
                        onLongClick = (f as? ChannelFilter.Group)?.let { g ->
                            {
                                pinError = null
                                groupPanel = false
                                pinPrompt = if (!vm.hasParentalPin) PinPrompt.Create(g.name) else PinPrompt.ToggleLock(g.name)
                            }
                        },
                    ) {
                        if (isLocked && !vm.unlocked && vm.hasParentalPin) {
                            pinError = null
                            groupPanel = false
                            pinPrompt = PinPrompt.Open(f)
                        } else {
                            vm.selectFilter(f)
                            groupPanel = false
                        }
                    }
                },
                emptyText = "No groups",
            )
        }
        AnimatedVisibility(
            visible = programMenu,
            enter = slideInHorizontally(tween(250)) { it / 3 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val ch = vm.focusedChannel()
            val program = vm.focusedProgram()?.takeIf { it.title.isNotEmpty() }
            val rows = buildList {
                if (ch != null) {
                    add(PanelRow.Option("Watch ${ch.name}", "Live", false) {
                        programMenu = false
                        watchLive(ch, fullScreen = true)
                    })
                    val archive = vm.focusedCatchupUrl()
                    if (archive != null && program != null) {
                        add(PanelRow.Option("Watch from the start", program.title, false) {
                            programMenu = false
                            watchArchive(archive, "${ch.name}  ·  ${program.title}")
                        })
                    }
                    if (program != null && program.start > now) {
                        val has = vm.hasReminder(ch, program)
                        add(PanelRow.Option(if (has) "Cancel reminder" else "Remind me", program.title, has) {
                            vm.toggleReminder(ch, program)
                            programMenu = false
                        })
                    }
                    add(PanelRow.Option(if (ch.favorite) "Remove from favorites" else "Add to favorites", ch.name, ch.favorite) {
                        vm.toggleFavorite(ch)
                        programMenu = false
                    })
                }
            }
            OptionsPanel(title = program?.title ?: ch?.name ?: "Options", rows = rows, emptyText = "Nothing to do here")
        }

        pinPrompt?.let { prompt ->
            Box(Modifier.fillMaxSize().background(ShieldColors.Background.copy(alpha = 0.97f)), contentAlignment = Alignment.Center) {
                PinPad(
                    title = when (prompt) {
                        is PinPrompt.Create -> "Choose a 4-digit parental PIN"
                        is PinPrompt.ToggleLock -> if (prompt.group in vm.lockedGroups) "PIN to unlock ${prompt.group}" else "PIN to lock ${prompt.group}"
                        is PinPrompt.Open -> "PIN for ${prompt.filter.label}"
                    },
                    error = pinError,
                    busy = false,
                    onSubmit = { pin ->
                        when (prompt) {
                            is PinPrompt.Create -> {
                                vm.setParentalPin(pin)
                                vm.setGroupLocked(prompt.group, true)
                                pinPrompt = null
                                groupPanel = true
                            }
                            is PinPrompt.ToggleLock -> if (vm.checkPin(pin)) {
                                vm.setGroupLocked(prompt.group, prompt.group !in vm.lockedGroups)
                                pinPrompt = null
                                groupPanel = true
                            } else {
                                pinError = "Wrong PIN"
                            }
                            is PinPrompt.Open -> if (vm.unlock(pin)) {
                                pinPrompt = null
                                groupPanel = false
                                vm.selectFilter(prompt.filter)
                            } else {
                                pinError = "Wrong PIN"
                            }
                        }
                    },
                    onCancel = {
                        pinPrompt = null
                        groupPanel = true
                    },
                )
            }
        }

        BackHandler(enabled = groupPanel && pinPrompt == null) { groupPanel = false }
        BackHandler(enabled = programMenu) { programMenu = false }
        LaunchedEffect(groupPanel, programMenu, pinPrompt, searchOpen) {
            if (!groupPanel && !programMenu && pinPrompt == null && !searchOpen) {
                // Wait out the panel's exit animation; while it is still composed it holds focus,
                // and a request made earlier is lost when it leaves (focus would drop to the menu).
                delay(Motion.EXIT_MS + 120L)
                runCatching { gridFocus.requestFocus() }
            }
        }
    }
}

/**
 * The right-hand column: the clock, the live preview (the player draws itself over that spot,
 * see LiveSession) or the focused programme's picture or channel's logo, then the focused programme in detail.
 */
@Composable
private fun GuidePanel(vm: GuideViewModel, repo: IptvRepository, now: Long, gridFocused: Boolean, width: Dp, onFullScreen: () -> Unit) {
    val channel = vm.focusedChannel()
    val program = vm.focusedProgram()?.takeIf { it.title.isNotEmpty() }
    val live = LiveSession.request != null
    val playing = LiveSession.playing

    Column(
        Modifier
            .width(width + 20.dp + 28.dp)
            .fillMaxHeight()
            .padding(start = 20.dp, end = 28.dp, top = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            TimeButton(Icons.Filled.ChevronLeft, "Earlier") { vm.shiftWindow(forward = false) }
            ShieldChip(selected = false, onClick = { vm.jumpToNow() }) { Text("Now") }
            TimeButton(Icons.Filled.ChevronRight, "Later") { vm.shiftWindow(forward = true) }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(if (live) Color.Black else ShieldColors.Surface, RoundedCornerShape(8.dp))
                .onGloballyPositioned { LiveSession.slot = it.boundsInRoot() },
            contentAlignment = Alignment.Center,
        ) {
            val pictures by repo.art.version.collectAsState()
            val picture = remember(channel, program, pictures) {
                repo.art.of(program?.title, channel) ?: channel?.takeIf { repo.is247(it.group) }?.let(repo.art::ofShow)
            }
            if (!live && picture != null) {
                AsyncImage(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)))
            } else if (!live && channel != null) {
                AsyncImage(
                    model = channelLogo(channel.logo),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(0.42f),
                )
            }
        }
        if (live) {
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .hoverable(interaction)
                    .shieldClickable(interaction, onFullScreen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    playing?.let { "Now playing  ${it.number}  ${it.name}" }.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = ShieldColors.OnSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (gridFocused && channel?.id == playing?.id) "Enter: full screen" else "Full screen",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hovered) ShieldColors.OnSurface else ShieldColors.Accent,
                )
                androidx.compose.material3.Icon(
                    Icons.Filled.Fullscreen,
                    contentDescription = null,
                    tint = if (hovered) ShieldColors.OnSurface else ShieldColors.Accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            Text(
                channel?.let { "Click or press Enter to watch ${it.name}" }.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = ShieldColors.OnSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            program?.title ?: channel?.name.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            color = ShieldColors.OnSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (program != null) {
            val airing = program.isAiring(now)
            Row(
                Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!airing && channel != null && vm.hasCatchup(channel, program, now)) {
                    Text(
                        "CATCH-UP",
                        style = MaterialTheme.typography.labelSmall,
                        color = ShieldColors.Background,
                        modifier = Modifier.background(ShieldColors.OnSurface, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                if (airing) {
                    Text(
                        "LIVE",
                        style = MaterialTheme.typography.labelSmall,
                        color = ShieldColors.OnAccent,
                        modifier = Modifier.background(ShieldColors.Accent, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Text(
                    "${formatClock(program.start)} – ${formatClock(program.stop)}  ·  ${(program.stop - program.start) / 60_000} min",
                    style = MaterialTheme.typography.labelLarge,
                    color = ShieldColors.OnSurfaceMuted,
                    maxLines = 1,
                )
            }
            channel?.let {
                Text(
                    it.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = ShieldColors.OnSurfaceFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            program.description?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ShieldColors.OnSurfaceMuted,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp).weight(1f, fill = false),
                )
            }
        } else if (channel != null) {
            Text(
                "No guide information",
                style = MaterialTheme.typography.bodyMedium,
                color = ShieldColors.OnSurfaceFaint,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun TimeRuler(windowStart: Long, slots: Int, modifier: Modifier) {
    BoxWithConstraints(modifier.height(28.dp)) {
        val slotWidth = maxWidth / slots
        (0 until slots).forEach { i ->
            Text(
                formatClock(windowStart + i * SLOT_MS),
                style = MaterialTheme.typography.labelLarge,
                color = ShieldColors.OnSurfaceMuted,
                modifier = Modifier.offset(x = slotWidth * i).padding(start = 6.dp),
            )
        }
    }
}

@Composable
private fun GuideRow(
    vm: GuideViewModel,
    channel: Channel,
    row: Int,
    rowFocused: Boolean,
    stripWidth: Dp,
    now: Long,
    onPlay: () -> Unit,
    onOptions: () -> Unit,
) {
    val windowEnd = vm.windowStart + vm.windowMs
    val dpPerMs = stripWidth.value / vm.windowMs

    Row(Modifier.height(RowHeight).padding(start = GuideStart), verticalAlignment = Alignment.CenterVertically) {
        // Channel cell: click tunes in live, right-click for options.
        val channelHover = remember { MutableInteractionSource() }
        val channelHovered by channelHover.collectIsHoveredAsState()
        val liveAt = now.coerceIn(vm.windowStart, vm.windowStart + vm.windowMs - 1)
        LaunchedEffect(channelHovered) { if (channelHovered) vm.focusAt(row, liveAt) }
        Row(
            Modifier
                .width(ChannelColumn)
                .fillMaxHeight()
                .padding(vertical = 3.dp)
                .background(if (rowFocused) ShieldColors.SurfaceBright else ShieldColors.Surface, RoundedCornerShape(8.dp))
                .hoverable(channelHover)
                .shieldClickable(
                    channelHover,
                    onClick = {
                        vm.focusAt(row, System.currentTimeMillis())
                        onPlay()
                    },
                    onSecondaryClick = {
                        vm.focusAt(row, liveAt)
                        onOptions()
                    },
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                channel.number.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = ShieldColors.OnSurfaceFaint,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(38.dp),
            )
            Box(Modifier.size(width = 52.dp, height = 34.dp), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = channelLogo(channel.logo),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                channel.name,
                style = MaterialTheme.typography.labelLarge,
                color = ShieldColors.OnSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (channel.favorite) {
                ShieldIcon(ShieldIcons.Heart, contentDescription = "Favorite", size = 14.dp, tint = ShieldColors.Accent)
            }
        }
        Spacer(Modifier.width(16.dp))
        // Programme strip
        Box(Modifier.width(stripWidth).fillMaxHeight().clipToBounds()) {
            val focusedProgram = if (rowFocused) vm.focusedProgram() else null
            vm.blocks(channel).forEach { program ->
                if (program.stop <= vm.windowStart || program.start >= windowEnd) return@forEach
                val start = maxOf(program.start, vm.windowStart)
                val end = minOf(program.stop, windowEnd)
                val x = ((start - vm.windowStart) * dpPerMs).dp
                val w = ((end - start) * dpPerMs).dp - 4.dp
                if (w <= 0.dp) return@forEach
                val pointAt = (start + end) / 2
                ProgramCell(
                    program = program,
                    focused = program == focusedProgram,
                    live = program.isAiring(now),
                    catchup = vm.hasCatchup(channel, program, now),
                    onHover = { vm.focusAt(row, pointAt) },
                    onClick = {
                        vm.focusAt(row, pointAt)
                        onPlay()
                    },
                    onOptions = {
                        vm.focusAt(row, pointAt)
                        onOptions()
                    },
                    modifier = Modifier.offset(x = x).width(w).fillMaxHeight().padding(vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun ProgramCell(
    program: Program,
    focused: Boolean,
    live: Boolean,
    catchup: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    val background = when {
        focused -> ShieldColors.OnSurface
        live -> ShieldColors.SurfaceBright
        else -> ShieldColors.SurfaceHigh
    }
    Row(
        modifier
            .background(background, RoundedCornerShape(8.dp))
            .hoverable(interaction)
            .shieldClickable(interaction, onClick, onOptions)
            .then(if (live && !focused) Modifier.border(1.dp, ShieldColors.Hairline, RoundedCornerShape(8.dp)) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (catchup) {
            ShieldIcon(
                ShieldIcons.Back10,
                contentDescription = "Catch-up available",
                size = 14.dp,
                tint = if (focused) ShieldColors.Background else ShieldColors.OnSurfaceMuted,
            )
        }
        Text(
            program.title.ifEmpty { "No information" },
            style = MaterialTheme.typography.titleSmall,
            color = when {
                focused -> ShieldColors.Background
                program.title.isEmpty() -> ShieldColors.OnSurfaceFaint
                else -> ShieldColors.OnSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NowLine(windowStart: Long, windowMs: Long, now: Long, stripWidth: Dp) {
    if (now < windowStart || now > windowStart + windowMs) return
    val x = GuideStart + ChannelColumn + 16.dp + ((now - windowStart) * (stripWidth.value / windowMs)).dp
    Box(
        Modifier
            .offset(x = x)
            .width(2.dp)
            .fillMaxHeight()
            .background(ShieldColors.Accent.copy(alpha = 0.9f)),
    )
    Box(
        Modifier
            .offset(x = x - 3.dp)
            .size(8.dp)
            .background(ShieldColors.Accent, RoundedCornerShape(50)),
    )
}

@Composable
private fun TimeButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier
            .padding(horizontal = 4.dp)
            .size(36.dp)
            .background(if (hovered) ShieldColors.OnSurface else ShieldColors.SurfaceHigh, RoundedCornerShape(50))
            .hoverable(interaction)
            .shieldClickable(interaction, onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = label, tint = if (hovered) ShieldColors.Background else ShieldColors.OnSurface)
    }
}

private sealed interface PinPrompt {
    /** First lock: choose a PIN, then lock [group]. */
    data class Create(val group: String) : PinPrompt
    data class ToggleLock(val group: String) : PinPrompt
    data class Open(val filter: ChannelFilter) : PinPrompt
}

package com.logan.shieldmedia.iptv.ui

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
import androidx.compose.foundation.layout.Row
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
import com.logan.shieldmedia.designsystem.ShieldIcon
import com.logan.shieldmedia.designsystem.ShieldIcons
import com.logan.shieldmedia.designsystem.SkeletonRow
import com.logan.shieldmedia.designsystem.Spacing
import com.logan.shieldmedia.iptv.Channel
import com.logan.shieldmedia.iptv.ChannelFilter
import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.iptv.Program
import com.logan.shieldmedia.player.OptionsPanel
import com.logan.shieldmedia.player.PanelRow
import kotlinx.coroutines.delay
import java.util.Date

private val RowHeight = 60.dp
private val ChannelColumn = 210.dp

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
    val channels = vm.channels

    // Back from full-screen live TV shrinks it into the guide's window; leaving the guide ends it.
    DisposableEffect(Unit) {
        LiveSession.guideShowing = true
        onDispose {
            LiveSession.guideShowing = false
            LiveSession.slot = null
            if (LiveSession.minimized) LiveSession.close()
        }
    }

    when {
        channels == null -> Column(Modifier.fillMaxSize().padding(top = 200.dp)) { SkeletonRow(landscape = true) }
        vm.playlistId == 0L -> MessageState(
            "Add your Live TV",
            "Sign in with an Xtream Codes account or add an M3U playlist to see channels and the TV guide here.",
            action = { PrimaryButton("Add a source", onClick = onAddSource) },
        )
        channels.isEmpty() -> MessageState(
            if (vm.filter == ChannelFilter.Favorites) "No favorites yet" else "No channels",
            if (vm.filter == ChannelFilter.Favorites) "Right-click a channel in the guide to add it here." else "This source has no channels in \"${vm.filter.label}\".",
            action = { PrimaryButton("Show all channels", onClick = { vm.selectFilter(ChannelFilter.All) }) },
        )
        else -> Guide(vm, channels, onPlay, onPlayArchive)
    }
}

@Composable
private fun Guide(vm: GuideViewModel, channels: List<Channel>, onPlay: LivePlayHandler, onPlayArchive: ArchivePlayHandler) {
    val gridFocus = remember { FocusRequester() }
    val chipFocus = remember { FocusRequester() }
    var gridFocused by remember { mutableStateOf(false) }
    var groupPanel by remember { mutableStateOf(false) }
    var programMenu by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var pinPrompt by remember { mutableStateOf<PinPrompt?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var longPressHandled by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (vm.windowStart + WINDOW_MS < System.currentTimeMillis()) vm.jumpToNow()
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
    // Clock tick for the now-line and "live" states.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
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
    // With live TV in the guide's window, clicking another channel plays it there; clicking the
    // channel that's playing goes full screen. Otherwise it goes straight to full screen.
    fun watchLive(ch: Channel, filter: ChannelFilter = vm.filter, fullScreen: Boolean = false) {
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

    fun closeSearch() {
        searchOpen = false
        vm.clearSearch()
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            // Ctrl+F searches, from anywhere in the guide.
            if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.F && pinPrompt == null) {
                groupPanel = false
                programMenu = false
                searchOpen = true
                true
            } else {
                false
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            GuideHeader(vm, now, gridFocused, onFullScreen = { LiveSession.playing?.let { watchLive(it, fullScreen = true) } })
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.ScreenH, end = 24.dp, top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShieldChip(
                    selected = false,
                    onClick = { groupPanel = true },
                    modifier = Modifier.width(ChannelColumn - 16.dp).focusRequester(chipFocus),
                ) {
                    Text(vm.filter.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(16.dp))
                TimeRuler(vm.windowStart, Modifier.weight(1f))
                TimeButton(Icons.Filled.ChevronLeft, "Earlier") { vm.shiftWindow(forward = false) }
                ShieldChip(selected = false, onClick = { vm.jumpToNow() }) { Text("Now") }
                TimeButton(Icons.Filled.ChevronRight, "Later") { vm.shiftWindow(forward = true) }
                Spacer(Modifier.width(8.dp))
                ShieldChip(selected = false, onClick = { searchOpen = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShieldIcon(ShieldIcons.Search, contentDescription = null, size = 16.dp)
                        Text("Search")
                    }
                }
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
                val stripWidth = maxWidth - ChannelColumn - Spacing.ScreenH - 24.dp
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
                NowLine(vm.windowStart, now, stripWidth)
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

        BackHandler(enabled = searchOpen) { closeSearch() }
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

/** The focused programme in detail, like the top of TiviMate's guide. */
@Composable
private fun GuideHeader(vm: GuideViewModel, now: Long, gridFocused: Boolean, onFullScreen: () -> Unit) {
    val channel = vm.focusedChannel()
    val program = vm.focusedProgram()?.takeIf { it.title.isNotEmpty() }
    val live = LiveSession.request != null
    val playing = LiveSession.playing
    Row(
        Modifier
            .fillMaxWidth()
            .height(if (live) 176.dp else 150.dp)
            .padding(start = Spacing.ScreenH, end = 32.dp, top = if (live) 16.dp else 28.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                program?.title ?: channel?.name.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                color = ShieldColors.OnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (program != null) {
                val live = program.isAiring(now)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!live && channel != null && vm.hasCatchup(channel, program, now)) {
                        Text(
                            "CATCH-UP",
                            style = MaterialTheme.typography.labelSmall,
                            color = ShieldColors.Background,
                            modifier = Modifier.background(ShieldColors.OnSurface, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    if (live) {
                        Text(
                            "LIVE",
                            style = MaterialTheme.typography.labelSmall,
                            color = ShieldColors.OnAccent,
                            modifier = Modifier.background(ShieldColors.Accent, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        listOfNotNull(
                            "${formatClock(program.start)} – ${formatClock(program.stop)}",
                            "${(program.stop - program.start) / 60_000} min",
                            channel?.name,
                        ).joinToString("  ·  "),
                        style = MaterialTheme.typography.labelLarge,
                        color = ShieldColors.OnSurfaceMuted,
                    )
                }
                program.description?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ShieldColors.OnSurfaceMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (channel != null) {
                Text("No guide information", style = MaterialTheme.typography.bodyMedium, color = ShieldColors.OnSurfaceFaint)
            }
        }
        Text(
            formatClock(now),
            style = MaterialTheme.typography.titleLarge,
            color = ShieldColors.OnSurface,
            modifier = Modifier.padding(start = 24.dp),
        )
        if (live) {
            Spacer(Modifier.width(20.dp))
            // The live player draws itself over this spot (LiveSession).
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .height(128.dp)
                        .aspectRatio(16f / 9f)
                        .background(Color.Black, RoundedCornerShape(6.dp))
                        .onGloballyPositioned { LiveSession.slot = it.boundsInRoot() },
                )
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Row(
                    Modifier
                        .width(228.dp)
                        .hoverable(interaction)
                        .shieldClickable(interaction, onFullScreen),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        playing?.let { "${it.number}  ${it.name}" }.orEmpty(),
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
            }
        }
    }
}

@Composable
private fun TimeRuler(windowStart: Long, modifier: Modifier) {
    BoxWithConstraints(modifier.height(28.dp)) {
        val slotWidth = maxWidth / (WINDOW_MS / SLOT_MS).toInt()
        (0 until (WINDOW_MS / SLOT_MS).toInt()).forEach { i ->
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
    val windowEnd = vm.windowStart + WINDOW_MS
    val dpPerMs = stripWidth.value / WINDOW_MS

    Row(Modifier.height(RowHeight).padding(start = Spacing.ScreenH, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        // Channel cell: click tunes in live, right-click for options.
        val channelHover = remember { MutableInteractionSource() }
        val channelHovered by channelHover.collectIsHoveredAsState()
        val liveAt = now.coerceIn(vm.windowStart, vm.windowStart + WINDOW_MS - 1)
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
                modifier = Modifier.width(30.dp),
            )
            Box(Modifier.size(width = 52.dp, height = 34.dp), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = channel.logo,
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
private fun NowLine(windowStart: Long, now: Long, stripWidth: Dp) {
    if (now < windowStart || now > windowStart + WINDOW_MS) return
    val x = Spacing.ScreenH + ChannelColumn + 16.dp + ((now - windowStart) * (stripWidth.value / WINDOW_MS)).dp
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

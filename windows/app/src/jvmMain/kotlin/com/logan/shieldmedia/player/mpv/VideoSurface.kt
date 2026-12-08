package com.logan.shieldmedia.player.mpv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.awt.ComposeDialog
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import com.logan.shieldmedia.designsystem.LocalBackDispatcher
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import com.sun.jna.Native
import java.awt.Canvas
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JFrame

/** The app's main window, for things that sit on top of it (the video controls layer). */
val LocalMainWindow = staticCompositionLocalOf<JFrame?> { null }

/**
 * Where mpv draws the picture: a native child window inside the Compose layout. Compose can't
 * draw on top of it (it's a separate native surface), so controls go in a [VideoOverlay].
 */
@Composable
fun VideoSurface(player: MpvPlayer, modifier: Modifier = Modifier) {
    SwingPanel(
        background = Color.Black,
        factory = { MpvCanvas(player) },
        modifier = modifier,
    )
    // Smooth behind another app too (a game): see BackgroundPlayback.
    LaunchedEffect(player) {
        com.logan.shieldmedia.platform.BackgroundPlayback.foreground.collect { player.setBackground(!it) }
    }
    DisposableEffect(player) {
        com.logan.shieldmedia.platform.BackgroundPlayback.videoOpened()
        onDispose { com.logan.shieldmedia.platform.BackgroundPlayback.videoClosed() }
    }
}

private class MpvCanvas(private val player: MpvPlayer) : Canvas() {
    init {
        background = java.awt.Color.BLACK
    }

    override fun addNotify() {
        super.addNotify()
        player.attach(Native.getComponentID(this))
    }

    override fun removeNotify() {
        // mpv must let go of the window before it's destroyed; it resumes on the next addNotify.
        player.detach()
        super.removeNotify()
    }
}

/**
 * Compose content drawn over the video: a borderless, see-through window that sits exactly over
 * the main window's content and follows it as it moves, resizes or goes full screen. Clicks and
 * keys land here while it's up.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun VideoOverlay(
    onKeyEvent: (KeyEvent) -> Boolean = { false },
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    content: @Composable BoxScope.() -> Unit,
) {
    val main = LocalMainWindow.current ?: return
    val back = LocalBackDispatcher.current
    var mainVisible by remember { mutableStateOf(main.state != JFrame.ICONIFIED) }

    DialogWindow(
        visible = mainVisible,
        onPreviewKeyEvent = onPreviewKeyEvent,
        onKeyEvent = { e ->
            onKeyEvent(e) || (e.type == KeyEventType.KeyDown && e.key == Key.Escape && back.dispatch())
        },
        // Made by hand so it opens off-screen: Windows paints a new see-through window white for
        // a moment before its first frame, which flashed over the video. It moves into place
        // once it has drawn (below). (Not by fading it in: changing a see-through window's
        // opacity makes Windows send clicks straight through it.) Not modal: a modal dialog
        // disables the main window, which then can't be dragged, snapped or resized properly
        // while a video is up.
        create = {
            ComposeDialog(main, java.awt.Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                isResizable = false
                title = ""
                defaultCloseOperation = javax.swing.WindowConstants.DO_NOTHING_ON_CLOSE
                // AWT's scaled units, the same as the main window's; far off-screen to begin with.
                val target = main.contentBoundsOnScreen()
                bounds = Rectangle(-30_000, -30_000, target.width, target.height)
                // Whatever happens, it's in place within a moment.
                javax.swing.Timer(500) { bounds = main.contentBoundsOnScreen() }.apply { isRepeats = false; start() }
            }
        },
        dispose = ComposeDialog::dispose,
    ) {
        LaunchedEffect(window) {
            // A few frames drawn off-screen, then into place over the video.
            repeat(3) { withFrameNanos { } }
            delay(80)
            window.bounds = main.contentBoundsOnScreen()
        }
        // Keys go to whichever window has focus, so the controls take it back whenever the main
        // window gets it (a click on its title bar, Alt+Tab). Never while a mouse button is down:
        // activating another window mid-drag cancels Windows' move/resize (and Snap), leaving
        // the window's content laid out at a size the window no longer has. Nor while the Windows
        // key is down: Win+arrow snaps whichever window has focus, and this one can't be snapped,
        // so the Windows key hands focus to the main window until it's let go (below).
        DisposableEffect(window) {
            val overlay = window
            overlay.toFront()
            val handBack = javax.swing.Timer(50) { e ->
                if (!mouseButtonDown() && !windowsKeyDown()) {
                    (e.source as javax.swing.Timer).stop()
                    if (main.isFocused) overlay.toFront()
                }
            }
            val focus = object : WindowAdapter() {
                override fun windowGainedFocus(e: WindowEvent) = handBack.restart()
            }
            // Moved straight from AWT's events, not through a Compose state: a window resized from
            // inside a Compose frame keeps its content laid out at the old size. Its content is
            // also laid out again after each change (outside any frame), and once more when a
            // drag settles: while Windows is mid-resize it otherwise keeps the old layout, so the
            // controls ran off the edge or bunched up.
            fun relayout() {
                overlay.invalidate()
                overlay.validate()
                overlay.repaint()
            }
            val settle = javax.swing.Timer(200) {
                overlay.bounds = main.contentBoundsOnScreen()
                relayout()
            }.apply { isRepeats = false }
            fun fit() {
                val target = main.contentBoundsOnScreen()
                if (overlay.bounds != target) overlay.bounds = target
                javax.swing.SwingUtilities.invokeLater { relayout() }
                settle.restart()
            }
            val follow = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) = fit()
                override fun componentResized(e: ComponentEvent) = fit()
            }
            val states = object : WindowAdapter() {
                override fun windowStateChanged(e: WindowEvent) {
                    mainVisible = main.state != JFrame.ICONIFIED
                    fit()
                }
            }
            val winKey = java.awt.KeyEventDispatcher { e ->
                val from = e.component as? Window ?: e.component?.let { javax.swing.SwingUtilities.getWindowAncestor(it) }
                if (e.id == java.awt.event.KeyEvent.KEY_PRESSED && e.keyCode == java.awt.event.KeyEvent.VK_WINDOWS && from == overlay) {
                    main.toFront()
                    main.requestFocus()
                }
                false
            }
            java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(winKey)
            main.addWindowFocusListener(focus)
            main.addComponentListener(follow)
            main.contentPane.addComponentListener(follow)
            main.addWindowStateListener(states)
            onDispose {
                handBack.stop()
                settle.stop()
                java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(winKey)
                main.removeWindowFocusListener(focus)
                main.removeComponentListener(follow)
                main.contentPane.removeComponentListener(follow)
                main.removeWindowStateListener(states)
            }
        }
        // A near-invisible fill so the whole area takes the mouse (fully clear pixels click through).
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.004f))
                .onPointerEvent(PointerEventType.Press) { e ->
                    if (e.buttons.isBackPressed) back.dispatch()
                },
        ) { content() }
    }
}

private fun JFrame.contentBoundsOnScreen(): Rectangle =
    if (!contentPane.isShowing) bounds else Rectangle(contentPane.locationOnScreen, contentPane.size)

internal fun Window.isMinimized() = this is JFrame && state == JFrame.ICONIFIED

// VK_LBUTTON, VK_RBUTTON, VK_MBUTTON.
private fun mouseButtonDown(): Boolean = anyKeyDown(0x01, 0x02, 0x04)

// VK_LWIN, VK_RWIN.
private fun windowsKeyDown(): Boolean = anyKeyDown(0x5B, 0x5C)

private fun anyKeyDown(vararg keys: Int): Boolean {
    val user32 = com.sun.jna.platform.win32.User32.INSTANCE
    // The high bit means "held down now".
    return keys.any { user32.GetAsyncKeyState(it).toInt() and 0x8000 != 0 }
}

/** Draws a [MpvOutput.Frames] player's picture, cropped to fill like [ContentScale.Crop]. */
@Composable
fun VideoFrameImage(player: MpvPlayer, modifier: Modifier = Modifier) {
    val source by player.frames.collectAsState()
    val frame by (source ?: return).collectAsState()
    val current = frame ?: return
    androidx.compose.foundation.Canvas(modifier) {
        val img = current.image
        val scale = maxOf(size.width / img.width, size.height / img.height)
        val w = img.width * scale
        val h = img.height * scale
        drawImage(
            image = img,
            dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
            dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
        )
    }
}

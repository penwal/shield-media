package com.logan.shieldmedia.platform

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import java.awt.Window
import javax.swing.SwingUtilities

private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000
private const val WS_EX_EDGES = 0x00000001 or 0x00000100 or 0x00000200 or 0x00020000 // dialog frame, window, client and static edges
private const val SWP_NOZORDER = 0x0004
private const val SWP_NOACTIVATE = 0x0010
private const val SWP_FRAMECHANGED = 0x0020
private const val WM_SYSCOMMAND = 0x0112
private const val SC_MAXIMIZE = 0xF030
private const val SC_RESTORE = 0xF120

/**
 * Full screen by taking the window's frame off and covering its monitor, rather than AWT's
 * full-screen mode. With display scaling (125% etc.) AWT's mode puts the window back at the wrong
 * size on the way out (its size in dp, applied as pixels), so the window and its content no
 * longer match. A borderless window covering the whole monitor is full screen to Windows too:
 * the taskbar steps aside.
 *
 * Done the way Chrome does it: a maximized window is restored first and maximized again on the
 * way out. Stretching a window that is still maximized left Windows and AWT with different ideas
 * of its size and frame, so the next full screen came out cropped.
 */
class BorderlessFullscreen(private val window: Window) {
    private val user32 get() = User32.INSTANCE
    private var style = 0
    private var exStyle = 0
    private var wasMaximized = false
    private val restoreTo = RECT()

    /** What was asked for last; the window catches up a moment later (see [run]). */
    var isOn = false
        private set

    fun enter() {
        if (isOn) return
        isOn = true
        run {
            val hwnd = hwnd()
            wasMaximized = WinUser.WINDOWPLACEMENT().also { user32.GetWindowPlacement(hwnd, it) }.showCmd == WinUser.SW_SHOWMAXIMIZED
            if (wasMaximized) user32.SendMessage(hwnd, WM_SYSCOMMAND, WPARAM(SC_RESTORE.toLong()), LPARAM(0))
            style = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
            exStyle = user32.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
            user32.GetWindowRect(hwnd, restoreTo)
            val info = WinUser.MONITORINFO()
            user32.GetMonitorInfo(user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST), info)
            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, style and (WS_CAPTION or WS_THICKFRAME).inv())
            user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, exStyle and WS_EX_EDGES.inv())
            with(info.rcMonitor) {
                user32.SetWindowPos(hwnd, null, left, top, right - left, bottom - top, SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED)
            }
        }
    }

    /** Puts the frame back and the window where it was (maximized again, if it was). */
    fun exit() {
        if (!isOn) return
        isOn = false
        run {
            val hwnd = hwnd()
            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, style)
            user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, exStyle)
            with(restoreTo) {
                user32.SetWindowPos(hwnd, null, left, top, right - left, bottom - top, SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED)
            }
            if (wasMaximized) user32.SendMessage(hwnd, WM_SYSCOMMAND, WPARAM(SC_MAXIMIZE.toLong()), LPARAM(0))
        }
    }

    private fun hwnd() = HWND(Native.getWindowPointer(window))

    /**
     * Changes the window after whatever is going on now, never in the middle of a Compose frame:
     * leaving a video while full screen did it as the player closed, and a window resized
     * mid-frame keeps its content laid out at the old size. AWT then lays the window out again
     * at the size it really has.
     */
    private fun run(change: () -> Unit) {
        SwingUtilities.invokeLater {
            change()
            window.invalidate()
            window.validate()
            window.repaint()
        }
    }
}

package com.logan.shieldmedia.platform

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import java.awt.Window

private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000
private const val SWP_NOZORDER = 0x0004
private const val SWP_FRAMECHANGED = 0x0020

/**
 * Full screen by taking the window's frame off and covering its monitor, rather than AWT's
 * full-screen mode. With display scaling (125% etc.) AWT's mode puts the window back at the wrong
 * size on the way out (its size in dp, applied as pixels), so the window and its content no
 * longer match. A borderless window covering the whole monitor is full screen to Windows too:
 * the taskbar steps aside.
 */
class BorderlessFullscreen(private val window: Window) {
    private val user32 get() = User32.INSTANCE
    private var style = 0
    private val restoreTo = RECT()

    var isOn = false
        private set

    fun enter() {
        if (isOn) return
        val hwnd = HWND(Native.getWindowPointer(window))
        style = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        user32.GetWindowRect(hwnd, restoreTo)
        val info = WinUser.MONITORINFO()
        user32.GetMonitorInfo(user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST), info)
        user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, style and (WS_CAPTION or WS_THICKFRAME).inv())
        with(info.rcMonitor) {
            user32.SetWindowPos(hwnd, null, left, top, right - left, bottom - top, SWP_NOZORDER or SWP_FRAMECHANGED)
        }
        isOn = true
    }

    /** Puts the frame back and the window where it was (still maximized, if it was). */
    fun exit() {
        if (!isOn) return
        val hwnd = HWND(Native.getWindowPointer(window))
        user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, style)
        with(restoreTo) {
            user32.SetWindowPos(hwnd, null, left, top, right - left, bottom - top, SWP_NOZORDER or SWP_FRAMECHANGED)
        }
        isOn = false
    }
}

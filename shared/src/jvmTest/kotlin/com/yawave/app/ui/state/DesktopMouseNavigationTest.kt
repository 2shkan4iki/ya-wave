package com.yawave.app.ui.state

import androidx.compose.ui.input.pointer.PointerButton
import com.yawave.app.ui.shell.APPCOMMAND_BROWSER_BACKWARD
import com.yawave.app.ui.shell.APPCOMMAND_BROWSER_FORWARD
import com.yawave.app.ui.shell.FAPPCOMMAND_KEY
import com.yawave.app.ui.shell.FAPPCOMMAND_MOUSE
import com.yawave.app.ui.shell.FAPPCOMMAND_OEM
import com.yawave.app.ui.shell.MouseNavDirection
import com.yawave.app.ui.shell.WM_APPCOMMAND
import com.yawave.app.ui.shell.WM_NCXBUTTONDOWN
import com.yawave.app.ui.shell.Win32MouseNavAction
import com.yawave.app.ui.shell.XBUTTON1
import com.yawave.app.ui.shell.XBUTTON2
import com.yawave.app.ui.shell.classifyMouseNavButton
import com.yawave.app.ui.shell.classifyWin32MouseNavMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopMouseNavigationTest {

    @Test
    fun mouseBackForwardClassifierSupportsNonX11Toolkits() {
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(PointerButton.Back, isBackPressed = false, isForwardPressed = false, isX11Toolkit = false),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(PointerButton.Forward, isBackPressed = false, isForwardPressed = false, isX11Toolkit = false),
        )
        // Flag fallback for Windows (WToolkit), macOS (LWCToolkit), and native Wayland (WLToolkit)
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(null, isBackPressed = true, isForwardPressed = false, isX11Toolkit = false),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(null, isBackPressed = false, isForwardPressed = true, isX11Toolkit = false),
        )
        // X11-mapped and regular buttons must not trigger navigation on non-X11 toolkits
        assertNull(classifyMouseNavButton(PointerButton(5), isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
        assertNull(classifyMouseNavButton(PointerButton(6), isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
        assertNull(classifyMouseNavButton(PointerButton(7), isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
        assertNull(classifyMouseNavButton(PointerButton(8), isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
        assertNull(classifyMouseNavButton(PointerButton.Primary, isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
        assertNull(classifyMouseNavButton(PointerButton.Secondary, isBackPressed = false, isForwardPressed = false, isX11Toolkit = false))
    }

    @Test
    fun mouseBackForwardClassifierSupportsLinuxX11AndIgnoresHorizontalScroll() {
        // OpenJDK XToolkit: X11 Back/Forward (8/9) -> AWT 6/7 -> PointerButton(5)/PointerButton(6)
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(PointerButton(5), isBackPressed = false, isForwardPressed = false, isX11Toolkit = true),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(PointerButton(6), isBackPressed = false, isForwardPressed = false, isX11Toolkit = true),
        )
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(PointerButton(5), isBackPressed = true, isForwardPressed = false, isX11Toolkit = true),
        )
        // AWT 4/5 (PointerButton.Back/Forward, isBackPressed/isForwardPressed) are horizontal scroll on XToolkit
        assertNull(classifyMouseNavButton(PointerButton.Back, isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(PointerButton.Forward, isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(null, isBackPressed = true, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(null, isBackPressed = false, isForwardPressed = true, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(PointerButton(7), isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(PointerButton(8), isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(PointerButton.Primary, isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
        assertNull(classifyMouseNavButton(PointerButton.Secondary, isBackPressed = false, isForwardPressed = false, isX11Toolkit = true))
    }

    @Test
    fun win32NonClientAndAppCommandMouseNavClassification() {
        assertEquals(
            Win32MouseNavAction.Dispatch(MouseNavDirection.Back),
            classifyWin32MouseNavMessage(WM_NCXBUTTONDOWN, (XBUTTON1.toLong() shl 16) or 2L, 0L),
        )
        assertEquals(
            Win32MouseNavAction.Dispatch(MouseNavDirection.Forward),
            classifyWin32MouseNavMessage(WM_NCXBUTTONDOWN, (XBUTTON2.toLong() shl 16) or 9L, 0L),
        )
        assertNull(classifyWin32MouseNavMessage(WM_NCXBUTTONDOWN, 0L, 0L))

        // WM_APPCOMMAND with FAPPCOMMAND_MOUSE must be consumed without dispatching to avoid double-triggering
        assertEquals(
            Win32MouseNavAction.ConsumeOnly,
            classifyWin32MouseNavMessage(WM_APPCOMMAND, 0L, ((FAPPCOMMAND_MOUSE or APPCOMMAND_BROWSER_BACKWARD).toLong() shl 16)),
        )
        assertEquals(
            Win32MouseNavAction.ConsumeOnly,
            classifyWin32MouseNavMessage(WM_APPCOMMAND, 0L, ((FAPPCOMMAND_MOUSE or APPCOMMAND_BROWSER_FORWARD).toLong() shl 16)),
        )
        // Non-mouse WM_APPCOMMAND (keyboard / OEM multimedia keys) must dispatch
        assertEquals(
            Win32MouseNavAction.Dispatch(MouseNavDirection.Back),
            classifyWin32MouseNavMessage(WM_APPCOMMAND, 0L, ((FAPPCOMMAND_KEY or APPCOMMAND_BROWSER_BACKWARD).toLong() shl 16)),
        )
        assertEquals(
            Win32MouseNavAction.Dispatch(MouseNavDirection.Forward),
            classifyWin32MouseNavMessage(WM_APPCOMMAND, 0L, ((FAPPCOMMAND_OEM or APPCOMMAND_BROWSER_FORWARD).toLong() shl 16)),
        )
        assertNull(classifyWin32MouseNavMessage(WM_APPCOMMAND, 0L, (9L shl 16)))
        assertNull(classifyWin32MouseNavMessage(0x0000, (XBUTTON1.toLong() shl 16), (APPCOMMAND_BROWSER_BACKWARD.toLong() shl 16)))
    }
}

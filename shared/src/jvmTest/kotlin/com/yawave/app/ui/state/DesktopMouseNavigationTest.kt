package com.yawave.app.ui.state

import androidx.compose.ui.input.pointer.PointerButton
import com.yawave.app.ui.shell.MouseNavDirection
import com.yawave.app.ui.shell.classifyMouseNavButton
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopMouseNavigationTest {

    @Test
    fun mouseBackForwardClassifierSupportsWindowsWaylandAndLinuxX11Buttons() {
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(PointerButton.Back, isBackPressed = false, isForwardPressed = false),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(PointerButton.Forward, isBackPressed = false, isForwardPressed = false),
        )
        // Linux X11 AWT buttons 8 & 9 map to PointerButton(7) & PointerButton(8)
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(PointerButton(7), isBackPressed = false, isForwardPressed = false),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(PointerButton(8), isBackPressed = false, isForwardPressed = false),
        )
        // Flag fallback
        assertEquals(
            MouseNavDirection.Back,
            classifyMouseNavButton(null, isBackPressed = true, isForwardPressed = false),
        )
        assertEquals(
            MouseNavDirection.Forward,
            classifyMouseNavButton(null, isBackPressed = false, isForwardPressed = true),
        )
        // Regular mouse clicks must not trigger navigation
        assertNull(classifyMouseNavButton(PointerButton.Primary, isBackPressed = false, isForwardPressed = false))
        assertNull(classifyMouseNavButton(PointerButton.Secondary, isBackPressed = false, isForwardPressed = false))
    }
}

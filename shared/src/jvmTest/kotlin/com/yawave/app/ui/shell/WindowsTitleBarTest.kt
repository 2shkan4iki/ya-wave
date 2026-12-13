package com.yawave.app.ui.shell

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import com.yawave.app.ui.screens.computeWaveDesktopLayout
import java.awt.Insets
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsTitleBarTest {
    @Test
    fun onlyWindowsReplacesSystemDecorations() {
        assertTrue(usesIntegratedTitleBar("Windows 11"))
        assertTrue(usesIntegratedTitleBar("Windows 10"))
        assertFalse(usesIntegratedTitleBar("Linux"))
        assertFalse(usesIntegratedTitleBar("Mac OS X"))
    }

    @Test
    fun maximizeAndRestoreDoNotEnterExclusiveFullscreen() {
        assertEquals(WindowPlacement.Maximized, toggledWindowPlacement(WindowPlacement.Floating))
        assertEquals(WindowPlacement.Floating, toggledWindowPlacement(WindowPlacement.Maximized))
    }

    @Test
    fun maximizeExcludesTaskbarOnTheCurrentMonitor() {
        val screen = Rectangle(-1600, 90, 1600, 900)
        assertEquals(Rectangle(-1600, 90, 1600, 852), windowWorkArea(screen, Insets(0, 0, 48, 0)))
        assertEquals(Rectangle(-1540, 120, 1540, 870), windowWorkArea(screen, Insets(30, 60, 0, 0)))
        assertEquals(Rectangle(-1600, 90, 1600, 900), screen)
    }

    @Test
    fun waveHeaderClearsTheDraggableAreaEvenAtReducedHeights() {
        for (height in listOf(440.dp, 550.dp, 720.dp, 800.dp, 1080.dp)) {
            for (pinned in listOf(true, false)) {
                val layout = computeWaveDesktopLayout(height, pinned, WINDOW_CONTROLS_HEIGHT)
                assertTrue(layout.headerY >= WINDOW_CONTROLS_HEIGHT)
                assertTrue(layout.titleTop >= layout.headerY + 24.dp)
                assertTrue(layout.tuneY + 38.dp <= height)
            }
        }
    }
}

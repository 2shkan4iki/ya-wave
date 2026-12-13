package com.yawave.app.ui.shell

import androidx.compose.ui.window.WindowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopWindowTest {
    @Test
    fun closeHidesOnlyWithAWorkingTrayAndBackgroundEnabled() {
        for (enabled in listOf(true, false)) {
            for (installed in listOf(true, false)) {
                var exited = false
                val state = WindowState()
                val controller = DesktopWindowController(state, enabled, "ru") { exited = true }
                controller.requestClose(installed)
                assertEquals(enabled && installed, !controller.visible)
                assertEquals(!enabled || !installed, exited)
            }
        }
    }

    @Test
    fun showRestoresHiddenOrMinimizedWindowWithoutExiting() {
        val state = WindowState(isMinimized = true)
        val controller = DesktopWindowController(state, true, "ru") { error("Unexpected exit") }
        controller.requestClose(trayAvailable = true)
        controller.show()
        assertTrue(controller.visible)
        assertFalse(state.isMinimized)
        state.isMinimized = true
        controller.show()
        assertFalse(state.isMinimized)
    }
}

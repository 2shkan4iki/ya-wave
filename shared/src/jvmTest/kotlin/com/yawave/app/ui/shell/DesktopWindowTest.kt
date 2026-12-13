package com.yawave.app.ui.shell

import androidx.compose.ui.window.WindowState
import java.awt.GraphicsEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWindowTest {
    @Test
    fun closeHidesOnlyWithAWorkingTrayAndBackgroundEnabled() {
        for (enabled in listOf(true, false)) {
            for (installed in listOf(true, false)) {
                var exited = false
                val state = WindowState()
                val controller = DesktopWindowController(state, enabled, "ru") { exited = true }
                try {
                    controller.requestClose(installed)
                    assertEquals(enabled && installed, !controller.visible)
                    assertEquals(!enabled || !installed, exited)
                } finally {
                    controller.dispose()
                }
            }
        }
    }

    @Test
    fun showRestoresHiddenOrMinimizedWindowWithoutExiting() {
        val state = WindowState(isMinimized = true)
        val controller = DesktopWindowController(state, true, "ru") { error("Unexpected exit") }
        try {
            controller.requestClose(trayAvailable = true)
            controller.show()
            assertTrue(controller.visible)
            assertFalse(state.isMinimized)
            state.isMinimized = true
            controller.show()
            assertFalse(state.isMinimized)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun launchArgsQueueCommandsBeforeBindAndActivateWindow() {
        val state = WindowState(isMinimized = true)
        val controller = DesktopWindowController(state, true, "ru") { error("Unexpected exit") }
        try {
            controller.requestClose(trayAvailable = true)
            assertFalse(controller.visible)

            // Playback-only args do not force the window visible before bind.
            controller.handleLaunchArgs(arrayOf("--jump-play-pause", "--jump-next"))
            assertFalse(controller.visible)

            // Empty args or navigation args restore the window.
            controller.handleLaunchArgs(emptyArray())
            assertTrue(controller.visible)
            assertFalse(state.isMinimized)

            controller.requestClose(trayAvailable = true)
            controller.handleLaunchArgs(arrayOf("--jump-wave", "--jump-likes"))
            assertTrue(controller.visible)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun linuxMediaHooksRegisterAndClearOnDisposeWhenNonHeadless() {
        if (!isLinuxDesktopOs() || GraphicsEnvironment.isHeadless()) return
        var exited = false
        val state = WindowState(isMinimized = true)
        val controller = DesktopWindowController(state, true, "ru") { exited = true }
        try {
            assertNotNull(LinuxDesktopMediaHooks.onRaise)
            assertNotNull(LinuxDesktopMediaHooks.onQuit)
            assertNotNull(LinuxDesktopMediaHooks.onSetVolume)
            assertEquals(1f, LinuxDesktopMediaHooks.volumeProvider())

            controller.requestClose(trayAvailable = true)
            assertFalse(controller.visible)

            LinuxDesktopMediaHooks.onRaise?.invoke()
            assertTrue(controller.visible)
            assertFalse(state.isMinimized)

            LinuxDesktopMediaHooks.onQuit?.invoke()
            assertTrue(exited)
        } finally {
            controller.dispose()
        }

        assertNull(LinuxDesktopMediaHooks.onRaise)
        assertNull(LinuxDesktopMediaHooks.onQuit)
        assertNull(LinuxDesktopMediaHooks.onSetVolume)
        assertEquals(1f, LinuxDesktopMediaHooks.volumeProvider())
    }
}

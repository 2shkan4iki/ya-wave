package com.yawave.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import com.yawave.app.ui.screens.computeWaveDesktopLayout
import com.yawave.app.ui.theme.YaWaveTheme
import java.awt.Insets
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap

class WindowsTitleBarTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun captionButtonsBlendIntoTheHeaderAndRespondThroughTheTopRightCorner() {
        val header = Color(0xFF203040)
        val maximized = mutableStateOf(false)
        var minimized = false
        var closed = false
        val scene = ImageComposeScene(width = 3 * 46, height = 32) {
            YaWaveTheme {
                Box(Modifier.background(header)) {
                    WindowsCaptionButtons(
                        maximized = maximized.value,
                        onMinimize = { minimized = true },
                        onToggleMaximize = { maximized.value = !maximized.value },
                        onClose = { closed = true },
                    )
                }
            }
        }
        fun click(position: Offset) {
            scene.sendPointerEvent(PointerEventType.Press, position, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, position, button = PointerButton.Primary)
            scene.render().close()
        }
        try {
            scene.render().use { image ->
                Bitmap.makeFromImage(image).use { idle ->
                    for (x in listOf(23, 69, 115)) assertEquals(header.toArgb(), idle.getColor(x, 8))
                }
            }
            click(Offset(23f, 16f))
            assertTrue(minimized)
            click(Offset(69f, 16f))
            assertTrue(maximized.value)
            click(Offset(69f, 16f))
            assertFalse(maximized.value)

            val corner = Offset(137f, 0f)
            scene.sendPointerEvent(PointerEventType.Move, corner)
            scene.render().use { image ->
                Bitmap.makeFromImage(image).use { hovered ->
                    val color = Color(hovered.getColor(137, 0))
                    assertTrue(color.red > 0.6f && color.green < 0.4f && color.blue < 0.4f)
                    assertEquals(color.toArgb(), hovered.getColor(92, 31))
                    assertEquals(header.toArgb(), hovered.getColor(91, 31))
                }
            }
            click(corner)
            assertTrue(closed)
        } finally {
            scene.close()
        }
    }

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

    @Test
    fun desktopContentFrameStartsBelowWindowsTitleBarWithoutInnerInsetStrip() {
        assertEquals(8.dp, desktopContentFrameTopPadding(0.dp))
        assertEquals(WINDOW_CONTROLS_HEIGHT, desktopContentFrameTopPadding(WINDOW_CONTROLS_HEIGHT))
    }
}

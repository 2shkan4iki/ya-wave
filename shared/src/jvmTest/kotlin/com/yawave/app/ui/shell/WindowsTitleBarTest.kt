package com.yawave.app.ui.shell

import androidx.compose.ui.graphics.Color
import com.yawave.app.ui.theme.YaWaveAccent
import com.yawave.app.ui.theme.createYaWaveColors
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsTitleBarTest {
    @Test
    fun darkTitleBarUsesShellBackgroundReadableTextAndCustomAccentInWindowsByteOrder() {
        val colors = createYaWaveColors(
            dark = true,
            customAccent = true,
            accent = YaWaveAccent(primary = Color(0xFF123456)),
        )
        val attributes = mutableMapOf<Int, Int>()
        applyWindowsTitleBarColors(true, colors, highContrast = false) { id, value ->
            attributes[id] = value
            0
        }
        assertEquals(mapOf(20 to 1, 34 to 0x563412, 35 to 0x000000, 36 to 0xE6E6E6), attributes)
    }

    @Test
    fun lightThemeClearsDarkModeAndUsesTheLightPalette() {
        val attributes = mutableMapOf<Int, Int>()
        applyWindowsTitleBarColors(false, createYaWaveColors(false), highContrast = false) { id, value ->
            attributes[id] = value
            0
        }
        assertEquals(mapOf(20 to 0, 34 to 0xEB4E83, 35 to 0xF5F5F5, 36 to 0x1A1A1A), attributes)
    }

    @Test
    fun legacyWindowsCanStillApplyDarkModeWithoutCustomColors() {
        val accepted = mutableMapOf<Int, Int>()
        applyWindowsTitleBarColors(true, createYaWaveColors(), highContrast = false) { id, value ->
            if (id == 19) {
                accepted[id] = value
                0
            } else {
                -2147024809 // E_INVALIDARG for unsupported attributes
            }
        }
        assertEquals(mapOf(19 to 1), accepted)
    }

    @Test
    fun highContrastRestoresTheSystemPalette() {
        val attributes = mutableMapOf<Int, Int>()
        applyWindowsTitleBarColors(true, createYaWaveColors(), highContrast = true) { id, value ->
            attributes[id] = value
            0
        }
        assertEquals(mapOf(20 to 0, 34 to -1, 35 to -1, 36 to -1), attributes)
    }
}

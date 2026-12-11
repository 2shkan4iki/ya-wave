package com.yawave.app.ui.theme

import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.HotkeyKeyCatalog
import com.yawave.app.ui.state.assignHotkeyBinding
import com.yawave.app.ui.state.defaultHotkeyBindings
import com.yawave.app.ui.state.findHotkeyActionForKeyName
import com.yawave.app.ui.state.isLikesTarget
import com.yawave.app.ui.state.isTargetPinned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccentColorMathAndHelpersTest {

    @Test
    fun parseHexRgbHandlesValidAndInvalidInputs() {
        assertEquals(RgbColor(0x9B, 0x6B, 0xFF), AccentColorMath.parseHexRgb("#9B6BFF"))
        assertEquals(RgbColor(0x9B, 0x6B, 0xFF), AccentColorMath.parseHexRgb("  9b6bff "))
        assertNull(AccentColorMath.parseHexRgb(""))
        assertNull(AccentColorMath.parseHexRgb("#FFF"))
        assertNull(AccentColorMath.parseHexRgb("#GGGGGG"))
    }

    @Test
    fun liftAccentAndLightColorDetectionHandleBoundaries() {
        // Pure black has maxC <= 0.01f -> unchanged
        assertEquals(RgbColor(0, 0, 0), AccentColorMath.liftAccent(RgbColor(0, 0, 0)))
        // Very dark blue gets lifted to max channel ~65% (~166)
        val lifted = AccentColorMath.liftAccent(RgbColor(0, 0, 50))
        assertTrue(lifted.b in 164..167, "Expected lifted blue ~166, got ${lifted.b}")
        // Bright color stays unchanged
        assertEquals(RgbColor(255, 220, 100), AccentColorMath.liftAccent(RgbColor(255, 220, 100)))

        assertTrue(AccentColorMath.isLightColor(RgbColor(255, 255, 255)))
        assertFalse(AccentColorMath.isLightColor(RgbColor(20, 20, 20)))
    }

    @Test
    fun resolveEffectiveAccentRgbFollowsPreferencesAndFallbacks() {
        // Default hex with trackColorAccent = false -> null (use theme default)
        assertNull(
            AccentColorMath.resolveEffectiveAccentRgb(
                trackColorAccent = false,
                accentColorHex = AccentColorMath.DEFAULT_ACCENT_HEX,
                trackColor = RgbColor(10, 20, 30),
            ),
        )
        assertNull(
            AccentColorMath.resolveEffectiveAccentRgb(
                trackColorAccent = false,
                accentColorHex = "",
                trackColor = null,
            ),
        )
        // Track color accent uses trackColor when available
        val fromTrack = AccentColorMath.resolveEffectiveAccentRgb(
            trackColorAccent = true,
            accentColorHex = "#112233",
            trackColor = RgbColor(200, 100, 50),
        )
        assertEquals(RgbColor(200, 100, 50), fromTrack)

        // Track color accent falls back to hex when trackColor is null
        val fallback = AccentColorMath.resolveEffectiveAccentRgb(
            trackColorAccent = true,
            accentColorHex = "#FF0000",
            trackColor = null,
        )
        assertEquals(RgbColor(255, 0, 0), fallback)
    }

    @Test
    fun paletteFromColorReturnsThreeColors() {
        val palette = AccentColorMath.paletteFromColor(RgbColor(120, 80, 220))
        assertEquals(3, palette.size)
        assertNotNull(palette[0])
    }

    @Test
    fun targetHelpersRecognizeLikesAndPinnedTargets() {
        assertTrue(isLikesTarget("likes"))
        assertTrue(isLikesTarget("playlist:12345:3"))
        assertTrue(isLikesTarget("anything", playlistKind = "3"))
        assertFalse(isLikesTarget("playlist:12345:1001"))
        assertFalse(isLikesTarget("playlist::3"))
        assertFalse(isLikesTarget("album:99"))

        val pins = listOf(
            Pin(title = "Likes", subtitle = "", target = "playlist:42:3"),
            Pin(title = "Album", subtitle = "", target = "album:99"),
        )
        assertTrue(isTargetPinned(pins, "likes"))
        assertTrue(isTargetPinned(pins, "playlist:42:3"))
        assertTrue(isTargetPinned(pins, "album:99"))
        assertFalse(isTargetPinned(pins, "album:100"))
    }

    @Test
    fun hotkeyCatalogAndKeyNameLookupWorkWithoutCompose() {
        assertTrue(HotkeyKeyCatalog.isSupportedName("Space"))
        assertFalse(HotkeyKeyCatalog.isSupportedName(""))
        assertFalse(HotkeyKeyCatalog.isSupportedName("NonExistentKey"))
        assertEquals("Пробел", HotkeyKeyCatalog.labelForName("Space"))
        assertEquals("—", HotkeyKeyCatalog.labelForName(null))
        assertEquals("—", HotkeyKeyCatalog.labelForName("Unknown"))

        val defaults = defaultHotkeyBindings()
        assertEquals(HotkeyAction.TogglePlay, findHotkeyActionForKeyName(defaults, "Space"))
        assertNull(findHotkeyActionForKeyName(defaults, null))
        assertNull(findHotkeyActionForKeyName(defaults, ""))

        val reassigned = assignHotkeyBinding(defaults, HotkeyAction.NextTrack, 0, "Space")
        assertEquals(HotkeyAction.NextTrack, findHotkeyActionForKeyName(reassigned, "Space"))
        assertEquals(listOf<String?>(null), reassigned[HotkeyAction.TogglePlay])
    }
}

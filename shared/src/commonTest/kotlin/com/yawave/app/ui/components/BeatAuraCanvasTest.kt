package com.yawave.app.ui.components

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.wave.VibePalette
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BeatAuraCanvasTest {
    @Test
    fun paletteUsesDefaultAndWinterFallbacksWhenColorsAbsent() {
        val defaultPalette = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = null,
            isWinter = false,
        )
        assertEquals(VibePalette.DEFAULT.top.toComposeColor(), defaultPalette.top)
        assertEquals(VibePalette.DEFAULT.middle.toComposeColor(), defaultPalette.middle)
        assertEquals(VibePalette.DEFAULT.bottom.toComposeColor(), defaultPalette.bottom)

        val winterPalette = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = null,
            isWinter = true,
        )
        val expectedWinter = VibePalette.winterFromRgb(WinterPalette.FallbackRgb)
        assertEquals(expectedWinter.top.toComposeColor(), winterPalette.top)
        assertEquals(expectedWinter.middle.toComposeColor(), winterPalette.middle)
        assertEquals(expectedWinter.bottom.toComposeColor(), winterPalette.bottom)
    }

    @Test
    fun paletteUsesFallbackColorWhenBaseColorIsNull() {
        val fallback = Color(red = 0.2f, green = 0.7f, blue = 0.9f, alpha = 1f)
        val resolved = resolveWaveAuraPalette(
            baseColor = null,
            fallbackColor = fallback,
            isWinter = false,
        )
        val expected = VibePalette.fromRgb(fallback.toRgbColor())
        assertEquals(expected.top.toComposeColor(), resolved.top)
        assertEquals(expected.middle.toComposeColor(), resolved.middle)
        assertEquals(expected.bottom.toComposeColor(), resolved.bottom)
        assertNotEquals(VibePalette.DEFAULT.top.toComposeColor(), resolved.top)
    }

    @Test
    fun palettePrefersBaseColorOverFallbackColor() {
        val base = RgbColor(230, 50, 90)
        val fallback = Color(red = 0.1f, green = 0.8f, blue = 0.2f, alpha = 1f)
        val resolved = resolveWaveAuraPalette(
            baseColor = base,
            fallbackColor = fallback,
            isWinter = false,
        )
        val expected = VibePalette.fromRgb(base)
        assertEquals(expected.top.toComposeColor(), resolved.top)
        assertEquals(expected.middle.toComposeColor(), resolved.middle)
        assertEquals(expected.bottom.toComposeColor(), resolved.bottom)
    }

    @Test
    fun auraSideExpandsWithBeatAndClampsOutOfRangeValues() {
        val quietLandscape = computeAuraSide(width = 1280f, height = 800f, beat = 0f)
        val punchLandscape = computeAuraSide(width = 1280f, height = 800f, beat = 1f)
        assertTrue(abs(punchLandscape - quietLandscape * 1.22f) < 1e-3f)

        val quietPortrait = computeAuraSide(width = 390f, height = 844f, beat = 0f)
        val punchPortrait = computeAuraSide(width = 390f, height = 844f, beat = 1f)
        assertTrue(punchPortrait > quietPortrait * 1.20f)

        assertEquals(quietLandscape, computeAuraSide(1280f, 800f, beat = -0.5f))
        assertEquals(punchLandscape, computeAuraSide(1280f, 800f, beat = 2.0f))
    }

    @Test
    fun auraPhaseAccumulatorFreezesWhenPausedAndAcceleratesOnBeat() {
        val quietAcc = AuraPhaseAccumulator()
        val beatAcc = AuraPhaseAccumulator()

        assertEquals(1.0f, quietAcc.advance(timeSec = 1.0f, beat = 0f))
        assertEquals(1.0f, beatAcc.advance(timeSec = 1.0f, beat = 0f))

        // Frozen timeSec (paused): zero phase drift
        assertEquals(1.0f, quietAcc.advance(timeSec = 1.0f, beat = 0.9f))

        // Advancing timeSec: strong beat accelerates plasma phase by 1.85x
        val pQuiet = quietAcc.advance(timeSec = 1.1f, beat = 0f)
        val pBeat = beatAcc.advance(timeSec = 1.1f, beat = 1f)
        assertTrue(abs((pQuiet - 1.0f) - 0.1f) < 1e-4f, "Expected 1.0x advance, got ${pQuiet - 1.0f}")
        assertTrue(abs((pBeat - 1.0f) - 0.185f) < 1e-4f, "Expected 1.85x advance, got ${pBeat - 1.0f}")
        assertTrue(pBeat > pQuiet)
    }
}

package com.yawave.app.ui.components

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.wave.VibePalette
import kotlin.math.PI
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
    fun waveContourRadiusIsPeriodicAndBounded() {
        val baseRadius = 100f
        val r0 = waveContourRadius(baseRadius, 0f, timeSec = 2.5f, beat = 0.5f, phaseOffset = 0.4f, direction = 1f)
        val r2Pi = waveContourRadius(
            baseRadius,
            (2.0 * PI).toFloat(),
            timeSec = 2.5f,
            beat = 0.5f,
            phaseOffset = 0.4f,
            direction = 1f,
        )
        assertTrue(abs(r0 - r2Pi) < 1e-3f, "Contour must close smoothly at 2*PI: $r0 vs $r2Pi")

        for (i in 0 until 72) {
            val angle = (2.0 * PI * i / 72.0).toFloat()
            val r = waveContourRadius(baseRadius, angle, timeSec = 4.2f, beat = 1f, phaseOffset = 1.8f, direction = -1f)
            assertTrue(r in 75f..125f, "Contour radius must stay organically bounded, got $r")
        }
    }
}

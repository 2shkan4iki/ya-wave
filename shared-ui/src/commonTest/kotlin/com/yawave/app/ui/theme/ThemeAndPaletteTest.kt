package com.yawave.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ThemeAndPaletteTest {

    @Test
    fun wavePaletteHasExpectedBucketsAndStops() {
        assertEquals(16, WavePalette.BUCKETS.size)
        assertEquals(5, WavePalette.LIGHTNESS.size)
        for (bucket in WavePalette.BUCKETS) {
            assertEquals(16, bucket.stops.size, "Bucket ${bucket.name} must have 16 stops")
            assertEquals(RgbColor(0, 0, 0), bucket.stops.last(), "Last stop of ${bucket.name} should fade to black")
        }
    }

    @Test
    fun wavePaletteSelectsHueWrapAroundAndFallback() {
        // Null falls back to slate
        assertEquals("slate", WavePalette.bucketForColor(null).name)
        // Pure red (hue 0) falls into carmine (340..1 wrap-around)
        assertEquals("carmine", WavePalette.bucketForColor(RgbColor(255, 0, 0)).name)
        // Pure green (hue 120) falls into clover (65..149)
        assertEquals("clover", WavePalette.bucketForColor(RgbColor(0, 255, 0)).name)
        // Pure blue (hue 240) falls into indigo (235..249)
        assertEquals("indigo", WavePalette.bucketForColor(RgbColor(0, 0, 255)).name)
        // Grayscale uses LIGHTNESS buckets
        assertEquals("amethyst", WavePalette.bucketForColor(RgbColor(0, 0, 0)).name)
        assertEquals("aquamarine", WavePalette.bucketForColor(RgbColor(255, 255, 255)).name)
        assertEquals(16, WavePalette.waveStopsForHex("#F53700").size)
    }

    @Test
    fun rgbColorFromHexHandlesValidAndInvalidInputs() {
        assertEquals(RgbColor(0xFF, 0xCC, 0x00), RgbColor.fromHex("#ffcc00"))
        assertEquals(RgbColor(0x12, 0x34, 0x56), RgbColor.fromHex("123456"))
        assertNull(RgbColor.fromHex(null))
        assertNull(RgbColor.fromHex(""))
        assertNull(RgbColor.fromHex("#123"))
        assertNull(RgbColor.fromHex("#zzzzzz"))
    }

    @Test
    fun yaWaveColorsSupportDarkLightAndCustomAccent() {
        val dark = createYaWaveColors(dark = true)
        val light = createYaWaveColors(dark = false)
        assertEquals(Color(0xFF000000), dark.backgroundColorPrimaryEnabledBasic)
        assertEquals(Color(0xFFF5F5F5), light.backgroundColorPrimaryEnabledBasic)
        assertEquals(Color(0xFF121212), dark.backgroundColorPrimaryEnabledContent)
        assertEquals(Color(0xFFFFFFFF), light.backgroundColorPrimaryEnabledContent)
        assertNotEquals(dark.controlsColorPrimaryDefaultEnabled, light.controlsColorPrimaryDefaultEnabled)

        val custom = YaWaveAccent(
            primary = Color(0xFF00AAFF),
            hover = Color(0xFF0088DD),
            pressed = Color(0xFF66CCFF),
            onPrimary = Color(0xFFFFFFFF),
        )
        val accented = createYaWaveColors(dark = true, customAccent = true, accent = custom)
        assertEquals(custom.primary, accented.controlsColorPrimaryDefaultEnabled)
        assertEquals(custom.hover, accented.controlsColorPrimaryDefaultHovered)
        assertEquals(custom.pressed, accented.controlsColorPrimaryDefaultPressed)
        assertEquals(custom.onPrimary, accented.controlsColorPrimaryOnDefaultEnabled)
        assertEquals(custom.primary, accented.logoColorPrimaryPlayer)
        assertNotNull(accented.controlsColorPlusDefaultEnabled)

        val defaultTypo = YaWaveTypography()
        assertEquals(FontFamily.Default, defaultTypo.bodyFontFamily)
        assertEquals(FontFamily.Default, defaultTypo.headlineFontFamily)
    }
}

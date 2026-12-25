package com.yawave.app.ui.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArtworkColorExtractorTest {

    @Test
    fun rgbToHslAndBackRoundTripsColors() {
        val samples = listOf(
            floatArrayOf(1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f),
            floatArrayOf(0f, 0f, 1f),
            floatArrayOf(0.85f, 0.45f, 0.20f),
            floatArrayOf(0.15f, 0.65f, 0.72f),
            floatArrayOf(0.5f, 0.5f, 0.5f),
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(1f, 1f, 1f),
        )
        for (rgb in samples) {
            val hsl = rgbToHsl(rgb[0], rgb[1], rgb[2])
            val roundTrip = hslToRgb(hsl[0], hsl[1], hsl[2])
            assertTrue(abs(rgb[0] - roundTrip[0]) < 1e-4f, "Red mismatch for ${rgb.contentToString()}")
            assertTrue(abs(rgb[1] - roundTrip[1]) < 1e-4f, "Green mismatch for ${rgb.contentToString()}")
            assertTrue(abs(rgb[2] - roundTrip[2]) < 1e-4f, "Blue mismatch for ${rgb.contentToString()}")
        }
    }

    @Test
    fun adjustColorEnforcesDarknessAndSaturationBounds() {
        val brightPale = Color(0.95f, 0.90f, 0.88f, 1f)
        val adjustedBright = adjustColorForPlayerBackground(brightPale)
        val brightHsl = rgbToHsl(adjustedBright.red, adjustedBright.green, adjustedBright.blue)
        assertTrue(brightHsl[2] <= 0.35f, "Expected lightness <= 0.35, got ${brightHsl[2]}")
        assertTrue(brightHsl[1] >= 0.40f, "Expected saturation >= 0.40, got ${brightHsl[1]}")
        assertEquals(1f, adjustedBright.alpha)

        val pureWhite = Color.White
        val adjustedWhite = adjustColorForPlayerBackground(pureWhite)
        val whiteHsl = rgbToHsl(adjustedWhite.red, adjustedWhite.green, adjustedWhite.blue)
        assertTrue(whiteHsl[2] <= 0.35f, "Expected white lightness <= 0.35, got ${whiteHsl[2]}")
        assertTrue(whiteHsl[1] >= 0.40f, "Expected white saturation >= 0.40, got ${whiteHsl[1]}")
        // Achromatic fallback assigns cool slate hue (220 deg)
        assertTrue(abs(whiteHsl[0] - 220f) < 2f, "Expected slate hue ~220, got ${whiteHsl[0]}")

        val pitchBlack = Color.Black
        val adjustedBlack = adjustColorForPlayerBackground(pitchBlack)
        val blackHsl = rgbToHsl(adjustedBlack.red, adjustedBlack.green, adjustedBlack.blue)
        assertTrue(blackHsl[2] in 0.075f..0.35f, "Expected black lightness in 0.075..0.35, got ${blackHsl[2]}")
        assertTrue(blackHsl[1] >= 0.40f, "Expected black saturation >= 0.40, got ${blackHsl[1]}")
    }

    @Test
    fun isSquareArtworkMatchesRatioTolerance() {
        assertTrue(isSquareArtwork(Size(1000f, 1000f)))
        assertTrue(isSquareArtwork(Size(1000f, 860f)))
        assertTrue(isSquareArtwork(Size(860f, 1000f)))
        assertFalse(isSquareArtwork(Size(1920f, 1080f)))
        assertFalse(isSquareArtwork(Size(1080f, 1920f)))
        assertFalse(isSquareArtwork(Size.Unspecified))
        assertFalse(isSquareArtwork(Size.Zero))
        assertFalse(isSquareArtwork(Size(0f, 500f)))
    }

    @Test
    fun createEaseInOutScrimStopsFollowsCubicCurve() {
        val bg = Color(0xFF223344)
        val stops = createEaseInOutScrimStops(bg, startYFraction = 0.50f)
        assertEquals(7, stops.size)
        assertEquals(0f, stops[0].first)
        assertEquals(Color.Transparent, stops[0].second)
        assertEquals(0.50f, stops[1].first, 1e-4f)
        assertEquals(0f, stops[1].second.alpha, 1e-4f)
        assertEquals(1f, stops[6].first, 1e-4f)
        assertEquals(1f, stops[6].second.alpha, 1e-4f)

        // Verify monotonic non-decreasing alpha and positions
        for (i in 1 until stops.size) {
            assertTrue(stops[i].first >= stops[i - 1].first)
            assertTrue(stops[i].second.alpha >= stops[i - 1].second.alpha)
        }
        // At t = 0.5 -> midpoint between 0.4 and 0.6; t=0.2 gives 4*(0.2^3) = 0.032
        assertEquals(0.032f, stops[2].second.alpha, 1e-3f)
        // At t = 0.8 gives 1 - (-1.6 + 2)^3 / 2 = 1 - 0.032 = 0.968
        assertEquals(0.968f, stops[5].second.alpha, 1e-3f)
    }

    @Test
    fun stackBlurSmoothsSharpEdgeAndPreservesUniformColor() {
        val width = 32
        val height = 32
        val uniform = IntArray(width * height) { 0xFF336699.toInt() }
        stackBlurPixels(uniform, width, height, radius = 8)
        for (px in uniform) {
            assertEquals(0xFF336699.toInt(), px)
        }

        val edge = IntArray(width * height) { idx ->
            val x = idx % width
            if (x < width / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        stackBlurPixels(edge, width, height, radius = 6)
        val centerLeft = edge[16 * width + 15] and 0xFF
        val centerRight = edge[16 * width + 16] and 0xFF
        assertTrue(centerLeft in 20..235, "Expected blurred edge pixel, got $centerLeft")
        assertTrue(centerRight in 20..235, "Expected blurred edge pixel, got $centerRight")

        // Edge case guards should not throw
        stackBlurPixels(IntArray(0), 0, 0, 5)
        stackBlurPixels(IntArray(1) { 0xFF112233.toInt() }, 1, 1, 0)
    }

    @Test
    fun extractTopRegionLuminanceDetectsLightDarkAndCenterCroppedCovers() {
        val w = 60
        val h = 80

        // 1. Pure white -> ~1f
        val whitePixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val whiteLum = extractTopRegionLuminance(intArrayToImageBitmap(whitePixels, w, h))
        assertEquals(1f, whiteLum, 0.01f)

        // 2. Pure black -> ~0f
        val blackPixels = IntArray(w * h) { 0xFF000000.toInt() }
        val blackLum = extractTopRegionLuminance(intArrayToImageBitmap(blackPixels, w, h))
        assertEquals(0f, blackLum, 0.01f)

        // 3. Light top + dark bottom -> high luminance
        val lightTopPixels = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < h / 4) 0xFFF5F5F5.toInt() else 0xFF101010.toInt()
        }
        val lightTopLum = extractTopRegionLuminance(intArrayToImageBitmap(lightTopPixels, w, h))
        assertTrue(lightTopLum > 0.85f, "Expected high luminance for light top, got $lightTopLum")

        // 4. Dark top + light bottom -> low luminance
        val darkTopPixels = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < h / 4) 0xFF101010.toInt() else 0xFFF5F5F5.toInt()
        }
        val darkTopLum = extractTopRegionLuminance(intArrayToImageBitmap(darkTopPixels, w, h))
        assertTrue(darkTopLum < 0.05f, "Expected low luminance for dark top, got $darkTopLum")

        // 5. Wide landscape cover (160x80) center-cropped to 3:4 (visible x in 50..110):
        //    dark outer wings + pure white center -> should sample ONLY the white center!
        val wideW = 160
        val wideH = 80
        val widePixels = IntArray(wideW * wideH) { idx ->
            val x = idx % wideW
            if (x in 50 until 110) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val wideLum = extractTopRegionLuminance(
            bitmap = intArrayToImageBitmap(widePixels, wideW, wideH),
            targetAspectRatio = 3f / 4f,
        )
        assertEquals(1f, wideLum, 0.01f)
    }
}

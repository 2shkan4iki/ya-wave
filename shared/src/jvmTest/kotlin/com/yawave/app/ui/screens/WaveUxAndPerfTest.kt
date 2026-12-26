package com.yawave.app.ui.screens

import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.RgbColor as ApiRgbColor
import com.yawave.app.ui.components.MobileWaveBlobCache
import com.yawave.app.ui.state.DEFAULT_WAVE_FPS
import com.yawave.app.ui.state.WAVE_FPS_VSYNC
import com.yawave.app.ui.theme.WinterPalette
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class WaveUxAndPerfTest {
    @Test
    fun mobileStageMetricsProvidesFixedTitleAreaHeightAcrossViewportTiers() {
        val tall = computeWaveMobileStageMetrics(availableHeight = 680.dp, hasTrack = true)
        val tight = computeWaveMobileStageMetrics(availableHeight = 520.dp, hasTrack = true)
        val veryTight = computeWaveMobileStageMetrics(availableHeight = 460.dp, hasTrack = true)

        assertTrue(tall.titleAreaHeight > tight.titleAreaHeight)
        assertTrue(tight.titleAreaHeight > veryTight.titleAreaHeight)
        assertTrue(veryTight.titleAreaHeight >= 72.dp)

        // Verify fixed vertical stack fits inside the stage budget (excluding wheelHeight).
        val tallStack = tall.titleAreaHeight + tall.titleToPlayGap + tall.coverSize + tall.playToPillGap + 56.dp + tall.pillToTuneGap + 44.dp
        assertTrue(tallStack <= 680.dp - tall.wheelHeight, "Tall stage stack $tallStack must fit in viewport")
        val tightStack = tight.titleAreaHeight + tight.titleToPlayGap + tight.coverSize + tight.playToPillGap + 56.dp + tight.pillToTuneGap + 44.dp
        assertTrue(tightStack <= 520.dp - tight.wheelHeight, "Tight stage stack $tightStack must fit in viewport")
        val veryTightStack = veryTight.titleAreaHeight + veryTight.titleToPlayGap + veryTight.coverSize + veryTight.playToPillGap + 56.dp + veryTight.pillToTuneGap + 44.dp
        assertTrue(veryTightStack <= 460.dp - veryTight.wheelHeight, "VeryTight stage stack $veryTightStack must fit in viewport")
    }

    @Test
    fun waveFrameIntervalMsHonorsAllFpsOptionsAndPausedIdleCap() {
        assertEquals(1000.0 / 15.0, waveFrameIntervalMs(15, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / 30.0, waveFrameIntervalMs(30, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / 60.0, waveFrameIntervalMs(60, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / 90.0, waveFrameIntervalMs(90, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / 120.0, waveFrameIntervalMs(120, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / 144.0, waveFrameIntervalMs(144, isPlayingOrPulse = true), 0.01)
        assertEquals(0.0, waveFrameIntervalMs(WAVE_FPS_VSYNC, isPlayingOrPulse = true), 0.001)

        // Invalid FPS normalizes to DEFAULT_WAVE_FPS (30).
        assertEquals(1000.0 / DEFAULT_WAVE_FPS.toDouble(), waveFrameIntervalMs(999, isPlayingOrPulse = true), 0.01)
        assertEquals(1000.0 / DEFAULT_WAVE_FPS.toDouble(), waveFrameIntervalMs(-10, isPlayingOrPulse = true), 0.01)

        // Paused always caps to at least ~15 FPS (66.7ms) to save battery.
        assertEquals(66.7, waveFrameIntervalMs(WAVE_FPS_VSYNC, isPlayingOrPulse = false), 0.01)
        assertEquals(66.7, waveFrameIntervalMs(144, isPlayingOrPulse = false), 0.01)
        assertEquals(66.7, waveFrameIntervalMs(60, isPlayingOrPulse = false), 0.01)
        assertEquals(66.7, waveFrameIntervalMs(15, isPlayingOrPulse = false), 0.01)
    }

    @Test
    fun mobileWaveBlobCacheRendersSingleSharedMonochromeMaskOffThreadAndClearsCleanly() = runBlocking {
        MobileWaveBlobCache.clear()
        assertNull(MobileWaveBlobCache.cachedMasksOrNull())

        val masks1 = MobileWaveBlobCache.getOrCreateMasks()
        val masks2 = MobileWaveBlobCache.getOrCreateMasks()
        assertSame(masks1, masks2, "Masks must be shared and computed only once regardless of tint color")
        assertNotNull(MobileWaveBlobCache.cachedMasksOrNull())

        val expectedW = (MobileWaveBlobCache.WIDTH_DP * MobileWaveBlobCache.DENSITY).toInt()
        val expectedH = (MobileWaveBlobCache.HEIGHT_DP * MobileWaveBlobCache.DENSITY).toInt()
        assertEquals(expectedW, masks1.body.width)
        assertEquals(expectedH, masks1.body.height)
        assertEquals(expectedW, masks1.rim.width)
        assertEquals(expectedH, masks1.rim.height)

        val bodyPixels = IntArray(expectedW * expectedH)
        masks1.body.readPixels(bodyPixels)
        var visibleBody = 0
        for (px in bodyPixels) {
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            assertEquals(r, g, "Body mask must be monochrome")
            assertEquals(g, b, "Body mask must be monochrome")
            if (a == 0) {
                assertEquals(0, r, "Transparent body mask pixels must have zero luminance")
            } else {
                visibleBody++
            }
        }
        assertTrue(visibleBody > 10_000, "Body mask must contain the lit arch geometry")

        val rimPixels = IntArray(expectedW * expectedH)
        masks1.rim.readPixels(rimPixels)
        var visibleRim = 0
        for (px in rimPixels) {
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            assertEquals(r, g, "Rim mask must be monochrome")
            assertEquals(g, b, "Rim mask must be monochrome")
            if (a == 0) {
                assertEquals(0, r, "Transparent rim mask pixels must have zero luminance")
            } else {
                assertTrue(r >= 250, "Unpremultiplied rim highlight must be white (got r=$r, a=$a)")
                visibleRim++
            }
        }
        assertTrue(visibleRim > 100, "Rim mask must contain specular highlight pixels")

        // Distinct Winter colors remain vivid and reuse the exact same cached masks without thrashing.
        val tintA = MobileWaveBlobCache.tintFor(ApiRgbColor(200, 40, 60), isWinter = true)
        val tintB = MobileWaveBlobCache.tintFor(ApiRgbColor(40, 200, 80), isWinter = true)
        assertTrue(tintA != tintB)
        assertEquals(MobileWaveBlobCache.tintFor(ApiRgbColor(200, 40, 60), isWinter = false), tintA)
        assertEquals(WinterPalette.FallbackThemeRgb, MobileWaveBlobCache.tintFor(null, isWinter = true))
        assertSame(masks1, MobileWaveBlobCache.getOrCreateMasks())

        MobileWaveBlobCache.clear()
        assertNull(MobileWaveBlobCache.cachedMasksOrNull())
    }

    @Test
    fun mobileWaveBlobCacheRendersLitCircularOrbWithSoftLeftEdgeAndBottomDissolve() = runBlocking {
        MobileWaveBlobCache.clear()
        val masks = MobileWaveBlobCache.getOrCreateMasks()
        val w = masks.body.width
        val h = masks.body.height
        val bodyPixels = IntArray(w * h)
        val rimPixels = IntArray(w * h)
        masks.body.readPixels(bodyPixels)
        masks.rim.readPixels(rimPixels)

        fun alphaAt(pixels: IntArray, x: Int, y: Int): Int = (pixels[y * w + x] ushr 24) and 0xFF
        fun redAt(pixels: IntArray, x: Int, y: Int): Int = (pixels[y * w + x] ushr 16) and 0xFF

        // Bottom corners and bottom edge dissolve cleanly to zero alpha.
        assertEquals(0, alphaAt(bodyPixels, 0, h - 1), "Bottom-left corner must be transparent")
        assertEquals(0, alphaAt(bodyPixels, w - 1, h - 1), "Bottom-right corner must be transparent")
        assertEquals(0, alphaAt(bodyPixels, w / 2, h - 1), "Bottom center must dissolve to transparent")

        // Top corners are outside the circular orb.
        assertEquals(0, alphaAt(bodyPixels, 0, 0), "Top-left corner must be transparent")
        assertEquals(0, alphaAt(bodyPixels, w - 1, 0), "Top-right corner must be transparent")

        // Along the horizontal midline, right side is brighter than shadowed left side.
        val midY = (h * 0.45f).toInt()
        val leftLum = redAt(bodyPixels, (w * 0.20f).toInt(), midY)
        val rightLum = redAt(bodyPixels, (w * 0.80f).toInt(), midY)
        assertTrue(rightLum > leftLum + 40, "Lit right side ($rightLum) must be brighter than shadowed left ($leftLum)")

        // Specular rim highlight concentrates on the upper-right arc and is absent on the shadowed left half.
        var leftRimAlpha = 0L
        var rightRimAlpha = 0L
        for (py in 0 until h) {
            for (px in 0 until w) {
                val a = alphaAt(rimPixels, px, py)
                if (px < w / 2) leftRimAlpha += a else rightRimAlpha += a
            }
        }
        assertTrue(rightRimAlpha > leftRimAlpha * 5, "Right rim ($rightRimAlpha) must dominate left ($leftRimAlpha)")

        MobileWaveBlobCache.clear()
    }
}

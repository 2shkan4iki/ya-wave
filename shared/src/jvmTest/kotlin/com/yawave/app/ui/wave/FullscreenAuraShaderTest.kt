package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.Surface

class FullscreenAuraShaderTest {

    private val colorTop = Color(0.95f, 0.30f, 0.62f, 1f)
    private val colorMid = Color(0.55f, 0.28f, 0.95f, 1f)
    private val colorBot = Color(0.18f, 0.68f, 0.96f, 1f)

    private fun renderAuraToRgba(
        shader: FullscreenAuraGpuShader,
        size: Int,
        time: Float,
        beat: Float,
        opacity: Float = 0.9f,
        side: Float = size.toFloat(),
        top: Color = colorTop,
        mid: Color = colorMid,
        bot: Color = colorBot,
        topFadeStartY: Float = 0f,
        topFadeEndY: Float = 0f,
    ): ByteArray {
        val surface = Surface.makeRasterN32Premul(size, size)
        try {
            val skiaShader = (shader as SkiaFullscreenAuraGpuShader).buildSkiaShader(
                centerX = size / 2f,
                centerY = size / 2f,
                side = side,
                time = time,
                beat = beat,
                opacity = opacity,
                colorTop = top,
                colorMid = mid,
                colorBot = bot,
                topFadeStartY = topFadeStartY,
                topFadeEndY = topFadeEndY,
            )
            val paint = Paint().apply {
                this.shader = skiaShader
            }
            surface.canvas.drawRect(Rect.makeWH(size.toFloat(), size.toFloat()), paint)
            val image = surface.makeImageSnapshot()
            val dstInfo = ImageInfo(size, size, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            val bitmap = Bitmap().apply { allocPixels(dstInfo) }
            val ok = image.readPixels(bitmap, 0, 0)
            assertTrue(ok, "Failed to read pixels from Skia surface")
            val out = bitmap.readPixels(dstInfo, size * 4, 0, 0)
            assertNotNull(out, "Failed to extract RGBA bytes from Skia bitmap")
            bitmap.close()
            paint.close()
            skiaShader.close()
            image.close()
            return out
        } finally {
            surface.close()
        }
    }

    private data class FrameStats(
        val nonEmptyPixels: Int,
        val totalLuminance: Long,
        val totalAlpha: Long,
    )

    private fun analyzePremulFrame(rgba: ByteArray, size: Int): FrameStats {
        var nonEmpty = 0
        var totalLum = 0L
        var totalAlpha = 0L
        for (i in 0 until size * size) {
            val p = i * 4
            val r = rgba[p].toInt() and 0xFF
            val g = rgba[p + 1].toInt() and 0xFF
            val b = rgba[p + 2].toInt() and 0xFF
            val a = rgba[p + 3].toInt() and 0xFF
            if (a > 0) nonEmpty++
            assertTrue(
                r <= a + 1 && g <= a + 1 && b <= a + 1,
                "Premultiplied alpha violation at pixel $i: rgba=($r,$g,$b,$a)",
            )
            totalLum += (r + g + b)
            totalAlpha += a
        }
        return FrameStats(nonEmpty, totalLum, totalAlpha)
    }

    @Test
    fun skslCompilesCleanlyWithSkiaRuntimeEffect() {
        val effect = RuntimeEffect.makeForShader(FULLSCREEN_AURA_SKSL)
        assertNotNull(effect)
        effect.close()
    }

    @Test
    fun auraRendersLuminousCenterFeathersToTransparentCornersAndPulsesWithBeat() {
        val shader = createFullscreenAuraGpuShader()
        assertNotNull(shader, "Expected Skia FullscreenAuraGpuShader to compile on JVM")

        val size = 256
        val quietRgba = renderAuraToRgba(shader, size = size, time = 4.2f, beat = 0.0f)
        val beatRgba = renderAuraToRgba(shader, size = size, time = 4.2f, beat = 0.95f)

        val quietStats = analyzePremulFrame(quietRgba, size)
        val beatStats = analyzePremulFrame(beatRgba, size)

        // Substantial luminous aura rendered around center
        assertTrue(
            quietStats.nonEmptyPixels > size * size / 10,
            "Expected substantial visible aura pixels at beat=0, got ${quietStats.nonEmptyPixels}",
        )
        assertTrue(
            beatStats.nonEmptyPixels > quietStats.nonEmptyPixels,
            "Expected beat=0.95 to expand aura footprint (${beatStats.nonEmptyPixels} vs ${quietStats.nonEmptyPixels})",
        )
        assertTrue(
            beatStats.totalLuminance > (quietStats.totalLuminance * 1.25).toLong(),
            "Expected beat=0.95 to produce measurably brighter output (${beatStats.totalLuminance} vs ${quietStats.totalLuminance})",
        )

        // Far corners must feather cleanly to transparent (alpha == 0)
        val cornerIndices = listOf(
            0,
            size - 1,
            (size - 1) * size,
            size * size - 1,
        )
        for (idx in cornerIndices) {
            val quietCornerAlpha = quietRgba[idx * 4 + 3].toInt() and 0xFF
            val beatCornerAlpha = beatRgba[idx * 4 + 3].toInt() and 0xFF
            assertEquals(0, quietCornerAlpha, "Expected transparent corner at pixel $idx (quiet)")
            assertEquals(0, beatCornerAlpha, "Expected transparent corner at pixel $idx (beat)")
        }

        // Exact center pixel must remain luminous and valid
        val centerIdx = (size / 2) * size + (size / 2)
        val centerAlpha = beatRgba[centerIdx * 4 + 3].toInt() and 0xFF
        assertTrue(centerAlpha > 40, "Expected bright center alpha on beat, got $centerAlpha")

        // Time evolution produces distinct fluid frames
        val laterRgba = renderAuraToRgba(shader, size = size, time = 6.5f, beat = 0.95f)
        assertNotEquals(beatRgba.contentHashCode(), laterRgba.contentHashCode())
    }

    @Test
    fun auraHasAsymmetricFloatingSilhouetteAndPreservesSaturatedRedWithoutWashout() {
        val shader = createFullscreenAuraGpuShader()
        assertNotNull(shader)

        val size = 256
        val crimsonTop = Color(0.88f, 0.12f, 0.16f, 1f)
        val crimsonMid = Color(0.92f, 0.22f, 0.14f, 1f)
        val crimsonBot = Color(0.62f, 0.08f, 0.12f, 1f)

        val rgba = renderAuraToRgba(
            shader = shader,
            size = size,
            time = 3.7f,
            beat = 0.85f,
            top = crimsonTop,
            mid = crimsonMid,
            bot = crimsonBot,
        )

        // Verify non-radial asymmetric floating shape around the ring
        val half = size / 2
        val radius = 56
        val ringSamples = listOf(
            (half) * size + (half + radius),
            (half) * size + (half - radius),
            (half + radius) * size + (half),
            (half - radius) * size + (half),
        ).map { idx -> rgba[idx * 4 + 3].toInt() and 0xFF }
        val spread = (ringSamples.maxOrNull() ?: 0) - (ringSamples.minOrNull() ?: 0)
        assertTrue(
            spread > 15,
            "Expected asymmetric domain-warped floating silhouette around ring, got alphas=$ringSamples",
        )

        // Verify saturated red stays crimson/scarlet without washing to salmon-pink or blue
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var visibleCount = 0
        for (i in 0 until size * size) {
            val p = i * 4
            val a = rgba[p + 3].toInt() and 0xFF
            if (a >= 40) {
                sumR += rgba[p].toInt() and 0xFF
                sumG += rgba[p + 1].toInt() and 0xFF
                sumB += rgba[p + 2].toInt() and 0xFF
                visibleCount++
            }
        }
        assertTrue(visibleCount > 500, "Expected substantial visible red aura, got $visibleCount pixels")
        assertTrue(
            sumR > sumG * 22 / 10 && sumR > sumB * 22 / 10,
            "Expected saturated red without pink/blue washout, got sums R=$sumR G=$sumG B=$sumB",
        )
    }

    @Test
    fun verticalMaskClearsTopRegionAndFeathersSmoothlyIntoLowerHalf() {
        val shader = createFullscreenAuraGpuShader()
        assertNotNull(shader)

        val size = 256
        val fadeStartY = 96f
        val fadeEndY = 160f
        val rgba = renderAuraToRgba(
            shader = shader,
            size = size,
            time = 4.2f,
            beat = 0.85f,
            topFadeStartY = fadeStartY,
            topFadeEndY = fadeEndY,
        )
        analyzePremulFrame(rgba, size)

        // All pixels strictly above fadeStartY must be completely transparent (zero seam over cover art)
        for (y in 0 until fadeStartY.toInt()) {
            for (x in 0 until size) {
                val alpha = rgba[(y * size + x) * 4 + 3].toInt() and 0xFF
                assertEquals(0, alpha, "Expected alpha=0 above vertical mask at ($x,$y), got $alpha")
            }
        }

        // Pixels below fadeEndY near horizontal center must remain luminous
        val belowCenterAlpha = rgba[(180 * size + size / 2) * 4 + 3].toInt() and 0xFF
        assertTrue(belowCenterAlpha > 20, "Expected visible aura below vertical mask, got $belowCenterAlpha")
    }
}

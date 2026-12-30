package com.yawave.app.ui.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Surface

class ProgressiveEdgeBlurTest {

    private fun renderStripesWithEdgeBlur(
        width: Int = 160,
        height: Int = 240,
        topHeightPx: Float,
        bottomHeightPx: Float,
        topMaxRadiusPx: Float,
        bottomMaxRadiusPx: Float,
    ): ByteArray {
        val effect = RuntimeEffect.makeForShader(PROGRESSIVE_EDGE_BLUR_PYRAMID_SHADER)
        val builder = RuntimeShaderBuilder(effect)
        val srcSurface = Surface.makeRasterN32Premul(width, height)
        val dstSurface = Surface.makeRasterN32Premul(width, height)
        try {
            val whitePaint = Paint().apply { color = 0xFFFFFFFF.toInt() }
            val blackPaint = Paint().apply { color = 0xFF000000.toInt() }
            srcSurface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), blackPaint)
            for (x in 0 until width step 8) {
                srcSurface.canvas.drawRect(Rect.makeXYWH(x.toFloat(), 0f, 4f, height.toFloat()), whitePaint)
            }
            val srcImage = srcSurface.makeImageSnapshot()

            val filter = buildProgressiveEdgeBlurImageFilter(
                builder = builder,
                width = width.toFloat(),
                height = height.toFloat(),
                topHeightPx = topHeightPx,
                bottomHeightPx = bottomHeightPx,
                topMaxRadiusPx = topMaxRadiusPx,
                bottomMaxRadiusPx = bottomMaxRadiusPx,
            )
            assertNotNull(filter, "Expected non-null progressive edge blur ImageFilter")

            val filterPaint = Paint().apply { imageFilter = filter }
            dstSurface.canvas.drawImageRect(srcImage, Rect.makeWH(width.toFloat(), height.toFloat()), filterPaint)

            val outImage = dstSurface.makeImageSnapshot()
            val dstInfo = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            val bmp = Bitmap().apply { allocPixels(dstInfo) }
            assertTrue(outImage.readPixels(bmp, 0, 0))
            val bytes = bmp.readPixels(dstInfo, width * 4, 0, 0)!!

            bmp.close()
            outImage.close()
            filterPaint.close()
            filter.close()
            srcImage.close()
            whitePaint.close()
            blackPaint.close()
            return bytes
        } finally {
            srcSurface.close()
            dstSurface.close()
        }
    }

    private fun redChannel(bytes: ByteArray, width: Int, x: Int, y: Int): Int =
        bytes[(y * width + x) * 4].toInt() and 0xFF

    @Test
    fun shaderCompilesAndBlursTopAndBottomWhileKeepingMiddleSharp() {
        val width = 160
        val height = 240
        val bytes = renderStripesWithEdgeBlur(
            width = width,
            height = height,
            topHeightPx = 60f,
            bottomHeightPx = 60f,
            topMaxRadiusPx = 24f,
            bottomMaxRadiusPx = 24f,
        )

        // Middle region (y = 120): stripes must remain completely sharp (255 vs 0)
        val midWhite = redChannel(bytes, width, x = 41, y = 120)
        val midBlack = redChannel(bytes, width, x = 45, y = 120)
        assertTrue(midWhite > 245, "Expected sharp white stripe in middle, got $midWhite")
        assertTrue(midBlack < 10, "Expected sharp black stripe in middle, got $midBlack")

        // Top edge (y = 4): stripes heavily blurred toward mid-gray
        val topA = redChannel(bytes, width, x = 41, y = 4)
        val topB = redChannel(bytes, width, x = 45, y = 4)
        val topContrast = abs(topA - topB)
        assertTrue(topContrast < 35, "Expected heavily blurred top edge, got $topA vs $topB (contrast=$topContrast)")

        // Bottom edge (y = 235): stripes heavily blurred toward mid-gray
        val bottomA = redChannel(bytes, width, x = 41, y = 235)
        val bottomB = redChannel(bytes, width, x = 45, y = 235)
        val bottomContrast = abs(bottomA - bottomB)
        assertTrue(bottomContrast < 35, "Expected heavily blurred bottom edge, got $bottomA vs $bottomB (contrast=$bottomContrast)")

        // Progressive gradient check: contrast near middle of top band (y = 45) should be
        // strictly between the heavily blurred top edge (y = 4) and the sharp middle (y = 120).
        val topMidContrast = abs(redChannel(bytes, width, x = 41, y = 45) - redChannel(bytes, width, x = 45, y = 45))
        val sharpContrast = abs(midWhite - midBlack)
        assertTrue(
            topMidContrast > topContrast && topMidContrast < sharpContrast,
            "Expected progressive blur falloff at y=45: topContrast=$topContrast, topMidContrast=$topMidContrast, sharpContrast=$sharpContrast",
        )
    }

    @Test
    fun topOnlyBlurLeavesBottomSharp() {
        val width = 160
        val height = 240
        val bytes = renderStripesWithEdgeBlur(
            width = width,
            height = height,
            topHeightPx = 64f,
            bottomHeightPx = 0f,
            topMaxRadiusPx = 22f,
            bottomMaxRadiusPx = 0f,
        )

        val topContrast = abs(redChannel(bytes, width, 41, 4) - redChannel(bytes, width, 45, 4))
        assertTrue(topContrast < 35, "Expected blurred top edge, got contrast=$topContrast")

        val bottomWhite = redChannel(bytes, width, 41, 235)
        val bottomBlack = redChannel(bytes, width, 45, 235)
        assertTrue(bottomWhite > 245 && bottomBlack < 10, "Expected sharp bottom when bottomHeightPx=0, got $bottomWhite/$bottomBlack")
    }

    @Test
    fun returnsNullFilterWhenBothEdgesDisabled() {
        val effect = RuntimeEffect.makeForShader(PROGRESSIVE_EDGE_BLUR_PYRAMID_SHADER)
        val builder = RuntimeShaderBuilder(effect)
        val filter = buildProgressiveEdgeBlurImageFilter(
            builder = builder,
            width = 160f,
            height = 240f,
            topHeightPx = 0f,
            bottomHeightPx = 0f,
            topMaxRadiusPx = 20f,
            bottomMaxRadiusPx = 20f,
        )
        assertNull(filter)
    }
}

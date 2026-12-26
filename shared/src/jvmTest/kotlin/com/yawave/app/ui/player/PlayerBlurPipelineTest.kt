package com.yawave.app.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Surface

class PlayerBlurPipelineTest {

    @Test
    fun intArrayToImageBitmapRoundTripsArgbPixels() {
        val w = 4
        val h = 2
        val input = intArrayOf(
            0xFFFF0000.toInt(), // Red
            0xFF00FF00.toInt(), // Green
            0xFF0000FF.toInt(), // Blue
            0x80204060.toInt(), // Semi-transparent
            0xFF112233.toInt(),
            0xFFAABBCC.toInt(),
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
        )
        val bitmap = intArrayToImageBitmap(input, w, h)
        assertEquals(w, bitmap.width)
        assertEquals(h, bitmap.height)

        val out = IntArray(w * h)
        bitmap.readPixels(out)
        for (i in input.indices) {
            assertEquals(input[i], out[i], "Pixel mismatch at index $i: expected 0x${input[i].toUInt().toString(16)}, got 0x${out[i].toUInt().toString(16)}")
        }

        val pixelMap = bitmap.toPixelMap()
        assertEquals(Color(0xFFFF0000), pixelMap[0, 0])
        assertEquals(Color(0xFF00FF00), pixelMap[1, 0])
        assertEquals(Color(0xFF0000FF), pixelMap[2, 0])
    }

    @Test
    fun extractBottomAverageColorReadsOnlyBottomSlice() {
        val w = 100
        val h = 100
        // Top 70% bright red, bottom 30% rich blue
        val pixels = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < 70) 0xFFFF0000.toInt() else 0xFF103090.toInt()
        }
        val bitmap = intArrayToImageBitmap(pixels, w, h)
        val extracted = extractBottomAverageColor(bitmap, bottomFraction = 0.28f)
        val hsl = rgbToHsl(extracted.red, extracted.green, extracted.blue)

        assertTrue(extracted.blue > extracted.red, "Expected bottom blue to dominate over top red, got $extracted")
        assertTrue(hsl[2] <= 0.351f, "Expected lightness <= 0.35, got ${hsl[2]}")
        assertTrue(hsl[1] >= 0.399f, "Expected saturation >= 0.40, got ${hsl[1]}")
    }

    @Test
    fun createBlurredBottomAndFullBitmapsProduceDownscaledBlurredOutput() {
        val w = 360
        val h = 360
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x / 10 + y / 10) % 2 == 0) 0xFF101010.toInt() else 0xFFF0F0F0.toInt()
        }
        val src = intArrayToImageBitmap(pixels, w, h)

        val bottomBlur = createBlurredBottomBitmap(src, startYFraction = 0.55f, blurRadius = 24, maxWidth = 180)
        assertNotNull(bottomBlur)
        assertEquals(180, bottomBlur.width)
        assertEquals(108, bottomBlur.height)

        val bottomPixels = IntArray(bottomBlur.width * bottomBlur.height)
        bottomBlur.readPixels(bottomPixels)
        val centerLuma = bottomPixels[(54 * bottomBlur.width) + 90] and 0xFF
        assertTrue(centerLuma in 70..190, "Expected heavily blurred checkerboard near mid-gray, got $centerLuma")

        // Verify 3:4 center-crop discards outer horizontal bands on wide artwork
        val wideW = 400
        val wideH = 200
        val widePixels = IntArray(wideW * wideH) { idx ->
            val x = idx % wideW
            // Center 3:4 crop of 400x200 is width 150 (x in 125..275)
            if (x in 125 until 275) 0xFF1040C0.toInt() else 0xFFC02010.toInt()
        }
        val wideSrc = intArrayToImageBitmap(widePixels, wideW, wideH)
        val wideBlur = createBlurredBottomBitmap(wideSrc, startYFraction = 0.55f, blurRadius = 12, maxWidth = 150)
        assertNotNull(wideBlur)
        assertEquals(150, wideBlur.width)
        assertEquals(90, wideBlur.height)
        val wideOut = IntArray(wideBlur.width * wideBlur.height)
        wideBlur.readPixels(wideOut)
        val samplePixel = wideOut[(45 * wideBlur.width) + 75]
        val sampleR = (samplePixel ushr 16) and 0xFF
        val sampleB = samplePixel and 0xFF
        assertTrue(sampleB > sampleR + 100, "Expected 3:4 center-cropped blue region, got R=$sampleR B=$sampleB")

        val fullBlur = createBlurredFullBitmap(src, blurRadius = 28, maxWidth = 140)
        assertNotNull(fullBlur)
        assertEquals(140, fullBlur.width)
        assertEquals(140, fullBlur.height)
    }

    @Test
    fun progressiveBottomBlurShaderCompilesAndBlursBottomOnly() {
        val effect = RuntimeEffect.makeForShader(PROGRESSIVE_BOTTOM_BLUR_SHADER)
        val builder = RuntimeShaderBuilder(effect)
        val size = 120

        val srcSurface = Surface.makeRasterN32Premul(size, size)
        val dstSurface = Surface.makeRasterN32Premul(size, size)
        try {
            // Draw sharp vertical black/white stripes on srcSurface
            val whitePaint = Paint().apply { color = 0xFFFFFFFF.toInt() }
            val blackPaint = Paint().apply { color = 0xFF000000.toInt() }
            srcSurface.canvas.drawRect(Rect.makeWH(size.toFloat(), size.toFloat()), blackPaint)
            for (x in 0 until size step 8) {
                srcSurface.canvas.drawRect(Rect.makeXYWH(x.toFloat(), 0f, 4f, size.toFloat()), whitePaint)
            }
            val srcImage = srcSurface.makeImageSnapshot()

            builder.uniform("resolution", size.toFloat(), size.toFloat())
            builder.uniform("startYFraction", 0.55f)
            builder.uniform("maxRadius", 30f)
            val filter = ImageFilter.makeRuntimeShader(builder, "content", null)
            val filterPaint = Paint().apply { imageFilter = filter }

            dstSurface.canvas.drawImageRect(srcImage, Rect.makeWH(size.toFloat(), size.toFloat()), filterPaint)

            val outImage = dstSurface.makeImageSnapshot()
            val dstInfo = ImageInfo(size, size, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            val bmp = Bitmap().apply { allocPixels(dstInfo) }
            assertTrue(outImage.readPixels(bmp, 0, 0))
            val bytes = bmp.readPixels(dstInfo, size * 4, 0, 0)!!

            // Top row (y = 10 < 0.55 * 120 = 66): stripes remain sharp (0 and 255)
            val topWhite = bytes[(10 * size + 1) * 4].toInt() and 0xFF
            val topBlack = bytes[(10 * size + 5) * 4].toInt() and 0xFF
            assertTrue(topWhite > 240, "Expected sharp white stripe in top region, got $topWhite")
            assertTrue(topBlack < 15, "Expected sharp black stripe in top region, got $topBlack")

            // Bottom row (y = 110): stripes heavily blurred toward mid-gray (~128)
            val bottomSampleA = bytes[(110 * size + 40) * 4].toInt() and 0xFF
            val bottomSampleB = bytes[(110 * size + 44) * 4].toInt() and 0xFF
            assertTrue(abs(bottomSampleA - bottomSampleB) < 40, "Expected blurred bottom region, got $bottomSampleA vs $bottomSampleB")

            bmp.close()
            outImage.close()
            filterPaint.close()
            filter.close()
            srcImage.close()
            whitePaint.close()
            blackPaint.close()
        } finally {
            srcSurface.close()
            dstSurface.close()
        }
    }
}

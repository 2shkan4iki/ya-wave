package com.yawave.app.ui.player

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Surface

class DepthDissolveEffectTest {

    private fun renderSplitLuminanceTest(
        shaderSource: String,
        configureUniforms: (RuntimeShaderBuilder) -> Unit,
        blurSigma: Float = 0f,
    ): ByteArray {
        val width = 64
        val height = 32
        val effect = RuntimeEffect.makeForShader(shaderSource)
        assertNotNull(effect)
        val builder = RuntimeShaderBuilder(effect)
        val srcSurface = Surface.makeRasterN32Premul(width, height)
        val dstSurface = Surface.makeRasterN32Premul(width, height)
        val darkPaint = Paint().apply { color = 0xFF181818.toInt() }
        val brightPaint = Paint().apply { color = 0xFFF5F5F5.toInt() }
        try {
            srcSurface.canvas.drawRect(Rect.makeXYWH(0f, 0f, width / 2f, height.toFloat()), darkPaint)
            srcSurface.canvas.drawRect(Rect.makeXYWH(width / 2f, 0f, width / 2f, height.toFloat()), brightPaint)
            val srcImage = srcSurface.makeImageSnapshot()
            val blur = if (blurSigma > 0f) {
                ImageFilter.makeBlur(blurSigma, blurSigma, FilterTileMode.CLAMP, null, null)
            } else {
                null
            }
            configureUniforms(builder)
            val filter = ImageFilter.makeRuntimeShader(
                runtimeShaderBuilder = builder,
                shaderNames = arrayOf("content"),
                inputs = arrayOf<ImageFilter?>(blur),
            )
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
            blur?.close()
            srcImage.close()
            return bytes
        } finally {
            builder.close()
            darkPaint.close()
            brightPaint.close()
            srcSurface.close()
            dstSurface.close()
        }
    }

    private fun alphaChannel(bytes: ByteArray, x: Int, y: Int, width: Int = 64): Int =
        bytes[(y * width + x) * 4 + 3].toInt() and 0xFF

    @Test
    fun outgoingShaderCompilesAndPreservesBrightContoursLongerThanDarkRegions() {
        val bytes = renderSplitLuminanceTest(
            shaderSource = DEPTH_DISSOLVE_OUTGOING_SHADER,
            configureUniforms = {
                it.uniform("dissolve", 0.65f)
                it.uniform("overallAlpha", 0.50f)
            },
            blurSigma = 2.5f,
        )
        val darkAlpha = alphaChannel(bytes, x = 8, y = 16)
        val brightAlpha = alphaChannel(bytes, x = 56, y = 16)
        assertTrue(darkAlpha in 40..130, "Expected attenuated dark alpha, got $darkAlpha")
        assertTrue(brightAlpha > darkAlpha + 40, "Expected bright contours to linger longer: dark=$darkAlpha, bright=$brightAlpha")
    }

    @Test
    fun highlightBloomShaderCompilesAndEmergesBrightHighlightsFirst() {
        val bytes = renderSplitLuminanceTest(
            shaderSource = DEPTH_DISSOLVE_HIGHLIGHT_BLOOM_SHADER,
            configureUniforms = {
                it.uniform("progress", 0.25f)
                it.uniform("intensity", 0.50f)
            },
            blurSigma = 2.0f,
        )
        val darkAlpha = alphaChannel(bytes, x = 8, y = 16)
        val brightAlpha = alphaChannel(bytes, x = 56, y = 16)
        assertTrue(darkAlpha <= 5, "Expected dark region suppressed early in bloom, got $darkAlpha")
        assertTrue(brightAlpha >= 90, "Expected bright highlights to bloom through first, got $brightAlpha")
    }
}

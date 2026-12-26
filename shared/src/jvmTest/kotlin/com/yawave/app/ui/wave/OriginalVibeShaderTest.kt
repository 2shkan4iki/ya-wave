package com.yawave.app.ui.wave

import com.yawave.app.network.model.RgbColor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

class OriginalVibeShaderTest {

    private fun renderGpuShaderToRgba(
        shader: OriginalVibeGpuShader,
        uniforms: VibeUniforms,
        size: Int,
        opacity: Float = 0.8f,
    ): ByteArray {
        val surface = Surface.makeRasterN32Premul(size, size)
        try {
            val skiaShader = (shader as SkiaOriginalVibeGpuShader).buildSkiaShader(
                uniforms = uniforms,
                centerX = size / 2f,
                centerY = size / 2f,
                side = size.toFloat(),
                opacity = opacity,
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

    @Test
    fun gpuVibeShaderCompilesRendersNativeHighResAndAnimatesWithBeat() {
        val shader = createOriginalVibeGpuShader()
        assertNotNull(shader, "Expected Skia RuntimeEffect GPU shader to compile cleanly on JVM")

        val state = VibeWorkerState(initialTime = 12.5)
        val uniforms = VibeUniforms()
        state.setPalette(VibePalette.DEFAULT)
        state.setPlaying(true)
        state.step(16.67, uniforms, beatLevel = 0.85f, beatReactive = true)

        val size = 256
        val rgba1 = renderGpuShaderToRgba(shader, uniforms, size)
        var nonEmpty = 0
        for (i in 0 until size * size) {
            val p = i * 4
            val r = rgba1[p].toInt() and 0xFF
            val g = rgba1[p + 1].toInt() and 0xFF
            val b = rgba1[p + 2].toInt() and 0xFF
            val a = rgba1[p + 3].toInt() and 0xFF
            if (a > 0) nonEmpty++
            assertTrue(
                r <= a + 1 && g <= a + 1 && b <= a + 1,
                "GPU shader premultiplied alpha violation at pixel $i: rgba=($r,$g,$b,$a)",
            )
        }
        assertTrue(nonEmpty > size * size / 8, "Expected substantial visible wave pixels, got $nonEmpty")

        // Advance time + change palette + beat -> pixels must evolve
        state.setPalette(VibePalette.fromRgb(RgbColor(40, 190, 255)))
        repeat(10) { state.step(16.67, uniforms, beatLevel = 0.25f, beatReactive = true) }
        val rgba2 = renderGpuShaderToRgba(shader, uniforms, size)
        assertNotEquals(rgba1.contentHashCode(), rgba2.contentHashCode(), "GPU shader frame should evolve over time")
    }

    @Test
    fun gpuVibeShaderMatchesCpuReferenceRendererInCoordinatesAndColor() {
        val shader = createOriginalVibeGpuShader()
        assertNotNull(shader, "Expected Skia GPU shader on JVM")

        val size = 128
        val state = VibeWorkerState(initialTime = 24.0)
        val uniforms = VibeUniforms()
        state.setPalette(VibePalette.DEFAULT)
        state.setPlaying(true)
        repeat(20) { state.step(33.33, uniforms) }
        state.step(16.67, uniforms, beatLevel = 0.6f, beatReactive = true)

        val cpuRenderer = OriginalVibeRenderer(res = size, grid = 1)
        cpuRenderer.renderFrame(uniforms)
        val cpuRgba = cpuRenderer.rgbaBuffer
        val gpuRgba = renderGpuShaderToRgba(shader, uniforms, size)

        var totalAbsDiff = 0L
        var channelCount = 0L
        var overlappingVisible = 0
        for (i in 0 until size * size) {
            val p = i * 4
            val ca = cpuRgba[p + 3].toInt() and 0xFF
            val ga = gpuRgba[p + 3].toInt() and 0xFF
            if (ca > 10 && ga > 10) overlappingVisible++
            for (c in 0..3) {
                totalAbsDiff += abs((cpuRgba[p + c].toInt() and 0xFF) - (gpuRgba[p + c].toInt() and 0xFF))
                channelCount++
            }
        }
        val meanAbsDiff = totalAbsDiff.toDouble() / channelCount.toDouble()
        assertTrue(
            overlappingVisible > size * size / 8,
            "Expected GPU and CPU renderers to overlap on visible wave pixels (got $overlappingVisible)",
        )
        assertTrue(
            meanAbsDiff < 6.0,
            "Expected GPU shader to closely match CPU reference renderer (meanAbsDiff=$meanAbsDiff)",
        )
    }

    @Test
    fun gpuVibeShaderHandlesExactCenterPixelAndExtremeLikeBeatWithoutNanOrClipping() {
        val shader = createOriginalVibeGpuShader()
        assertNotNull(shader, "Expected Skia GPU shader on JVM")

        val state = VibeWorkerState(initialTime = 18.0)
        val uniforms = VibeUniforms()
        state.setPalette(VibePalette.DEFAULT)
        state.setPlaying(true)
        state.triggerLike()
        repeat(6) { state.step(16.67, uniforms, beatLevel = 1.0f, beatReactive = true) }

        // Odd size ensures pixel (64, 64) lands on exact center (ux == 0, uy == 0)
        val size = 129
        val rgba = renderGpuShaderToRgba(shader, uniforms, size)
        val centerOffset = (64 * size + 64) * 4
        val ca = rgba[centerOffset + 3].toInt() and 0xFF
        val cr = rgba[centerOffset].toInt() and 0xFF
        val cg = rgba[centerOffset + 1].toInt() and 0xFF
        val cb = rgba[centerOffset + 2].toInt() and 0xFF
        assertTrue(ca > 0, "Exact center pixel (ux=0, uy=0) must not turn transparent/NaN: rgba=($cr,$cg,$cb,$ca)")
        assertTrue(cr <= ca + 1 && cg <= ca + 1 && cb <= ca + 1, "Premul invariant failed at center")
    }

    @Test
    fun computeVibeBoundingRectClampsTightlyAndExpandsWithBeat() {
        val idleUniforms = VibeUniforms()
        val idleReach = computeVibeShaderMaxLen(idleUniforms)
        assertTrue(idleReach in 1.95f..2.05f, "Expected idle maxReach ~1.99, got $idleReach")

        val idleRect = computeVibeBoundingRect(
            canvasW = 1920f,
            canvasH = 1080f,
            centerX = 960f,
            centerY = 540f,
            side = 1000f,
            uniforms = idleUniforms,
        )
        assertFalse(idleRect.isEmpty, "Centered wave should have non-empty bounding rect")
        assertTrue(idleRect.left > 500f && idleRect.right < 1420f, "Expected tight horizontal bounds, got $idleRect")
        assertTrue(idleRect.top > 100f && idleRect.bottom < 980f, "Expected tight vertical bounds, got $idleRect")

        val beatUniforms = VibeUniforms(audio = floatArrayOf(0.5f, 0.2f, 0.1f))
        val beatRect = computeVibeBoundingRect(
            canvasW = 1920f,
            canvasH = 1080f,
            centerX = 960f,
            centerY = 540f,
            side = 1000f,
            uniforms = beatUniforms,
        )
        assertTrue(beatRect.width > idleRect.width, "Beat-reactive wave should expand bounding rect")

        // Completely off-screen wave should produce an empty bounding rect
        val offScreen = computeVibeBoundingRect(
            canvasW = 800f,
            canvasH = 600f,
            centerX = -2000f,
            centerY = -2000f,
            side = 400f,
            uniforms = idleUniforms,
        )
        assertTrue(offScreen.isEmpty, "Off-screen wave must yield empty bounding rect")

        // Zero-sized canvas must yield empty bounding rect
        val emptyCanvas = computeVibeBoundingRect(0f, 600f, 400f, 300f, 400f, idleUniforms)
        assertEquals(0f, emptyCanvas.width)
        assertTrue(emptyCanvas.isEmpty)
    }

    @Test
    fun skiaDownscaledDrawPathMatchesFullResAndPreservesPremul() {
        val shader = createOriginalVibeGpuShader() as? SkiaOriginalVibeGpuShader
        assertNotNull(shader, "Expected SkiaOriginalVibeGpuShader on JVM")

        val state = VibeWorkerState(initialTime = 16.0)
        val uniforms = VibeUniforms()
        state.setPalette(VibePalette.DEFAULT)
        state.setPlaying(true)
        state.step(16.67, uniforms, beatLevel = 0.55f, beatReactive = true)

        val width = 560
        val height = 480
        val centerX = 280f
        val centerY = 240f
        val side = 620f

        // Render via downscaled ImageFilter drawOnCanvas path
        val downscaledRgba = ByteArray(width * height * 4)
        Surface.makeRasterN32Premul(width, height).use { surface ->
            shader.drawOnCanvas(
                canvas = surface.canvas,
                canvasW = width.toFloat(),
                canvasH = height.toFloat(),
                uniforms = uniforms,
                centerX = centerX,
                centerY = centerY,
                side = side,
                opacity = 0.8f,
            )
            surface.makeImageSnapshot().use { image ->
                val dstInfo = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
                Bitmap().apply { allocPixels(dstInfo) }.use { bitmap ->
                    assertTrue(image.readPixels(bitmap, 0, 0))
                    val bytes = bitmap.readPixels(dstInfo, width * 4, 0, 0)
                    assertNotNull(bytes)
                    bytes.copyInto(downscaledRgba)
                }
            }
        }

        // Render full-resolution reference directly via buildSkiaShader
        val fullResRgba = ByteArray(width * height * 4)
        Surface.makeRasterN32Premul(width, height).use { surface ->
            shader.buildSkiaShader(uniforms, centerX, centerY, side, 0.8f).use { skiaShader ->
                Paint().apply { this.shader = skiaShader }.use { paint ->
                    surface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), paint)
                }
            }
            surface.makeImageSnapshot().use { image ->
                val dstInfo = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
                Bitmap().apply { allocPixels(dstInfo) }.use { bitmap ->
                    assertTrue(image.readPixels(bitmap, 0, 0))
                    val bytes = bitmap.readPixels(dstInfo, width * 4, 0, 0)
                    assertNotNull(bytes)
                    bytes.copyInto(fullResRgba)
                }
            }
        }

        var totalAbsDiff = 0L
        var channelCount = 0L
        var nonEmpty = 0
        for (i in 0 until width * height) {
            val p = i * 4
            val dr = downscaledRgba[p].toInt() and 0xFF
            val dg = downscaledRgba[p + 1].toInt() and 0xFF
            val db = downscaledRgba[p + 2].toInt() and 0xFF
            val da = downscaledRgba[p + 3].toInt() and 0xFF
            if (da > 0) nonEmpty++
            assertTrue(
                dr <= da + 1 && dg <= da + 1 && db <= da + 1,
                "Downscaled draw premul violation at pixel $i: rgba=($dr,$dg,$db,$da)",
            )
            for (c in 0..3) {
                totalAbsDiff += abs((downscaledRgba[p + c].toInt() and 0xFF) - (fullResRgba[p + c].toInt() and 0xFF))
                channelCount++
            }
        }
        val meanAbsDiff = totalAbsDiff.toDouble() / channelCount.toDouble()
        assertTrue(nonEmpty > width * height / 10, "Expected visible wave in downscaled draw, got $nonEmpty")
        assertTrue(
            meanAbsDiff < 4.0,
            "Expected downscaled ImageFilter path to closely match full-res shader (meanAbsDiff=$meanAbsDiff)",
        )
    }
}

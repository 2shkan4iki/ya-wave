package com.yawave.app.ui.assets

import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yawave.app.network.HttpClientFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.CubicResampler
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

class HighQualitySkiaDecoderTest {

    @Test
    fun downscaledRasterImageUsesFilteredMipmapsInsteadOfNearestNeighbor() = runTest {
        // Create a 200x200 high-contrast 2x2 black/white checkerboard PNG
        val srcSize = 200
        val surface = Surface.makeRasterN32Premul(srcSize, srcSize)
        val whitePaint = Paint().apply { color = 0xFFFFFFFF.toInt() }
        val blackPaint = Paint().apply { color = 0xFF000000.toInt() }
        surface.canvas.drawRect(Rect.makeWH(srcSize.toFloat(), srcSize.toFloat()), blackPaint)
        for (y in 0 until srcSize step 2) {
            for (x in 0 until srcSize step 2) {
                if (((x / 2) + (y / 2)) % 2 == 0) {
                    surface.canvas.drawRect(Rect.makeXYWH(x.toFloat(), y.toFloat(), 2f, 2f), whitePaint)
                }
            }
        }
        val pngBytes = assertNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)?.bytes)

        val client = HttpClientFactory.create()
        try {
            val loader = createYaWaveImageLoader(PlatformContext.INSTANCE, client)
            val request = ImageRequest.Builder(PlatformContext.INSTANCE)
                .data(pngBytes)
                .size(44, 44)
                .build()
            val result = loader.execute(request)
            assertIs<SuccessResult>(result)
            assertEquals(44, result.image.width)
            assertEquals(44, result.image.height)

            val outSurface = Surface.makeRasterN32Premul(44, 44)
            result.image.draw(outSurface.canvas)
            val bmp = Bitmap().apply { allocN32Pixels(44, 44) }
            outSurface.readPixels(bmp, 0, 0)

            var midGrayPixels = 0
            for (y in 0 until 44) {
                for (x in 0 until 44) {
                    val r = (bmp.getColor(x, y) ushr 16) and 0xFF
                    if (r in 32..223) {
                        midGrayPixels++
                    }
                }
            }
            // Nearest-neighbor produces 0 mid-gray pixels (only 0 or 255); trilinear mipmapping averages to ~127 gray.
            assertTrue(
                midGrayPixels > 44 * 44 / 2,
                "Expected anti-aliased mid-gray pixels from mipmapped downscaling, got only $midGrayPixels/${44 * 44}",
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun downscaled200To40ThroughImageLoaderUsesTrueMipmaps() = runTest {
        val srcImage = createCheckerboardImage(200)
        val pngBytes = try {
            assertNotNull(srcImage.encodeToData(EncodedImageFormat.PNG)?.bytes)
        } finally {
            srcImage.close()
        }

        val client = HttpClientFactory.create()
        try {
            val loader = createYaWaveImageLoader(PlatformContext.INSTANCE, client)
            val request = ImageRequest.Builder(PlatformContext.INSTANCE)
                .data(pngBytes)
                .size(40, 40)
                .build()
            val result = loader.execute(request)
            assertIs<SuccessResult>(result)
            assertEquals(40, result.image.width)
            assertEquals(40, result.image.height)

            val outSurface = Surface.makeRasterN32Premul(40, 40)
            try {
                result.image.draw(outSurface.canvas)
                val bmp = Bitmap().apply { allocN32Pixels(40, 40) }
                outSurface.readPixels(bmp, 0, 0)

                var midGrayPixels = 0
                var minR = 255
                var maxR = 0
                for (y in 0 until 40) {
                    for (x in 0 until 40) {
                        val r = (bmp.getColor(x, y) ushr 16) and 0xFF
                        if (r < minR) minR = r
                        if (r > maxR) maxR = r
                        if (r in 32..223) midGrayPixels++
                    }
                }
                assertEquals(
                    40 * 40,
                    midGrayPixels,
                    "Expected all 1600 pixels to be anti-aliased mid-gray under strict=false mipmaps, got $midGrayPixels/1600 (minR=$minR, maxR=$maxR)",
                )
                assertTrue(
                    minR >= 96 && maxR <= 160,
                    "Expected tight mid-gray band [96..160] from trilinear mipmaps, got [$minR..$maxR]",
                )
            } finally {
                outSurface.close()
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun mediumFilterMipmapAntiAliasesDownscaleWhileHighCubicAliases() {
        val srcSize = 200
        val dstSize = 40
        val totalPixels = dstSize * dstSize
        val srcImage = createCheckerboardImage(srcSize)
        try {
            // (a) Single-stage 200 -> 40 with strict = false: mipmap modes anti-alias all pixels,
            // while CubicResampler(1/3, 1/3) (FilterQuality.High) still aliases without mipmaps.
            val nearestMipMidGray = countPixelsInRedRange(
                srcImage = srcImage,
                dstSize = dstSize,
                samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.NEAREST),
                strict = false,
                redRange = 32..223,
            )
            val linearMipMidGray = countPixelsInRedRange(
                srcImage = srcImage,
                dstSize = dstSize,
                samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                strict = false,
                redRange = 32..223,
            )
            val highCubicMidGray = countPixelsInRedRange(
                srcImage = srcImage,
                dstSize = dstSize,
                samplingMode = CubicResampler(1f / 3f, 1f / 3f),
                strict = false,
                redRange = 32..223,
            )

            assertEquals(
                totalPixels,
                nearestMipMidGray,
                "Expected FilterMipmap(LINEAR, NEAREST) with strict=false to anti-alias all $totalPixels pixels, got $nearestMipMidGray/$totalPixels",
            )
            assertEquals(
                totalPixels,
                linearMipMidGray,
                "Expected FilterMipmap(LINEAR, LINEAR) with strict=false to anti-alias all $totalPixels pixels, got $linearMipMidGray/$totalPixels",
            )
            assertTrue(
                highCubicMidGray <= totalPixels / 2,
                "Expected CubicResampler(1/3, 1/3) (FilterQuality.High) to alias without mipmaps, but got $highCubicMidGray/$totalPixels mid-gray pixels",
            )

            // (b) Two-stage real pipeline: HighQualitySkiaDecoder 200 -> 80 (trilinear, strict = false)
            // followed by Compose SkiaBackedCanvas 80 -> 40 (FilterQuality.Medium, strict = true).
            val preDownscaled = downscaleToImage(
                srcImage = srcImage,
                dstSize = 80,
                samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                strict = false,
            )
            try {
                val twoStageSmoothPixels = countPixelsInRedRange(
                    srcImage = preDownscaled,
                    dstSize = dstSize,
                    samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.NEAREST),
                    strict = true,
                    redRange = 96..160,
                )
                assertEquals(
                    totalPixels,
                    twoStageSmoothPixels,
                    "Expected two-stage 200->80->40 pipeline to yield $totalPixels smooth mid-gray pixels [96..160], got $twoStageSmoothPixels/$totalPixels",
                )
            } finally {
                preDownscaled.close()
            }
        } finally {
            srcImage.close()
        }
    }

    private fun createCheckerboardImage(size: Int): SkiaImage {
        val surface = Surface.makeRasterN32Premul(size, size)
        try {
            val whitePaint = Paint().apply { color = 0xFFFFFFFF.toInt() }
            val blackPaint = Paint().apply { color = 0xFF000000.toInt() }
            surface.canvas.drawRect(Rect.makeWH(size.toFloat(), size.toFloat()), blackPaint)
            for (y in 0 until size step 2) {
                for (x in 0 until size step 2) {
                    if (((x / 2) + (y / 2)) % 2 == 0) {
                        surface.canvas.drawRect(Rect.makeXYWH(x.toFloat(), y.toFloat(), 2f, 2f), whitePaint)
                    }
                }
            }
            return surface.makeImageSnapshot()
        } finally {
            surface.close()
        }
    }

    private fun downscaleToImage(
        srcImage: SkiaImage,
        dstSize: Int,
        samplingMode: SamplingMode,
        strict: Boolean,
    ): SkiaImage {
        val outSurface = Surface.makeRasterN32Premul(dstSize, dstSize)
        try {
            outSurface.canvas.drawImageRect(
                image = srcImage,
                src = Rect.makeWH(srcImage.width.toFloat(), srcImage.height.toFloat()),
                dst = Rect.makeWH(dstSize.toFloat(), dstSize.toFloat()),
                samplingMode = samplingMode,
                paint = null,
                strict = strict,
            )
            return outSurface.makeImageSnapshot()
        } finally {
            outSurface.close()
        }
    }

    private fun countPixelsInRedRange(
        srcImage: SkiaImage,
        dstSize: Int,
        samplingMode: SamplingMode,
        strict: Boolean,
        redRange: IntRange,
    ): Int {
        val outSurface = Surface.makeRasterN32Premul(dstSize, dstSize)
        try {
            outSurface.canvas.drawImageRect(
                image = srcImage,
                src = Rect.makeWH(srcImage.width.toFloat(), srcImage.height.toFloat()),
                dst = Rect.makeWH(dstSize.toFloat(), dstSize.toFloat()),
                samplingMode = samplingMode,
                paint = null,
                strict = strict,
            )
            val bmp = Bitmap().apply { allocN32Pixels(dstSize, dstSize) }
            outSurface.readPixels(bmp, 0, 0)
            var matchingPixels = 0
            for (y in 0 until dstSize) {
                for (x in 0 until dstSize) {
                    val r = (bmp.getColor(x, y) ushr 16) and 0xFF
                    if (r in redRange) {
                        matchingPixels++
                    }
                }
            }
            return matchingPixels
        } finally {
            outSurface.close()
        }
    }
}

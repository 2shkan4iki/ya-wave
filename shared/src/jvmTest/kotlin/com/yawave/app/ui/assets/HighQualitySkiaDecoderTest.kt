package com.yawave.app.ui.assets

import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yawave.app.network.HttpClientFactory
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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
}

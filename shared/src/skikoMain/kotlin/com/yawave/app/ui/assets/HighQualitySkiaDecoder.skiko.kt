package com.yawave.app.ui.assets

import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.use

/**
 * High-quality Skia image decoder using bicubic/mipmapped downscaling for crisp covers on Skiko platforms.
 */
internal class HighQualitySkiaDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    override suspend fun decode(): DecodeResult {
        val buffered = source.source()
        val bytes = try {
            buffered.readByteArray()
        } finally {
            buffered.close()
        }
        val skiaImage = SkiaImage.makeFromEncoded(bytes)
        val bitmap: Bitmap
        val isSampled: Boolean
        try {
            val srcW = skiaImage.width
            val srcH = skiaImage.height
            val dst = DecodeUtils.computeDstSize(
                srcWidth = srcW,
                srcHeight = srcH,
                targetSize = options.size,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            var multiplier = DecodeUtils.computeSizeMultiplier(
                srcWidth = srcW,
                srcHeight = srcH,
                dstWidth = dst.first,
                dstHeight = dst.second,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            if (options.precision == Precision.INEXACT) {
                multiplier = multiplier.coerceAtMost(1.0)
            }
            val outW = (multiplier * srcW).toInt().coerceAtLeast(1)
            val outH = (multiplier * srcH).toInt().coerceAtLeast(1)
            bitmap = Bitmap()
            bitmap.allocN32Pixels(outW, outH)
            Canvas(bitmap).use { canvas ->
                canvas.drawImageRect(
                    image = skiaImage,
                    src = Rect.makeWH(srcW.toFloat(), srcH.toFloat()),
                    dst = Rect.makeWH(outW.toFloat(), outH.toFloat()),
                    samplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                    paint = null,
                    // Skia's kStrict_SrcRectConstraint (strict = true) disables mipmap generation/sampling;
                    // src here is always the full image bounds, so strict = false is safe and enables true mipmaps.
                    strict = false,
                )
            }
            bitmap.setImmutable()
            isSampled = bitmap.width < srcW || bitmap.height < srcH
        } finally {
            skiaImage.close()
        }
        return DecodeResult(
            image = bitmap.asImage(),
            isSampled = isSampled,
        )
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            if (result.mimeType?.equals("image/svg+xml", ignoreCase = true) == true) {
                return null
            }
            return HighQualitySkiaDecoder(result.source, options)
        }
    }
}

package com.yawave.app.ui.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import org.jetbrains.skia.Bitmap as SkiaBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

actual fun ImageRequest.Builder.disableHardwareBitmaps(): ImageRequest.Builder = this

actual fun Image.toReadableImageBitmap(): ImageBitmap? =
    runCatching { this.toBitmap().asComposeImageBitmap() }.getOrNull()

actual fun needsCpuBlurFallback(): Boolean = false

internal actual fun intArrayToImageBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val bytes = ByteArray(safeW * safeH * 4)
    var outIdx = 0
    val count = minOf(pixels.size, safeW * safeH)
    for (i in 0 until count) {
        val argb = pixels[i]
        bytes[outIdx++] = (argb and 0xFF).toByte()
        bytes[outIdx++] = ((argb ushr 8) and 0xFF).toByte()
        bytes[outIdx++] = ((argb ushr 16) and 0xFF).toByte()
        bytes[outIdx++] = ((argb ushr 24) and 0xFF).toByte()
    }
    val info = ImageInfo(safeW, safeH, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    return SkiaBitmap().apply {
        if (!installPixels(info, bytes, safeW * 4)) {
            allocPixels(info)
        }
        setImmutable()
    }.asComposeImageBitmap()
}

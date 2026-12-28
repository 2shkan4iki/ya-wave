package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

actual fun createPremulRgbaBitmap(width: Int, height: Int, rgbaPremulBytes: ByteArray): ImageBitmap {
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
    return Bitmap().apply {
        if (!installPixels(info, rgbaPremulBytes, width * 4)) {
            allocPixels(info)
        }
        setImmutable()
    }.asComposeImageBitmap()
}

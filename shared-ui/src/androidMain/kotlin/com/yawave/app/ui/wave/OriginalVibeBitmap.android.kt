package com.yawave.app.ui.wave

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

actual fun createPremulRgbaBitmap(width: Int, height: Int, rgbaPremulBytes: ByteArray): ImageBitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgbaPremulBytes))
    return bmp.asImageBitmap()
}

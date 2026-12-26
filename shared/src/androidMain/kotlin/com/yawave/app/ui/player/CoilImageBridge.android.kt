package com.yawave.app.ui.player

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap

actual fun ImageRequest.Builder.disableHardwareBitmaps(): ImageRequest.Builder =
    allowHardware(false)

actual fun Image.toReadableImageBitmap(): ImageBitmap? = runCatching {
    val bmp = this.toBitmap()
    if (bmp.isRecycled) return@runCatching null
    if (bmp.config == Bitmap.Config.HARDWARE) {
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
        copy.asImageBitmap()
    } else {
        bmp.asImageBitmap()
    }
}.getOrNull()

actual fun needsCpuBlurFallback(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S

internal actual fun intArrayToImageBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(pixels, safeW, safeH, Bitmap.Config.ARGB_8888)
    return bmp.asImageBitmap()
}

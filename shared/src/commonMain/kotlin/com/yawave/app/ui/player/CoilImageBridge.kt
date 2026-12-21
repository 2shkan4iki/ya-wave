package com.yawave.app.ui.player

import androidx.compose.ui.graphics.ImageBitmap
import coil3.Image
import coil3.request.ImageRequest

expect fun ImageRequest.Builder.disableHardwareBitmaps(): ImageRequest.Builder

expect fun Image.toReadableImageBitmap(): ImageBitmap?

expect fun needsCpuBlurFallback(): Boolean

internal expect fun intArrayToImageBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap

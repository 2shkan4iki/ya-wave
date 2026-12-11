package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Create a platform [ImageBitmap] from a premultiplied RGBA buffer.
 */
expect fun createPremulRgbaBitmap(width: Int, height: Int, rgbaPremulBytes: ByteArray): ImageBitmap

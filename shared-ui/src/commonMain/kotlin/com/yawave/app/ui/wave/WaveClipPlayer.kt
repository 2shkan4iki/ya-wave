package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Decodes a looping MP4 background video clip into [ImageBitmap] frames (~24 FPS)
 * for the "My Wave" screen. Returns `null` while loading or on unsupported platforms.
 */
@Composable
expect fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap?

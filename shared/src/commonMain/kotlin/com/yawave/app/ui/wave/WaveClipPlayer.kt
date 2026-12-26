package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Decodes a looping MP4 background video clip into [ImageBitmap] frames (~24 FPS)
 * for the "My Wave" screen. Returns `null` while loading or on platforms that use
 * [WaveClipVideoSurface] directly.
 */
@Composable
expect fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap?

/**
 * Renders a hardware-accelerated looping background video clip directly into a platform view
 * when supported (Android). Returns `true` if handled natively; returns `false` on platforms
 * that render decoded [ImageBitmap] frames via [rememberWaveClipFrame] (Desktop).
 */
@Composable
expect fun WaveClipVideoSurface(
    videoUrl: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    onReadyChanged: (Boolean) -> Unit = {},
    blurProgress: Float = 0f,
    blurTopEndFraction: Float = 0f,
    blurBottomStartFraction: Float = 1f,
    alpha: Float = 1f,
): Boolean

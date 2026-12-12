package com.yawave.app.ui.wave

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

@Composable
actual fun rememberWaveClipFrame(
    videoUrl: String?,
    playing: Boolean,
): ImageBitmap? = null

@Composable
actual fun WaveClipVideoSurface(
    videoUrl: String?,
    playing: Boolean,
    modifier: Modifier,
    onReadyChanged: (Boolean) -> Unit,
): Boolean = false

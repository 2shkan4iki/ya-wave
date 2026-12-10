package com.yawave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp

@Composable
actual fun PlatformLiquidGlassSurface(
    modifier: Modifier,
    shape: Shape,
    cornerRadius: Dp,
    tintColor: Color,
    fallbackColor: Color,
    iosFallbackColor: Color,
    interactive: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(fallbackColor),
        content = content,
    )
}

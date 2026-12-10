package com.yawave.app.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Platform-aware Liquid Glass surface:
 * - On iOS 26+: renders a native UIGlassEffect (UIVisualEffectView) with continuous
 *   corners, preserving the requested tint color and interactive glass highlight.
 * - On older iOS (< 26) and Android/Desktop: falls back cleanly to simple translucency.
 */
@Composable
expect fun PlatformLiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape,
    cornerRadius: Dp = 16.dp,
    tintColor: Color = Color.Transparent,
    fallbackColor: Color = Color.Black.copy(alpha = 0.68f),
    interactive: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
)

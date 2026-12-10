package com.yawave.app.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Computes the iOS 26+ Liquid Glass tint color for a button, preserving its hue while
 * applying system glass translucency and never inflating low-alpha secondary fills
 * (such as `0x14FFFFFF` in dark mode) into opaque white.
 */
internal fun liquidGlassButtonTint(bg: Color, primary: Boolean): Color {
    if (bg.alpha <= 0.001f) return Color.Transparent
    val scaledAlpha = if (primary) {
        (bg.alpha * 0.72f).coerceIn(0f, 0.78f)
    } else {
        (bg.alpha * 1.15f).coerceAtMost(0.32f)
    }
    return bg.copy(alpha = scaledAlpha)
}

/**
 * Computes the iOS < 26 simple-translucency fallback color for a button without
 * inflating low-alpha secondary fills.
 */
internal fun liquidGlassButtonIosFallback(bg: Color, primary: Boolean): Color {
    if (bg.alpha <= 0.001f) return Color.Transparent
    val scaledAlpha = if (primary) {
        (bg.alpha * 0.86f).coerceIn(0f, 0.88f)
    } else {
        bg.alpha.coerceAtMost(0.72f)
    }
    return bg.copy(alpha = scaledAlpha)
}

/**
 * Platform-aware Liquid Glass surface:
 * - On iOS 26+: renders a native UIGlassEffect (UIVisualEffectView) with continuous
 *   corners, preserving the requested tint color and interactive glass highlight.
 * - On older iOS (< 26): falls back cleanly to simple translucency (`iosFallbackColor`).
 * - On Android/Desktop: preserves the standard `fallbackColor` unchanged.
 */
@Composable
expect fun PlatformLiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape,
    cornerRadius: Dp = 16.dp,
    tintColor: Color = Color.Transparent,
    fallbackColor: Color = Color.Black.copy(alpha = 0.68f),
    iosFallbackColor: Color = fallbackColor,
    interactive: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
)

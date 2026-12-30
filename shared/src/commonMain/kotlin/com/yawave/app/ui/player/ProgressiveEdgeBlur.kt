package com.yawave.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.theme.LocalLightMode

val LocalProgressiveBlurDisabled = compositionLocalOf { false }

internal const val PROGRESSIVE_EDGE_BLUR_PYRAMID_SHADER: String = """
uniform shader content;
uniform shader blurLow;
uniform shader blurMid;
uniform shader blurHigh;
uniform float2 resolution;
uniform float topHeight;
uniform float bottomHeight;
uniform float topStrength;
uniform float bottomStrength;

half4 main(float2 fragCoord) {
    float safeHeight = max(resolution.y, 1.0);

    float tTop = 0.0;
    if (topHeight > 1.0 && topStrength > 0.001 && fragCoord.y < topHeight) {
        float u = 1.0 - clamp(fragCoord.y / topHeight, 0.0, 1.0);
        tTop = smoothstep(0.0, 0.85, u) * topStrength;
    }

    float tBottom = 0.0;
    if (bottomHeight > 1.0 && bottomStrength > 0.001 && fragCoord.y > safeHeight - bottomHeight) {
        float u = clamp((fragCoord.y - (safeHeight - bottomHeight)) / bottomHeight, 0.0, 1.0);
        tBottom = smoothstep(0.0, 0.85, u) * bottomStrength;
    }

    float t = clamp(max(tTop, tBottom), 0.0, 1.0);
    if (t <= 0.001) {
        return content.eval(fragCoord);
    }

    if (t < 0.28) {
        return mix(content.eval(fragCoord), blurLow.eval(fragCoord), half(t / 0.28));
    } else if (t < 0.62) {
        return mix(blurLow.eval(fragCoord), blurMid.eval(fragCoord), half((t - 0.28) / 0.34));
    } else {
        return mix(blurMid.eval(fragCoord), blurHigh.eval(fragCoord), half((t - 0.62) / 0.38));
    }
}
"""

expect fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float = 0f,
    bottomHeightPx: Float = 0f,
    topMaxRadiusPx: Float = 0f,
    bottomMaxRadiusPx: Float = 0f,
    topStrengthProvider: (() -> Float)? = null,
    bottomStrengthProvider: (() -> Float)? = null,
): Modifier

@Composable
fun Modifier.progressiveEdgeBlur(
    topHeight: Dp = 0.dp,
    bottomHeight: Dp = 0.dp,
    topMaxRadius: Dp = 20.dp,
    bottomMaxRadius: Dp = 20.dp,
    enabled: Boolean = true,
    topStrengthProvider: (() -> Float)? = null,
    bottomStrengthProvider: (() -> Float)? = null,
): Modifier {
    if (!enabled || LocalLightMode.current || LocalProgressiveBlurDisabled.current) return this
    val density = LocalDensity.current
    val topHeightPx = with(density) { topHeight.toPx() }.coerceAtLeast(0f)
    val bottomHeightPx = with(density) { bottomHeight.toPx() }.coerceAtLeast(0f)
    val topMaxRadiusPx = with(density) { topMaxRadius.toPx() }.coerceAtLeast(0f)
    val bottomMaxRadiusPx = with(density) { bottomMaxRadius.toPx() }.coerceAtLeast(0f)
    val hasTop = topHeightPx > 0.5f && topMaxRadiusPx > 0.5f
    val hasBottom = bottomHeightPx > 0.5f && bottomMaxRadiusPx > 0.5f
    if (!hasTop && !hasBottom) return this
    return progressiveEdgeBlur(
        topHeightPx = if (hasTop) topHeightPx else 0f,
        bottomHeightPx = if (hasBottom) bottomHeightPx else 0f,
        topMaxRadiusPx = if (hasTop) topMaxRadiusPx else 0f,
        bottomMaxRadiusPx = if (hasBottom) bottomMaxRadiusPx else 0f,
        topStrengthProvider = if (hasTop) topStrengthProvider else null,
        bottomStrengthProvider = if (hasBottom) bottomStrengthProvider else null,
    )
}

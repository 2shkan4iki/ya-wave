package com.yawave.app.ui.player

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

val LocalProgressiveBlurFallbackBitmap = staticCompositionLocalOf<ImageBitmap?> { null }

internal const val PROGRESSIVE_BOTTOM_BLUR_SHADER: String = """
uniform shader content;
uniform float2 resolution;
uniform float startYFraction;
uniform float maxRadius;

half4 main(float2 fragCoord) {
    float safeWidth = max(resolution.x, 1.0);
    float safeHeight = max(resolution.y, 1.0);
    float2 minCoord = float2(0.5, 0.5);
    float2 maxCoord = float2(max(safeWidth - 0.5, 0.5), max(safeHeight - 0.5, 0.5));

    float startY = clamp(startYFraction, 0.0, 0.999) * safeHeight;
    if (fragCoord.y < startY || maxRadius <= 0.5) {
        return content.eval(clamp(fragCoord, minCoord, maxCoord));
    }

    float denom = max(safeHeight - startY, 1.0);
    float t = clamp((fragCoord.y - startY) / denom, 0.0, 1.0);
    float ramp = t * t * (3.0 - 2.0 * t);
    float radius = maxRadius * ramp;

    if (radius <= 0.5) {
        return content.eval(clamp(fragCoord, minCoord, maxCoord));
    }

    half4 acc = half4(0.0);
    const float GOLDEN_ANGLE = 2.39996323;
    for (int i = 0; i < 18; i++) {
        float fi = float(i);
        float r = sqrt((fi + 0.5) / 18.0) * radius;
        float theta = fi * GOLDEN_ANGLE;
        float2 offset = float2(cos(theta), sin(theta)) * r;
        float2 sampleCoord = clamp(fragCoord + offset, minCoord, maxCoord);
        acc += content.eval(sampleCoord);
    }
    return acc * half(1.0 / 18.0);
}
"""

expect fun Modifier.progressiveBottomBlur(
    startYFraction: Float = 0.55f,
    maxRadiusPx: Float = 80f,
): Modifier

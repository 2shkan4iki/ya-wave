package com.yawave.app.ui.player

import androidx.compose.ui.Modifier

internal const val DEPTH_DISSOLVE_OUTGOING_SHADER: String = """
uniform shader content;
uniform float dissolve;
uniform float overallAlpha;

half4 main(float2 fragCoord) {
    if (overallAlpha <= 0.001) {
        return half4(0.0);
    }
    half4 c = content.eval(fragCoord);
    half3 rgb = c.rgb / max(c.a, half(0.0001));
    float lum = dot(float3(rgb), float3(0.2126, 0.7152, 0.0722));
    float lumWeight = mix(0.62, 1.38, clamp(lum, 0.0, 1.0));
    float fade = clamp(overallAlpha * mix(1.0, lumWeight, smoothstep(0.15, 0.85, dissolve)), 0.0, 1.0);
    return c * half(fade);
}
"""

internal const val DEPTH_DISSOLVE_HIGHLIGHT_BLOOM_SHADER: String = """
uniform shader content;
uniform float progress;
uniform float intensity;

half4 main(float2 fragCoord) {
    if (intensity <= 0.001) {
        return half4(0.0);
    }
    half4 c = content.eval(fragCoord);
    half3 rgb = c.rgb / max(c.a, half(0.0001));
    float lum = dot(float3(rgb), float3(0.2126, 0.7152, 0.0722));
    float low = clamp(0.88 - progress * 0.82, 0.05, 0.90);
    float high = clamp(low + 0.34, low + 0.08, 1.05);
    float mask = smoothstep(low, high, lum) * intensity;
    return half4(rgb * half(mask) * c.a, c.a * half(mask));
}
"""

expect fun Modifier.depthDissolveOutgoingLayer(
    blurRadiusPxProvider: () -> Float,
    dissolveProvider: () -> Float,
    overallAlphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean = true,
): Modifier

expect fun Modifier.depthDissolveIncomingLayer(
    blurRadiusPxProvider: () -> Float,
    alphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean = true,
): Modifier

expect fun Modifier.depthDissolveHighlightBloomLayer(
    blurRadiusPxProvider: () -> Float,
    progressProvider: () -> Float,
    intensityProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean = true,
): Modifier

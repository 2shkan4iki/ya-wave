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
    float a = float(c.a);
    float3 rgb = a > 0.001 ? clamp(float3(c.rgb) / a, 0.0, 1.0) : float3(0.0);
    float lum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    float lumWeight = mix(0.80, 1.0, clamp(lum, 0.0, 1.0));
    float fade = clamp(overallAlpha * mix(1.0, lumWeight, smoothstep(0.15, 0.85, dissolve)), 0.0, 1.0);
    return c * half(fade);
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

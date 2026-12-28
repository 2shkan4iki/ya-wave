package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Native-resolution GPU shader wrapper for the fullscreen player Wave-style beat-reactive aura.
 * Returns `null` on platforms/OS versions without RuntimeShader support so callers can
 * fall back to a soft volumetric radial-gradient bloom.
 */
interface FullscreenAuraGpuShader {
    fun draw(
        scope: DrawScope,
        centerX: Float,
        centerY: Float,
        side: Float,
        time: Float,
        beat: Float,
        opacity: Float,
        colorTop: Color,
        colorMid: Color,
        colorBot: Color,
        topFadeStartY: Float = 0f,
        topFadeEndY: Float = 0f,
    )

    fun close() {}
}

expect fun createFullscreenAuraGpuShader(): FullscreenAuraGpuShader?

/**
 * Shared SkSL / AGSL fragment shader implementing a silky, 2-layer volumetric simplex-noise
 * Wave-style plasma aura with punchy beat expansion, caustic filament bloom, and seamless radial
 * edge feathering (premultiplied alpha).
 */
internal const val FULLSCREEN_AURA_SKSL: String = """
uniform float2 uCenter;
uniform float uSide;
uniform float uTime;
uniform float uBeat;
uniform float uOpacity;
uniform float3 uColorTop;
uniform float3 uColorMid;
uniform float3 uColorBot;
uniform float2 uVerticalMask;

$SHARED_WAVE_NOISE_SKSL

half4 main(float2 fragCoord) {
    float vMask = 1.0;
    if (uVerticalMask.y > uVerticalMask.x) {
        if (fragCoord.y <= uVerticalMask.x) {
            return half4(0.0);
        }
        vMask = safeSmoothstep(uVerticalMask.x, uVerticalMask.y, fragCoord.y);
    }

    float beat = clamp(uBeat, 0.0, 1.0);
    float invHalfSide = 2.0 / max(uSide, 1.0);
    float ux = ((fragCoord.x - uCenter.x) * invHalfSide) / 0.52;
    float uy = -((fragCoord.y - uCenter.y) * invHalfSide) / 0.52;
    float len = sqrt(ux * ux + uy * uy);

    // Quick bounding reject before computing simplex noise
    if (len >= 2.6) {
        return half4(0.0);
    }

    // Smooth organic domain-warped floating field
    float flowT = uTime * 0.42;
    float floatX = 0.18 * sin(flowT * 0.67) + 0.09 * cos(flowT * 1.13);
    float floatY = 0.15 * cos(flowT * 0.55) + 0.08 * sin(flowT * 0.97);
    float wx = snoise3(ux * 0.58 + 1.3, uy * 0.58 - 0.8, flowT * 0.55);
    float wy = snoise3(ux * 0.58 + 5.7, uy * 0.58 + 3.1, flowT * 0.55 + 2.4);
    float warpAmt = 0.42 + 0.14 * beat;
    float wux = ux + floatX + wx * warpAmt;
    float wuy = uy + floatY + wy * warpAmt;

    // Wide atmospheric density modulation (gentle billowing clouds)
    float billow0 = snoise3(wux * 0.68, wuy * 0.68, flowT * 0.62) * 0.5 + 0.5;
    float billow1 = snoise3(wux * 0.85 + 3.1, wuy * 0.85 - 2.4, flowT * 0.52 + 1.9) * 0.5 + 0.5;

    // 2 counter-drifting ultra-soft Gaussian volumetric clouds
    float ang0 = flowT * 0.48;
    float2 c0 = float2(cos(ang0) * 0.34, sin(ang0 * 0.83) * 0.28);
    float2 d0v = float2(wux, wuy) - c0;
    float r0sq = dot(d0v, d0v);
    float spread0 = 0.78 + 0.34 * beat + 0.22 * billow0;
    float cloud0 = exp(-r0sq / (spread0 * spread0)) * (0.58 + 0.42 * billow0);

    float ang1 = -flowT * 0.39 + 1.9;
    float2 c1 = float2(cos(ang1 * 0.91) * 0.32, sin(ang1) * 0.30);
    float2 d1v = float2(wux, wuy) - c1;
    float r1sq = dot(d1v, d1v);
    float spread1 = 0.68 + 0.30 * beat + 0.20 * billow1;
    float cloud1 = exp(-r1sq / (spread1 * spread1)) * (0.55 + 0.45 * billow1);

    // Soft radiant beat-reactive core behind cover
    float wlen2 = wux * wux + wuy * wuy;
    float coreSpread = 0.56 + 0.28 * beat;
    float core = exp(-wlen2 / (coreSpread * coreSpread)) * (0.28 + 0.52 * beat);

    // Flowing color blend across the clouds (zero hard seams, faithful to cover)
    float colorMix0 = clamp(0.25 + 0.55 * billow0 + 0.20 * wuy, 0.0, 1.0);
    float colorMix1 = clamp(0.25 + 0.55 * billow1 - 0.20 * wux, 0.0, 1.0);
    float3 col0 = mix(uColorTop, uColorMid, colorMix0);
    float3 col1 = mix(uColorMid, uColorBot, colorMix1);

    // Weighted light accumulation + gentle beat lift along the cover color
    float totalW = cloud0 + cloud1 + core + 1e-4;
    float3 baseCol = (col0 * cloud0 + col1 * cloud1 + mix(uColorTop, uColorMid, 0.45) * core) / totalW;
    float3 richLift = pow(max(baseCol, float3(0.001)), float3(0.80));
    float3 col = clamp(mix(baseCol, richLift, 0.22 + 0.35 * beat), 0.0, 1.0);

    // Soft feathered alpha: dissolves imperceptibly into the blurred backdrop
    float rawAlpha = clamp(cloud0 * 0.52 + cloud1 * 0.48 + core * 0.42, 0.0, 1.0);
    float edgeGuard = 1.0 - safeSmoothstep(1.95, 2.55, len);
    float outA = rawAlpha * edgeGuard * vMask * clamp(uOpacity, 0.0, 1.0);
    if (outA < (0.5 / 255.0)) {
        return half4(0.0);
    }
    float3 outRgb = clamp(col, 0.0, 1.0) * outA;
    return half4(outRgb, outA);
}
"""

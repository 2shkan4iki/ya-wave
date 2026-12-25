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

float safeSmoothstep(float e0, float e1, float x) {
    float d = e1 - e0;
    if (abs(d) < 1e-6) {
        return (x >= e1) ? 1.0 : 0.0;
    }
    float t = clamp((x - e0) / d, 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

float mod289(float x) {
    return x - 289.0 * floor(x / 289.0);
}

float permute(float x) {
    return mod289((x * 34.0 + 1.0) * x);
}

float snoise3Corner(float ix, float iy, float iz, float ox, float oy, float oz, float kx, float ky, float kz) {
    const float n = 0.14285715;
    const float ns0 = 2.0 * n;
    const float ns1 = 0.5 * n - 1.0;
    float p = permute(permute(permute(iz + oz) + iy + oy) + ix + ox);
    float j = p - 49.0 * floor(p * n * n);
    float xUnder = floor(j * n);
    float yUnder = floor(j - 7.0 * xUnder);
    float x = xUnder * ns0 + ns1;
    float y = yUnder * ns0 + ns1;
    float h = 1.0 - abs(x) - abs(y);
    float sh = (h > 0.0) ? 0.0 : -1.0;
    float gx = x + (floor(x) * 2.0 + 1.0) * sh;
    float gy = y + (floor(y) * 2.0 + 1.0) * sh;
    float gz = h;
    float norm = 1.7928429 - 0.85373473 * (gx * gx + gy * gy + gz * gz);
    gx *= norm;
    gy *= norm;
    gz *= norm;
    float m0 = max(0.6 - (kx * kx + ky * ky + kz * kz), 0.0);
    float m2 = m0 * m0;
    return m2 * m2 * (gx * kx + gy * ky + gz * kz);
}

float snoise3(float vx, float vy, float vz) {
    const float cx = 0.1666667;
    const float cy = 0.3333333;
    float s = (vx + vy + vz) * cy;
    float ix = floor(vx + s);
    float iy = floor(vy + s);
    float iz = floor(vz + s);
    float t = (ix + iy + iz) * cx;
    float x0x = vx - ix + t;
    float x0y = vy - iy + t;
    float x0z = vz - iz + t;

    float g0 = (x0x < x0y) ? 0.0 : 1.0;
    float g1 = (x0y < x0z) ? 0.0 : 1.0;
    float g2 = (x0z < x0x) ? 0.0 : 1.0;
    float l0 = 1.0 - g0;
    float l1 = 1.0 - g1;
    float l2 = 1.0 - g2;

    float i1x = min(g0, l2);
    float i1y = min(g1, l0);
    float i1z = min(g2, l1);
    float i2x = max(g0, l2);
    float i2y = max(g1, l0);
    float i2z = max(g2, l1);

    float x1x = x0x - i1x + cx;
    float x1y = x0y - i1y + cx;
    float x1z = x0z - i1z + cx;
    float x2x = x0x - i2x + 2.0 * cx;
    float x2y = x0y - i2y + 2.0 * cx;
    float x2z = x0z - i2z + 2.0 * cx;
    float x3x = x0x - 1.0 + 3.0 * cx;
    float x3y = x0y - 1.0 + 3.0 * cx;
    float x3z = x0z - 1.0 + 3.0 * cx;

    ix = mod289(ix);
    iy = mod289(iy);
    iz = mod289(iz);

    float sum = snoise3Corner(ix, iy, iz, 0.0, 0.0, 0.0, x0x, x0y, x0z)
        + snoise3Corner(ix, iy, iz, i1x, i1y, i1z, x1x, x1y, x1z)
        + snoise3Corner(ix, iy, iz, i2x, i2y, i2z, x2x, x2y, x2z)
        + snoise3Corner(ix, iy, iz, 1.0, 1.0, 1.0, x3x, x3y, x3z);
    return 42.0 * sum;
}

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

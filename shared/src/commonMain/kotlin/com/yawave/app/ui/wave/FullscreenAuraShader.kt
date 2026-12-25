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
    float beat = clamp(uBeat, 0.0, 1.0);
    float invHalfSide = 2.0 / max(uSide, 1.0);
    float ux = ((fragCoord.x - uCenter.x) * invHalfSide) / 0.52;
    float uy = -((fragCoord.y - uCenter.y) * invHalfSide) / 0.52;
    float len = sqrt(ux * ux + uy * uy);

    // Quick bounding reject before computing simplex noise
    if (len >= 2.6) {
        return half4(0.0);
    }

    // 2D Simplex domain warping + asymmetric buoyant Lissajous drift
    float flowT = uTime * 0.50;
    float floatX = 0.15 * sin(flowT * 0.71) + 0.08 * cos(flowT * 1.19);
    float floatY = 0.13 * cos(flowT * 0.59) + 0.07 * sin(flowT * 1.03);
    float wx = snoise3(ux * 0.70 + 1.3, uy * 0.70 - 0.8, flowT * 0.68);
    float wy = snoise3(ux * 0.70 + 5.7, uy * 0.70 + 3.1, flowT * 0.68 + 2.4);
    float warpAmt = 0.38 + 0.16 * beat;
    float wux = ux + floatX + wx * warpAmt;
    float wuy = uy + floatY + wy * warpAmt;
    float wlen = sqrt(wux * wux + wuy * wuy);

    float n0 = snoise3(wux * 1.05, wuy * 1.05, flowT * 0.85);

    float3 rr = float3(0.0);
    float alpha = 0.0;

    // Layer 0: outer velvet nebula (uColorTop <-> uColorMid)
    // Layer 1: inner luminous caustic veil (uColorMid <-> uColorBot)
    for (int i = 0; i < 2; i++) {
        float3 c1 = (i == 0) ? uColorTop : uColorMid;
        float3 c2 = (i == 0) ? uColorMid : uColorBot;
        float3 rot = (i == 0) ? float3(-0.34, 0.30, 0.24) : float3(0.32, -0.34, -0.20);

        float outer = (i == 0)
            ? (1.12 + 0.34 * beat + 0.36 * n0)
            : (0.98 + 0.28 * beat + 0.32 * n0);
        if (wlen >= outer) continue;

        float offset = (i == 0) ? 0.0 : 1.75;
        float ang = uTime * rot.z;
        float s = sin(ang);
        float c = cos(ang);
        float scale = (i == 0) ? (1.0 - 0.10 * beat) : (1.0 - 0.22 * beat);
        float shiftX = rot.x * c - rot.y * s;
        float shiftY = rot.x * s + rot.y * c;

        float lx = wux * scale + shiftX;
        float ly = wuy * scale + shiftY;
        float llen = sqrt(lx * lx + ly * ly);

        float r0 = snoise3(lx * 1.15 + offset, ly * 1.15 + offset, uTime * 0.46 + offset) * 0.5 + 0.5;
        float sinT = sin(uTime * 0.85 + offset);
        float v0 = safeSmoothstep(r0 + 0.22 + 0.75 * (sinT + 1.0), r0, llen);
        float a = v0 * safeSmoothstep(outer, 0.32, wlen);
        if (a <= 0.0) continue;

        float pulseBreath = 1.0 + 0.28 * sin(uTime * 1.5 + offset);
        float strengthBase = (i == 0)
            ? (0.10 * pulseBreath + 0.28 * beat)
            : (0.14 * pulseBreath + 0.44 * beat);
        float d0 = abs(llen - r0);
        float glow = strengthBase / (1.0 + d0 * 1.3 + d0 * d0 * 8.5);

        float m = clamp(0.5 + 0.45 * snoise3(lx * 0.85 - offset, ly * 0.85 + offset, flowT * 0.55) + 0.25 * ly, 0.0, 1.0);
        float3 baseCol = mix(c1, c2, m);
        float3 richLift = pow(max(baseCol, float3(0.001)), float3(0.72));
        float3 glowTint = mix(baseCol, richLift, 0.60);
        float3 col = clamp(baseCol + glowTint * glow + float3(0.08 * beat * glow), 0.0, 1.0);

        rr += (col - rr) * a;
        alpha = max(alpha, a);
    }

    // Saturated cover-tinted radiant core bloom on bass hits
    float beatBloom = 0.34 * beat * (1.0 - safeSmoothstep(0.10, 1.40, wlen));
    if (beatBloom > 0.001) {
        float3 bloomCol = mix(uColorTop, uColorMid, 0.5);
        rr = clamp(rr + bloomCol * beatBloom, 0.0, 1.0);
        alpha = max(alpha, beatBloom * 0.85);
    }

    if (alpha <= 0.0) {
        return half4(0.0);
    }
    float edgeGuard = 1.0 - safeSmoothstep(2.15, 2.58, len);
    float outA = clamp(alpha, 0.0, 1.0) * edgeGuard * clamp(uOpacity, 0.0, 1.0);
    if (outA < (0.5 / 255.0)) {
        return half4(0.0);
    }
    float3 outRgb = clamp(rr, 0.0, 1.0) * outA;
    return half4(outRgb, outA);
}
"""

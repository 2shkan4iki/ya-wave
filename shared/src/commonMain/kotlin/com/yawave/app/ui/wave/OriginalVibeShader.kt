package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Native-resolution GPU shader wrapper for the My Vibe procedural animation.
 * Returns `null` on platforms/OS versions without RuntimeShader support so callers can
 * fall back to [OriginalVibeRenderer].
 */
interface OriginalVibeGpuShader {
    fun draw(
        scope: DrawScope,
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float = 0.8f,
    )
}

expect fun createOriginalVibeGpuShader(): OriginalVibeGpuShader?

/**
 * Shared SkSL / AGSL fragment shader implementing the exact 3-layer simplex-noise + angular-spark
 * procedural vibe renderer at native display resolution (zero upscaling pixelation).
 */
internal const val ORIGINAL_VIBE_SKSL: String = """
uniform float2 uCenter;
uniform float uSide;
uniform float uTime;
uniform float uOpacity;
uniform float3 uAudio;
uniform float3 uReact;
uniform float3 uColor0;
uniform float3 uColor1;
uniform float3 uColor2;
uniform float3 uColor3;
uniform float3 uColor4;
uniform float3 uColor5;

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

float tri(float x) {
    return abs(fract(x) - 0.5);
}

float triNoise(float px0, float py0, float pz0, float time) {
    float px = px0;
    float py = py0;
    float pz = pz0;
    float bpx = px0;
    float bpy = py0;
    float bpz = pz0;
    float z = 0.4;
    float rz = 0.1;
    float shift = time * 0.01;
    for (int iter = 0; iter < 5; iter++) {
        float qx = bpx * 0.01;
        float qy = bpy * 0.01;
        float qz = bpz * 0.01;
        float dg0 = tri(qz + tri(qy * 20.0));
        float dg1 = tri(qz + tri(qx));
        float dg2 = tri(qy + tri(qx));
        px = (px + dg0 + shift) * 1.6;
        py = (py + dg1 + shift) * 1.6;
        pz = (pz + dg2 + shift) * 1.6;
        bpx *= 4.0;
        bpy *= 4.0;
        bpz *= 4.0;
        z *= 0.9;
        rz += tri(pz + tri(0.6 * px + 0.1 * tri(py))) / z;
    }
    return safeSmoothstep(0.0, 8.0, rz + sin(rz + sin(z) * 2.8) * 2.2);
}

float spark(float angle, float time) {
    const float PI_GL = 3.1415;
    float idx = (angle / PI_GL) * 0.5;
    float s = sin(PI_GL);
    float c = cos(PI_GL);
    float x = cos(angle);
    float y = sin(angle);
    float pa1 = atan(x * s + y * c, x * c - y * s);
    float idx1 = (pa1 / PI_GL) * 0.5;
    float idx21 = (pa1 / PI_GL + 1.0) * 0.5 * PI_GL;
    float v = triNoise(idx, 0.0, 0.0, time);
    float seam = safeSmoothstep(0.9, 1.0, sin(idx21));
    if (seam > 0.0) {
        v += (triNoise(idx1, 0.0, idx1, time) - v) * seam;
    }
    float v2 = v * v;
    float v4 = v2 * v2;
    float v10 = v4 * v4 * v2;
    v = v * 0.2 + v10;
    return safeSmoothstep(0.0, max(v, 1e-5), 0.3) * v;
}

half4 main(float2 fragCoord) {
    float invHalfSide = 2.0 / max(uSide, 1.0);
    float ux = ((fragCoord.x - uCenter.x) * invHalfSide) / 0.35;
    float uy = -((fragCoord.y - uCenter.y) * invHalfSide) / 0.35;
    float len = sqrt(ux * ux + uy * uy);

    // Quick bounding reject before computing spark / simplex noise
    if (len >= 8.0) {
        return half4(0.0);
    }

    float angle = (len > 1e-6) ? atan(uy, ux) : 0.0;
    float sp = spark(angle, uTime);

    float3 rr = float3(0.0);
    float alpha = 0.0;
    float n0 = snoise3(ux * 1.2, uy * 1.2, uTime * 0.5);

    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float like = (i == 0) ? uReact.x : ((i == 1) ? uReact.y : uReact.z);
        float audio = (i == 0) ? uAudio.x : ((i == 1) ? uAudio.y : uAudio.z);
        float3 c1 = (i == 0) ? uColor0 : ((i == 1) ? uColor1 : uColor2);
        float3 c2 = (i == 0) ? uColor3 : ((i == 1) ? uColor4 : uColor5);
        float3 rot = (i == 0) ? float3(-0.3, 0.3, 0.2) : ((i == 1) ? float3(-0.3, -0.3, -0.2) : float3(-0.3, -0.3, 0.2));

        float radius = 0.95 - 0.15 * fi;
        float width = 0.8 - 0.2 * fi;
        float sparkK = 1.0 - 0.3 * fi;
        float reactK = max(like, audio * 0.6) * 50.0;
        float base = sparkK * sp;
        float outer = radius + width * 0.5 + base * (1.0 + reactK * base) + 0.3 * n0;
        if (len >= outer) continue;

        float offset = 1.57 * fi;
        float ang = uTime * rot.z;
        float s = sin(ang);
        float c = cos(ang);
        float scale = 1.0 - like * 0.5;
        float shiftX = rot.x * c - rot.y * s;
        float shiftY = rot.x * s + rot.y * c;

        float lx = ux * scale + shiftX;
        float ly = uy * scale + shiftY;
        float llen = sqrt(lx * lx + ly * ly);
        float r0 = snoise3(lx * 1.2 + offset, ly * 1.2 + offset, uTime * 0.5 + offset) * 0.5 + 0.5;
        float sinT = sin(uTime + offset);
        float v0 = safeSmoothstep(r0 + 0.1 + (sinT + 1.0), r0, llen);
        float a = v0 * safeSmoothstep(outer, 0.5, len);
        if (a <= 0.0) continue;

        float strength = max(like, audio);
        float strengthBase = 0.15 * (1.0 + 1.5 * (-sin(uTime * 2.0 + offset * 0.5) * 0.5)) + 0.3 * strength;
        float d0 = abs(llen - r0);
        float glow = strengthBase / (1.0 + d0 + d0 * 10.0);
        float flash = 0.6 * like * (1.0 - safeSmoothstep(0.2, outer * 0.8, len));
        float m = ly * 2.0;

        float3 col = clamp(c1 + (c2 - c1) * m + glow, 0.0, 1.0) + flash;
        rr += (col - rr) * a;
        alpha = max(alpha, a);
    }

    if (alpha <= 0.0) {
        return half4(0.0);
    }
    float outA = min(alpha, 1.0) * uOpacity;
    if (outA < (0.5 / 255.0)) {
        return half4(0.0);
    }
    float3 outRgb = clamp(rr, 0.0, 1.0) * outA;
    return half4(outRgb, outA);
}
"""

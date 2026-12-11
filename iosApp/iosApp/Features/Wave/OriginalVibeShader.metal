#include <metal_stdlib>
using namespace metal;

static inline float vibeSafeSmoothstep(float e0, float e1, float x) {
    float d = e1 - e0;
    if (abs(d) < 1e-6f) {
        return (x >= e1) ? 1.0f : 0.0f;
    }
    float t = clamp((x - e0) / d, 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

static inline float vibeMod289(float x) {
    return x - 289.0f * floor(x / 289.0f);
}

static inline float vibePermute(float x) {
    return vibeMod289((x * 34.0f + 1.0f) * x);
}

static inline float vibeSnoise3Corner(
    float ix, float iy, float iz,
    float ox, float oy, float oz,
    float kx, float ky, float kz
) {
    const float n = 0.14285715f;
    const float ns0 = 2.0f * n;
    const float ns1 = 0.5f * n - 1.0f;
    float p = vibePermute(vibePermute(vibePermute(iz + oz) + iy + oy) + ix + ox);
    float j = p - 49.0f * floor(p * n * n);
    float xUnder = floor(j * n);
    float yUnder = floor(j - 7.0f * xUnder);
    float x = xUnder * ns0 + ns1;
    float y = yUnder * ns0 + ns1;
    float h = 1.0f - abs(x) - abs(y);
    float sh = (h > 0.0f) ? 0.0f : -1.0f;
    float gx = x + (floor(x) * 2.0f + 1.0f) * sh;
    float gy = y + (floor(y) * 2.0f + 1.0f) * sh;
    float gz = h;
    float norm = 1.7928429f - 0.85373473f * (gx * gx + gy * gy + gz * gz);
    gx *= norm;
    gy *= norm;
    gz *= norm;
    float m0 = max(0.6f - (kx * kx + ky * ky + kz * kz), 0.0f);
    float m2 = m0 * m0;
    return m2 * m2 * (gx * kx + gy * ky + gz * kz);
}

static inline float vibeSnoise3(float vx, float vy, float vz) {
    const float cx = 0.1666667f;
    const float cy = 0.3333333f;
    float s = (vx + vy + vz) * cy;
    float ix = floor(vx + s);
    float iy = floor(vy + s);
    float iz = floor(vz + s);
    float t = (ix + iy + iz) * cx;
    float x0x = vx - ix + t;
    float x0y = vy - iy + t;
    float x0z = vz - iz + t;

    float g0 = (x0x < x0y) ? 0.0f : 1.0f;
    float g1 = (x0y < x0z) ? 0.0f : 1.0f;
    float g2 = (x0z < x0x) ? 0.0f : 1.0f;
    float l0 = 1.0f - g0;
    float l1 = 1.0f - g1;
    float l2 = 1.0f - g2;

    float i1x = min(g0, l2);
    float i1y = min(g1, l0);
    float i1z = min(g2, l1);
    float i2x = max(g0, l2);
    float i2y = max(g1, l0);
    float i2z = max(g2, l1);

    float x1x = x0x - i1x + cx;
    float x1y = x0y - i1y + cx;
    float x1z = x0z - i1z + cx;
    float x2x = x0x - i2x + 2.0f * cx;
    float x2y = x0y - i2y + 2.0f * cx;
    float x2z = x0z - i2z + 2.0f * cx;
    float x3x = x0x - 1.0f + 3.0f * cx;
    float x3y = x0y - 1.0f + 3.0f * cx;
    float x3z = x0z - 1.0f + 3.0f * cx;

    ix = vibeMod289(ix);
    iy = vibeMod289(iy);
    iz = vibeMod289(iz);

    float sum = vibeSnoise3Corner(ix, iy, iz, 0.0f, 0.0f, 0.0f, x0x, x0y, x0z)
        + vibeSnoise3Corner(ix, iy, iz, i1x, i1y, i1z, x1x, x1y, x1z)
        + vibeSnoise3Corner(ix, iy, iz, i2x, i2y, i2z, x2x, x2y, x2z)
        + vibeSnoise3Corner(ix, iy, iz, 1.0f, 1.0f, 1.0f, x3x, x3y, x3z);
    return 42.0f * sum;
}

static inline float vibeTri(float x) {
    return abs(fract(x) - 0.5f);
}

static inline float vibeTriNoise(float px0, float py0, float pz0, float time) {
    float px = px0;
    float py = py0;
    float pz = pz0;
    float bpx = px0;
    float bpy = py0;
    float bpz = pz0;
    float z = 0.4f;
    float rz = 0.1f;
    float shift = time * 0.01f;
    for (int iter = 0; iter < 5; iter++) {
        float qx = bpx * 0.01f;
        float qy = bpy * 0.01f;
        float qz = bpz * 0.01f;
        float dg0 = vibeTri(qz + vibeTri(qy * 20.0f));
        float dg1 = vibeTri(qz + vibeTri(qx));
        float dg2 = vibeTri(qy + vibeTri(qx));
        px = (px + dg0 + shift) * 1.6f;
        py = (py + dg1 + shift) * 1.6f;
        pz = (pz + dg2 + shift) * 1.6f;
        bpx *= 4.0f;
        bpy *= 4.0f;
        bpz *= 4.0f;
        z *= 0.9f;
        rz += vibeTri(pz + vibeTri(0.6f * px + 0.1f * vibeTri(py))) / z;
    }
    return vibeSafeSmoothstep(0.0f, 8.0f, rz + sin(rz + sin(z) * 2.8f) * 2.2f);
}

static inline float vibeSpark(float angle, float time) {
    const float PI_GL = 3.1415f;
    float idx = (angle / PI_GL) * 0.5f;
    float s = sin(PI_GL);
    float c = cos(PI_GL);
    float x = cos(angle);
    float y = sin(angle);
    float pa1 = atan2(x * s + y * c, x * c - y * s);
    float idx1 = (pa1 / PI_GL) * 0.5f;
    float idx21 = (pa1 / PI_GL + 1.0f) * 0.5f * PI_GL;
    float v = vibeTriNoise(idx, 0.0f, 0.0f, time);
    float seam = vibeSafeSmoothstep(0.9f, 1.0f, sin(idx21));
    if (seam > 0.0f) {
        v += (vibeTriNoise(idx1, 0.0f, idx1, time) - v) * seam;
    }
    float v2 = v * v;
    float v4 = v2 * v2;
    float v10 = v4 * v4 * v2;
    v = v * 0.2f + v10;
    return vibeSafeSmoothstep(0.0f, max(v, 1e-5f), 0.3f) * v;
}

/// Exact Metal port of desktop `ORIGINAL_VIBE_SKSL` 3-layer simplex-noise + angular-spark wave shader.
[[ stitchable ]] half4 originalVibe(
    float2 position,
    half4 currentColor,
    float2 uCenter,
    float uSide,
    float uTime,
    float uOpacity,
    float3 uAudio,
    float3 uReact,
    device const float *uColors,
    int uColorsCount
) {
    (void)currentColor;
    if (uColorsCount < 18) {
        return half4(0.0h);
    }

    float invHalfSide = 2.0f / max(uSide, 1.0f);
    float ux = ((position.x - uCenter.x) * invHalfSide) / 0.35f;
    float uy = -((position.y - uCenter.y) * invHalfSide) / 0.35f;
    float len = sqrt(ux * ux + uy * uy);

    if (len >= 8.0f) {
        return half4(0.0h);
    }

    float angle = (len > 1e-6f) ? atan2(uy, ux) : 0.0f;
    float sp = vibeSpark(angle, uTime);

    float3 rr = float3(0.0f);
    float alpha = 0.0f;
    float n0 = vibeSnoise3(ux * 1.2f, uy * 1.2f, uTime * 0.5f);

    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float like = (i == 0) ? uReact.x : ((i == 1) ? uReact.y : uReact.z);
        float audio = (i == 0) ? uAudio.x : ((i == 1) ? uAudio.y : uAudio.z);
        int c1Off = i * 3;
        int c2Off = (i + 3) * 3;
        float3 c1 = float3(uColors[c1Off], uColors[c1Off + 1], uColors[c1Off + 2]);
        float3 c2 = float3(uColors[c2Off], uColors[c2Off + 1], uColors[c2Off + 2]);
        float3 rot = (i == 0)
            ? float3(-0.3f, 0.3f, 0.2f)
            : ((i == 1) ? float3(-0.3f, -0.3f, -0.2f) : float3(-0.3f, -0.3f, 0.2f));

        float radius = 0.95f - 0.15f * fi;
        float width = 0.8f - 0.2f * fi;
        float sparkK = 1.0f - 0.3f * fi;
        float reactK = max(like, audio * 0.6f) * 50.0f;
        float base = sparkK * sp;
        float outer = radius + width * 0.5f + base * (1.0f + reactK * base) + 0.3f * n0;
        if (len >= outer) continue;

        float offset = 1.57f * fi;
        float ang = uTime * rot.z;
        float s = sin(ang);
        float c = cos(ang);
        float scale = 1.0f - like * 0.5f;
        float shiftX = rot.x * c - rot.y * s;
        float shiftY = rot.x * s + rot.y * c;

        float lx = ux * scale + shiftX;
        float ly = uy * scale + shiftY;
        float llen = sqrt(lx * lx + ly * ly);
        float r0 = vibeSnoise3(lx * 1.2f + offset, ly * 1.2f + offset, uTime * 0.5f + offset) * 0.5f + 0.5f;
        float sinT = sin(uTime + offset);
        float v0 = vibeSafeSmoothstep(r0 + 0.1f + (sinT + 1.0f), r0, llen);
        float a = v0 * vibeSafeSmoothstep(outer, 0.5f, len);
        if (a <= 0.0f) continue;

        float strength = max(like, audio);
        float strengthBase = 0.15f * (1.0f + 1.5f * (-sin(uTime * 2.0f + offset * 0.5f) * 0.5f)) + 0.3f * strength;
        float d0 = abs(llen - r0);
        float glow = strengthBase / (1.0f + d0 + d0 * 10.0f);
        float flash = 0.6f * like * (1.0f - vibeSafeSmoothstep(0.2f, outer * 0.8f, len));
        float m = ly * 2.0f;

        float3 col = clamp(c1 + (c2 - c1) * m + glow, 0.0f, 1.0f) + flash;
        rr += (col - rr) * a;
        alpha = max(alpha, a);
    }

    if (alpha <= 0.0f) {
        return half4(0.0h);
    }
    float outA = min(alpha, 1.0f) * uOpacity;
    return half4(half3(rr * outA), half(outA));
}

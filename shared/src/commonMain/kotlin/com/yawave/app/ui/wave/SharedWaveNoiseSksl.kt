package com.yawave.app.ui.wave

/**
 * Shared SkSL / AGSL math and 3D simplex noise primitives used by wave aura shaders.
 */
internal const val SHARED_WAVE_NOISE_SKSL: String = """float safeSmoothstep(float e0, float e1, float x) {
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
}"""

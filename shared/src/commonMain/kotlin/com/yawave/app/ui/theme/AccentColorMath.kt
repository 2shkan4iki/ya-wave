package com.yawave.app.ui.theme

import com.yawave.app.network.model.RgbColor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin accent color & aura palette derivation math.
 * Free of Compose UI types so both Compose (`:shared-ui`) and SwiftUI (`iosApp`) can use it.
 */
object AccentColorMath {
    const val DEFAULT_ACCENT_HEX = "#9B6BFF"
    const val LEGACY_DEFAULT_ACCENT_HEX = "#FFDB4D"

    fun parseHexRgb(hex: String): RgbColor? {
        val cleaned = hex.trim().removePrefix("#")
        if (cleaned.length != 6) return null
        val r = cleaned.substring(0, 2).toIntOrNull(16) ?: return null
        val g = cleaned.substring(2, 4).toIntOrNull(16) ?: return null
        val b = cleaned.substring(4, 6).toIntOrNull(16) ?: return null
        return RgbColor(r, g, b)
    }

    fun liftAccent(rgb: RgbColor): RgbColor {
        val rf = rgb.r / 255f
        val gf = rgb.g / 255f
        val bf = rgb.b / 255f
        val maxC = max(rf, max(gf, bf))
        if (maxC > 0.01f && maxC < 0.65f) {
            val scale = 0.65f / maxC
            return RgbColor(
                r = (rf * scale * 255f).roundToInt().coerceIn(0, 255),
                g = (gf * scale * 255f).roundToInt().coerceIn(0, 255),
                b = (bf * scale * 255f).roundToInt().coerceIn(0, 255),
            )
        }
        return rgb
    }

    fun shadeRgb(rgb: RgbColor, factor: Float): RgbColor = RgbColor(
        r = (rgb.r * factor).roundToInt().coerceIn(0, 255),
        g = (rgb.g * factor).roundToInt().coerceIn(0, 255),
        b = (rgb.b * factor).roundToInt().coerceIn(0, 255),
    )

    fun isLightColor(rgb: RgbColor): Boolean {
        val luma = 0.299f * rgb.r + 0.587f * rgb.g + 0.114f * rgb.b
        return luma > 160f
    }

    fun tonalVariant(rgb: RgbColor, hueShiftDeg: Float, satScale: Float): RgbColor {
        val rf = rgb.r / 255f
        val gf = rgb.g / 255f
        val bf = rgb.b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC

        var h = when {
            delta < 1e-5f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }
        if (h < 0f) h += 360f
        h = (h + hueShiftDeg + 360f) % 360f

        val s = (if (maxC < 1e-5f) 0f else (delta / maxC) * satScale).coerceIn(0f, 1f)
        val v = maxC.coerceIn(0f, 1f)

        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return RgbColor(
            r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255),
            g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255),
            b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255),
        )
    }

    fun paletteFromColor(rgb: RgbColor): List<RgbColor> {
        val c1 = liftAccent(rgb)
        val c2 = liftAccent(tonalVariant(c1, +14f, 1.10f))
        val c3 = liftAccent(tonalVariant(c1, -14f, 0.84f))
        return listOf(c1, c2, c3)
    }

    /**
     * Resolves effective lifted accent [RgbColor] from user preferences and current track color,
     * or returns `null` when default theme accent should be used.
     */
    fun resolveEffectiveAccentRgb(
        trackColorAccent: Boolean,
        accentColorHex: String,
        trackColor: RgbColor?,
    ): RgbColor? {
        if (trackColorAccent) {
            val rgb = trackColor ?: parseHexRgb(accentColorHex)
            return rgb?.let(::liftAccent)
        }
        if (accentColorHex.isBlank() || accentColorHex.equals(DEFAULT_ACCENT_HEX, ignoreCase = true)) {
            return null
        }
        return parseHexRgb(accentColorHex)?.let(::liftAccent)
    }
}

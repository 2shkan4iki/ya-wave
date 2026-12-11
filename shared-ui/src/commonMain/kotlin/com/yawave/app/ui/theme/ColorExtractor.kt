package com.yawave.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.model.RgbColor

/**
 * Compose-specific accent color & aura palette helpers built on [AccentColorMath].
 */
object ColorExtractor {
    const val DEFAULT_ACCENT_HEX = AccentColorMath.DEFAULT_ACCENT_HEX
    const val LEGACY_DEFAULT_ACCENT_HEX = AccentColorMath.LEGACY_DEFAULT_ACCENT_HEX

    fun parseHexRgb(hex: String): RgbColor? = AccentColorMath.parseHexRgb(hex)

    fun liftAccent(rgb: RgbColor): RgbColor = AccentColorMath.liftAccent(rgb)

    fun shadeRgb(rgb: RgbColor, factor: Float): RgbColor = AccentColorMath.shadeRgb(rgb, factor)

    fun onAccentColor(rgb: RgbColor): Color =
        if (AccentColorMath.isLightColor(rgb)) Color.Black else Color.White

    fun accentFromRgb(rgb: RgbColor): YaWaveAccent {
        val lifted = liftAccent(rgb)
        return YaWaveAccent(
            primary = lifted.toComposeColor(),
            hover = shadeRgb(lifted, 0.88f).toComposeColor(),
            pressed = shadeRgb(lifted, 1.15f).toComposeColor(),
            onPrimary = onAccentColor(lifted),
        )
    }

    fun tonalVariant(rgb: RgbColor, hueShiftDeg: Float, satScale: Float): RgbColor =
        AccentColorMath.tonalVariant(rgb, hueShiftDeg, satScale)

    fun paletteFromColor(rgb: RgbColor): List<RgbColor> =
        AccentColorMath.paletteFromColor(rgb)

    /**
     * Resolves `(customAccentEnabled, YaWaveAccent)` from user preferences and current track color.
     */
    fun resolveEffectiveAccent(
        trackColorAccent: Boolean,
        accentColorHex: String,
        trackColor: RgbColor?,
    ): Pair<Boolean, YaWaveAccent> {
        if (trackColorAccent) {
            val rgb = trackColor ?: parseHexRgb(accentColorHex)
            if (rgb != null) {
                return true to accentFromRgb(rgb)
            }
            return false to YaWaveAccent()
        }
        if (accentColorHex.isBlank() || accentColorHex.equals(DEFAULT_ACCENT_HEX, ignoreCase = true)) {
            return false to YaWaveAccent()
        }
        val rgb = parseHexRgb(accentColorHex) ?: return false to YaWaveAccent()
        return true to accentFromRgb(rgb)
    }

    fun RgbColor.toComposeColor(alpha: Float = 1f): Color =
        Color(r / 255f, g / 255f, b / 255f, alpha)
}

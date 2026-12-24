package com.yawave.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.yawave.app.network.model.RgbColor as ApiRgbColor
import com.yawave.app.ui.theme.RgbColor
import com.yawave.app.ui.theme.WavePalette
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.createPremulRgbaBitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sign

/**
 * 1:1 port of `yamusic-rs/android/src/blob.rs`:
 * Renders the 3D volumetric lit arch (134x160 dp) underneath each wave wheel card,
 * illuminated from top-right (0.6, -0.8) with a soft shadowed left edge, crisp specular
 * right rim highlight, volumetric horizontal shading, and smoothstep bottom fade.
 */
internal object MobileWaveBlobCache {
    private const val WIDTH_DP = 134f
    private const val HEIGHT_DP = 160f
    private const val DENSITY = 2f
    private const val MAX_CACHE_ENTRIES = 12

    private val cache = LinkedHashMap<RgbColor, ImageBitmap>()

    fun tintFor(coverRgb: ApiRgbColor?, isWinter: Boolean = false): RgbColor {
        if (isWinter) {
            if (coverRgb == null) return WinterPalette.FallbackThemeRgb
            return RgbColor(
                r = (coverRgb.r * 0.6f + 0x8C * 0.4f).toInt().coerceIn(0, 255),
                g = (coverRgb.g * 0.6f + 0xD8 * 0.4f).toInt().coerceIn(0, 255),
                b = (coverRgb.b * 0.6f + 0xFF * 0.4f).toInt().coerceIn(0, 255),
            )
        }
        val themeRgb = coverRgb?.let { RgbColor(it.r, it.g, it.b) }
        return WavePalette.bucketForColor(themeRgb).primary
    }

    fun getOrRender(color: RgbColor): ImageBitmap {
        cache.remove(color)?.let { hit ->
            cache[color] = hit
            return hit
        }
        while (cache.size >= MAX_CACHE_ENTRIES) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
        return render(color).also { cache[color] = it }
    }

    fun clear() {
        cache.clear()
    }

    private fun render(color: RgbColor): ImageBitmap {
        val w = (WIDTH_DP * DENSITY).toInt()
        val h = (HEIGHT_DP * DENSITY).toInt()
        val r = w / 2f
        val lx = 0.6f
        val ly = -0.8f
        val bytes = ByteArray(w * h * 4)

        var idx = 0
        for (py in 0 until h) {
            val y = py + 0.5f
            val fadeRaw = (1f - ((y / DENSITY - 15f) / 140f).coerceIn(0f, 1f))
            val fade = fadeRaw * fadeRaw * (3f - 2f * fadeRaw)

            for (px in 0 until w) {
                val x = px + 0.5f
                val dx = x - r

                val dist: Float
                val nx: Float
                val ny: Float
                if (y >= r) {
                    dist = r - abs(dx)
                    nx = dx.sign
                    ny = 0f
                } else {
                    val len = max(hypot(dx, y - r), 1e-3f)
                    dist = r - len
                    nx = dx / len
                    ny = (y - r) / len
                }

                // Shadowed left edge blurred by 10dp, lit right edge sharp
                val soft = 1f + 10f * DENSITY * max(-nx, 0f)
                val cover = ((dist + 0.5f) / soft).coerceIn(0f, 1f)
                if (cover > 0f && fade > 0f) {
                    val u = x / w
                    val lit = max(nx * lx + ny * ly, 0f)
                    val rim = lit * exp(-dist / (2f * DENSITY))
                    val body = 0.15f + 0.55f * u + 0.35f * rim
                    val a = (cover * fade).coerceIn(0f, 1f)

                    val cr = (color.r * body + 255f * 0.12f * rim).coerceAtMost(255f)
                    val cg = (color.g * body + 255f * 0.12f * rim).coerceAtMost(255f)
                    val cb = (color.b * body + 255f * 0.12f * rim).coerceAtMost(255f)

                    // Premultiplied RGBA
                    bytes[idx] = (cr * a).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 1] = (cg * a).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 2] = (cb * a).toInt().coerceIn(0, 255).toByte()
                    bytes[idx + 3] = (a * 255f).toInt().coerceIn(0, 255).toByte()
                }
                idx += 4
            }
        }
        return createPremulRgbaBitmap(w, h, bytes)
    }
}

@Composable
fun MobileWaveBlobImage(
    coverColor: ApiRgbColor?,
    modifier: Modifier = Modifier,
) {
    val isWinter = YaWaveTheme.isNewYearTheme
    val bitmap = remember(coverColor, isWinter) {
        val tint = MobileWaveBlobCache.tintFor(coverColor, isWinter = isWinter)
        MobileWaveBlobCache.getOrRender(tint)
    }
    Image(
        bitmap = bitmap,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = modifier,
    )
}

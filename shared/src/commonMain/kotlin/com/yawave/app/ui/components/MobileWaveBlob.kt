package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.yawave.app.network.model.RgbColor as ApiRgbColor
import com.yawave.app.ui.theme.RgbColor
import com.yawave.app.ui.theme.WavePalette
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.createPremulRgbaBitmap
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 1:1 port of `yamusic-rs/android/src/blob.rs`:
 * Renders the 3D volumetric lit arch (134x160 dp) underneath each wave wheel card,
 * illuminated from top-right (0.6, -0.8) with a soft shadowed left edge, crisp specular
 * right rim highlight, volumetric horizontal shading, and smoothstep bottom fade.
 *
 * The color-independent body and specular rim masks are rendered once on [Dispatchers.Default]
 * and tinted on the GPU via [ColorFilter.tint] with [BlendMode.Modulate], avoiding any
 * synchronous per-color CPU bitmap rendering on the Main thread.
 */
internal object MobileWaveBlobCache {
    internal const val WIDTH_DP = 134f
    internal const val HEIGHT_DP = 160f
    internal const val DENSITY = 2f

    internal data class BlobMasks(
        val body: ImageBitmap,
        val rim: ImageBitmap,
    )

    private val mutex = Mutex()

    @Volatile
    private var cachedMasks: BlobMasks? = null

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

    fun cachedMasksOrNull(): BlobMasks? = cachedMasks

    suspend fun getOrCreateMasks(): BlobMasks {
        cachedMasks?.let { return it }
        return mutex.withLock {
            cachedMasks?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                renderMasks()
            }.also { cachedMasks = it }
        }
    }

    fun clear() {
        cachedMasks = null
    }

    internal fun renderMasks(): BlobMasks {
        val w = (WIDTH_DP * DENSITY).toInt()
        val h = (HEIGHT_DP * DENSITY).toInt()
        val r = w / 2f
        val lx = 0.6f
        val ly = -0.8f
        val bodyBytes = ByteArray(w * h * 4)
        val rimBytes = ByteArray(w * h * 4)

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
                    val body = (0.15f + 0.55f * u + 0.35f * rim).coerceIn(0f, 1f)
                    val a = (cover * fade).coerceIn(0f, 1f)

                    // Premultiplied monochrome body mask (modulated by tint color on GPU)
                    val bodyPremul = (body * a * 255f).toInt().coerceIn(0, 255).toByte()
                    val alphaByte = (a * 255f).toInt().coerceIn(0, 255).toByte()
                    bodyBytes[idx] = bodyPremul
                    bodyBytes[idx + 1] = bodyPremul
                    bodyBytes[idx + 2] = bodyPremul
                    bodyBytes[idx + 3] = alphaByte

                    // Premultiplied white specular rim highlight
                    val rimPremul = (255f * 0.12f * rim * a).toInt().coerceIn(0, 255).toByte()
                    rimBytes[idx] = rimPremul
                    rimBytes[idx + 1] = rimPremul
                    rimBytes[idx + 2] = rimPremul
                    rimBytes[idx + 3] = rimPremul
                }
                idx += 4
            }
        }
        return BlobMasks(
            body = createPremulRgbaBitmap(w, h, bodyBytes),
            rim = createPremulRgbaBitmap(w, h, rimBytes),
        )
    }
}

@Composable
fun MobileWaveBlobImage(
    coverColor: ApiRgbColor?,
    modifier: Modifier = Modifier,
) {
    val isWinter = YaWaveTheme.isNewYearTheme
    val tint = remember(coverColor, isWinter) {
        MobileWaveBlobCache.tintFor(coverColor, isWinter = isWinter)
    }
    val tintColor = remember(tint) { Color(tint.r, tint.g, tint.b) }
    var masks by remember { mutableStateOf(MobileWaveBlobCache.cachedMasksOrNull()) }

    LaunchedEffect(Unit) {
        if (masks == null) {
            masks = MobileWaveBlobCache.getOrCreateMasks()
        }
    }

    Canvas(modifier = modifier) {
        val dstW = size.width.roundToInt().coerceAtLeast(1)
        val dstH = size.height.roundToInt().coerceAtLeast(1)
        val ready = masks
        if (ready != null) {
            drawImage(
                image = ready.body,
                dstSize = IntSize(dstW, dstH),
                colorFilter = ColorFilter.tint(tintColor, BlendMode.Modulate),
                filterQuality = FilterQuality.Medium,
            )
            drawImage(
                image = ready.rim,
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.Medium,
            )
        } else {
            // Instant GPU fallback while the color-independent masks render off-thread on first launch.
            val radius = max(size.width, size.height) * 0.72f
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        tintColor.copy(alpha = 0.65f),
                        tintColor.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.65f, size.height * 0.25f),
                    radius = radius.coerceAtLeast(1f),
                ),
            )
        }
    }
}

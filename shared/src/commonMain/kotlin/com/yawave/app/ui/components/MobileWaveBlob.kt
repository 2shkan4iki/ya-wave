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
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Renders the 3D volumetric glowing orb (152x158 dp) underneath mobile wave wheel entity cards,
 * illuminated from top-right (0.82, -0.57) with a softly diffused shadowed left edge, crisp
 * circular outer right edge with a specular crescent rim highlight, rich horizontal shading,
 * and smoothstep bottom dissolve above the navigation bar.
 *
 * The color-independent body and specular rim masks are rendered once on [Dispatchers.Default]
 * and tinted on the GPU via [ColorFilter.tint] with [BlendMode.Modulate], avoiding any
 * synchronous per-color CPU bitmap rendering on the Main thread.
 */
internal object MobileWaveBlobCache {
    internal const val WIDTH_DP = 152f
    internal const val HEIGHT_DP = 158f
    internal const val DENSITY = 2f

    internal data class BlobMasks(
        val body: ImageBitmap,
        val rim: ImageBitmap,
    )

    private val mutex = Mutex()

    @Volatile
    private var cachedMasks: BlobMasks? = null

    fun tintFor(coverRgb: ApiRgbColor?, isWinter: Boolean = false): RgbColor {
        if (coverRgb == null) {
            return if (isWinter) WinterPalette.FallbackThemeRgb else WavePalette.bucketForColor(null).primary
        }
        return WavePalette.bucketForColor(RgbColor(coverRgb.r, coverRgb.g, coverRgb.b)).primary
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
        val cx = w * 0.50f
        val cy = h * 0.47f
        val rx = w * 0.47f
        val ry = h * 0.45f
        val avgR = (rx + ry) * 0.5f
        val lx = 0.82f
        val ly = -0.57f
        val bodyBytes = ByteArray(w * h * 4)
        val rimBytes = ByteArray(w * h * 4)

        var idx = 0
        for (py in 0 until h) {
            val y = py + 0.5f
            val yFrac = y / h
            val fadeRaw = (1f - ((yFrac - 0.56f) / 0.42f).coerceIn(0f, 1f))
            val fade = fadeRaw * fadeRaw * (3f - 2f * fadeRaw)

            for (px in 0 until w) {
                val x = px + 0.5f
                val ex = (x - cx) / rx
                val ey = (y - cy) / ry
                val eLen = max(hypot(ex, ey), 1e-4f)
                val dist = (1f - eLen) * avgR

                val gnx = ex / rx
                val gny = ey / ry
                val gLen = max(hypot(gnx, gny), 1e-4f)
                val nx = gnx / gLen
                val ny = gny / gLen

                // Shadowed left edge softly diffused into darkness, lit right edge razor-crisp
                val soft = (1.15f + 16f * max(-nx, 0f)) * DENSITY
                val cover = ((dist + 0.75f) / soft).coerceIn(0f, 1f)
                if (cover > 0f && fade > 0f) {
                    val u = ((x - (cx - rx)) / (2f * rx)).coerceIn(0f, 1f)
                    val sideGlow = u.toDouble().pow(0.85).toFloat()
                    val lit = max(nx * lx + ny * ly, 0f)
                    val rimBand = lit * exp(-max(dist, 0f) / (10f * DENSITY))
                    val specRim = lit * lit * exp(-max(dist, 0f) / (2.2f * DENSITY))
                    val body = (0.12f + 0.72f * sideGlow + 0.28f * rimBand).coerceIn(0f, 1f)
                    val a = (cover * fade).coerceIn(0f, 1f)

                    // Premultiplied monochrome body mask (modulated by tint color on GPU)
                    val alphaInt = (a * 255f).roundToInt().coerceIn(0, 255)
                    val bodyPremul = (body * a * 255f).roundToInt().coerceIn(0, alphaInt).toByte()
                    val alphaByte = alphaInt.toByte()
                    bodyBytes[idx] = bodyPremul
                    bodyBytes[idx + 1] = bodyPremul
                    bodyBytes[idx + 2] = bodyPremul
                    bodyBytes[idx + 3] = alphaByte

                    // Premultiplied white specular rim highlight
                    val rimPremul = (255f * 0.42f * specRim * a).roundToInt().coerceIn(0, 255).toByte()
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
            val radius = minOf(size.width, size.height) * 0.52f
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        tintColor.copy(alpha = 0.65f),
                        tintColor.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.58f, size.height * 0.42f),
                    radius = radius.coerceAtLeast(1f),
                ),
            )
        }
    }
}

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
 * Renders the vertical-leaning 3D volumetric glowing dome/capsule (216x204 dp) underneath mobile
 * wave wheel entity cards, illuminated from top-right (0.84, -0.54) with a razor-thin crisp
 * top-right specular contour, vivid right-side body glow, deeply diffused left/bottom-left
 * shadow, and smoothstep bottom dissolve above the navigation bar.
 *
 * The color-independent body and specular rim masks are rendered once on [Dispatchers.Default]
 * and tinted on the GPU via [ColorFilter.tint] with [BlendMode.Modulate], avoiding any
 * synchronous per-color CPU bitmap rendering on the Main thread.
 */
internal object MobileWaveBlobCache {
    internal const val WIDTH_DP = 216f
    internal const val HEIGHT_DP = 204f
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
        val x0 = (WIDTH_DP * 0.50f + 4f) * DENSITY
        val y0 = 76f * DENSITY
        val x1 = (WIDTH_DP * 0.50f - 8f) * DENSITY
        val y1 = 136f * DENSITY
        val r0 = 76f * DENSITY
        val r1 = 68f * DENSITY
        val vx = x1 - x0
        val vy = y1 - y0
        val vLen2 = vx * vx + vy * vy
        val lx = 0.84f
        val ly = -0.54f
        val bodyBytes = ByteArray(w * h * 4)
        val rimBytes = ByteArray(w * h * 4)

        var idx = 0
        for (py in 0 until h) {
            val y = py + 0.5f
            val dyDp = y / DENSITY
            val uy = (dyDp / 184f).coerceIn(0f, 1f)
            val yFadeRaw = (1f - ((dyDp - 56f) / 136f).coerceIn(0f, 1f))
            val yFade = yFadeRaw * yFadeRaw * (3f - 2f * yFadeRaw)
            val botSoft = max(0f, (dyDp - 112f) / 64f)
            val botSoftTerm = 22f * botSoft.toDouble().pow(1.35).toFloat()
            val edgeY = minOf(py / (2f * DENSITY), (h - 1 - py) / (16f * DENSITY))

            for (px in 0 until w) {
                val x = px + 0.5f
                val t = (((x - x0) * vx + (y - y0) * vy) / vLen2).coerceIn(0f, 1f)
                val qx = x0 + t * vx
                val qy = y0 + t * vy
                val rad = r0 + t * (r1 - r0)
                val ddx = x - qx
                val ddy = y - qy

                // Smooth asymmetric left sweep (C1-continuous across ddx = 0)
                val leftMixRaw = (-ddx / (16f * DENSITY)).coerceIn(0f, 1f)
                val leftMix = leftMixRaw * leftMixRaw * (3f - 2f * leftMixRaw)
                val scaleX = 1f + 0.24f * leftMix
                val sx = ddx / scaleX
                val dLen = max(hypot(sx, ddy), 1e-4f)
                val gx = sx / (scaleX * dLen)
                val gy = ddy / dLen
                val gLen = max(hypot(gx, gy), 1e-4f)
                val nx = gx / gLen
                val ny = gy / gLen
                val dist = (rad - dLen) / gLen

                // Razor-crisp lit right/upper-right edge, deeply diffused left/bottom-left shadow
                val leftShadow = max(0f, -nx * 0.90f + ny * 0.25f)
                val softPx = (0.95f + 34f * leftShadow.toDouble().pow(1.25).toFloat() + botSoftTerm) * DENSITY
                val cover = ((dist + 0.6f + 10f * leftShadow * DENSITY) / softPx).coerceIn(0f, 1f)
                if (cover > 0f) {
                    val ux = ((x - (x0 - r0 * 1.24f)) / (r0 * 2.24f)).coerceIn(0f, 1f)
                    val diag = (0.58f * ux + 0.42f * (1f - uy)).coerceIn(0f, 1f)
                    val leftFadeRaw = ((ux - 0.03f) / 0.48f).coerceIn(0f, 1f)
                    val leftFade = leftFadeRaw * leftFadeRaw * (3f - 2f * leftFadeRaw)
                    val edgeX = minOf(px / (14f * DENSITY), (w - 1 - px) / (5f * DENSITY))
                    val boxGuard = minOf(edgeX, edgeY).coerceIn(0f, 1f)
                    val a = (cover * yFade * (0.18f + 0.82f * leftFade) * boxGuard).coerceIn(0f, 1f)
                    if (a > 0f) {
                        val lit = max(nx * lx + ny * ly, 0f)
                        val specRim = lit.toDouble().pow(1.25).toFloat() * exp(-max(dist, 0f) / (0.95f * DENSITY))
                        val edgeGlow = lit * exp(-max(dist, 0f) / (9.5f * DENSITY))
                        val shade = (0.09f + 0.94f * diag.toDouble().pow(1.32).toFloat() + 0.32f * edgeGlow).coerceIn(0f, 1f)

                        // Premultiplied monochrome body mask (modulated by tint color on GPU)
                        val alphaInt = (a * 255f).roundToInt().coerceIn(0, 255)
                        val bodyPremul = (shade * a * 255f).roundToInt().coerceIn(0, alphaInt).toByte()
                        val alphaByte = alphaInt.toByte()
                        bodyBytes[idx] = bodyPremul
                        bodyBytes[idx + 1] = bodyPremul
                        bodyBytes[idx + 2] = bodyPremul
                        bodyBytes[idx + 3] = alphaByte

                        // Premultiplied white specular rim highlight
                        val rimPremul = (255f * 0.82f * specRim * a).roundToInt().coerceIn(0, 255).toByte()
                        rimBytes[idx] = rimPremul
                        rimBytes[idx + 1] = rimPremul
                        rimBytes[idx + 2] = rimPremul
                        rimBytes[idx + 3] = rimPremul
                    }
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

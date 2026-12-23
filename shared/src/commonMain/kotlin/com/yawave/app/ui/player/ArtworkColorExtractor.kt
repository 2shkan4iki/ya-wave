package com.yawave.app.ui.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

const val DEFAULT_PLAYER_BG_HEX = 0xFF1A1D24
val DefaultPlayerBackgroundColor = Color(DEFAULT_PLAYER_BG_HEX)

private const val DEFAULT_ACHROMATIC_HUE = 220f

/**
 * Extracts a darkened, saturated background color from the bottom slice of [bitmap].
 */
fun extractBottomAverageColor(
    bitmap: ImageBitmap,
    bottomFraction: Float = 0.28f,
    targetSamplesPerAxis: Int = 48,
): Color {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return DefaultPlayerBackgroundColor

    val clampedFraction = bottomFraction.coerceIn(0.25f, 0.30f)
    val regionHeight = (height * clampedFraction).roundToInt().coerceIn(1, height)
    val startY = (height - regionHeight).coerceAtLeast(0)

    val buffer = IntArray(width * regionHeight)
    bitmap.readPixels(
        buffer = buffer,
        startX = 0,
        startY = startY,
        width = width,
        height = regionHeight,
        bufferOffset = 0,
        stride = width,
    )

    val samples = targetSamplesPerAxis.coerceAtLeast(1)
    val stepX = (width / samples).coerceAtLeast(1)
    val stepY = (regionHeight / samples).coerceAtLeast(1)

    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var count = 0L

    var y = 0
    while (y < regionHeight) {
        val rowOffset = y * width
        var x = 0
        while (x < width) {
            val argb = buffer[rowOffset + x]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha > 0) {
                sumR += (argb ushr 16) and 0xFF
                sumG += (argb ushr 8) and 0xFF
                sumB += argb and 0xFF
                count++
            }
            x += stepX
        }
        y += stepY
    }

    if (count == 0L) return DefaultPlayerBackgroundColor

    val rawColor = Color(
        red = (sumR.toFloat() / (count * 255f)).coerceIn(0f, 1f),
        green = (sumG.toFloat() / (count * 255f)).coerceIn(0f, 1f),
        blue = (sumB.toFloat() / (count * 255f)).coerceIn(0f, 1f),
        alpha = 1f,
    )
    return adjustColorForPlayerBackground(rawColor)
}

/**
 * Normalizes a sampled artwork color so it serves as a rich, readable dark player backdrop.
 */
fun adjustColorForPlayerBackground(
    color: Color,
    maxLightness: Float = 0.35f,
    minSaturation: Float = 0.40f,
): Color {
    val hsl = rgbToHsl(color.red, color.green, color.blue)
    val hue = if (hsl[1] < 0.02f) DEFAULT_ACHROMATIC_HUE else hsl[0]
    val safeMaxL = maxLightness.coerceIn(0f, 1f)
    val safeMinL = 0.08f.coerceAtMost(safeMaxL)
    val safeMinS = minSaturation.coerceIn(0f, 1f)

    var targetL = hsl[2].coerceIn(safeMinL, safeMaxL)
    var targetS = hsl[1].coerceAtLeast(safeMinS).coerceIn(0f, 1f)

    var rgb = hslToRgb(hue, targetS, targetL)
    var result = Color(rgb[0], rgb[1], rgb[2], 1f)

    // Compensate for Compose 8-bit sRGB Color quantization so post-quantization HSL
    // still strictly satisfies lightness <= maxLightness and saturation >= minSaturation.
    val actualHsl = rgbToHsl(result.red, result.green, result.blue)
    if (actualHsl[2] > safeMaxL || (safeMinS > 0f && targetL > 0.01f && actualHsl[1] < safeMinS)) {
        if (actualHsl[2] > safeMaxL) {
            targetL = (targetL - 0.006f).coerceIn(0f, safeMaxL)
        }
        if (safeMinS > 0f && targetL > 0.01f && actualHsl[1] < safeMinS) {
            targetS = (targetS + 0.01f).coerceIn(safeMinS, 1f)
        }
        rgb = hslToRgb(hue, targetS, targetL)
        result = Color(rgb[0], rgb[1], rgb[2], 1f)
    }
    return result
}

internal fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val rf = r.coerceIn(0f, 1f)
    val gf = g.coerceIn(0f, 1f)
    val bf = b.coerceIn(0f, 1f)

    val max = max(rf, max(gf, bf))
    val min = min(rf, min(gf, bf))
    val delta = max - min
    val l = (max + min) * 0.5f

    if (delta <= 1e-6f) {
        return floatArrayOf(0f, 0f, l)
    }

    val s = if (l > 0.5f) {
        delta / (2f - max - min).coerceAtLeast(1e-6f)
    } else {
        delta / (max + min).coerceAtLeast(1e-6f)
    }

    var h = when (max) {
        rf -> (gf - bf) / delta + (if (gf < bf) 6f else 0f)
        gf -> (bf - rf) / delta + 2f
        else -> (rf - gf) / delta + 4f
    }
    h *= 60f
    if (h < 0f) h += 360f
    if (h >= 360f) h -= 360f

    return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun hslToRgb(h: Float, s: Float, l: Float): FloatArray {
    val sf = s.coerceIn(0f, 1f)
    val lf = l.coerceIn(0f, 1f)
    if (sf <= 1e-6f) {
        return floatArrayOf(lf, lf, lf)
    }

    val hf = ((h % 360f) + 360f) % 360f
    val c = (1f - abs(2f * lf - 1f)) * sf
    val x = c * (1f - abs((hf / 60f) % 2f - 1f))
    val m = lf - c * 0.5f

    val (r1, g1, b1) = when {
        hf < 60f -> Triple(c, x, 0f)
        hf < 120f -> Triple(x, c, 0f)
        hf < 180f -> Triple(0f, c, x)
        hf < 240f -> Triple(0f, x, c)
        hf < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }

    return floatArrayOf(
        (r1 + m).coerceIn(0f, 1f),
        (g1 + m).coerceIn(0f, 1f),
        (b1 + m).coerceIn(0f, 1f),
    )
}

fun isSquareArtwork(intrinsicSize: Size): Boolean =
    intrinsicSize.isSpecified &&
        intrinsicSize.width > 0f &&
        intrinsicSize.height > 0f &&
        (intrinsicSize.width / intrinsicSize.height) in 0.85f..1.18f

fun createEaseInOutScrimStops(
    backgroundColor: Color,
    startYFraction: Float = 0.50f,
): Array<Pair<Float, Color>> {
    val start = startYFraction.coerceIn(0f, 1f)
    val span = 1f - start
    val steps = floatArrayOf(0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f)
    return Array(steps.size + 1) { index ->
        if (index == 0) {
            0f to Color.Transparent
        } else {
            val t = steps[index - 1]
            val alpha = if (t < 0.5f) {
                4f * t * t * t
            } else {
                1f - (-2f * t + 2f).pow(3) / 2f
            }.coerceIn(0f, 1f)
            val stopY = (start + span * t).coerceIn(0f, 1f)
            stopY to backgroundColor.copy(alpha = alpha)
        }
    }
}

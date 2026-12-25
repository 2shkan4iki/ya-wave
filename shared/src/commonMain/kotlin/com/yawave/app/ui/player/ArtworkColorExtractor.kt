package com.yawave.app.ui.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

const val DEFAULT_PLAYER_BG_HEX = 0xFF1A1D24
val DefaultPlayerBackgroundColor = Color(DEFAULT_PLAYER_BG_HEX)

private const val DEFAULT_ACHROMATIC_HUE = 220f

/**
 * Three-stop cover-faithful palette extracted across the full artwork for the fullscreen aura.
 */
data class CoverAuraColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
)

private fun hueDistanceDegrees(h1: Float, h2: Float): Float =
    abs(((h1 - h2) % 360f + 540f) % 360f - 180f)

private fun hslToComposeColor(h: Float, s: Float, l: Float): Color {
    val rgb = hslToRgb(h, s, l)
    return Color(rgb[0], rgb[1], rgb[2], 1f)
}

private fun normalizeCoverAuraColor(hsl: FloatArray, coverageScale: Float): Color {
    val clampedCoverage = coverageScale.coerceIn(0f, 1f)
    val s = (hsl[1] * (0.88f + 0.14f * clampedCoverage)).coerceIn(0.08f, 0.72f)
    val l = hsl[2].coerceIn(0.32f, 0.48f)
    return hslToComposeColor(hsl[0], s, l)
}

/**
 * Extracts an area-faithful, cover-harmonious 3-color palette across the full [bitmap] by
 * bucketing chromatic pixels into 24 hue slices (15° each) without inflating muted borders or
 * tiny accent patches into neon blobs.
 */
fun extractCoverAuraColors(
    bitmap: ImageBitmap,
    targetSamplesPerAxis: Int = 24,
): CoverAuraColors? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null

    val rowBuffer = IntArray(width)

    val samples = targetSamplesPerAxis.coerceAtLeast(1)
    val stepX = (width / samples).coerceAtLeast(1)
    val stepY = (height / samples).coerceAtLeast(1)

    val bucketCount = 24
    val bucketWeight = FloatArray(bucketCount)
    val bucketR = FloatArray(bucketCount)
    val bucketG = FloatArray(bucketCount)
    val bucketB = FloatArray(bucketCount)
    var chromaticPixels = 0
    var avgR = 0f
    var avgG = 0f
    var avgB = 0f
    var totalSampled = 0

    var y = 0
    while (y < height) {
        bitmap.readPixels(
            buffer = rowBuffer,
            startX = 0,
            startY = y,
            width = width,
            height = 1,
            bufferOffset = 0,
            stride = width,
        )
        var x = 0
        while (x < width) {
            val argb = rowBuffer[x]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha > 0) {
                totalSampled++
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                avgR += r
                avgG += g
                avgB += b
                val hsl = rgbToHsl(r, g, b)
                val sat = hsl[1]
                val lit = hsl[2]
                if (sat >= 0.18f && lit in 0.08f..0.92f) {
                    chromaticPixels++
                    val bucket = (hsl[0] / 15f).toInt().coerceIn(0, bucketCount - 1)
                    val weight = (0.65f + sat * 0.85f) * (1f - abs(lit - 0.46f) * 1.05f).coerceAtLeast(0.20f)
                    bucketWeight[bucket] += weight
                    bucketR[bucket] += r * weight
                    bucketG[bucket] += g * weight
                    bucketB[bucket] += b * weight
                }
            }
            x += stepX
        }
        y += stepY
    }

    if (totalSampled == 0) return null

    val chromaticCoverage = chromaticPixels.toFloat() / totalSampled.toFloat()
    if (chromaticCoverage < 0.10f) {
        val avgHsl = rgbToHsl(
            avgR / totalSampled.toFloat(),
            avgG / totalSampled.toFloat(),
            avgB / totalSampled.toFloat(),
        )
        val neutralHue = if (avgHsl[1] < 0.02f) DEFAULT_ACHROMATIC_HUE else avgHsl[0]
        val neutralSat = if (avgHsl[1] < 0.02f) 0.04f else (avgHsl[1] * 0.85f).coerceAtMost(0.16f)
        return CoverAuraColors(
            primary = hslToComposeColor(neutralHue, neutralSat, 0.42f),
            secondary = hslToComposeColor(neutralHue, (neutralSat * 0.90f).coerceAtMost(0.16f), 0.34f),
            tertiary = hslToComposeColor(neutralHue, (neutralSat * 0.80f).coerceAtMost(0.16f), 0.24f),
        )
    }

    val bucketHsls = Array<FloatArray?>(bucketCount) { i ->
        val w = bucketWeight[i]
        if (w > 0f) {
            rgbToHsl(bucketR[i] / w, bucketG[i] / w, bucketB[i] / w)
        } else {
            null
        }
    }

    var primaryIdx = -1
    var primaryWeight = 0f
    for (i in 0 until bucketCount) {
        if (bucketWeight[i] > primaryWeight) {
            primaryWeight = bucketWeight[i]
            primaryIdx = i
        }
    }
    val primaryHsl = bucketHsls[primaryIdx] ?: return null
    val primaryColor = normalizeCoverAuraColor(primaryHsl, chromaticCoverage)
    val primaryNormS = (primaryHsl[1] * (0.88f + 0.14f * chromaticCoverage)).coerceIn(0.08f, 0.72f)
    val primaryNormL = primaryHsl[2].coerceIn(0.32f, 0.48f)

    var secondaryIdx = -1
    var secondaryWeight = 0f
    val minSecondaryWeight = primaryWeight * 0.25f
    for (i in 0 until bucketCount) {
        val hsl = bucketHsls[i] ?: continue
        val w = bucketWeight[i]
        if (w >= minSecondaryWeight &&
            w > secondaryWeight &&
            hueDistanceDegrees(hsl[0], primaryHsl[0]) >= 32f
        ) {
            secondaryWeight = w
            secondaryIdx = i
        }
    }

    val secondaryHue: Float
    val secondaryColor: Color
    if (secondaryIdx >= 0) {
        val secHsl = bucketHsls[secondaryIdx]!!
        secondaryHue = secHsl[0]
        val rawSec = normalizeCoverAuraColor(secHsl, chromaticCoverage)
        secondaryColor = lerp(rawSec, primaryColor, 0.28f)
    } else {
        secondaryHue = (primaryHsl[0] + 10f) % 360f
        secondaryColor = hslToComposeColor(
            h = secondaryHue,
            s = (primaryNormS * 0.94f).coerceIn(0.08f, 0.72f),
            l = (primaryNormL + 0.05f).coerceIn(0.32f, 0.53f),
        )
    }

    var tertiaryIdx = -1
    var tertiaryWeight = 0f
    val minTertiaryWeight = primaryWeight * 0.20f
    for (i in 0 until bucketCount) {
        val hsl = bucketHsls[i] ?: continue
        val w = bucketWeight[i]
        if (w >= minTertiaryWeight &&
            w > tertiaryWeight &&
            hueDistanceDegrees(hsl[0], primaryHsl[0]) >= 32f &&
            hueDistanceDegrees(hsl[0], secondaryHue) >= 32f
        ) {
            tertiaryWeight = w
            tertiaryIdx = i
        }
    }

    val tertiaryColor = if (tertiaryIdx >= 0) {
        val rawTert = normalizeCoverAuraColor(bucketHsls[tertiaryIdx]!!, chromaticCoverage)
        lerp(rawTert, primaryColor, 0.22f)
    } else {
        hslToComposeColor(
            h = (primaryHsl[0] - 8f + 360f) % 360f,
            s = primaryNormS,
            l = (primaryNormL - 0.09f).coerceAtLeast(0.20f),
        )
    }

    return CoverAuraColors(
        primary = primaryColor,
        secondary = secondaryColor,
        tertiary = tertiaryColor,
    )
}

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
 * Computes the average WCAG relative luminance (0f..1f) of the top strip of [bitmap]
 * after simulating a [androidx.compose.ui.layout.ContentScale.Crop] center-crop to
 * [targetAspectRatio]. Returns `0f` if the bitmap is empty or fully transparent.
 */
fun extractTopRegionLuminance(
    bitmap: ImageBitmap,
    targetAspectRatio: Float = 3f / 4f,
    topFraction: Float = 0.16f,
    targetSamplesPerAxis: Int = 36,
): Float {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0 || targetAspectRatio <= 0f) return 0f

    val bitmapAspect = width.toFloat() / height.toFloat()
    val cropX: Int
    val cropY: Int
    val cropW: Int
    val cropH: Int
    if (bitmapAspect > targetAspectRatio) {
        cropH = height
        cropY = 0
        cropW = (height * targetAspectRatio).roundToInt().coerceIn(1, width)
        cropX = ((width - cropW) / 2).coerceIn(0, width - cropW)
    } else {
        cropW = width
        cropX = 0
        cropH = (width / targetAspectRatio).roundToInt().coerceIn(1, height)
        cropY = ((height - cropH) / 2).coerceIn(0, height - cropH)
    }

    val clampedTopFraction = topFraction.coerceIn(0.01f, 1f)
    val sampleHeight = (cropH * clampedTopFraction).roundToInt().coerceIn(1, cropH)
    val sampleEndY = (cropY + sampleHeight).coerceAtMost(cropY + cropH)
    val samples = targetSamplesPerAxis.coerceAtLeast(1)
    val stepX = (cropW / samples).coerceAtLeast(1)
    val stepY = (sampleHeight / samples).coerceAtLeast(1)

    val rowBuffer = IntArray(cropW)
    var lumSum = 0.0
    var count = 0

    var y = cropY
    while (y < sampleEndY) {
        bitmap.readPixels(
            buffer = rowBuffer,
            startX = cropX,
            startY = y,
            width = cropW,
            height = 1,
            bufferOffset = 0,
            stride = cropW,
        )
        var dx = 0
        while (dx < cropW) {
            val argb = rowBuffer[dx]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha > 0) {
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                lumSum += Color(r, g, b, 1f).luminance().toDouble()
                count++
            }
            dx += stepX
        }
        y += stepY
    }

    if (count == 0) return 0f
    return (lumSum / count.toDouble()).toFloat().coerceIn(0f, 1f)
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

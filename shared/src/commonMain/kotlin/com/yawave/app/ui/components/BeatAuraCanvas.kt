package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.VibeHsl
import com.yawave.app.ui.wave.VibePalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Polls [BassMeterBus.currentTargetEnergy] at display refresh rate while [active] and [isPlaying]
 * are true, smoothing it through [BeatEnvelopeSmoother] (1:1 port of `YMPlayerBeatPulseDriver.tick:`).
 * Never uses a synthetic fixed-period timer; decays cleanly to 0 when no fresh audio tap is active.
 */
@Composable
fun rememberBeatLevel(
    active: Boolean,
    isPlaying: Boolean,
    sharpnessPercent: Int,
): Float {
    var level by remember { mutableFloatStateOf(0f) }
    val smoother = remember { BeatEnvelopeSmoother() }

    LaunchedEffect(sharpnessPercent) {
        BassMeterBus.setSharpnessPercent(sharpnessPercent)
    }

    LaunchedEffect(active, isPlaying) {
        if (!active || !isPlaying) {
            smoother.reset()
            level = 0f
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastNanos == 0L) {
                    1.0 / 60.0
                } else {
                    (frameNanos - lastNanos) / 1_000_000_000.0
                }
                lastNanos = frameNanos
                val rawTarget = BassMeterBus.currentTargetEnergy()
                level = smoother.step(rawTarget, dtSec, BassMeterBus.sharpness)
            }
        }
    }

    return level
}

/**
 * Continuous time in seconds driven by display frames for smooth aura motion.
 */
@Composable
fun rememberAuraClock(active: Boolean): Float {
    var timeSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val baseTimeSec = timeSec
        var startNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                timeSec = baseTimeSec + ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
            }
        }
    }
    return timeSec
}

/**
 * Computes cover scale pulse using FckYMusic's Hermite smoothstep formula:
 * `1.0 + beat_eased * (0.012 + 0.022 * sharpness)`.
 */
fun computeBeatCoverScale(
    enabled: Boolean,
    isPlaying: Boolean,
    bassLevel: Float,
    sharpnessPercent: Int,
): Float {
    if (!enabled || !isPlaying) return 1f
    val b = bassLevel.coerceIn(0f, 1f)
    val eased = b * b * (3f - 2f * b)
    val s = (0.15f + 0.85f * (sharpnessPercent.coerceIn(0, 100) / 100f)).coerceIn(0.15f, 1f)
    return 1f + eased * (0.012f + 0.022f * s)
}

internal data class WaveAuraPalette(
    val top: Color,
    val middle: Color,
    val bottom: Color,
)

internal fun Color.toRgbColor(): RgbColor = RgbColor(
    r = (red * 255f).roundToInt().coerceIn(0, 255),
    g = (green * 255f).roundToInt().coerceIn(0, 255),
    b = (blue * 255f).roundToInt().coerceIn(0, 255),
)

internal fun VibeHsl.toComposeColor(): Color {
    val normalizedHue = (((h % 360.0) + 360.0) % 360.0).toFloat()
    return Color.hsl(
        hue = normalizedHue,
        saturation = s.coerceIn(0.0, 1.0).toFloat(),
        lightness = l.coerceIn(0.0, 1.0).toFloat(),
    )
}

internal fun resolveWaveAuraPalette(
    baseColor: RgbColor?,
    fallbackColor: Color?,
    isWinter: Boolean,
): WaveAuraPalette {
    val effectiveRgb = baseColor ?: fallbackColor?.toRgbColor()
    val vibePalette = when {
        effectiveRgb != null && isWinter -> VibePalette.winterFromRgb(effectiveRgb)
        effectiveRgb != null -> VibePalette.fromRgb(effectiveRgb)
        isWinter -> VibePalette.winterFromRgb(WinterPalette.FallbackRgb)
        else -> VibePalette.DEFAULT
    }
    return WaveAuraPalette(
        top = vibePalette.top.toComposeColor(),
        middle = vibePalette.middle.toComposeColor(),
        bottom = vibePalette.bottom.toComposeColor(),
    )
}

internal fun waveContourRadius(
    baseRadius: Float,
    angleRad: Float,
    timeSec: Float,
    beat: Float,
    phaseOffset: Float,
    direction: Float,
): Float {
    val a = 0.055f + 0.030f * beat
    val b = 0.036f + 0.020f * beat
    val c = 0.020f + 0.012f * beat
    val harmonic =
        a * sin(2f * angleRad + direction * 0.85f * timeSec + phaseOffset) +
            b * cos(3f * angleRad - direction * 0.62f * timeSec + phaseOffset * 1.3f) +
            c * sin(4f * angleRad + direction * 0.45f * timeSec - phaseOffset * 0.7f)
    return baseRadius * (1f + harmonic)
}

private fun buildOrganicWaveContour(
    path: Path,
    cx: Float,
    cy: Float,
    baseRadius: Float,
    timeSec: Float,
    beat: Float,
    phaseOffset: Float,
    direction: Float,
    segments: Int = 72,
) {
    path.reset()
    val step = (2.0 * PI / segments).toFloat()

    val r0 = waveContourRadius(baseRadius, 0f, timeSec, beat, phaseOffset, direction)
    val x0 = cx + r0
    val y0 = cy

    val r1 = waveContourRadius(baseRadius, step, timeSec, beat, phaseOffset, direction)
    val x1 = cx + r1 * cos(step)
    val y1 = cy + r1 * sin(step)

    path.moveTo((x0 + x1) * 0.5f, (y0 + y1) * 0.5f)

    var currX = x1
    var currY = y1
    for (i in 1..segments) {
        val nextIndex = (i + 1) % segments
        val nextX: Float
        val nextY: Float
        if (nextIndex == 0) {
            nextX = x0
            nextY = y0
        } else if (nextIndex == 1) {
            nextX = x1
            nextY = y1
        } else {
            val angle = nextIndex * step
            val r = waveContourRadius(baseRadius, angle, timeSec, beat, phaseOffset, direction)
            nextX = cx + r * cos(angle)
            nextY = cy + r * sin(angle)
        }
        path.quadraticTo(
            currX,
            currY,
            (currX + nextX) * 0.5f,
            (currY + nextY) * 0.5f,
        )
        currX = nextX
        currY = nextY
    }
    path.close()
}

/**
 * Lightweight Wave-inspired beat-reactive aura rendered with pure Compose Canvas.
 * Combines drifting nebula lobes, a luminous Wave core, and two counter-rotating organic wave contours.
 */
@Composable
fun BeatAuraCanvas(
    baseColor: RgbColor?,
    bassLevel: Float,
    timeSec: Float,
    centerXFraction: Float = 0.5f,
    centerYFraction: Float = 0.46f,
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    isWinter: Boolean = YaWaveTheme.isNewYearTheme,
    fallbackColor: Color? = null,
) {
    val palette = remember(baseColor, fallbackColor, isWinter) {
        resolveWaveAuraPalette(
            baseColor = baseColor,
            fallbackColor = fallbackColor,
            isWinter = isWinter,
        )
    }
    val ringPath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val alphaScale = intensity.coerceIn(0f, 1f)
        if (w <= 1f || h <= 1f || alphaScale <= 0.001f) return@Canvas

        val t = timeSec
        val e = easeBeat(bassLevel)
        val base = min(w, h) * 0.94f
        val cx = w * centerXFraction
        val cy = h * centerYFraction
        val center = Offset(cx, cy)

        val topGlow = lerp(palette.top, palette.middle, 0.25f + 0.25f * sin(0.45f * t))
        val bottomGlow = lerp(palette.bottom, palette.middle, 0.25f + 0.25f * cos(0.38f * t + 1.4f))

        // Layer 1: Atmospheric Wave Nebula (2 softly drifting radial lobes)
        run {
            val dx1 = base * (0.11f + 0.04f * e) * cos(0.32f * t)
            val dy1 = base * (0.09f + 0.03f * e) * sin(0.27f * t)
            val lobe1Center = Offset(cx + dx1, cy + dy1)
            val lobe1Radius = base * 0.56f * (1f + 0.035f * sin(0.48f * t) + e * 0.14f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.00f to topGlow.copy(alpha = ((0.38f + 0.16f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.42f to palette.middle.copy(alpha = ((0.16f + 0.08f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.78f to Color.Transparent,
                    center = lobe1Center,
                    radius = lobe1Radius,
                ),
                radius = lobe1Radius,
                center = lobe1Center,
            )

            val dx2 = -base * (0.12f + 0.04f * e) * cos(0.29f * t + 1.05f)
            val dy2 = -base * (0.10f + 0.03f * e) * sin(0.34f * t + 0.70f)
            val lobe2Center = Offset(cx + dx2, cy + dy2)
            val lobe2Radius = base * 0.52f * (1f + 0.040f * cos(0.42f * t) + e * 0.14f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.00f to bottomGlow.copy(alpha = ((0.36f + 0.16f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.45f to palette.top.copy(alpha = ((0.14f + 0.07f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.80f to Color.Transparent,
                    center = lobe2Center,
                    radius = lobe2Radius,
                ),
                radius = lobe2Radius,
                center = lobe2Center,
            )
        }

        // Layer 2: Radiant Core
        run {
            val coreRadius = base * (0.40f + 0.025f * sin(0.65f * t + 0.8f) + 0.07f * e)
            drawCircle(
                brush = Brush.radialGradient(
                    0.00f to palette.middle.copy(alpha = ((0.36f + 0.18f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.46f to palette.top.copy(alpha = ((0.16f + 0.09f * e) * alphaScale).coerceIn(0f, 1f)),
                    0.82f to Color.Transparent,
                    center = center,
                    radius = coreRadius,
                ),
                radius = coreRadius,
                center = center,
            )
        }

        // Layer 3: Signature Organic Wave Contours (2 gently counter-rotating closed wave rings)
        run {
            val outerRadius = base * (0.37f + 0.015f * cos(0.50f * t) + 0.045f * e)
            buildOrganicWaveContour(
                path = ringPath,
                cx = cx,
                cy = cy,
                baseRadius = outerRadius,
                timeSec = t,
                beat = e,
                phaseOffset = 1.8f,
                direction = -1f,
            )
            val outerGlowAlpha = ((0.22f + 0.12f * e) * alphaScale).coerceIn(0f, 1f)
            val outerBrush = Brush.sweepGradient(
                colors = listOf(
                    palette.bottom.copy(alpha = outerGlowAlpha),
                    palette.top.copy(alpha = outerGlowAlpha),
                    palette.middle.copy(alpha = outerGlowAlpha),
                    palette.bottom.copy(alpha = outerGlowAlpha),
                ),
                center = center,
            )
            withTransform({
                rotate(degrees = -14f * t, pivot = center)
            }) {
                drawPath(
                    path = ringPath,
                    brush = outerBrush,
                    style = Stroke(
                        width = (base * 0.065f).coerceIn(14f, 46f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }

            val primaryRadius = base * (0.29f + 0.014f * sin(0.58f * t) + 0.040f * e)
            buildOrganicWaveContour(
                path = ringPath,
                cx = cx,
                cy = cy,
                baseRadius = primaryRadius,
                timeSec = t,
                beat = e,
                phaseOffset = 0f,
                direction = 1f,
            )
            val primaryGlowAlpha = ((0.28f + 0.14f * e) * alphaScale).coerceIn(0f, 1f)
            val primaryBrush = Brush.sweepGradient(
                colors = listOf(
                    palette.top.copy(alpha = primaryGlowAlpha),
                    palette.middle.copy(alpha = primaryGlowAlpha),
                    palette.bottom.copy(alpha = primaryGlowAlpha),
                    palette.top.copy(alpha = primaryGlowAlpha),
                ),
                center = center,
            )
            val rimAlpha = ((0.30f + 0.18f * e) * alphaScale).coerceIn(0f, 1f)
            val rimTop = lerp(palette.top, Color.White, 0.35f).copy(alpha = rimAlpha)
            val rimMid = lerp(palette.middle, Color.White, 0.35f).copy(alpha = rimAlpha)
            val rimBot = lerp(palette.bottom, Color.White, 0.35f).copy(alpha = rimAlpha)
            val rimBrush = Brush.sweepGradient(
                colors = listOf(rimTop, rimMid, rimBot, rimTop),
                center = center,
            )
            withTransform({
                rotate(degrees = 18f * t, pivot = center)
            }) {
                drawPath(
                    path = ringPath,
                    brush = primaryBrush,
                    style = Stroke(
                        width = (base * 0.055f).coerceIn(12f, 38f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
                drawPath(
                    path = ringPath,
                    brush = rimBrush,
                    style = Stroke(
                        width = (base * 0.008f).coerceIn(1.5f, 3.5f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }
    }
}

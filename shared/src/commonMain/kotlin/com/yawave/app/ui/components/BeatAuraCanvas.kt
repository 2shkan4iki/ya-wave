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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.VibeHsl
import com.yawave.app.ui.wave.VibePalette
import com.yawave.app.ui.wave.createFullscreenAuraGpuShader
import kotlin.math.cos
import kotlin.math.max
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

internal fun computeAuraSide(width: Float, height: Float, beat: Float): Float {
    val b = beat.coerceIn(0f, 1f)
    return (min(width, height) * 1.18f + max(width, height) * 0.22f) * (1f + b * 0.22f)
}

/**
 * Pure deterministic phase accumulator updated synchronously when `timeSec` advances.
 * Produces zero invalidations when `timeSec` is frozen (paused), and surges fluid plasma
 * motion organically on bass hits (`dt * (1 + beat * 0.85)`).
 */
internal class AuraPhaseAccumulator {
    private var lastTimeSec: Float = Float.NaN
    var phase: Float = 0f
        private set

    fun advance(timeSec: Float, beat: Float): Float {
        if (lastTimeSec.isNaN()) {
            lastTimeSec = timeSec
            phase = timeSec
            return phase
        }
        val dt = timeSec - lastTimeSec
        lastTimeSec = timeSec
        if (dt > 0f) {
            val clampedDt = dt.coerceAtMost(0.25f)
            phase += clampedDt * (1f + beat.coerceIn(0f, 1f) * 0.85f)
        } else if (dt < 0f) {
            phase = timeSec
        }
        return phase
    }
}

private fun DrawScope.drawVolumetricFallbackAura(
    cx: Float,
    cy: Float,
    width: Float,
    height: Float,
    phase: Float,
    beat: Float,
    alphaScale: Float,
    palette: WaveAuraPalette,
) {
    val base = min(width, height) * 0.98f
    val center = Offset(cx, cy)

    val topGlow = lerp(palette.top, palette.middle, 0.25f + 0.25f * sin(0.45f * phase))
    val midGlow = lerp(palette.middle, palette.bottom, 0.25f + 0.25f * sin(0.36f * phase + 2.1f))
    val bottomGlow = lerp(palette.bottom, palette.top, 0.25f + 0.25f * cos(0.38f * phase + 1.4f))

    // Cloud 1: Outer velvet nebula lobe (top <-> mid)
    val dx1 = base * (0.11f + 0.045f * beat) * cos(0.32f * phase)
    val dy1 = base * (0.09f + 0.035f * beat) * sin(0.27f * phase)
    val lobe1Center = Offset(cx + dx1, cy + dy1)
    val lobe1Radius = base * 0.62f * (1f + 0.035f * sin(0.48f * phase) + beat * 0.18f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to topGlow.copy(alpha = ((0.40f + 0.18f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.40f to palette.middle.copy(alpha = ((0.20f + 0.10f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.78f to Color.Transparent,
            center = lobe1Center,
            radius = lobe1Radius,
        ),
        radius = lobe1Radius,
        center = lobe1Center,
    )

    // Cloud 2: Counter-drifting atmospheric nebula lobe (bottom <-> top)
    val dx2 = -base * (0.12f + 0.045f * beat) * cos(0.29f * phase + 1.05f)
    val dy2 = -base * (0.10f + 0.035f * beat) * sin(0.34f * phase + 0.70f)
    val lobe2Center = Offset(cx + dx2, cy + dy2)
    val lobe2Radius = base * 0.58f * (1f + 0.040f * cos(0.42f * phase) + beat * 0.18f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to bottomGlow.copy(alpha = ((0.38f + 0.18f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.44f to palette.top.copy(alpha = ((0.16f + 0.08f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.82f to Color.Transparent,
            center = lobe2Center,
            radius = lobe2Radius,
        ),
        radius = lobe2Radius,
        center = lobe2Center,
    )

    // Cloud 3: Inner luminous veil lobe (mid <-> bottom)
    val dx3 = base * (0.07f + 0.03f * beat) * sin(0.41f * phase + 0.5f)
    val dy3 = -base * (0.07f + 0.03f * beat) * cos(0.37f * phase + 1.8f)
    val lobe3Center = Offset(cx + dx3, cy + dy3)
    val lobe3Radius = base * 0.48f * (1f + 0.03f * sin(0.55f * phase) + beat * 0.16f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to midGlow.copy(alpha = ((0.34f + 0.20f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.46f to palette.bottom.copy(alpha = ((0.14f + 0.09f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.84f to Color.Transparent,
            center = lobe3Center,
            radius = lobe3Radius,
        ),
        radius = lobe3Radius,
        center = lobe3Center,
    )

    // Warm beat-pulsing radiant core
    val warmCore = lerp(palette.middle, Color(0xFFFFFAF5), 0.28f * beat)
    val coreRadius = base * (0.40f + 0.025f * sin(0.65f * phase + 0.8f) + 0.12f * beat)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to warmCore.copy(alpha = ((0.32f + 0.26f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.46f to palette.top.copy(alpha = ((0.14f + 0.10f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.84f to Color.Transparent,
            center = center,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = center,
    )
}

/**
 * Volumetric Wave-style beat-reactive aura rendered with a native GPU RuntimeShader
 * ([createFullscreenAuraGpuShader]) and a soft multi-cloud radial-gradient fallback on
 * older Android API levels (API 26–32).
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
    val gpuShader = remember { createFullscreenAuraGpuShader() }
    val phaseAccumulator = remember { AuraPhaseAccumulator() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val alphaScale = intensity.coerceIn(0f, 1f)
        if (w <= 1f || h <= 1f || alphaScale <= 0.001f) return@Canvas

        val e = easeBeat(bassLevel)
        val phase = phaseAccumulator.advance(timeSec, e)
        val cx = w * centerXFraction
        val cy = h * centerYFraction

        if (gpuShader != null) {
            val side = computeAuraSide(w, h, e)
            val opacity = ((0.82f + 0.16f * e) * alphaScale).coerceIn(0f, 1f)
            gpuShader.draw(
                scope = this,
                centerX = cx,
                centerY = cy,
                side = side,
                time = phase,
                beat = e,
                opacity = opacity,
                colorTop = palette.top,
                colorMid = palette.middle,
                colorBot = palette.bottom,
            )
            return@Canvas
        }

        drawVolumetricFallbackAura(
            cx = cx,
            cy = cy,
            width = w,
            height = h,
            phase = phase,
            beat = e,
            alphaScale = alphaScale,
            palette = palette,
        )
    }
}

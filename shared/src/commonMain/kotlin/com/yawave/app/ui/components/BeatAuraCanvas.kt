package com.yawave.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import com.yawave.app.ui.player.CoverAuraColors
import com.yawave.app.ui.player.hslToRgb
import com.yawave.app.ui.player.rgbToHsl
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

private val DefaultNeutralWarmAuraPalette = WaveAuraPalette(
    top = Color(0xFF8C5A44),
    middle = Color(0xFF6E4738),
    bottom = Color(0xFF473028),
)

internal fun Color.toRgbColor(): RgbColor = RgbColor(
    r = (red * 255f).roundToInt().coerceIn(0, 255),
    g = (green * 255f).roundToInt().coerceIn(0, 255),
    b = (blue * 255f).roundToInt().coerceIn(0, 255),
)

private fun auraColorFromHsl(h: Float, s: Float, l: Float): Color {
    val rgb = hslToRgb(h, s, l)
    return Color(rgb[0], rgb[1], rgb[2], 1f)
}

private fun deriveCoverFaithfulPalette(rgb: RgbColor): WaveAuraPalette {
    val hsl = rgbToHsl(
        r = (rgb.r.coerceIn(0, 255)) / 255f,
        g = (rgb.g.coerceIn(0, 255)) / 255f,
        b = (rgb.b.coerceIn(0, 255)) / 255f,
    )
    if (hsl[1] < 0.08f) {
        return WaveAuraPalette(
            top = auraColorFromHsl(220f, 0.06f, 0.42f),
            middle = auraColorFromHsl(220f, 0.06f, 0.34f),
            bottom = auraColorFromHsl(220f, 0.06f, 0.24f),
        )
    }
    val hue = hsl[0]
    val topS = hsl[1].coerceIn(0.10f, 0.72f)
    val topL = hsl[2].coerceIn(0.32f, 0.48f)
    val midHue = (hue + 10f) % 360f
    val midS = (hsl[1] * 0.94f).coerceIn(0.10f, 0.70f)
    val midL = (topL + 0.05f).coerceIn(0.32f, 0.53f)
    val botHue = (hue - 8f + 360f) % 360f
    val botL = (topL - 0.09f).coerceAtLeast(0.20f)
    return WaveAuraPalette(
        top = auraColorFromHsl(hue, topS, topL),
        middle = auraColorFromHsl(midHue, midS, midL),
        bottom = auraColorFromHsl(botHue, topS, botL),
    )
}

internal fun resolveWaveAuraPalette(
    baseColor: RgbColor?,
    fallbackColor: Color?,
    @Suppress("UNUSED_PARAMETER") isWinter: Boolean = false,
    coverColors: CoverAuraColors? = null,
): WaveAuraPalette {
    if (coverColors != null) {
        val blendedBottom = if (fallbackColor != null) {
            lerp(coverColors.tertiary, fallbackColor, 0.18f)
        } else {
            coverColors.tertiary
        }
        return WaveAuraPalette(
            top = coverColors.primary,
            middle = coverColors.secondary,
            bottom = blendedBottom,
        )
    }
    val effectiveRgb = baseColor ?: fallbackColor?.toRgbColor()
    if (effectiveRgb != null) {
        return deriveCoverFaithfulPalette(effectiveRgb)
    }
    return DefaultNeutralWarmAuraPalette
}

internal fun computeAuraSide(width: Float, height: Float, beat: Float): Float {
    val b = beat.coerceIn(0f, 1f)
    return (min(width, height) * 1.18f + max(width, height) * 0.22f) * (1f + b * 0.22f)
}

/**
 * Pure deterministic phase accumulator updated synchronously when `timeSec` advances.
 * Produces zero invalidations when `timeSec` is frozen (paused), and surges fluid plasma
 * motion organically on bass hits (`dt * (1 + beat * 0.95)`).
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
            phase += clampedDt * (1f + beat.coerceIn(0f, 1f) * 0.95f)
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

    val topGlow = lerp(palette.top, palette.middle, 0.25f + 0.25f * sin(0.45f * phase))
    val midGlow = lerp(palette.middle, palette.bottom, 0.25f + 0.25f * sin(0.36f * phase + 2.1f))
    val bottomGlow = lerp(palette.bottom, palette.top, 0.25f + 0.25f * cos(0.38f * phase + 1.4f))

    // Cloud 1: Outer velvet nebula lobe (top <-> mid) with buoyant Lissajous float
    val dx1 = base * (0.16f + 0.06f * beat) * cos(0.32f * phase) + base * 0.06f * sin(0.57f * phase)
    val dy1 = base * (0.14f + 0.05f * beat) * sin(0.27f * phase) + base * 0.05f * cos(0.49f * phase)
    val lobe1Center = Offset(cx + dx1, cy + dy1)
    val lobe1Radius = base * 0.64f * (1f + 0.045f * sin(0.48f * phase) + beat * 0.18f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to topGlow.copy(alpha = ((0.42f + 0.18f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.40f to palette.middle.copy(alpha = ((0.22f + 0.10f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.78f to Color.Transparent,
            center = lobe1Center,
            radius = lobe1Radius,
        ),
        radius = lobe1Radius,
        center = lobe1Center,
    )

    // Cloud 2: Counter-drifting atmospheric nebula lobe (bottom <-> top)
    val dx2 = -base * (0.17f + 0.06f * beat) * cos(0.29f * phase + 1.05f) - base * 0.05f * sin(0.51f * phase)
    val dy2 = -base * (0.15f + 0.05f * beat) * sin(0.34f * phase + 0.70f) + base * 0.05f * cos(0.43f * phase)
    val lobe2Center = Offset(cx + dx2, cy + dy2)
    val lobe2Radius = base * 0.60f * (1f + 0.050f * cos(0.42f * phase) + beat * 0.18f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to bottomGlow.copy(alpha = ((0.40f + 0.18f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.44f to palette.top.copy(alpha = ((0.18f + 0.08f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.82f to Color.Transparent,
            center = lobe2Center,
            radius = lobe2Radius,
        ),
        radius = lobe2Radius,
        center = lobe2Center,
    )

    // Cloud 3: Inner luminous veil lobe (mid <-> bottom)
    val dx3 = base * (0.11f + 0.045f * beat) * sin(0.41f * phase + 0.5f)
    val dy3 = -base * (0.11f + 0.045f * beat) * cos(0.37f * phase + 1.8f)
    val lobe3Center = Offset(cx + dx3, cy + dy3)
    val lobe3Radius = base * 0.50f * (1f + 0.04f * sin(0.55f * phase) + beat * 0.16f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to midGlow.copy(alpha = ((0.36f + 0.20f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.46f to palette.bottom.copy(alpha = ((0.16f + 0.09f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.84f to Color.Transparent,
            center = lobe3Center,
            radius = lobe3Radius,
        ),
        radius = lobe3Radius,
        center = lobe3Center,
    )

    // Saturated cover-tinted beat-pulsing radiant core (no white washout)
    val coreTint = lerp(palette.top, palette.middle, 0.5f)
    val coreDrift = Offset(
        cx + base * 0.06f * sin(0.35f * phase),
        cy + base * 0.05f * cos(0.31f * phase),
    )
    val coreRadius = base * (0.42f + 0.035f * sin(0.65f * phase + 0.8f) + 0.14f * beat)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to coreTint.copy(alpha = ((0.34f + 0.26f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.46f to palette.top.copy(alpha = ((0.16f + 0.10f * beat) * alphaScale).coerceIn(0f, 1f)),
            0.84f to Color.Transparent,
            center = coreDrift,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = coreDrift,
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
    @Suppress("UNUSED_PARAMETER") isWinter: Boolean = false,
    fallbackColor: Color? = null,
    coverColors: CoverAuraColors? = null,
) {
    val targetPalette = remember(coverColors, baseColor, fallbackColor) {
        resolveWaveAuraPalette(
            baseColor = baseColor,
            fallbackColor = fallbackColor,
            coverColors = coverColors,
        )
    }
    val animTop by animateColorAsState(
        targetValue = targetPalette.top,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorTop",
    )
    val animMid by animateColorAsState(
        targetValue = targetPalette.middle,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorMid",
    )
    val animBot by animateColorAsState(
        targetValue = targetPalette.bottom,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorBot",
    )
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
                colorTop = animTop,
                colorMid = animMid,
                colorBot = animBot,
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
            palette = WaveAuraPalette(top = animTop, middle = animMid, bottom = animBot),
        )
    }
}

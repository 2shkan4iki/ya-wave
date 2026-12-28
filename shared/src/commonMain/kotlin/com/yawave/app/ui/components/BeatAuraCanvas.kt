package com.yawave.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.player.CoverAuraColors
import com.yawave.app.ui.player.hslToRgb
import com.yawave.app.ui.player.rgbToHsl
import com.yawave.app.ui.wave.createFullscreenAuraGpuShader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * Polls [BassMeterBus.currentTargetEnergy] at display refresh rate while [active] and [isPlaying]
 * are true, smoothing it through [BeatEnvelopeSmoother] (1:1 port of `YMPlayerBeatPulseDriver.tick:`).
 * Returns a [State] so callers can defer reads to draw/graphicsLayer scopes without recomposing.
 */
@Composable
fun rememberBeatLevelState(
    active: Boolean,
    isPlaying: Boolean,
    sharpnessPercent: Int,
    targetFps: Int = 30,
): State<Float> {
    val levelState = remember { mutableFloatStateOf(0f) }
    val smoother = remember { BeatEnvelopeSmoother() }
    val currentTargetFps by rememberUpdatedState(targetFps)

    LaunchedEffect(sharpnessPercent) {
        BassMeterBus.setSharpnessPercent(sharpnessPercent)
    }

    LaunchedEffect(active, isPlaying) {
        if (!active) {
            smoother.reset()
            if (levelState.floatValue != 0f) {
                levelState.floatValue = 0f
            }
            return@LaunchedEffect
        }
        if (!isPlaying) {
            smoother.reset()
            if (levelState.floatValue <= 0.002f) {
                if (levelState.floatValue != 0f) {
                    levelState.floatValue = 0f
                }
                return@LaunchedEffect
            }
            var lastEmitNanos = 0L
            while (true) {
                val (done, waitMs) = withFrameNanos { frameNanos ->
                    val fps = currentTargetFps
                    if (fps > 0 && lastEmitNanos != 0L) {
                        val frameIntervalMs = 1000.0 / fps.toDouble()
                        val elapsedMs = (frameNanos - lastEmitNanos) / 1_000_000.0
                        val remainingMs = frameIntervalMs - elapsedMs
                        if (remainingMs >= 2.0) {
                            val sleepMs = if (fps < 60 && remainingMs >= 4.0) (remainingMs - 4.0).toLong() else 0L
                            return@withFrameNanos false to sleepMs
                        }
                    }
                    val dtSec = if (lastEmitNanos == 0L) {
                        if (fps > 0) 1.0 / fps.toDouble() else 1.0 / 60.0
                    } else {
                        ((frameNanos - lastEmitNanos) / 1_000_000_000.0).coerceIn(0.0, 0.1)
                    }
                    lastEmitNanos = frameNanos
                    val next = (levelState.floatValue * exp(-dtSec * 6.5)).toFloat()
                    if (next < 0.002f) {
                        levelState.floatValue = 0f
                        return@withFrameNanos true to 0L
                    }
                    levelState.floatValue = next
                    val nextWait = if (fps in 1..59) {
                        val w = (1000.0 / fps.toDouble()) - 4.0
                        if (w >= 2.0) w.toLong() else 0L
                    } else {
                        0L
                    }
                    false to nextWait
                }
                if (done) return@LaunchedEffect
                if (waitMs > 0L) {
                    delay(waitMs)
                }
            }
        }
        var lastEmitNanos = 0L
        while (true) {
            val waitMs = withFrameNanos { frameNanos ->
                val fps = currentTargetFps
                if (fps > 0 && lastEmitNanos != 0L) {
                    val frameIntervalMs = 1000.0 / fps.toDouble()
                    val elapsedMs = (frameNanos - lastEmitNanos) / 1_000_000.0
                    val remainingMs = frameIntervalMs - elapsedMs
                    if (remainingMs >= 2.0) {
                        return@withFrameNanos if (fps < 60 && remainingMs >= 4.0) (remainingMs - 4.0).toLong() else 0L
                    }
                }
                val dtSec = if (lastEmitNanos == 0L) {
                    if (fps > 0) 1.0 / fps.toDouble() else 1.0 / 60.0
                } else {
                    (frameNanos - lastEmitNanos) / 1_000_000_000.0
                }
                lastEmitNanos = frameNanos
                val rawTarget = BassMeterBus.currentTargetEnergy()
                val next = smoother.step(rawTarget, dtSec, BassMeterBus.sharpness)
                val current = levelState.floatValue
                if (abs(next - current) >= 0.0005f || (next == 0f && current != 0f)) {
                    levelState.floatValue = next
                }
                if (fps in 1..59) {
                    val nextWait = (1000.0 / fps.toDouble()) - 4.0
                    if (nextWait >= 2.0) nextWait.toLong() else 0L
                } else {
                    0L
                }
            }
            if (waitMs > 0L) {
                delay(waitMs)
            }
        }
    }

    return levelState
}

/**
 * Continuous time in seconds driven by display frames for smooth aura motion.
 * When [isPlaying] toggles, motion speed smoothly ramps between 0 and 1 so pausing
 * coasts to stillness (0 CPU once settled) and resuming accelerates seamlessly.
 * Returns a [State] so callers can defer reads to draw/graphicsLayer scopes without recomposing.
 */
@Composable
fun rememberAuraClockState(
    active: Boolean,
    targetFps: Int = 0,
    isPlaying: Boolean = true,
): State<Float> {
    val timeSecState = remember { mutableFloatStateOf(0f) }
    val speedFactorState = remember { mutableFloatStateOf(if (isPlaying) 1f else 0f) }
    val currentTargetFps by rememberUpdatedState(targetFps)
    LaunchedEffect(active, isPlaying) {
        if (!active) return@LaunchedEffect
        if (!isPlaying && speedFactorState.floatValue <= 0.002f) {
            speedFactorState.floatValue = 0f
            return@LaunchedEffect
        }
        var lastEmitNanos = 0L
        while (true) {
            val (done, waitMs) = withFrameNanos { frameNanos ->
                val fps = currentTargetFps
                if (fps > 0 && lastEmitNanos != 0L) {
                    val frameIntervalMs = 1000.0 / fps.toDouble()
                    val elapsedMs = (frameNanos - lastEmitNanos) / 1_000_000.0
                    val remainingMs = frameIntervalMs - elapsedMs
                    if (remainingMs >= 2.0) {
                        val sleepMs = if (fps < 60 && remainingMs >= 4.0) (remainingMs - 4.0).toLong() else 0L
                        return@withFrameNanos false to sleepMs
                    }
                }
                val dtSec = if (lastEmitNanos == 0L) {
                    if (fps > 0) 1.0 / fps.toDouble() else 1.0 / 60.0
                } else {
                    ((frameNanos - lastEmitNanos) / 1_000_000_000.0).coerceIn(0.0, 0.1)
                }
                lastEmitNanos = frameNanos
                val currentSpeed = speedFactorState.floatValue.toDouble()
                val nextSpeed = if (isPlaying) {
                    (currentSpeed + dtSec / 0.45).coerceAtMost(1.0)
                } else {
                    (currentSpeed - dtSec / 0.65).coerceAtLeast(0.0)
                }
                speedFactorState.floatValue = nextSpeed.toFloat()
                timeSecState.floatValue += (dtSec * nextSpeed).toFloat()
                if (!isPlaying && nextSpeed <= 0.002) {
                    speedFactorState.floatValue = 0f
                    return@withFrameNanos true to 0L
                }
                val nextWait = if (fps in 1..59) {
                    val w = (1000.0 / fps.toDouble()) - 4.0
                    if (w >= 2.0) w.toLong() else 0L
                } else {
                    0L
                }
                false to nextWait
            }
            if (done) return@LaunchedEffect
            if (waitMs > 0L) {
                delay(waitMs)
            }
        }
    }
    return timeSecState
}

/**
 * Continuous time in seconds driven by display frames for smooth aura motion.
 */
@Composable
fun rememberAuraClock(
    active: Boolean,
    targetFps: Int = 0,
    isPlaying: Boolean = true,
): Float = rememberAuraClockState(active, targetFps, isPlaying).value

/**
 * Computes cover scale pulse using FckYMusic's Hermite smoothstep formula:
 * `1.0 + beat_eased * (0.012 + 0.022 * sharpness)`.
 * Smoothly returns to 1f as [bassLevel] decays on pause.
 */
fun computeBeatCoverScale(
    enabled: Boolean,
    @Suppress("UNUSED_PARAMETER") isPlaying: Boolean,
    bassLevel: Float,
    sharpnessPercent: Int,
): Float {
    if (!enabled) return 1f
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

private class FallbackAuraBrushCache {
    private var cachedTop: Color = Color.Unspecified
    private var cachedMid: Color = Color.Unspecified
    private var cachedBot: Color = Color.Unspecified

    lateinit var lobe1: Brush
        private set
    lateinit var lobe2: Brush
        private set
    lateinit var lobe3: Brush
        private set
    lateinit var core: Brush
        private set

    fun ensure(top: Color, middle: Color, bottom: Color) {
        if (cachedTop == top && cachedMid == middle && cachedBot == bottom) return
        cachedTop = top
        cachedMid = middle
        cachedBot = bottom
        val coreTint = lerp(top, middle, 0.5f)
        lobe1 = Brush.radialGradient(
            0.00f to lerp(top, middle, 0.25f).copy(alpha = 0.85f),
            0.40f to middle.copy(alpha = 0.45f),
            0.78f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        lobe2 = Brush.radialGradient(
            0.00f to lerp(bottom, top, 0.25f).copy(alpha = 0.85f),
            0.44f to top.copy(alpha = 0.38f),
            0.82f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        lobe3 = Brush.radialGradient(
            0.00f to lerp(middle, bottom, 0.25f).copy(alpha = 0.82f),
            0.46f to bottom.copy(alpha = 0.36f),
            0.84f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        core = Brush.radialGradient(
            0.00f to coreTint.copy(alpha = 0.85f),
            0.46f to top.copy(alpha = 0.38f),
            0.84f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
    }
}

private fun DrawScope.drawUnitRadialLobe(
    brush: Brush,
    centerX: Float,
    centerY: Float,
    radius: Float,
    alpha: Float,
) {
    if (radius <= 0.5f || alpha <= 0.001f) return
    withTransform({
        translate(centerX, centerY)
        scale(radius, radius, pivot = Offset.Zero)
    }) {
        drawCircle(
            brush = brush,
            radius = 1f,
            center = Offset.Zero,
            alpha = alpha.coerceIn(0f, 1f),
        )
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
    brushes: FallbackAuraBrushCache,
    top: Color,
    middle: Color,
    bottom: Color,
) {
    brushes.ensure(top, middle, bottom)
    val base = min(width, height) * 0.98f

    // Cloud 1: Outer velvet nebula lobe (top <-> mid) with buoyant Lissajous float
    val dx1 = base * (0.16f + 0.06f * beat) * cos(0.32f * phase) + base * 0.06f * sin(0.57f * phase)
    val dy1 = base * (0.14f + 0.05f * beat) * sin(0.27f * phase) + base * 0.05f * cos(0.49f * phase)
    val lobe1Radius = base * 0.64f * (1f + 0.045f * sin(0.48f * phase) + beat * 0.18f)
    drawUnitRadialLobe(
        brush = brushes.lobe1,
        centerX = cx + dx1,
        centerY = cy + dy1,
        radius = lobe1Radius,
        alpha = (0.50f + 0.21f * beat) * alphaScale,
    )

    // Cloud 2: Counter-drifting atmospheric nebula lobe (bottom <-> top)
    val dx2 = -base * (0.17f + 0.06f * beat) * cos(0.29f * phase + 1.05f) - base * 0.05f * sin(0.51f * phase)
    val dy2 = -base * (0.15f + 0.05f * beat) * sin(0.34f * phase + 0.70f) + base * 0.05f * cos(0.43f * phase)
    val lobe2Radius = base * 0.60f * (1f + 0.050f * cos(0.42f * phase) + beat * 0.18f)
    drawUnitRadialLobe(
        brush = brushes.lobe2,
        centerX = cx + dx2,
        centerY = cy + dy2,
        radius = lobe2Radius,
        alpha = (0.47f + 0.21f * beat) * alphaScale,
    )

    // Cloud 3: Inner luminous veil lobe (mid <-> bottom)
    val dx3 = base * (0.11f + 0.045f * beat) * sin(0.41f * phase + 0.5f)
    val dy3 = -base * (0.11f + 0.045f * beat) * cos(0.37f * phase + 1.8f)
    val lobe3Radius = base * 0.50f * (1f + 0.04f * sin(0.55f * phase) + beat * 0.16f)
    drawUnitRadialLobe(
        brush = brushes.lobe3,
        centerX = cx + dx3,
        centerY = cy + dy3,
        radius = lobe3Radius,
        alpha = (0.44f + 0.24f * beat) * alphaScale,
    )

    // Saturated cover-tinted beat-pulsing radiant core (no white washout)
    val coreRadius = base * (0.42f + 0.035f * sin(0.65f * phase + 0.8f) + 0.14f * beat)
    drawUnitRadialLobe(
        brush = brushes.core,
        centerX = cx + base * 0.06f * sin(0.35f * phase),
        centerY = cy + base * 0.05f * cos(0.31f * phase),
        radius = coreRadius,
        alpha = (0.40f + 0.30f * beat) * alphaScale,
    )
}

/**
 * Volumetric Wave-style beat-reactive aura rendered with a native GPU RuntimeShader
 * ([createFullscreenAuraGpuShader]) and a soft multi-cloud radial-gradient fallback on
 * older Android API levels (API 26–32).
 *
 * Reads [bassLevelProvider] and [timeSecProvider] strictly inside the draw scope to avoid
 * per-frame recomposition.
 */
@Composable
fun BeatAuraCanvas(
    baseColor: RgbColor?,
    bassLevelProvider: () -> Float,
    timeSecProvider: () -> Float,
    centerXFraction: Float = 0.5f,
    centerYFraction: Float = 0.46f,
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    @Suppress("UNUSED_PARAMETER") isWinter: Boolean = false,
    fallbackColor: Color? = null,
    coverColors: CoverAuraColors? = null,
    centerYFractionProvider: (() -> Float)? = null,
    intensityProvider: (() -> Float)? = null,
    verticalFadeMaskPxProvider: (() -> Pair<Float, Float>)? = null,
    isPlaying: Boolean = true,
    pausedOpacityFactor: Float = 0.12f,
) {
    val targetPalette = remember(coverColors, baseColor, fallbackColor) {
        resolveWaveAuraPalette(
            baseColor = baseColor,
            fallbackColor = fallbackColor,
            coverColors = coverColors,
        )
    }
    val animTopState = animateColorAsState(
        targetValue = targetPalette.top,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorTop",
    )
    val animMidState = animateColorAsState(
        targetValue = targetPalette.middle,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorMid",
    )
    val animBotState = animateColorAsState(
        targetValue = targetPalette.bottom,
        animationSpec = tween(durationMillis = 650),
        label = "auraColorBot",
    )
    val pausePresenceState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isPlaying) 480 else 680,
            easing = FastOutSlowInEasing,
        ),
        label = "beatAuraPausePresence",
    )
    val gpuShader = remember { createFullscreenAuraGpuShader() }
    DisposableEffect(gpuShader) {
        onDispose { gpuShader?.close() }
    }
    val phaseAccumulator = remember { AuraPhaseAccumulator() }
    val fallbackBrushCache = remember { FallbackAuraBrushCache() }
    val fallbackLayerPaint = remember { Paint() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val pausedFloor = pausedOpacityFactor.coerceIn(0f, 1f)
        val presenceAlpha = pausedFloor + (1f - pausedFloor) * pausePresenceState.value
        val alphaScale = ((intensityProvider?.invoke() ?: intensity) * presenceAlpha).coerceIn(0f, 1f)
        if (w <= 1f || h <= 1f || alphaScale <= 0.001f) return@Canvas

        val animTop = animTopState.value
        val animMid = animMidState.value
        val animBot = animBotState.value
        val e = easeBeat(bassLevelProvider())
        val phase = phaseAccumulator.advance(timeSecProvider(), e)
        val cx = w * centerXFraction
        val effectiveCenterY = centerYFractionProvider?.invoke() ?: centerYFraction
        val cy = h * effectiveCenterY
        val (fadeStartY, fadeEndY) = verticalFadeMaskPxProvider?.invoke() ?: (0f to 0f)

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
                topFadeStartY = fadeStartY,
                topFadeEndY = fadeEndY,
            )
            return@Canvas
        }

        if (fadeEndY > fadeStartY) {
            val canvas = drawContext.canvas
            canvas.saveLayer(Rect(Offset.Zero, size), fallbackLayerPaint)
            try {
                drawVolumetricFallbackAura(
                    cx = cx,
                    cy = cy,
                    width = w,
                    height = h,
                    phase = phase,
                    beat = e,
                    alphaScale = alphaScale,
                    brushes = fallbackBrushCache,
                    top = animTop,
                    middle = animMid,
                    bottom = animBot,
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startY = fadeStartY,
                        endY = fadeEndY,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            } finally {
                canvas.restore()
            }
        } else {
            drawVolumetricFallbackAura(
                cx = cx,
                cy = cy,
                width = w,
                height = h,
                phase = phase,
                beat = e,
                alphaScale = alphaScale,
                brushes = fallbackBrushCache,
                top = animTop,
                middle = animMid,
                bottom = animBot,
            )
        }
    }
}

@Composable
fun BeatAuraCanvas(
    baseColor: RgbColor?,
    bassLevel: Float,
    timeSec: Float,
    centerXFraction: Float = 0.5f,
    centerYFraction: Float = 0.46f,
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    isWinter: Boolean = false,
    fallbackColor: Color? = null,
    coverColors: CoverAuraColors? = null,
    isPlaying: Boolean = true,
    pausedOpacityFactor: Float = 0.12f,
) {
    BeatAuraCanvas(
        baseColor = baseColor,
        bassLevelProvider = { bassLevel },
        timeSecProvider = { timeSec },
        centerXFraction = centerXFraction,
        centerYFraction = centerYFraction,
        modifier = modifier,
        intensity = intensity,
        isWinter = isWinter,
        fallbackColor = fallbackColor,
        coverColors = coverColors,
        isPlaying = isPlaying,
        pausedOpacityFactor = pausedOpacityFactor,
    )
}

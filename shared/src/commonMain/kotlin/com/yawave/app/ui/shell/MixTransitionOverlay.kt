package com.yawave.app.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.easeBeat
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.screens.djTrackAccentColor
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

enum class MixVisualSurface {
    Bar,
    MiniBar,
    Fullscreen,
}

private const val SHOCKWAVE_START = 0.38f
private const val SHOCKWAVE_END = 0.86f

/**
 * Smooth cubic fade-in (0..0.12), full plateau (0.12..0.82), and smooth cubic fade-out (0.82..1.0).
 */
internal fun mixVisualEnvelope(progress: Float): Float {
    if (!progress.isFinite() || progress <= 0f || progress >= 1f) return 0f
    return when {
        progress < 0.12f -> {
            val t = (progress / 0.12f).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
        progress <= 0.82f -> 1f
        else -> {
            val t = ((1f - progress) / 0.18f).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
    }
}

/**
 * Smooth monotonic wavefront travel curve in `[0f, 1f]` that eases gently at the edges
 * and surges across the midpoint convergence (`0.5f -> 0.5f`).
 */
internal fun mixWavefrontPosition(progress: Float): Float {
    if (progress.isNaN()) return 0f
    if (progress == Float.POSITIVE_INFINITY || progress >= 1f) return 1f
    if (progress == Float.NEGATIVE_INFINITY || progress <= 0f) return 0f
    val t = progress.coerceIn(0f, 1f)
    val smoother = t * t * t * (t * (t * 6f - 15f) + 10f)
    return (0.18f * t + 0.82f * smoother).coerceIn(0f, 1f)
}

/**
 * Normalized radial shockwave expansion in `(0f, 1f)` during the midpoint bass-swap window
 * `(0.38f, 0.86f)`, returning `0f` outside the window or for non-finite inputs.
 */
internal fun mixShockwaveProgress(progress: Float): Float {
    if (!progress.isFinite() || progress <= SHOCKWAVE_START || progress >= SHOCKWAVE_END) return 0f
    val u = ((progress - SHOCKWAVE_START) / (SHOCKWAVE_END - SHOCKWAVE_START)).coerceIn(0f, 1f)
    val inv = 1f - u
    return (1f - inv * inv * inv).coerceIn(0f, 1f)
}

/**
 * Chromatic convergence / fusion intensity in `[0f, 1f]` peaking near midpoint (`p = 0.5f`),
 * modulated by DJ mix mode and [DjTransitionStyle] character.
 */
internal fun mixFusionIntensity(
    progress: Float,
    isDjMix: Boolean,
    djStyle: DjTransitionStyle? = null,
): Float {
    if (!progress.isFinite() || progress <= 0f || progress >= 1f) return 0f
    val env = mixVisualEnvelope(progress)
    if (env <= 0f) return 0f

    val spread: Float
    val peakGain: Float
    if (!isDjMix) {
        spread = 0.24f
        peakGain = 0.72f
    } else {
        when (djStyle) {
            DjTransitionStyle.DropSlam -> {
                spread = 0.14f
                peakGain = 1.00f
            }
            DjTransitionStyle.BassSwap -> {
                spread = 0.17f
                peakGain = 0.94f
            }
            DjTransitionStyle.VinylBrake -> {
                spread = 0.18f
                peakGain = 0.89f
            }
            DjTransitionStyle.FilterSweep -> {
                spread = 0.20f
                peakGain = 0.88f
            }
            DjTransitionStyle.EchoWash -> {
                spread = 0.31f
                peakGain = 0.84f
            }
            DjTransitionStyle.VocalDuck -> {
                spread = 0.24f
                peakGain = 0.78f
            }
            DjTransitionStyle.HybridClub, null -> {
                spread = 0.21f
                peakGain = 0.87f
            }
        }
    }

    val d = (progress - 0.50f) / spread
    val bell = exp(-(d * d))
    return (bell * env * peakGain).coerceIn(0f, 1f)
}

/**
 * Resolves the outgoing and incoming accent colors for a mix transition visual,
 * using [djTrackAccentColor] for contrast-safe saturation and lightness with distinct fallbacks.
 */
internal fun resolveMixPairColors(
    outgoing: RgbColor?,
    incoming: RgbColor?,
    isDark: Boolean,
    defaultAccent: Color,
    isWinter: Boolean = false,
): Pair<Color, Color> {
    val defaultOut = when {
        isWinter && isDark -> Color(0xFF8CD8FF)
        isWinter -> Color(0xFF1D74CE)
        isDark -> Color(0xFFFF6B4A)
        else -> Color(0xFFD94A2B)
    }
    val defaultIn = if (defaultAccent.alpha > 0.05f) {
        defaultAccent
    } else {
        when {
            isWinter && isDark -> Color(0xFF2E86DE)
            isWinter -> Color(0xFF0E88B8)
            isDark -> Color(0xFF2ED8C3)
            else -> Color(0xFF009E8E)
        }
    }
    val outColor = djTrackAccentColor(outgoing, defaultOut, isDark)
    val inColor = djTrackAccentColor(incoming, defaultIn, isDark)
    return outColor to inColor
}

/**
 * GPU-friendly dual-color transition overlay rendered behind player bar / fullscreen controls
 * during crossfade and DJ mix transitions. Reads frame progress strictly inside [Canvas] draw
 * scope so Compose never recomposes per frame, and does zero work when idle or disabled.
 */
@Composable
fun MixTransitionOverlay(
    activeMix: ActiveMixVisual?,
    enabled: Boolean,
    isPlaying: Boolean,
    surface: MixVisualSurface,
    modifier: Modifier = Modifier,
) {
    if (!enabled || activeMix == null || !isPlaying) return

    val isDark = YaWaveTheme.isDark
    val isWinter = YaWaveTheme.isNewYearTheme
    val defaultAccent = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled
    val effectiveDarkSurface = isDark || surface != MixVisualSurface.MiniBar

    val (targetOutColor, targetInColor) = remember(
        activeMix.outgoingColor,
        activeMix.incomingColor,
        effectiveDarkSurface,
        defaultAccent,
        isWinter,
    ) {
        resolveMixPairColors(
            outgoing = activeMix.outgoingColor,
            incoming = activeMix.incomingColor,
            isDark = effectiveDarkSurface,
            defaultAccent = defaultAccent,
            isWinter = isWinter,
        )
    }
    val outColorState = animateColorAsState(
        targetValue = targetOutColor,
        animationSpec = tween(durationMillis = 320),
        label = "mixVisualOutColor",
    )
    val inColorState = animateColorAsState(
        targetValue = targetInColor,
        animationSpec = tween(durationMillis = 320),
        label = "mixVisualInColor",
    )
    val brushCache = remember { MixOverlayBrushCache() }

    val currentActiveMix by rememberUpdatedState(activeMix)
    val progressState = remember(activeMix.id) {
        val initialElapsed = (currentEpochMillis() - activeMix.startedAtMs).coerceAtLeast(0L)
        val initialDuration = activeMix.durationMs.coerceAtLeast(1L).toFloat()
        mutableFloatStateOf((initialElapsed / initialDuration).coerceIn(0f, 1f))
    }
    val bassState = remember(activeMix.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(activeMix.id, enabled, isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        val smoother = BeatEnvelopeSmoother()
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastNanos == 0L) {
                    1.0 / 60.0
                } else {
                    (frameNanos - lastNanos) / 1_000_000_000.0
                }
                lastNanos = frameNanos
                val mix = currentActiveMix
                val durationMs = mix.durationMs.coerceAtLeast(1L).toFloat()
                val elapsedMs = (currentEpochMillis() - mix.startedAtMs).coerceAtLeast(0L)
                progressState.floatValue = (elapsedMs / durationMs).coerceIn(0f, 1.05f)
                bassState.floatValue = if (BassMeterBus.captureEnabled) {
                    smoother.step(BassMeterBus.currentTargetEnergy(), dtSec, BassMeterBus.sharpness)
                } else {
                    0f
                }
            }
            if (progressState.floatValue >= 1f) break
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val p = progressState.floatValue
        val env = mixVisualEnvelope(p)
        if (env <= 0.001f) return@Canvas

        val outColor = outColorState.value
        val inColor = inColorState.value
        brushCache.ensure(outColor, inColor)

        val mix = currentActiveMix
        val mixPeak = sin(p * PI.toFloat()).coerceIn(0f, 1f)
        val outWeight = (1f - p).coerceIn(0f, 1f)
        val inWeight = p.coerceIn(0f, 1f)
        val beat = easeBeat(bassState.floatValue)
        val fusion = mixFusionIntensity(p, mix.isDjMix, mix.djStyle)
        val wavePos = mixWavefrontPosition(p)

        when (surface) {
            MixVisualSurface.Bar, MixVisualSurface.MiniBar -> {
                drawBarMixOverlay(
                    w = w,
                    h = h,
                    p = p,
                    env = env,
                    mixPeak = mixPeak,
                    fusion = fusion,
                    wavePos = wavePos,
                    outWeight = outWeight,
                    inWeight = inWeight,
                    brushes = brushCache,
                    beat = beat,
                    isDjMix = mix.isDjMix,
                    djStyle = mix.djStyle,
                    isDarkSurface = effectiveDarkSurface,
                    isMini = surface == MixVisualSurface.MiniBar,
                )
            }
            MixVisualSurface.Fullscreen -> {
                drawFullscreenMixOverlay(
                    w = w,
                    h = h,
                    p = p,
                    env = env,
                    mixPeak = mixPeak,
                    fusion = fusion,
                    wavePos = wavePos,
                    outWeight = outWeight,
                    inWeight = inWeight,
                    brushes = brushCache,
                    beat = beat,
                    isDjMix = mix.isDjMix,
                    djStyle = mix.djStyle,
                )
            }
        }
    }
}

private class MixOverlayBrushCache {
    private var cachedOut: Color = Color.Unspecified
    private var cachedIn: Color = Color.Unspecified

    lateinit var inLeftWash: Brush
        private set
    lateinit var outRightWash: Brush
        private set
    lateinit var barSeamBand: Brush
        private set
    lateinit var barPulse: Brush
        private set
    lateinit var barInAura: Brush
        private set
    lateinit var barOutAura: Brush
        private set
    lateinit var barSeamGlow: Brush
        private set
    lateinit var barComet: Brush
        private set
    lateinit var fsInCloud: Brush
        private set
    lateinit var fsOutCloud: Brush
        private set
    lateinit var fsBlendCloud: Brush
        private set
    lateinit var fsSeamBand: Brush
        private set

    fun ensure(outColor: Color, inColor: Color) {
        if (cachedOut == outColor && cachedIn == inColor) return
        cachedOut = outColor
        cachedIn = inColor
        val midBloom = lerp(outColor, inColor, 0.5f)
        val fusionColor = lerp(midBloom, Color.White, 0.35f)
        val hotCoreColor = lerp(midBloom, Color.White, 0.72f)

        inLeftWash = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = 0.55f),
            0.70f to inColor,
            1.00f to Color.Transparent,
            startX = 0f,
            endX = 1f,
        )
        outRightWash = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.30f to outColor,
            1.00f to outColor.copy(alpha = 0.55f),
            startX = 0f,
            endX = 1f,
        )
        barSeamBand = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.50f to fusionColor,
            1.00f to Color.Transparent,
            startX = 0f,
            endX = 1f,
        )
        barPulse = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.18f to inColor.copy(alpha = 0.65f),
            0.50f to hotCoreColor,
            0.82f to outColor.copy(alpha = 0.65f),
            1.00f to Color.Transparent,
            startX = 0f,
            endX = 1f,
        )
        barInAura = Brush.radialGradient(
            0.00f to inColor,
            0.48f to midBloom.copy(alpha = 0.36f),
            0.88f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        barOutAura = Brush.radialGradient(
            0.00f to outColor,
            0.48f to midBloom.copy(alpha = 0.34f),
            0.88f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        barSeamGlow = Brush.radialGradient(
            0.00f to fusionColor,
            0.38f to midBloom.copy(alpha = 0.48f),
            0.84f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        barComet = Brush.radialGradient(
            0.00f to hotCoreColor,
            0.30f to fusionColor.copy(alpha = 0.58f),
            0.70f to midBloom.copy(alpha = 0.18f),
            1.00f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        fsInCloud = Brush.radialGradient(
            0.00f to inColor,
            0.36f to midBloom.copy(alpha = 0.52f),
            0.70f to inColor.copy(alpha = 0.14f),
            1.00f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        fsOutCloud = Brush.radialGradient(
            0.00f to outColor,
            0.36f to midBloom.copy(alpha = 0.52f),
            0.70f to outColor.copy(alpha = 0.14f),
            1.00f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        fsBlendCloud = Brush.radialGradient(
            0.00f to midBloom,
            0.36f to midBloom.copy(alpha = 0.52f),
            0.70f to midBloom.copy(alpha = 0.14f),
            1.00f to Color.Transparent,
            center = Offset.Zero,
            radius = 1f,
        )
        fsSeamBand = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.50f to midBloom,
            1.00f to Color.Transparent,
            startX = 0f,
            endX = 1f,
        )
    }
}

private fun DrawScope.drawUnitRadial(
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

private fun DrawScope.drawUnitHorizontalRect(
    brush: Brush,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    alpha: Float,
) {
    if (width <= 0.5f || height <= 0.5f || alpha <= 0.001f) return
    withTransform({
        translate(left, top)
        scale(width, height, pivot = Offset.Zero)
    }) {
        drawRect(
            brush = brush,
            topLeft = Offset.Zero,
            size = Size(1f, 1f),
            alpha = alpha.coerceIn(0f, 1f),
        )
    }
}

private fun DrawScope.drawBarMixOverlay(
    w: Float,
    h: Float,
    p: Float,
    env: Float,
    mixPeak: Float,
    fusion: Float,
    wavePos: Float,
    outWeight: Float,
    inWeight: Float,
    brushes: MixOverlayBrushCache,
    beat: Float,
    isDjMix: Boolean,
    djStyle: DjTransitionStyle?,
    isDarkSurface: Boolean,
    isMini: Boolean,
) {
    val surfaceScale = if (isDarkSurface) 1.0f else 0.72f
    val breath = 1f + 0.16f * beat
    val impactBoost = when (djStyle) {
        DjTransitionStyle.DropSlam -> 1.24f
        DjTransitionStyle.BassSwap -> 1.16f
        DjTransitionStyle.FilterSweep -> 1.10f
        DjTransitionStyle.VocalDuck -> 0.88f
        else -> if (isDjMix) 1.06f else 0.94f
    }

    val seamFrac = (0.06f + 0.88f * wavePos).coerceIn(0.06f, 0.94f)
    val seamX = w * seamFrac

    // 1. Sweeping dual-color liquid wash (cached unit horizontal gradients)
    val baseWash = env * (if (isDarkSurface) 0.22f else 0.13f)
    val leftWashWidth = (seamX + w * 0.20f).coerceAtMost(w)
    drawUnitHorizontalRect(
        brush = brushes.inLeftWash,
        left = 0f,
        top = 0f,
        width = leftWashWidth,
        height = h,
        alpha = (baseWash * (0.45f + 0.55f * inWeight)).coerceIn(0f, 1f),
    )
    val rightWashLeft = (seamX - w * 0.20f).coerceAtLeast(0f)
    drawUnitHorizontalRect(
        brush = brushes.outRightWash,
        left = rightWashLeft,
        top = 0f,
        width = (w - rightWashLeft).coerceAtLeast(0f),
        height = h,
        alpha = (baseWash * (0.42f + 0.58f * outWeight)).coerceIn(0f, 1f),
    )
    drawUnitHorizontalRect(
        brush = brushes.barSeamBand,
        left = seamX - w * 0.22f,
        top = 0f,
        width = w * 0.44f,
        height = h,
        alpha = (baseWash * (0.50f + 0.50f * fusion) * impactBoost).coerceIn(0f, 1f),
    )

    // 2. Soft trailing incoming & receding outgoing ambient blooms
    val inAuraX = (seamX - w * 0.14f).coerceIn(-w * 0.1f, w * 0.95f)
    val inAuraY = h * (0.54f + 0.12f * mixPeak)
    val inAuraRadius = (max(w * 0.28f, h * 1.65f) * (0.88f + 0.28f * p) * breath).coerceAtLeast(1f)
    val inAuraAlpha = (env * (0.28f * inWeight + 0.12f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawUnitRadial(brushes.barInAura, inAuraX, inAuraY, inAuraRadius, inAuraAlpha)

    val outAuraX = (seamX + w * 0.15f).coerceIn(w * 0.05f, w * 1.1f)
    val outAuraY = h * (0.46f - 0.12f * mixPeak)
    val outAuraRadius = (max(w * 0.26f, h * 1.55f) * (1.06f - 0.26f * p) * breath).coerceAtLeast(1f)
    val outAuraAlpha = (env * (0.26f * outWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawUnitRadial(brushes.barOutAura, outAuraX, outAuraY, outAuraRadius, outAuraAlpha)

    // 3. Feathered incandescent convergence seam
    val seamRadius = (max(w * 0.14f, h * 1.35f) * (0.90f + 0.30f * fusion) * breath).coerceAtLeast(1f)
    val seamAlpha = (env * (0.18f + 0.26f * fusion) * surfaceScale * impactBoost).coerceIn(0f, 0.56f)
    drawUnitRadial(brushes.barSeamGlow, seamX, h * 0.50f, seamRadius, seamAlpha)

    val seamBandW = max(w * 0.06f, 28.dp.toPx()) * (0.90f + 0.35f * fusion)
    val seamBandAlpha = (env * (0.12f + 0.18f * fusion) * surfaceScale).coerceIn(0f, 0.38f)
    drawUnitHorizontalRect(
        brush = brushes.barSeamBand,
        left = seamX - seamBandW,
        top = 0f,
        width = seamBandW * 2f,
        height = h,
        alpha = seamBandAlpha,
    )

    // 4. Subtle midpoint horizontal glow pulse (p in 0.40..0.78)
    if (p in 0.40f..0.78f) {
        val pulseU = ((p - 0.40f) / 0.38f).coerceIn(0f, 1f)
        val invPulse = 1f - pulseU
        val pulseEase = 1f - invPulse * invPulse * invPulse
        val pulseFade = sin(pulseU * PI.toFloat()).coerceIn(0f, 1f)
        val halfSpan = w * (0.06f + 0.48f * pulseEase)
        val pulseAlpha = (env * pulseFade * (0.24f + 0.16f * beat) * surfaceScale * impactBoost).coerceIn(0f, 0.48f)
        val pulseStart = (seamX - halfSpan).coerceAtLeast(0f)
        val pulseEnd = (seamX + halfSpan).coerceAtMost(w)
        if (pulseEnd - pulseStart > 2f && pulseAlpha > 0.005f) {
            drawUnitHorizontalRect(
                brush = brushes.barPulse,
                left = pulseStart,
                top = 0f,
                width = pulseEnd - pulseStart,
                height = h,
                alpha = pulseAlpha,
            )
        }
    }

    // 5. Sleek luminous top plasma rail + travelling comet glint
    val railH = 2.5.dp.toPx()
    val railAlpha = (env * (0.48f + 0.38f * fusion + 0.12f * beat) * surfaceScale).coerceIn(0f, 1f)
    drawUnitHorizontalRect(
        brush = brushes.inLeftWash,
        left = 0f,
        top = 0f,
        width = (seamX + w * 0.26f).coerceAtMost(w),
        height = railH,
        alpha = (railAlpha * 0.82f).coerceIn(0f, 1f),
    )
    val railRightStart = (seamX - w * 0.26f).coerceAtLeast(0f)
    drawUnitHorizontalRect(
        brush = brushes.outRightWash,
        left = railRightStart,
        top = 0f,
        width = (w - railRightStart).coerceAtLeast(0f),
        height = railH,
        alpha = (railAlpha * 0.78f).coerceIn(0f, 1f),
    )
    drawUnitHorizontalRect(
        brush = brushes.barPulse,
        left = seamX - w * 0.26f,
        top = 0f,
        width = w * 0.52f,
        height = railH,
        alpha = railAlpha,
    )

    val cometGlowR = (if (isMini) 14f else 22f).dp.toPx() * (0.90f + 0.32f * fusion + 0.18f * beat)
    val cometAlpha = (env * (0.55f + 0.40f * fusion) * surfaceScale).coerceIn(0f, 0.95f)
    drawUnitRadial(brushes.barComet, seamX, railH * 0.5f, cometGlowR.coerceAtLeast(1f), cometAlpha)
    drawCircle(
        color = Color.White.copy(alpha = (cometAlpha * 0.90f).coerceIn(0f, 1f)),
        radius = (if (isMini) 1.8f else 2.4f).dp.toPx(),
        center = Offset(seamX, railH * 0.5f),
    )
}

private fun DrawScope.drawFullscreenMixOverlay(
    w: Float,
    h: Float,
    p: Float,
    env: Float,
    mixPeak: Float,
    fusion: Float,
    wavePos: Float,
    outWeight: Float,
    inWeight: Float,
    brushes: MixOverlayBrushCache,
    beat: Float,
    isDjMix: Boolean,
    djStyle: DjTransitionStyle?,
) {
    val fsBell = sin(p * PI.toFloat()).coerceIn(0f, 1f)
    val fsEnv = (env * fsBell * sqrt(fsBell)).coerceIn(0f, 1f)
    if (fsEnv <= 0.001f) return

    val breath = 1f + 0.10f * beat
    val cloudSpread = when (djStyle) {
        DjTransitionStyle.EchoWash -> 1.16f
        DjTransitionStyle.FilterSweep -> 1.06f
        DjTransitionStyle.DropSlam -> 0.94f
        else -> 1.0f
    }
    val centerGain = when (djStyle) {
        DjTransitionStyle.VocalDuck -> 0.78f
        DjTransitionStyle.DropSlam -> 1.14f
        DjTransitionStyle.BassSwap -> 1.08f
        DjTransitionStyle.EchoWash -> 0.92f
        else -> if (isDjMix) 1.0f else 0.94f
    }

    // Layer 1: Ultra-wide, whisper-soft chromatic sweep (cached unit horizontal gradients)
    val seamFrac = (0.08f + 0.84f * wavePos).coerceIn(0.08f, 0.92f)
    val seamX = w * seamFrac
    val baseWash = fsEnv * 0.14f
    drawUnitHorizontalRect(
        brush = brushes.inLeftWash,
        left = 0f,
        top = 0f,
        width = (seamX + w * 0.38f).coerceAtMost(w),
        height = h,
        alpha = (baseWash * (0.45f + 0.55f * inWeight)).coerceIn(0f, 0.18f),
    )
    val rightLeft = (seamX - w * 0.38f).coerceAtLeast(0f)
    drawUnitHorizontalRect(
        brush = brushes.outRightWash,
        left = rightLeft,
        top = 0f,
        width = (w - rightLeft).coerceAtLeast(0f),
        height = h,
        alpha = (baseWash * (0.45f + 0.55f * outWeight)).coerceIn(0f, 0.18f),
    )
    drawUnitHorizontalRect(
        brush = brushes.fsSeamBand,
        left = seamX - w * 0.38f,
        top = 0f,
        width = w * 0.76f,
        height = h,
        alpha = (baseWash * (0.55f + 0.35f * fusion) * centerGain).coerceIn(0f, 0.18f),
    )

    // Layer 2: Two huge, deeply feathered, overlapping chromatic clouds
    val inRadius = (max(w, h) * 0.78f * (0.94f + 0.14f * p) * cloudSpread * breath).coerceAtLeast(1f)
    val inAlpha = (fsEnv * (0.20f * inWeight + 0.08f * mixPeak)).coerceIn(0f, 0.24f)
    drawUnitRadial(
        brush = brushes.fsInCloud,
        centerX = w * (0.12f + 0.38f * wavePos),
        centerY = h * (0.54f - 0.04f * mixPeak),
        radius = inRadius,
        alpha = inAlpha,
    )

    val outRadius = (max(w, h) * 0.76f * (1.06f - 0.14f * p) * cloudSpread * breath).coerceAtLeast(1f)
    val outAlpha = (fsEnv * (0.19f * outWeight + 0.07f * mixPeak)).coerceIn(0f, 0.23f)
    drawUnitRadial(
        brush = brushes.fsOutCloud,
        centerX = w * (0.50f + 0.38f * wavePos),
        centerY = h * (0.46f + 0.04f * mixPeak),
        radius = outRadius,
        alpha = outAlpha,
    )

    // Layer 3: Subtle central chromatic blend glow (zero white haze)
    val blendRadius = (max(w, h) * 0.60f * (0.95f + 0.15f * fusion) * breath).coerceAtLeast(1f)
    val blendAlpha = (fsEnv * (0.06f + 0.12f * fusion) * centerGain).coerceIn(0f, 0.18f)
    drawUnitRadial(
        brush = brushes.fsBlendCloud,
        centerX = w * (0.36f + 0.28f * wavePos),
        centerY = h * 0.48f,
        radius = blendRadius,
        alpha = blendAlpha,
    )
}

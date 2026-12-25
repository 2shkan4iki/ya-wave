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
    if (!enabled || activeMix == null) return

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
    val outColor by animateColorAsState(
        targetValue = targetOutColor,
        animationSpec = tween(durationMillis = 320),
        label = "mixVisualOutColor",
    )
    val inColor by animateColorAsState(
        targetValue = targetInColor,
        animationSpec = tween(durationMillis = 320),
        label = "mixVisualInColor",
    )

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

        val mix = currentActiveMix
        val mixPeak = sin(p * PI.toFloat()).coerceIn(0f, 1f)
        val outWeight = (1f - p).coerceIn(0f, 1f)
        val inWeight = p.coerceIn(0f, 1f)
        val blendColor = lerp(outColor, inColor, inWeight)
        val midBloomColor = lerp(outColor, inColor, 0.5f)
        val fusionColor = lerp(midBloomColor, Color.White, 0.35f)
        val hotCoreColor = lerp(midBloomColor, Color.White, 0.72f)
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
                    outColor = outColor,
                    inColor = inColor,
                    blendColor = blendColor,
                    midBloomColor = midBloomColor,
                    fusionColor = fusionColor,
                    hotCoreColor = hotCoreColor,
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
                    outColor = outColor,
                    inColor = inColor,
                    blendColor = blendColor,
                    midBloomColor = midBloomColor,
                    fusionColor = fusionColor,
                    hotCoreColor = hotCoreColor,
                    beat = beat,
                    isDjMix = mix.isDjMix,
                    djStyle = mix.djStyle,
                )
            }
        }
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
    outColor: Color,
    inColor: Color,
    blendColor: Color,
    midBloomColor: Color,
    fusionColor: Color,
    hotCoreColor: Color,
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
    val leftStop = (seamFrac - 0.20f).coerceIn(0.01f, seamFrac)
    val rightStop = (seamFrac + 0.20f).coerceIn(seamFrac, 0.99f)

    // 1. Sweeping dual-color liquid wash
    val baseWash = env * (if (isDarkSurface) 0.22f else 0.13f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = (baseWash * (0.28f + 0.72f * inWeight)).coerceIn(0f, 1f)),
            leftStop to inColor.copy(alpha = (baseWash * (0.58f + 0.42f * mixPeak)).coerceIn(0f, 1f)),
            seamFrac to fusionColor.copy(alpha = (baseWash * (0.68f + 0.62f * fusion) * impactBoost).coerceIn(0f, 1f)),
            rightStop to outColor.copy(alpha = (baseWash * (0.52f + 0.48f * outWeight)).coerceIn(0f, 1f)),
            1.00f to outColor.copy(alpha = (baseWash * (0.22f + 0.78f * outWeight)).coerceIn(0f, 1f)),
        ),
    )

    // 2. Soft trailing incoming & receding outgoing ambient blooms
    val inAuraCenter = Offset(
        x = (seamX - w * 0.14f).coerceIn(-w * 0.1f, w * 0.95f),
        y = h * (0.54f + 0.12f * mixPeak),
    )
    val inAuraRadius = (max(w * 0.28f, h * 1.65f) * (0.88f + 0.28f * p) * breath).coerceAtLeast(1f)
    val inAuraAlpha = (env * (0.28f * inWeight + 0.12f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to inColor.copy(alpha = inAuraAlpha),
            0.48f to midBloomColor.copy(alpha = inAuraAlpha * 0.36f),
            0.88f to Color.Transparent,
            center = inAuraCenter,
            radius = inAuraRadius,
        ),
        radius = inAuraRadius,
        center = inAuraCenter,
    )

    val outAuraCenter = Offset(
        x = (seamX + w * 0.15f).coerceIn(w * 0.05f, w * 1.1f),
        y = h * (0.46f - 0.12f * mixPeak),
    )
    val outAuraRadius = (max(w * 0.26f, h * 1.55f) * (1.06f - 0.26f * p) * breath).coerceAtLeast(1f)
    val outAuraAlpha = (env * (0.26f * outWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to outColor.copy(alpha = outAuraAlpha),
            0.48f to blendColor.copy(alpha = outAuraAlpha * 0.34f),
            0.88f to Color.Transparent,
            center = outAuraCenter,
            radius = outAuraRadius,
        ),
        radius = outAuraRadius,
        center = outAuraCenter,
    )

    // 3. Feathered incandescent convergence seam
    val seamCenter = Offset(x = seamX, y = h * 0.50f)
    val seamRadius = (max(w * 0.14f, h * 1.35f) * (0.90f + 0.30f * fusion) * breath).coerceAtLeast(1f)
    val seamAlpha = (env * (0.18f + 0.26f * fusion) * surfaceScale * impactBoost).coerceIn(0f, 0.56f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to fusionColor.copy(alpha = seamAlpha),
            0.38f to midBloomColor.copy(alpha = seamAlpha * 0.48f),
            0.84f to Color.Transparent,
            center = seamCenter,
            radius = seamRadius,
        ),
        radius = seamRadius,
        center = seamCenter,
    )

    val seamBandW = max(w * 0.06f, 28.dp.toPx()) * (0.90f + 0.35f * fusion)
    val seamBandAlpha = (env * (0.12f + 0.18f * fusion) * surfaceScale).coerceIn(0f, 0.38f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.50f to fusionColor.copy(alpha = seamBandAlpha),
            1.00f to Color.Transparent,
            startX = seamX - seamBandW,
            endX = seamX + seamBandW,
        ),
        topLeft = Offset(seamX - seamBandW, 0f),
        size = Size(seamBandW * 2f, h),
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
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.18f to inColor.copy(alpha = pulseAlpha * 0.65f),
                    0.50f to hotCoreColor.copy(alpha = pulseAlpha),
                    0.82f to outColor.copy(alpha = pulseAlpha * 0.65f),
                    1.00f to Color.Transparent,
                    startX = pulseStart,
                    endX = pulseEnd,
                ),
                topLeft = Offset(pulseStart, 0f),
                size = Size(pulseEnd - pulseStart, h),
            )
        }
    }

    // 5. Sleek luminous top plasma rail + travelling comet glint
    val railH = 2.5.dp.toPx()
    val railAlpha = (env * (0.48f + 0.38f * fusion + 0.12f * beat) * surfaceScale).coerceIn(0f, 1f)
    val railL = (seamFrac - 0.26f).coerceIn(0.01f, seamFrac)
    val railR = (seamFrac + 0.26f).coerceIn(seamFrac, 0.99f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = railAlpha * 0.26f),
            railL to inColor.copy(alpha = railAlpha * 0.82f),
            seamFrac to hotCoreColor.copy(alpha = railAlpha),
            railR to outColor.copy(alpha = railAlpha * 0.78f),
            1.00f to outColor.copy(alpha = railAlpha * 0.22f),
        ),
        topLeft = Offset.Zero,
        size = Size(w, railH),
    )

    val cometCenter = Offset(seamX, railH * 0.5f)
    val cometGlowR = (if (isMini) 14f else 22f).dp.toPx() * (0.90f + 0.32f * fusion + 0.18f * beat)
    val cometAlpha = (env * (0.55f + 0.40f * fusion) * surfaceScale).coerceIn(0f, 0.95f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to hotCoreColor.copy(alpha = cometAlpha),
            0.30f to fusionColor.copy(alpha = cometAlpha * 0.58f),
            0.70f to blendColor.copy(alpha = cometAlpha * 0.18f),
            1.00f to Color.Transparent,
            center = cometCenter,
            radius = cometGlowR.coerceAtLeast(1f),
        ),
        radius = cometGlowR.coerceAtLeast(1f),
        center = cometCenter,
    )
    drawCircle(
        color = Color.White.copy(alpha = (cometAlpha * 0.90f).coerceIn(0f, 1f)),
        radius = (if (isMini) 1.8f else 2.4f).dp.toPx(),
        center = cometCenter,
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
    outColor: Color,
    inColor: Color,
    blendColor: Color,
    midBloomColor: Color,
    fusionColor: Color,
    hotCoreColor: Color,
    beat: Float,
    isDjMix: Boolean,
    djStyle: DjTransitionStyle?,
) {
    val breath = 1f + 0.12f * beat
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
    val swellBoost = when (djStyle) {
        DjTransitionStyle.DropSlam -> 1.20f
        DjTransitionStyle.BassSwap -> 1.14f
        DjTransitionStyle.VocalDuck -> 0.80f
        DjTransitionStyle.EchoWash -> 0.94f
        else -> if (isDjMix) 1.04f else 0.90f
    }

    val seamFrac = (0.04f + 0.92f * wavePos).coerceIn(0.04f, 0.96f)
    val seamX = w * seamFrac
    val leftStop = (seamFrac - 0.24f).coerceIn(0.01f, seamFrac)
    val rightStop = (seamFrac + 0.24f).coerceIn(seamFrac, 0.99f)

    // 1. Full-canvas sweeping dual-color liquid wash (balanced alpha for crisp cover art & controls)
    val baseWash = env * 0.26f
    val seamCoreColor = lerp(midBloomColor, fusionColor, 0.45f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = (baseWash * (0.34f + 0.66f * inWeight)).coerceIn(0f, 0.36f)),
            leftStop to inColor.copy(alpha = (baseWash * (0.64f + 0.36f * mixPeak)).coerceIn(0f, 0.36f)),
            seamFrac to seamCoreColor.copy(alpha = (baseWash * (0.86f + 0.46f * fusion) * centerGain).coerceIn(0f, 0.38f)),
            rightStop to outColor.copy(alpha = (baseWash * (0.58f + 0.42f * outWeight)).coerceIn(0f, 0.36f)),
            1.00f to outColor.copy(alpha = (baseWash * (0.28f + 0.72f * outWeight)).coerceIn(0f, 0.34f)),
        ),
    )

    // 2. Volumetric incoming & outgoing soft aurora clouds flanking the sweeping wavefront
    val inCenter = Offset(
        x = (seamX - w * 0.20f).coerceIn(-w * 0.15f, w * 0.95f),
        y = h * (0.52f + 0.04f * mixPeak),
    )
    val inRadius = (max(w * 0.48f, h * 0.44f) * (0.90f + 0.22f * p) * cloudSpread * breath).coerceAtLeast(1f)
    val inCloudAlpha = (env * (0.24f * inWeight + 0.10f * mixPeak)).coerceIn(0f, 0.34f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to inColor.copy(alpha = inCloudAlpha),
            0.40f to midBloomColor.copy(alpha = inCloudAlpha * 0.46f),
            0.76f to inColor.copy(alpha = inCloudAlpha * 0.12f),
            1.00f to Color.Transparent,
            center = inCenter,
            radius = inRadius,
        ),
        radius = inRadius,
        center = inCenter,
    )

    val outCenter = Offset(
        x = (seamX + w * 0.20f).coerceIn(w * 0.05f, w * 1.15f),
        y = h * (0.46f - 0.04f * mixPeak),
    )
    val outRadius = (max(w * 0.46f, h * 0.42f) * (1.08f - 0.22f * p) * cloudSpread * breath).coerceAtLeast(1f)
    val outCloudAlpha = (env * (0.22f * outWeight + 0.09f * mixPeak)).coerceIn(0f, 0.32f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to outColor.copy(alpha = outCloudAlpha),
            0.40f to blendColor.copy(alpha = outCloudAlpha * 0.44f),
            0.76f to outColor.copy(alpha = outCloudAlpha * 0.11f),
            1.00f to Color.Transparent,
            center = outCenter,
            radius = outRadius,
        ),
        radius = outRadius,
        center = outCenter,
    )

    // 3. Broad feathered volumetric convergence veil + centered soft fusion bloom
    val seamBandW = max(w * 0.20f, 120.dp.toPx()) * (0.90f + 0.28f * fusion) * cloudSpread
    val seamBandAlpha = (env * (0.10f + 0.14f * fusion) * centerGain).coerceIn(0f, 0.26f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.26f to midBloomColor.copy(alpha = seamBandAlpha * 0.42f),
            0.50f to fusionColor.copy(alpha = seamBandAlpha),
            0.74f to midBloomColor.copy(alpha = seamBandAlpha * 0.42f),
            1.00f to Color.Transparent,
            startX = seamX - seamBandW,
            endX = seamX + seamBandW,
        ),
        topLeft = Offset(seamX - seamBandW, 0f),
        size = Size(seamBandW * 2f, h),
    )

    val seamBloomCenter = Offset(x = seamX, y = h * 0.50f)
    val seamBloomRadius = (max(w * 0.30f, h * 0.34f) * (0.92f + 0.26f * fusion) * breath).coerceAtLeast(1f)
    val seamBloomAlpha = (env * (0.12f + 0.16f * fusion) * centerGain).coerceIn(0f, 0.28f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to fusionColor.copy(alpha = seamBloomAlpha),
            0.36f to midBloomColor.copy(alpha = seamBloomAlpha * 0.48f),
            0.74f to blendColor.copy(alpha = seamBloomAlpha * 0.12f),
            1.00f to Color.Transparent,
            center = seamBloomCenter,
            radius = seamBloomRadius,
        ),
        radius = seamBloomRadius,
        center = seamBloomCenter,
    )

    // 4. Smooth midpoint atmospheric swell (p in 0.36..0.82)
    if (p in 0.36f..0.82f) {
        val swellU = ((p - 0.36f) / 0.46f).coerceIn(0f, 1f)
        val invSwell = 1f - swellU
        val swellEase = 1f - invSwell * invSwell * invSwell
        val swellFade = sin(swellU * PI.toFloat()).coerceIn(0f, 1f)
        val halfSpan = w * (0.14f + 0.46f * swellEase)
        val swellAlpha = (env * swellFade * (0.12f + 0.08f * beat) * swellBoost).coerceIn(0f, 0.24f)
        val swellStart = (seamX - halfSpan).coerceAtLeast(0f)
        val swellEnd = (seamX + halfSpan).coerceAtMost(w)
        if (swellEnd - swellStart > 2f && swellAlpha > 0.004f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.22f to inColor.copy(alpha = swellAlpha * 0.52f),
                    0.50f to hotCoreColor.copy(alpha = swellAlpha * 0.85f),
                    0.78f to outColor.copy(alpha = swellAlpha * 0.52f),
                    1.00f to Color.Transparent,
                    startX = swellStart,
                    endX = swellEnd,
                ),
                topLeft = Offset(swellStart, 0f),
                size = Size(swellEnd - swellStart, h),
            )

            val swellRad = (max(w, h) * (0.24f + 0.34f * swellEase)).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.00f to hotCoreColor.copy(alpha = swellAlpha * 0.72f),
                    0.42f to fusionColor.copy(alpha = swellAlpha * 0.30f),
                    0.82f to Color.Transparent,
                    center = seamBloomCenter,
                    radius = swellRad,
                ),
                radius = swellRad,
                center = seamBloomCenter,
            )
        }
    }

    // 5. Subtle top-horizon luminous sheen (top 14% of height, zero hard bar line)
    val sheenH = (h * 0.14f).coerceAtLeast(1f)
    val sheenAlpha = (env * (0.14f + 0.12f * fusion + 0.04f * beat)).coerceIn(0f, 0.28f)
    drawRect(
        brush = Brush.verticalGradient(
            0.00f to blendColor.copy(alpha = sheenAlpha * 0.65f),
            0.48f to midBloomColor.copy(alpha = sheenAlpha * 0.24f),
            1.00f to Color.Transparent,
            startY = 0f,
            endY = sheenH,
        ),
        topLeft = Offset.Zero,
        size = Size(w, sheenH),
    )

    val horizonGlowCenter = Offset(x = seamX, y = 0f)
    val horizonGlowR = max(w * 0.34f, sheenH * 1.55f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to hotCoreColor.copy(alpha = sheenAlpha * 0.90f),
            0.34f to fusionColor.copy(alpha = sheenAlpha * 0.42f),
            0.76f to blendColor.copy(alpha = sheenAlpha * 0.10f),
            1.00f to Color.Transparent,
            center = horizonGlowCenter,
            radius = horizonGlowR,
        ),
        radius = horizonGlowR,
        center = horizonGlowCenter,
    )
}

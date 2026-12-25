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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class MixVisualSurface {
    Bar,
    MiniBar,
    Fullscreen,
}

private const val TWO_PI = (PI * 2.0).toFloat()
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
    val outWavePath = remember(activeMix.id) { Path() }
    val inWavePath = remember(activeMix.id) { Path() }
    val fusionWavePath = remember(activeMix.id) { Path() }
    val ribbonFillPath = remember(activeMix.id) { Path() }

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
        val shockT = mixShockwaveProgress(p)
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
                    outWavePath = outWavePath,
                    inWavePath = inWavePath,
                    fusionWavePath = fusionWavePath,
                    ribbonFillPath = ribbonFillPath,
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
                    shockT = shockT,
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
                    outWavePath = outWavePath,
                    inWavePath = inWavePath,
                    fusionWavePath = fusionWavePath,
                    ribbonFillPath = ribbonFillPath,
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
    outWavePath: Path,
    inWavePath: Path,
    fusionWavePath: Path,
    ribbonFillPath: Path,
) {
    val surfaceScale = if (isDarkSurface) 1.0f else 0.72f
    val djBoost = if (isDjMix) 1.15f else 1.0f
    val breath = 1f + 0.16f * beat
    val impactBoost = when (djStyle) {
        DjTransitionStyle.DropSlam -> 1.26f
        DjTransitionStyle.BassSwap -> 1.18f
        DjTransitionStyle.FilterSweep -> 1.12f
        else -> if (isDjMix) 1.08f else 0.94f
    }

    val seamFrac = (0.06f + 0.88f * wavePos).coerceIn(0.06f, 0.94f)
    val seamX = w * seamFrac
    val leftStop = (seamFrac - 0.20f).coerceIn(0.01f, seamFrac)
    val rightStop = (seamFrac + 0.20f).coerceIn(seamFrac, 0.99f)

    // 1. Sweeping liquid plasma wavefront wash across the bar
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

    // Trailing incoming nebula (left of seam) and receding outgoing nebula (right of seam)
    val inAuraCenter = Offset(
        x = (seamX - w * 0.14f).coerceIn(-w * 0.1f, w * 0.95f),
        y = h * (0.54f + 0.12f * sin(p * PI.toFloat())),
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
        y = h * (0.46f - 0.12f * sin(p * PI.toFloat())),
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

    // Incandescent fusion seam vertical + radial bloom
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

    val seamBandW = max(w * 0.06f, 28.dp.toPx()) * (0.9f + 0.35f * fusion)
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

    // 2. Midpoint horizontal energy pulse (p in 0.40..0.78)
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

    // 3. Subtle beat-reactive micro-spectrum pillars (full Bar only, NOT MiniBar)
    if (!isMini) {
        val pillarCount = 32
        val slotW = w / pillarCount.toFloat()
        val barW = (slotW * 0.44f).coerceIn(1.5.dp.toPx(), 4.5.dp.toPx())
        val corner = CornerRadius(barW * 0.5f, barW * 0.5f)
        val maxPillarH = h * 0.34f
        val minPillarH = h * 0.05f

        for (i in 0 until pillarCount) {
            val u = (i + 0.5f) / pillarCount.toFloat()
            val x = u * w
            val distFromSeam = abs(u - seamFrac)
            val seamWave = exp(-(distFromSeam * distFromSeam) * 26f)
            val harmonicA = 0.5f + 0.5f * sin(u * 13.5f - p * 14f + i * 0.41f)
            val harmonicB = 0.5f + 0.5f * cos(u * 21.0f + p * 11f - i * 0.73f)
            val energy = (0.20f + 0.46f * seamWave + 0.22f * harmonicA + 0.12f * harmonicB) *
                (0.72f + 0.48f * beat) * (0.85f + 0.25f * fusion)
            val barH = (minPillarH + (maxPillarH - minPillarH) * energy.coerceIn(0f, 1.15f))
                .coerceIn(2f, maxPillarH * 1.1f)
            val barColor = when {
                distFromSeam < 0.08f -> lerp(
                    if (u < seamFrac) inColor else outColor,
                    fusionColor,
                    (1f - distFromSeam / 0.08f).coerceIn(0f, 1f),
                )
                u < seamFrac -> inColor
                else -> outColor
            }
            val barAlpha = (env * (0.14f + 0.20f * seamWave + 0.06f * beat) * surfaceScale).coerceIn(0f, 0.36f)
            drawRoundRect(
                color = barColor.copy(alpha = barAlpha),
                topLeft = Offset(x - barW * 0.5f, h - barH),
                size = Size(barW, barH),
                cornerRadius = corner,
            )
        }
    }

    // 4. Filled silk energy ribbon + braided harmonic filaments
    val segments = if (isMini) 36 else 56
    val ampBase = h * (if (isMini) 0.18f else 0.20f) * (1f + 0.26f * beat) * djBoost
    val tightFreq = 2.2f + 0.75f * fusion

    buildSilkRibbonBandPath(
        path = ribbonFillPath,
        w = w,
        centerY = h * 0.50f,
        amplitude = ampBase * (0.48f + 0.34f * mixPeak),
        halfThickness = h * (if (isMini) 0.14f else 0.16f) * (0.85f + 0.35f * fusion),
        phase1 = p * 4.6f - 0.5f,
        phase2 = -p * 2.9f + 0.8f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.75f) * PI.toFloat(),
        secondaryRatio = 0.30f,
        pinchCenterU = seamFrac,
        pinchStrength = 0.45f * fusion,
        segments = segments,
    )
    val silkAlpha = (env * (0.14f + 0.14f * fusion) * surfaceScale).coerceIn(0f, 0.34f)
    drawPath(
        path = ribbonFillPath,
        brush = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = silkAlpha * 0.35f),
            leftStop to inColor.copy(alpha = silkAlpha * 0.90f),
            seamFrac to fusionColor.copy(alpha = silkAlpha * 1.25f),
            rightStop to outColor.copy(alpha = silkAlpha * 0.85f),
            1.00f to outColor.copy(alpha = silkAlpha * 0.30f),
        ),
    )

    buildHarmonicWavePath(
        path = outWavePath,
        w = w,
        centerY = h * (0.52f - 0.02f * fusion),
        amplitude = ampBase * (0.36f + 0.64f * outWeight),
        phase1 = p * 5.6f,
        phase2 = -p * 3.3f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.85f) * PI.toFloat(),
        secondaryRatio = 0.34f,
        segments = segments,
    )
    buildHarmonicWavePath(
        path = inWavePath,
        w = w,
        centerY = h * (0.48f + 0.02f * fusion),
        amplitude = ampBase * (0.36f + 0.64f * inWeight),
        phase1 = -p * 6.0f + 1.4f,
        phase2 = p * 3.8f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.78f) * PI.toFloat(),
        secondaryRatio = 0.32f,
        segments = segments,
    )
    buildHarmonicWavePath(
        path = fusionWavePath,
        w = w,
        centerY = h * 0.50f,
        amplitude = ampBase * (0.28f + 0.46f * fusion),
        phase1 = p * 7.2f + 0.7f,
        phase2 = -p * 4.5f,
        freq1 = (tightFreq * 1.22f) * PI.toFloat(),
        freq2 = (tightFreq * 2.15f) * PI.toFloat(),
        secondaryRatio = 0.26f,
        segments = segments,
    )

    val glowWidth = (if (isMini) 4.5f else 6.5f).dp.toPx()
    val coreWidth = (if (isMini) 1.4f else 1.9f).dp.toPx()
    val outWaveAlpha = (env * (0.18f + 0.26f * outWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    val inWaveAlpha = (env * (0.18f + 0.26f * inWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    val fusionWaveAlpha = (env * fusion * (if (isMini) 0.42f else 0.54f) * surfaceScale).coerceIn(0f, 1f)

    drawPath(
        path = outWavePath,
        color = outColor.copy(alpha = outWaveAlpha * 0.34f),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = inWavePath,
        color = inColor.copy(alpha = inWaveAlpha * 0.34f),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = outWavePath,
        color = outColor.copy(alpha = outWaveAlpha),
        style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = inWavePath,
        color = inColor.copy(alpha = inWaveAlpha),
        style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    if (fusionWaveAlpha > 0.01f) {
        drawPath(
            path = fusionWavePath,
            color = fusionColor.copy(alpha = fusionWaveAlpha * 0.42f),
            style = Stroke(width = glowWidth * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = fusionWavePath,
            color = hotCoreColor.copy(alpha = fusionWaveAlpha),
            style = Stroke(width = coreWidth * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // 5. Drifting micro-sparks inside the bar (zero allocations)
    val sparkCount = if (isMini) 8 else 14
    val baseSparkR = (if (isMini) 1.3f else 1.7f).dp.toPx()
    for (i in 0 until sparkCount) {
        val seed = i * 1.6180339f + 0.29f
        val isIncoming = (i and 1) == 0
        val lane = 0.16f + 0.68f * ((sin(seed * 7.3f) * 0.5f + 0.5f))
        val drift = (p * (0.95f + 0.45f * (i % 3)) + (seed % 1f)) % 1f
        val spread = w * (0.04f + 0.28f * drift)
        val sx = if (isIncoming) {
            seamX - spread * (1f - 0.35f * fusion)
        } else {
            seamX + spread
        }
        if (sx < -4f || sx > w + 4f) continue
        val sy = h * lane + sin(p * 8f + seed * 5f) * h * 0.08f
        val life = sin(drift * PI.toFloat()).coerceIn(0f, 1f)
        val sparkAlpha = (env * life * (0.34f + 0.36f * fusion + 0.18f * beat) * surfaceScale).coerceIn(0f, 0.85f)
        if (sparkAlpha <= 0.01f) continue

        val sparkColor = when {
            drift < 0.25f -> fusionColor
            isIncoming -> inColor
            else -> outColor
        }
        val r = baseSparkR * (0.75f + 0.55f * (i % 3 == 0).toFloat() + 0.25f * beat)
        drawCircle(
            color = sparkColor.copy(alpha = sparkAlpha * 0.32f),
            radius = r * 2.8f,
            center = Offset(sx, sy),
        )
        drawCircle(
            color = lerp(sparkColor, hotCoreColor, 0.55f).copy(alpha = sparkAlpha),
            radius = r,
            center = Offset(sx, sy),
        )
    }

    // 6. Luminous plasma top rail + travelling comet head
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

    // Travelling comet tail + glowing radial glint at (seamX, railH * 0.5f)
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
    shockT: Float,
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
    outWavePath: Path,
    inWavePath: Path,
    fusionWavePath: Path,
    ribbonFillPath: Path,
) {
    val base = min(w, h)
    val cx = w * 0.50f
    val cy = h * 0.45f
    val breath = 1f + 0.15f * beat
    val djBoost = if (isDjMix) 1.16f else 1.0f

    val isVinyl = djStyle == DjTransitionStyle.VinylBrake
    val isEcho = djStyle == DjTransitionStyle.EchoWash
    val isFilter = djStyle == DjTransitionStyle.FilterSweep
    val isPunchy = djStyle == DjTransitionStyle.DropSlam || djStyle == DjTransitionStyle.BassSwap
    val isVocalDuck = djStyle == DjTransitionStyle.VocalDuck

    // 1. Dual volumetric orbiting nebulae spiraling closer toward midpoint lock
    val swirlDrag = if (isVinyl) 1.25f * sin(p * PI.toFloat()) - 0.90f * p * p else 0f
    val orbitAngle = p * 1.95f * PI.toFloat() + swirlDrag + (if (isFilter) 0.55f * p else 0f)
    val orbitDist = base * (0.11f + 0.17f * (1f - fusion))
    val nebulaScale = if (isEcho) 1.15f else 1.0f

    val outCenter = Offset(
        x = cx + cos(orbitAngle) * orbitDist * 1.15f,
        y = cy + sin(orbitAngle) * orbitDist * 0.78f,
    )
    val outRadius = (base * (0.70f - 0.12f * p) * nebulaScale * breath).coerceAtLeast(1f)
    val outAlpha = (env * (0.34f * outWeight + 0.14f * mixPeak)).coerceIn(0f, 0.52f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to outColor.copy(alpha = outAlpha),
            0.34f to lerp(outColor, fusionColor, 0.25f * fusion).copy(alpha = outAlpha * 0.58f),
            0.66f to blendColor.copy(alpha = outAlpha * 0.20f),
            0.92f to Color.Transparent,
            center = outCenter,
            radius = outRadius,
        ),
        radius = outRadius,
        center = outCenter,
    )

    val inCenter = Offset(
        x = cx - cos(orbitAngle) * orbitDist * 1.15f,
        y = cy - sin(orbitAngle) * orbitDist * 0.78f,
    )
    val inRadius = (base * (0.58f + 0.24f * p) * nebulaScale * breath).coerceAtLeast(1f)
    val inAlpha = (env * (0.38f * inWeight + 0.16f * mixPeak)).coerceIn(0f, 0.56f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to inColor.copy(alpha = inAlpha),
            0.36f to lerp(inColor, fusionColor, 0.28f * fusion).copy(alpha = inAlpha * 0.58f),
            0.68f to midBloomColor.copy(alpha = inAlpha * 0.22f),
            0.94f to Color.Transparent,
            center = inCenter,
            radius = inRadius,
        ),
        radius = inRadius,
        center = inCenter,
    )

    // Central pearlescent convergence core bloom
    val centerScale = if (isVocalDuck) 0.78f else if (isPunchy) 1.18f else 1.0f
    val bloomCenter = Offset(cx, cy)
    val bloomRadius = (base * (0.40f + 0.22f * fusion) * nebulaScale * breath).coerceAtLeast(1f)
    val bloomAlpha = (env * fusion * 0.34f * centerScale).coerceIn(0f, 0.46f)
    if (bloomAlpha > 0.005f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to fusionColor.copy(alpha = bloomAlpha),
                0.35f to midBloomColor.copy(alpha = bloomAlpha * 0.56f),
                0.68f to blendColor.copy(alpha = bloomAlpha * 0.20f),
                0.92f to Color.Transparent,
                center = bloomCenter,
                radius = bloomRadius,
            ),
            radius = bloomRadius,
            center = bloomCenter,
        )
    }

    // 2. Diagonal prismatic light curtain / volumetric caustic sweep
    val sweepX = w * (-0.30f + 1.60f * wavePos)
    val bandHalfW = w * (if (isFilter) 0.16f else if (isEcho) 0.28f else 0.21f)
    val curtainAlpha = (env * (0.09f + 0.10f * fusion) * (if (isFilter) 1.28f else 1.0f)).coerceIn(0f, 0.24f)
    if (curtainAlpha > 0.004f) {
        drawRect(
            brush = Brush.linearGradient(
                0.00f to Color.Transparent,
                0.28f to inColor.copy(alpha = curtainAlpha * 0.65f),
                0.50f to fusionColor.copy(alpha = curtainAlpha),
                0.72f to outColor.copy(alpha = curtainAlpha * 0.60f),
                1.00f to Color.Transparent,
                start = Offset(sweepX - bandHalfW, 0f),
                end = Offset(sweepX + bandHalfW, h * 0.85f),
            ),
        )
    }

    // 3. Concentric dual-deck orbital energy arcs around cover art
    val lockTighten = 1f - 0.16f * fusion
    val arcGlowW = 9.dp.toPx()
    val arcCoreW = 2.2.dp.toPx()
    val vinylDeg = if (isVinyl) -75f * p * p else 0f

    // Outgoing clockwise orbital arc
    val outArcR = base * 0.33f * lockTighten * (1f + 0.025f * beat)
    val outArcStart = -40f + p * 230f + vinylDeg
    val outArcSweep = 88f + 54f * outWeight + 24f * fusion
    val outArcAlpha = (env * (0.16f + 0.28f * outWeight + 0.12f * fusion)).coerceIn(0f, 0.62f)
    drawOrbitalEnergyArc(
        cx = cx,
        cy = cy,
        radius = outArcR,
        startAngle = outArcStart,
        sweepAngle = outArcSweep,
        color = outColor,
        coreColor = lerp(outColor, hotCoreColor, 0.35f),
        alpha = outArcAlpha,
        glowWidth = arcGlowW,
        coreWidth = arcCoreW,
    )

    // Incoming counter-rotating orbital arc
    val inArcR = base * 0.39f * lockTighten * (1f + 0.03f * beat)
    val inArcStart = 140f - p * 250f - vinylDeg * 0.6f
    val inArcSweep = 82f + 62f * inWeight + 26f * fusion
    val inArcAlpha = (env * (0.16f + 0.30f * inWeight + 0.12f * fusion)).coerceIn(0f, 0.65f)
    drawOrbitalEnergyArc(
        cx = cx,
        cy = cy,
        radius = inArcR,
        startAngle = inArcStart,
        sweepAngle = inArcSweep,
        color = inColor,
        coreColor = lerp(inColor, hotCoreColor, 0.35f),
        alpha = inArcAlpha,
        glowWidth = arcGlowW,
        coreWidth = arcCoreW,
    )

    // Inner pearlescent fusion lock arc
    if (fusion > 0.06f) {
        val fuseArcR = base * 0.285f * (1f + 0.02f * beat)
        val fuseArcAlpha = (env * fusion * 0.56f).coerceIn(0f, 0.68f)
        drawOrbitalEnergyArc(
            cx = cx,
            cy = cy,
            radius = fuseArcR,
            startAngle = 210f + p * 310f,
            sweepAngle = 55f + 135f * fusion,
            color = fusionColor,
            coreColor = hotCoreColor,
            alpha = fuseArcAlpha,
            glowWidth = arcGlowW * 0.85f,
            coreWidth = arcCoreW * 0.90f,
        )
    }

    // 4. Midpoint bass-swap shockwave ring
    if (shockT > 0.001f) {
        val shockGain = when {
            djStyle == DjTransitionStyle.DropSlam -> 1.38f
            djStyle == DjTransitionStyle.BassSwap -> 1.26f
            isDjMix -> 1.12f
            else -> 0.82f
        }
        val shockFade = sin(shockT * PI.toFloat()).coerceIn(0f, 1f) * (1f - 0.32f * shockT)
        val shockR = base * (0.20f + 0.50f * shockT)
        val shockAlpha = (env * shockFade * 0.44f * shockGain).coerceIn(0f, 0.75f)
        val shockGlowW = (14.dp.toPx() * (1.15f - 0.55f * shockT)).coerceAtLeast(3f)
        val shockCoreW = (2.6.dp.toPx() * (1.10f - 0.45f * shockT)).coerceAtLeast(1f)

        if (shockAlpha > 0.005f) {
            drawCircle(
                color = fusionColor.copy(alpha = shockAlpha * 0.36f),
                radius = shockR,
                center = bloomCenter,
                style = Stroke(width = shockGlowW),
            )
            drawCircle(
                color = hotCoreColor.copy(alpha = shockAlpha),
                radius = shockR,
                center = bloomCenter,
                style = Stroke(width = shockCoreW),
            )
            // Secondary echo ring for EchoWash or punchy DJ drops
            if (isEcho || isPunchy) {
                val trailT = (shockT - 0.14f).coerceIn(0f, 1f)
                if (trailT > 0.01f) {
                    val trailR = base * (0.18f + 0.44f * trailT)
                    val trailAlpha = (shockAlpha * 0.48f * (1f - trailT * 0.4f)).coerceIn(0f, 0.45f)
                    drawCircle(
                        color = lerp(inColor, fusionColor, 0.5f).copy(alpha = trailAlpha),
                        radius = trailR,
                        center = bloomCenter,
                        style = Stroke(width = shockCoreW * 1.4f),
                    )
                }
            }
        }
    }

    // 5. Subtle top horizon shimmer
    val topGlowAlpha = (env * (0.08f + 0.11f * fusion)).coerceIn(0f, 0.24f)
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to lerp(blendColor, fusionColor, 0.35f * fusion).copy(alpha = topGlowAlpha),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = h * 0.14f,
        ),
        topLeft = Offset.Zero,
        size = Size(w, h * 0.14f),
    )

    // 6. 3-layer filled silk aurora ribbons + braided harmonic filaments across lower background
    val ribbonY = h * 0.82f
    val ampBase = min(h * 0.058f, 54.dp.toPx()) * (1f + 0.22f * beat) * djBoost
    val tightFreq = 2.0f + 0.65f * fusion

    buildSilkRibbonBandPath(
        path = ribbonFillPath,
        w = w,
        centerY = ribbonY,
        amplitude = ampBase * (0.50f + 0.34f * mixPeak),
        halfThickness = min(h * 0.042f, 36.dp.toPx()) * (0.85f + 0.40f * fusion),
        phase1 = p * 4.4f - 0.6f,
        phase2 = -p * 2.6f + 0.5f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.72f) * PI.toFloat(),
        secondaryRatio = 0.34f,
        pinchCenterU = wavePos.coerceIn(0.10f, 0.90f),
        pinchStrength = 0.50f * fusion,
        segments = 64,
    )
    val silkCenterStop = wavePos.coerceIn(0.12f, 0.88f)
    val silkAlpha = (env * (0.14f + 0.14f * fusion)).coerceIn(0f, 0.34f)
    drawPath(
        path = ribbonFillPath,
        brush = Brush.horizontalGradient(
            0.00f to inColor.copy(alpha = silkAlpha * 0.22f),
            silkCenterStop to fusionColor.copy(alpha = silkAlpha),
            1.00f to outColor.copy(alpha = silkAlpha * 0.22f),
        ),
    )

    buildHarmonicWavePath(
        path = outWavePath,
        w = w,
        centerY = h * (0.84f - 0.015f * fusion),
        amplitude = ampBase * (0.38f + 0.62f * outWeight),
        phase1 = p * 5.0f,
        phase2 = -p * 3.0f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.85f) * PI.toFloat(),
        secondaryRatio = 0.36f,
        segments = 64,
    )
    buildHarmonicWavePath(
        path = inWavePath,
        w = w,
        centerY = h * (0.80f + 0.015f * fusion),
        amplitude = ampBase * (0.38f + 0.62f * inWeight),
        phase1 = -p * 5.4f + 1.2f,
        phase2 = p * 3.5f,
        freq1 = tightFreq * PI.toFloat(),
        freq2 = (tightFreq * 1.78f) * PI.toFloat(),
        secondaryRatio = 0.34f,
        segments = 64,
    )
    buildHarmonicWavePath(
        path = fusionWavePath,
        w = w,
        centerY = ribbonY,
        amplitude = ampBase * (0.30f + 0.45f * fusion),
        phase1 = p * 6.8f + 0.4f,
        phase2 = -p * 4.2f,
        freq1 = (tightFreq * 1.25f) * PI.toFloat(),
        freq2 = (tightFreq * 2.10f) * PI.toFloat(),
        secondaryRatio = 0.28f,
        segments = 64,
    )

    val glowWidth = 10.dp.toPx()
    val coreWidth = 2.2.dp.toPx()
    val outRibbonAlpha = (env * (0.14f + 0.24f * outWeight + 0.08f * mixPeak)).coerceIn(0f, 1f)
    val inRibbonAlpha = (env * (0.14f + 0.24f * inWeight + 0.08f * mixPeak)).coerceIn(0f, 1f)
    val fusionRibbonAlpha = (env * fusion * 0.56f).coerceIn(0f, 1f)

    drawPath(
        path = outWavePath,
        color = outColor.copy(alpha = outRibbonAlpha * 0.34f),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = inWavePath,
        color = inColor.copy(alpha = inRibbonAlpha * 0.34f),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = outWavePath,
        color = outColor.copy(alpha = outRibbonAlpha),
        style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = inWavePath,
        color = inColor.copy(alpha = inRibbonAlpha),
        style = Stroke(width = coreWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    if (fusionRibbonAlpha > 0.01f) {
        drawPath(
            path = fusionWavePath,
            color = fusionColor.copy(alpha = fusionRibbonAlpha * 0.38f),
            style = Stroke(width = glowWidth * 0.90f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = fusionWavePath,
            color = hotCoreColor.copy(alpha = fusionRibbonAlpha),
            style = Stroke(width = coreWidth * 0.90f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // 7. Procedural stardust / energy sparks (28 deterministic zero-alloc particles)
    val sparkBaseR = 1.9.dp.toPx()
    for (i in 0 until 28) {
        val seed = i * 1.6180339f + 0.37f
        val isIncoming = (i and 1) == 0
        val speed = 0.72f + 0.45f * ((i % 4) / 3f)
        val t = (p * speed + (seed % 1f)) % 1f
        val life = sin(t * PI.toFloat()).coerceIn(0f, 1f)
        val angle = seed * TWO_PI + (if (isIncoming) -t * 1.4f else t * 1.15f) + swirlDrag * 0.35f

        val radiusFrac = if (isIncoming) {
            // Incoming sparks stream inward toward convergence
            0.54f * (1f - t) + 0.16f + 0.06f * sin(seed * 9f)
        } else {
            // Outgoing sparks peel outward & upward
            0.18f + 0.46f * t + 0.05f * cos(seed * 7f)
        }
        val rOrbit = base * radiusFrac
        val sx = cx + cos(angle) * rOrbit * 1.08f
        val sy = cy + sin(angle) * rOrbit * 0.88f - (if (!isIncoming) t * h * 0.08f else 0f)
        if (sx < -12f || sx > w + 12f || sy < -12f || sy > h + 12f) continue

        val isLarge = i % 3 == 0
        val sparkAlpha = (env * life * (0.30f + 0.42f * fusion + 0.22f * beat)).coerceIn(0f, 0.88f)
        if (sparkAlpha <= 0.01f) continue

        val sparkColor = when {
            fusion > 0.55f && i % 4 == 0 -> fusionColor
            isIncoming -> inColor
            else -> outColor
        }
        val r = sparkBaseR * (if (isLarge) 1.35f else 0.82f) * (1f + 0.28f * beat)

        // Subtle directional comet tail on larger sparks
        if (isLarge) {
            val tailLen = r * (4.5f + 3.5f * fusion)
            val tx = sx - cos(angle) * (if (isIncoming) -tailLen else tailLen)
            val ty = sy - sin(angle) * (if (isIncoming) -tailLen else tailLen)
            drawLine(
                color = sparkColor.copy(alpha = sparkAlpha * 0.34f),
                start = Offset(sx, sy),
                end = Offset(tx, ty),
                strokeWidth = r * 1.1f,
                cap = StrokeCap.Round,
            )
        }

        drawCircle(
            color = sparkColor.copy(alpha = sparkAlpha * 0.28f),
            radius = r * 3.1f,
            center = Offset(sx, sy),
        )
        drawCircle(
            color = lerp(sparkColor, hotCoreColor, 0.58f).copy(alpha = sparkAlpha),
            radius = r,
            center = Offset(sx, sy),
        )
    }
}

private fun DrawScope.drawOrbitalEnergyArc(
    cx: Float,
    cy: Float,
    radius: Float,
    startAngle: Float,
    sweepAngle: Float,
    color: Color,
    coreColor: Color,
    alpha: Float,
    glowWidth: Float,
    coreWidth: Float,
) {
    if (radius <= 1f || alpha <= 0.005f) return
    val topLeft = Offset(cx - radius, cy - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    drawArc(
        color = color.copy(alpha = (alpha * 0.34f).coerceIn(0f, 1f)),
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = glowWidth, cap = StrokeCap.Round),
    )
    drawArc(
        color = coreColor.copy(alpha = alpha.coerceIn(0f, 1f)),
        startAngle = startAngle,
        sweepAngle = sweepAngle,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = coreWidth, cap = StrokeCap.Round),
    )
}

private fun buildHarmonicWavePath(
    path: Path,
    w: Float,
    centerY: Float,
    amplitude: Float,
    phase1: Float,
    phase2: Float,
    freq1: Float,
    freq2: Float,
    secondaryRatio: Float,
    segments: Int,
) {
    path.reset()
    val invSegments = 1f / segments.toFloat()
    for (i in 0..segments) {
        val u = i * invSegments
        val x = u * w
        val y = centerY +
            sin(u * freq1 + phase1) * amplitude +
            cos(u * freq2 + phase2) * amplitude * secondaryRatio
        if (i == 0) {
            path.moveTo(x, y)
        } else {
            path.lineTo(x, y)
        }
    }
}

private fun buildSilkRibbonBandPath(
    path: Path,
    w: Float,
    centerY: Float,
    amplitude: Float,
    halfThickness: Float,
    phase1: Float,
    phase2: Float,
    freq1: Float,
    freq2: Float,
    secondaryRatio: Float,
    pinchCenterU: Float,
    pinchStrength: Float,
    segments: Int,
) {
    path.reset()
    val invSegments = 1f / segments.toFloat()
    for (i in 0..segments) {
        val u = i * invSegments
        val x = u * w
        val edgeTaper = sin(u * PI.toFloat()).coerceIn(0f, 1f)
        val dist = abs(u - pinchCenterU)
        val localThick = halfThickness * (0.28f + 0.72f * edgeTaper) * (1f + pinchStrength * exp(-(dist * dist) * 18f))
        val waveY = centerY +
            sin(u * freq1 + phase1) * amplitude +
            cos(u * freq2 + phase2) * amplitude * secondaryRatio
        val y = waveY - localThick
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    for (i in segments downTo 0) {
        val u = i * invSegments
        val x = u * w
        val edgeTaper = sin(u * PI.toFloat()).coerceIn(0f, 1f)
        val dist = abs(u - pinchCenterU)
        val localThick = halfThickness * (0.28f + 0.72f * edgeTaper) * (1f + pinchStrength * exp(-(dist * dist) * 18f))
        val waveY = centerY +
            sin(u * freq1 + phase1) * amplitude +
            cos(u * freq2 + phase2) * amplitude * secondaryRatio
        val y = waveY + localThick
        path.lineTo(x, y)
    }
    path.close()
}

private fun Boolean.toFloat(): Float = if (this) 1f else 0f

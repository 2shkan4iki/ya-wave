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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.screens.djTrackAccentColor
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class MixVisualSurface {
    Bar,
    MiniBar,
    Fullscreen,
}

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

        val mixPeak = sin(p * PI.toFloat()).coerceIn(0f, 1f)
        val outWeight = (1f - p).coerceIn(0f, 1f)
        val inWeight = p.coerceIn(0f, 1f)
        val blendColor = lerp(outColor, inColor, inWeight)
        val midBloomColor = lerp(outColor, inColor, 0.5f)
        val beat = easeBeat(bassState.floatValue)
        val djBoost = if (activeMix.isDjMix) 1.14f else 1.0f

        when (surface) {
            MixVisualSurface.Bar, MixVisualSurface.MiniBar -> {
                drawBarMixOverlay(
                    w = w,
                    h = h,
                    p = p,
                    env = env,
                    mixPeak = mixPeak,
                    outWeight = outWeight,
                    inWeight = inWeight,
                    outColor = outColor,
                    inColor = inColor,
                    blendColor = blendColor,
                    midBloomColor = midBloomColor,
                    beat = beat,
                    djBoost = djBoost,
                    isDarkSurface = effectiveDarkSurface,
                    isMini = surface == MixVisualSurface.MiniBar,
                    outWavePath = outWavePath,
                    inWavePath = inWavePath,
                )
            }
            MixVisualSurface.Fullscreen -> {
                drawFullscreenMixOverlay(
                    w = w,
                    h = h,
                    p = p,
                    env = env,
                    mixPeak = mixPeak,
                    outWeight = outWeight,
                    inWeight = inWeight,
                    outColor = outColor,
                    inColor = inColor,
                    blendColor = blendColor,
                    midBloomColor = midBloomColor,
                    beat = beat,
                    djBoost = djBoost,
                    outWavePath = outWavePath,
                    inWavePath = inWavePath,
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
    outWeight: Float,
    inWeight: Float,
    outColor: Color,
    inColor: Color,
    blendColor: Color,
    midBloomColor: Color,
    beat: Float,
    djBoost: Float,
    isDarkSurface: Boolean,
    isMini: Boolean,
    outWavePath: Path,
    inWavePath: Path,
) {
    val surfaceScale = if (isDarkSurface) 1.0f else 0.78f
    val breath = 1f + 0.14f * beat

    // Soft dual-color ambient wash across the bar
    val washAlpha = env * (if (isDarkSurface) 0.16f else 0.11f)
    drawRect(
        brush = Brush.horizontalGradient(
            0.0f to inColor.copy(alpha = (washAlpha * (0.35f + 0.65f * inWeight)).coerceIn(0f, 1f)),
            0.5f to midBloomColor.copy(alpha = (washAlpha * (0.45f + 0.55f * mixPeak)).coerceIn(0f, 1f)),
            1.0f to outColor.copy(alpha = (washAlpha * (0.35f + 0.65f * outWeight)).coerceIn(0f, 1f)),
        ),
    )

    // Outgoing aurora orb gliding rightwards and dissolving
    val outCenter = Offset(
        x = w * (0.18f + 0.90f * p),
        y = h * (0.50f - 0.16f * sin(p * PI.toFloat())),
    )
    val outRadius = (max(w * 0.30f, h * 1.45f) * (1.05f - 0.25f * p) * breath).coerceAtLeast(1f)
    val outOrbAlpha = (env * (0.30f * outWeight + 0.12f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to outColor.copy(alpha = outOrbAlpha),
            0.48f to blendColor.copy(alpha = outOrbAlpha * 0.40f),
            0.85f to Color.Transparent,
            center = outCenter,
            radius = outRadius,
        ),
        radius = outRadius,
        center = outCenter,
    )

    // Incoming aurora orb sweeping in from left and expanding
    val inCenter = Offset(
        x = w * (-0.12f + 0.84f * p),
        y = h * (0.50f + 0.16f * sin(p * PI.toFloat())),
    )
    val inRadius = (max(w * 0.32f, h * 1.55f) * (0.85f + 0.30f * p) * breath).coerceAtLeast(1f)
    val inOrbAlpha = (env * (0.32f * inWeight + 0.14f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to inColor.copy(alpha = inOrbAlpha),
            0.48f to midBloomColor.copy(alpha = inOrbAlpha * 0.42f),
            0.85f to Color.Transparent,
            center = inCenter,
            radius = inRadius,
        ),
        radius = inRadius,
        center = inCenter,
    )

    // Midpoint chromatic convergence bloom
    val bloomCenter = Offset(x = w * (0.36f + 0.28f * p), y = h * 0.50f)
    val bloomRadius = (max(w * 0.25f, h * 1.30f) * (0.90f + 0.24f * mixPeak) * breath).coerceAtLeast(1f)
    val bloomAlpha = (env * mixPeak * 0.24f * surfaceScale).coerceIn(0f, 1f)
    if (bloomAlpha > 0.005f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to midBloomColor.copy(alpha = bloomAlpha),
                0.55f to blendColor.copy(alpha = bloomAlpha * 0.35f),
                0.88f to Color.Transparent,
                center = bloomCenter,
                radius = bloomRadius,
            ),
            radius = bloomRadius,
            center = bloomCenter,
        )
    }

    // Dual harmonic sine ribbons (zero-alloc Path reuse)
    val segments = if (isMini) 36 else 52
    val ampBase = h * (0.20f + 0.07f * beat) * djBoost
    buildHarmonicWavePath(
        path = outWavePath,
        w = w,
        centerY = h * 0.52f,
        amplitude = ampBase * (0.38f + 0.62f * outWeight),
        phase1 = p * 5.2f,
        phase2 = -p * 3.1f,
        freq1 = 2.4f * PI.toFloat(),
        freq2 = 4.5f * PI.toFloat(),
        secondaryRatio = 0.35f,
        segments = segments,
    )
    buildHarmonicWavePath(
        path = inWavePath,
        w = w,
        centerY = h * 0.48f,
        amplitude = ampBase * (0.38f + 0.62f * inWeight),
        phase1 = -p * 5.8f + 1.4f,
        phase2 = p * 3.6f,
        freq1 = 2.4f * PI.toFloat(),
        freq2 = 4.2f * PI.toFloat(),
        secondaryRatio = 0.32f,
        segments = segments,
    )

    val glowWidth = (if (isMini) 4.5f else 6.0f).dp.toPx()
    val coreWidth = (if (isMini) 1.5f else 2.0f).dp.toPx()
    val outWaveAlpha = (env * (0.20f + 0.26f * outWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    val inWaveAlpha = (env * (0.20f + 0.26f * inWeight + 0.10f * mixPeak) * surfaceScale).coerceIn(0f, 1f)

    drawPath(
        path = outWavePath,
        color = outColor.copy(alpha = outWaveAlpha * 0.35f),
        style = Stroke(width = glowWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = inWavePath,
        color = inColor.copy(alpha = inWaveAlpha * 0.35f),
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

    // Luminous top-edge shimmer sweep
    val shimmerAlpha = (env * (0.40f + 0.35f * mixPeak) * surfaceScale).coerceIn(0f, 1f)
    val s0 = (p - 0.32f).coerceIn(0.01f, 0.96f)
    val s1 = p.coerceIn(s0, 0.98f)
    val s2 = (p + 0.32f).coerceIn(s1, 0.99f)
    val shimmerBrush = Brush.horizontalGradient(
        0.00f to inColor.copy(alpha = shimmerAlpha * 0.22f),
        s0 to inColor.copy(alpha = shimmerAlpha * 0.72f),
        s1 to midBloomColor.copy(alpha = shimmerAlpha),
        s2 to outColor.copy(alpha = shimmerAlpha * 0.72f),
        1.00f to outColor.copy(alpha = shimmerAlpha * 0.22f),
    )
    drawRect(
        brush = shimmerBrush,
        topLeft = Offset.Zero,
        size = Size(w, 2.5.dp.toPx()),
    )
}

private fun DrawScope.drawFullscreenMixOverlay(
    w: Float,
    h: Float,
    p: Float,
    env: Float,
    mixPeak: Float,
    outWeight: Float,
    inWeight: Float,
    outColor: Color,
    inColor: Color,
    blendColor: Color,
    midBloomColor: Color,
    beat: Float,
    djBoost: Float,
    outWavePath: Path,
    inWavePath: Path,
) {
    val base = min(w, h)
    val breath = 1f + 0.14f * beat

    // Outgoing aurora cloud drifting across and dissolving
    val outCenter = Offset(
        x = w * (0.32f + 0.44f * p),
        y = h * (0.40f - 0.10f * sin(p * PI.toFloat())),
    )
    val outRadius = (base * (0.72f - 0.14f * p) * breath).coerceAtLeast(1f)
    val outAlpha = (env * (0.34f * outWeight + 0.12f * mixPeak)).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to outColor.copy(alpha = outAlpha),
            0.42f to blendColor.copy(alpha = outAlpha * 0.45f),
            0.78f to Color.Transparent,
            center = outCenter,
            radius = outRadius,
        ),
        radius = outRadius,
        center = outCenter,
    )

    // Incoming aurora cloud sweeping in toward center
    val inCenter = Offset(
        x = w * (0.20f + 0.32f * p),
        y = h * (0.58f - 0.12f * p + 0.06f * sin(p * PI.toFloat())),
    )
    val inRadius = (base * (0.56f + 0.24f * p) * breath).coerceAtLeast(1f)
    val inAlpha = (env * (0.38f * inWeight + 0.14f * mixPeak)).coerceIn(0f, 1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.00f to inColor.copy(alpha = inAlpha),
            0.44f to midBloomColor.copy(alpha = inAlpha * 0.46f),
            0.80f to Color.Transparent,
            center = inCenter,
            radius = inRadius,
        ),
        radius = inRadius,
        center = inCenter,
    )

    // Central radiant convergence bloom at crossfade midpoint
    val bloomCenter = Offset(x = w * 0.50f, y = h * 0.46f)
    val bloomRadius = (base * (0.46f + 0.18f * mixPeak) * breath).coerceAtLeast(1f)
    val bloomAlpha = (env * mixPeak * 0.28f).coerceIn(0f, 1f)
    if (bloomAlpha > 0.005f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to midBloomColor.copy(alpha = bloomAlpha),
                0.48f to blendColor.copy(alpha = bloomAlpha * 0.42f),
                0.82f to Color.Transparent,
                center = bloomCenter,
                radius = bloomRadius,
            ),
            radius = bloomRadius,
            center = bloomCenter,
        )
    }

    // Subtle top horizon shimmer
    val topGlowAlpha = (env * (0.08f + 0.10f * mixPeak)).coerceIn(0f, 1f)
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to blendColor.copy(alpha = topGlowAlpha),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = h * 0.16f,
        ),
        topLeft = Offset.Zero,
        size = Size(w, h * 0.16f),
    )

    // Dual translucent flowing harmonic light ribbons across the lower background area
    val ampBase = min(h * 0.055f, 52.dp.toPx()) * (1f + 0.16f * beat) * djBoost
    buildHarmonicWavePath(
        path = outWavePath,
        w = w,
        centerY = h * 0.84f,
        amplitude = ampBase * (0.42f + 0.58f * outWeight),
        phase1 = p * 4.8f,
        phase2 = -p * 2.8f,
        freq1 = 2.1f * PI.toFloat(),
        freq2 = 3.9f * PI.toFloat(),
        secondaryRatio = 0.36f,
        segments = 64,
    )
    buildHarmonicWavePath(
        path = inWavePath,
        w = w,
        centerY = h * 0.81f,
        amplitude = ampBase * (0.42f + 0.58f * inWeight),
        phase1 = -p * 5.2f + 1.2f,
        phase2 = p * 3.3f,
        freq1 = 2.1f * PI.toFloat(),
        freq2 = 3.7f * PI.toFloat(),
        secondaryRatio = 0.34f,
        segments = 64,
    )

    val glowWidth = 10.dp.toPx()
    val coreWidth = 2.4.dp.toPx()
    val outRibbonAlpha = (env * (0.14f + 0.22f * outWeight + 0.08f * mixPeak)).coerceIn(0f, 1f)
    val inRibbonAlpha = (env * (0.14f + 0.22f * inWeight + 0.08f * mixPeak)).coerceIn(0f, 1f)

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

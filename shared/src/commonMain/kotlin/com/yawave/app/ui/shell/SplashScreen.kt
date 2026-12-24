package com.yawave.app.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.zIndex
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.theme.LocalWinterMotion
import com.yawave.app.ui.theme.WinterSnowOverlay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Mirrors Yandex Music's `SplashScreenContext` (`{ isVisible }`) so child screens can query
 * whether the startup splash overlay is currently covering the viewport.
 */
val LocalSplashVisible = compositionLocalOf { false }

internal const val SPLASH_VIDEO_DURATION_MS = 3000
internal const val SPLASH_MAX_FRAME_DELTA_MS = 24f
internal const val SPLASH_INITIAL_PROGRESS = 0.015f

/**
 * Unified, continuous frame state for the 3.0-second YaWave startup animation.
 *
 * A single continuous lilac soundwave pulse morphs smoothly through every phase:
 * 1. `0.00..0.34`: Sonic Bloom — waveform ignites immediately (`t > 0`) and unfolds symmetrically
 *    from center with lilac aura, harmonic ghost echo trails, and expanding acoustic rings.
 * 2. `0.34..0.58`: Crystallize — expanded wave contracts smoothly into the crisp 1x YaWave mark.
 * 3. `0.58..0.92`: Hold — crisp mark holds with subtle breath settle, landing ring, and specular sheen.
 * 4. `0.92..1.00`: Dissolve — soft scale-down and simultaneous overlay crossfade to reveal content.
 */
internal data class SplashFrameState(
    val logoScale: Float,
    val logoAlpha: Float,
    val glowIntensity: Float,
    val unfold: Float,
    val waveAmp: Float,
    val ripple: Float,
    val ringAlpha: Float,
    val shimmerPos: Float,
    val rotationDeg: Float,
    val isHoldPhase: Boolean,
)

internal fun evaluateSplashFrame(progress: Float): SplashFrameState {
    val t = progress.coerceIn(0f, 1f)

    if (t <= 0f || t >= 1f) {
        return SplashFrameState(
            logoScale = 0f,
            logoAlpha = 0f,
            glowIntensity = 0f,
            unfold = 0f,
            waveAmp = 0f,
            ripple = 0f,
            ringAlpha = 0f,
            shimmerPos = -1f,
            rotationDeg = 0f,
            isHoldPhase = false,
        )
    }

    return when {
        // Phase 1: Ignition & Sonic Bloom (0.00 .. 0.34)
        t < 0.34f -> {
            val u = t / 0.34f
            val eo = easeOutCubic(u)
            val alphaIn = lerp(0.18f, 1f, (u / 0.16f).coerceIn(0f, 1f))
            SplashFrameState(
                logoScale = lerp(0.28f, 2.35f, eo),
                logoAlpha = alphaIn,
                glowIntensity = lerp(0.30f, 1.0f, eo) * alphaIn,
                unfold = easeOutQuart((u / 0.85f).coerceIn(0f, 1f)),
                waveAmp = lerp(0.32f, 0.14f, eo),
                ripple = eo,
                ringAlpha = sin(u * PI.toFloat()) * 0.55f,
                shimmerPos = -1f,
                rotationDeg = lerp(-5.5f, -1.2f, eo),
                isHoldPhase = false,
            )
        }

        // Phase 2: Contraction & Crystallization into 1x mark (0.34 .. 0.58)
        t < 0.58f -> {
            val u = (t - 0.34f) / 0.24f
            val eio = easeInOutCubic(u)
            SplashFrameState(
                logoScale = lerp(2.35f, 1.0f, eio),
                logoAlpha = 1f,
                glowIntensity = (1f - u).pow(1.65f),
                unfold = 1f,
                waveAmp = lerp(0.14f, 0f, eio),
                ripple = lerp(1.0f, 1.6f, eio),
                ringAlpha = (1f - eio) * 0.28f,
                shimmerPos = -1f,
                rotationDeg = lerp(-1.2f, 0f, eio),
                isHoldPhase = false,
            )
        }

        // Phase 3: Crisp YaWave Hold (0.58 .. 0.92)
        t < 0.92f -> {
            val u = (t - 0.58f) / 0.34f
            val settle = 1f - 0.015f * sin(u * PI.toFloat())
            val landU = (u / 0.38f).coerceIn(0f, 1f)
            val shimmerPos = if (u < 0.72f) lerp(-0.2f, 1.2f, easeInOutCubic(u / 0.72f)) else -1f
            SplashFrameState(
                logoScale = settle,
                logoAlpha = 1f,
                glowIntensity = 0f,
                unfold = 1f,
                waveAmp = 0f,
                ripple = landU,
                ringAlpha = (1f - landU) * (1f - landU) * 0.32f,
                shimmerPos = shimmerPos,
                rotationDeg = 0f,
                isHoldPhase = true,
            )
        }

        // Phase 4: Soft Dissolve (0.92 .. 1.00)
        else -> {
            val u = ((t - 0.92f) / 0.08f).coerceIn(0f, 1f)
            SplashFrameState(
                logoScale = lerp(1.0f, 0.92f, u),
                logoAlpha = (1f - u).coerceIn(0f, 1f),
                glowIntensity = 0f,
                unfold = 1f,
                waveAmp = 0f,
                ripple = 1f,
                ringAlpha = 0f,
                shimmerPos = -1f,
                rotationDeg = 0f,
                isHoldPhase = false,
            )
        }
    }
}

private fun easeOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return 1f - (1f - t).pow(3)
}

private fun easeOutQuart(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return 1f - (1f - t).pow(4)
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
}

private fun lerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction

private class PreSampledWave(
    val x: FloatArray,
    val y: FloatArray,
    val cumLen: FloatArray,
    val totalLen: Float,
)

/**
 * Exact pre-sampled YaWave continuous rounded-loop soundwave path in 512x512 coordinates,
 * enabling symmetric center-outward unfolding and organic wave modulation with zero allocations per frame.
 */
private val YaWaveSplashPath: PreSampledWave = run {
    val xs = ArrayList<Float>(300)
    val ys = ArrayList<Float>(300)

    fun addLine(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 12) {
        for (i in 1..steps) {
            val t = i.toFloat() / steps.toFloat()
            xs.add(lerp(x0, x1, t))
            ys.add(lerp(y0, y1, t))
        }
    }

    fun addArc(cx: Float, cy: Float, r: Float, a0Deg: Float, a1Deg: Float, steps: Int = 16) {
        val a0 = a0Deg * PI.toFloat() / 180f
        val a1 = a1Deg * PI.toFloat() / 180f
        for (i in 1..steps) {
            val a = lerp(a0, a1, i.toFloat() / steps.toFloat())
            xs.add(cx + cos(a) * r)
            ys.add(cy + sin(a) * r)
        }
    }

    xs.add(64f); ys.add(256f)
    addLine(64f, 256f, 104f, 256f, 8)
    addArc(104f, 276f, 20f, -90f, 0f, 10)
    addLine(124f, 276f, 124f, 292f, 6)
    addArc(144f, 292f, 20f, 180f, 0f, 16)
    addLine(164f, 292f, 164f, 196f, 16)
    addArc(184f, 196f, 20f, 180f, 360f, 16)
    addLine(204f, 196f, 204f, 376f, 24)
    addArc(224f, 376f, 20f, 180f, 0f, 16)
    addLine(244f, 376f, 244f, 120f, 30)
    addArc(264f, 120f, 20f, 180f, 360f, 16)
    addLine(284f, 120f, 284f, 336f, 26)
    addArc(304f, 336f, 20f, 180f, 0f, 16)
    addLine(324f, 336f, 324f, 184f, 20)
    addArc(344f, 184f, 20f, 180f, 360f, 16)
    addLine(364f, 184f, 364f, 284f, 16)
    addArc(384f, 284f, 20f, 180f, 0f, 16)
    addLine(404f, 284f, 404f, 276f, 4)
    addArc(424f, 276f, 20f, 180f, 270f, 10)
    addLine(424f, 256f, 448f, 256f, 8)

    val count = xs.size
    val xArr = FloatArray(count)
    val yArr = FloatArray(count)
    val cum = FloatArray(count)
    var total = 0f
    for (i in 0 until count) {
        xArr[i] = xs[i]
        yArr[i] = ys[i]
        if (i > 0) {
            total += hypot((xArr[i] - xArr[i - 1]).toDouble(), (yArr[i] - yArr[i - 1]).toDouble()).toFloat()
        }
        cum[i] = total
    }
    PreSampledWave(x = xArr, y = yArr, cumLen = cum, totalLen = total)
}

/**
 * Full-screen startup splash screen:
 * - Runs `content` underneath so session restore, asset loading, and bootstrap proceed in parallel.
 * - Overlays a `#000000` (dark) or `#FFFFFF` (light) layer with the 3.0s YaWave soundwave animation.
 * - Signals `onReadyToMountContent` during Hold (`0.72f`) and crossfades simultaneously with Dissolve (`0.92..1.00`).
 */
@Composable
fun SplashScreenHost(
    dark: Boolean,
    iconVariant: AppIconVariant = AppIconVariant.Default,
    isWinter: Boolean = iconVariant == AppIconVariant.Winter,
    smoothMotion: Boolean = true,
    enabled: Boolean = true,
    onReadyToMountContent: () -> Unit = {},
    onFinished: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    var finished by remember(enabled) { mutableStateOf(!enabled) }
    var progress by remember(enabled) { mutableFloatStateOf(SPLASH_INITIAL_PROGRESS) }
    var overlayAlpha by remember(enabled) { mutableFloatStateOf(1f) }

    LaunchedEffect(enabled, smoothMotion) {
        if (!enabled) {
            onReadyToMountContent()
            finished = true
            onFinished()
            return@LaunchedEffect
        }
        progress = SPLASH_INITIAL_PROGRESS
        overlayAlpha = 1f

        // Anchor the timeline on the first frame so animation advances immediately from frame 1.
        var lastFrameNanos = withFrameNanos { it }
        var contentMountSignaled = false

        val videoDurationMs = SPLASH_VIDEO_DURATION_MS.toFloat()
        var elapsedMs = SPLASH_INITIAL_PROGRESS * videoDurationMs
        while (elapsedMs < videoDurationMs) {
            val nowNanos = withFrameNanos { it }
            // Clamp per-frame delta so cold-start stalls never skip past the splash animation.
            val dtMs = ((nowNanos - lastFrameNanos) / 1_000_000f)
                .coerceIn(0f, SPLASH_MAX_FRAME_DELTA_MS)
            lastFrameNanos = nowNanos
            elapsedMs = (elapsedMs + dtMs).coerceAtMost(videoDurationMs)
            progress = (elapsedMs / videoDurationMs).coerceIn(0f, 1f)
            if (progress >= 0.72f && !contentMountSignaled) {
                contentMountSignaled = true
                onReadyToMountContent()
            }
            if (smoothMotion && progress >= 0.92f) {
                overlayAlpha = (1f - ((progress - 0.92f) / 0.08f)).coerceIn(0f, 1f)
            }
        }

        if (!contentMountSignaled) {
            onReadyToMountContent()
        }
        overlayAlpha = 0f
        finished = true
        onFinished()
    }

    CompositionLocalProvider(LocalSplashVisible provides !finished) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()

            if (!finished) {
                SplashScreenVisual(
                    dark = dark,
                    iconVariant = iconVariant,
                    isWinter = isWinter,
                    progressProvider = { progress },
                    overlayAlphaProvider = { overlayAlpha },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(1002f),
                )
            }
        }
    }
}

/**
 * Stateless visual renderer for deterministic tests and previews.
 */
@Composable
fun SplashScreenVisual(
    dark: Boolean,
    progress: Float,
    overlayAlpha: Float = 1f,
    iconVariant: AppIconVariant = AppIconVariant.Default,
    isWinter: Boolean = iconVariant == AppIconVariant.Winter,
    modifier: Modifier = Modifier,
) {
    SplashScreenVisual(
        dark = dark,
        iconVariant = iconVariant,
        isWinter = isWinter,
        progressProvider = { progress },
        overlayAlphaProvider = { overlayAlpha },
        modifier = modifier,
    )
}

internal data class SplashPalette(
    val bgCenter: Color,
    val bgEdge: Color,
    val waveTop: Color,
    val waveMid: Color,
    val waveBottom: Color,
    val solid: Color,
    val ring: Color,
)

internal fun splashPaletteFor(
    iconVariant: AppIconVariant,
    dark: Boolean,
    isWinter: Boolean = iconVariant == AppIconVariant.Winter,
): SplashPalette {
    val rawTop = Color(iconVariant.waveTopHex)
    val rawMid = Color(iconVariant.waveMidHex)
    val rawBottom = Color(iconVariant.waveBottomHex)
    return if (dark) {
        SplashPalette(
            bgCenter = Color(iconVariant.bgCenterHex),
            bgEdge = Color(iconVariant.bgEdgeHex),
            waveTop = rawTop,
            waveMid = rawMid,
            waveBottom = rawBottom,
            solid = lerpColor(rawTop, rawMid, 0.35f),
            ring = lerpColor(rawTop, rawMid, 0.25f),
        )
    } else {
        // Keep light splash bright & airy with a soft icon tint and crisp high-contrast wave.
        SplashPalette(
            bgCenter = if (isWinter) Color(0xFFE3F2FD) else lerpColor(Color.White, rawTop, 0.14f),
            bgEdge = if (isWinter) Color(0xFFEEF6FC) else lerpColor(Color.White, rawMid, 0.04f),
            waveTop = lerpColor(rawTop, rawBottom, 0.22f),
            waveMid = lerpColor(rawMid, Color.Black, 0.14f),
            waveBottom = lerpColor(rawBottom, Color.Black, 0.24f),
            solid = lerpColor(rawMid, Color.Black, 0.14f),
            ring = lerpColor(rawBottom, Color.Black, 0.12f),
        )
    }
}

internal fun computeSplashStageSize(maxWidth: Dp, maxHeight: Dp): Dp =
    if (maxWidth < maxHeight) {
        min(maxWidth * 0.92f, maxHeight * 0.65f)
    } else {
        min(maxWidth * 0.65f, maxHeight * 0.92f)
    }

/**
 * Draw-only renderer (zero recompositions per frame, zero `Modifier.blur` overhead) for locked 60/120fps playback.
 */
@Composable
private fun SplashScreenVisual(
    dark: Boolean,
    iconVariant: AppIconVariant,
    isWinter: Boolean,
    progressProvider: () -> Float,
    overlayAlphaProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val palette = remember(iconVariant, dark, isWinter) { splashPaletteFor(iconVariant, dark, isWinter) }
    val wavePath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlphaProvider().coerceIn(0f, 1f) }
            .background(
                Brush.radialGradient(
                    colors = listOf(palette.bgCenter, palette.bgEdge),
                ),
            )
            .pointerInput(Unit) {
                // Consume pointer input while the splash overlay is active so clicks don't leak through.
                detectTapGestures { }
            },
        contentAlignment = Alignment.Center,
    ) {
        val stageSize = computeSplashStageSize(maxWidth, maxHeight)

        if (isWinter) {
            WinterSnowOverlay(
                animate = LocalWinterMotion.current.animate,
                smoothMotion = LocalWinterMotion.current.smoothMotion,
                active = overlayAlphaProvider() > 0.01f,
                darkTheme = dark,
                flakeCount = 34,
                alphaScale = 0.85f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Canvas(modifier = Modifier.size(stageSize)) {
            val progress = progressProvider().coerceIn(0f, 1f)
            val f = evaluateSplashFrame(progress)
            if (f.logoAlpha <= 0.001f || f.logoScale <= 0.001f) return@Canvas

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val stageMin = min(size.width, size.height)
            val baseMarkPx = stageMin * 0.24f
            val markPx = baseMarkPx * f.logoScale
            val s = markPx / 512f

            withTransform({
                translate(left = cx, top = cy)
                rotate(degrees = f.rotationDeg, pivot = Offset.Zero)
            }) {
                drawBloomAura(
                    stageMin = stageMin,
                    baseMarkPx = baseMarkPx,
                    frame = f,
                    dark = dark,
                    palette = palette,
                )
                drawAcousticRings(
                    baseMarkPx = baseMarkPx,
                    frame = f,
                    dark = dark,
                    palette = palette,
                )
                drawEchoTrails(
                    path = wavePath,
                    s = s,
                    frame = f,
                    palette = palette,
                    progress = progress,
                )
                drawMainWaveform(
                    path = wavePath,
                    s = s,
                    frame = f,
                    dark = dark,
                    palette = palette,
                    progress = progress,
                )
                if (f.shimmerPos in -0.15f..1.15f) {
                    drawShimmerPass(
                        path = wavePath,
                        s = s,
                        shimmerPos = f.shimmerPos,
                        alpha = f.logoAlpha,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawBloomAura(
    stageMin: Float,
    baseMarkPx: Float,
    frame: SplashFrameState,
    dark: Boolean,
    palette: SplashPalette,
) {
    if (frame.glowIntensity > 0.004f) {
        val haloR = (stageMin * (0.24f + 0.38f * frame.glowIntensity)).coerceAtLeast(1f)
        val haloBrush = if (dark) {
            Brush.radialGradient(
                0.00f to palette.waveTop.copy(alpha = (0.34f * frame.glowIntensity * frame.logoAlpha).coerceIn(0f, 1f)),
                0.32f to palette.waveMid.copy(alpha = (0.18f * frame.glowIntensity * frame.logoAlpha).coerceIn(0f, 1f)),
                0.68f to palette.waveBottom.copy(alpha = (0.06f * frame.glowIntensity * frame.logoAlpha).coerceIn(0f, 1f)),
                1.00f to Color.Transparent,
                center = Offset.Zero,
                radius = haloR,
            )
        } else {
            Brush.radialGradient(
                0.00f to palette.waveMid.copy(alpha = (0.24f * frame.glowIntensity * frame.logoAlpha).coerceIn(0f, 1f)),
                0.45f to palette.waveBottom.copy(alpha = (0.10f * frame.glowIntensity * frame.logoAlpha).coerceIn(0f, 1f)),
                1.00f to Color.Transparent,
                center = Offset.Zero,
                radius = haloR,
            )
        }
        drawCircle(brush = haloBrush, radius = haloR, center = Offset.Zero)
    } else if (dark) {
        val haloR = (baseMarkPx * 0.85f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to palette.waveMid.copy(alpha = (0.13f * frame.logoAlpha).coerceIn(0f, 1f)),
                0.65f to palette.waveBottom.copy(alpha = (0.03f * frame.logoAlpha).coerceIn(0f, 1f)),
                1.00f to Color.Transparent,
                center = Offset.Zero,
                radius = haloR,
            ),
            radius = haloR,
            center = Offset.Zero,
        )
    }
}

private fun DrawScope.drawAcousticRings(
    baseMarkPx: Float,
    frame: SplashFrameState,
    dark: Boolean,
    palette: SplashPalette,
) {
    if (frame.ringAlpha <= 0.005f) return
    val ringCount = if (frame.isHoldPhase) 1 else 2
    for (idx in 0 until ringCount) {
        val rScale = if (frame.isHoldPhase) {
            lerp(0.55f, 1.35f, frame.ripple)
        } else {
            lerp(0.32f, 1.18f, (frame.ripple - idx * 0.16f).coerceIn(0f, 1f))
        }
        val rad = (baseMarkPx * rScale).coerceAtLeast(1f)
        val ringColor = if (dark) {
            palette.ring.copy(
                alpha = (frame.ringAlpha * (if (idx == 0) 0.65f else 0.45f) * frame.logoAlpha).coerceIn(0f, 1f),
            )
        } else {
            palette.ring.copy(
                alpha = (frame.ringAlpha * 0.55f * frame.logoAlpha).coerceIn(0f, 1f),
            )
        }
        drawCircle(
            color = ringColor,
            radius = rad,
            center = Offset.Zero,
            style = Stroke(width = 1.5f * density),
        )
    }
}

private fun DrawScope.drawEchoTrails(
    path: Path,
    s: Float,
    frame: SplashFrameState,
    palette: SplashPalette,
    progress: Float,
) {
    if (frame.glowIntensity <= 0.02f) return
    drawWaveStroke(
        path = path,
        s = s,
        unfold = frame.unfold,
        waveAmp = frame.waveAmp * 1.35f,
        scaleX = 1.18f,
        scaleY = 1.24f,
        alpha = 0.16f * frame.glowIntensity * frame.logoAlpha,
        lineWidth = 24f * s,
        useGrad = false,
        palette = palette,
        progress = progress,
    )
    drawWaveStroke(
        path = path,
        s = s,
        unfold = frame.unfold,
        waveAmp = frame.waveAmp * 1.35f,
        scaleX = 1.09f,
        scaleY = 1.12f,
        alpha = 0.24f * frame.glowIntensity * frame.logoAlpha,
        lineWidth = 24f * s,
        useGrad = false,
        palette = palette,
        progress = progress,
    )
}

private fun DrawScope.drawMainWaveform(
    path: Path,
    s: Float,
    frame: SplashFrameState,
    dark: Boolean,
    palette: SplashPalette,
    progress: Float,
) {
    val glowStrokeAlpha = if (frame.glowIntensity > 0.01f) {
        (if (dark) 0.24f else 0.14f) * frame.glowIntensity * frame.logoAlpha
    } else {
        (if (dark) 0.10f else 0.05f) * frame.logoAlpha
    }
    val glowStrokeWidth = if (frame.glowIntensity > 0.01f) {
        (30f + 22f * frame.glowIntensity) * s
    } else {
        40f * s
    }
    drawWaveStroke(
        path = path,
        s = s,
        unfold = frame.unfold,
        waveAmp = frame.waveAmp,
        scaleX = 1f,
        scaleY = 1f,
        alpha = glowStrokeAlpha,
        lineWidth = glowStrokeWidth,
        useGrad = false,
        palette = palette,
        progress = progress,
    )
    drawWaveStroke(
        path = path,
        s = s,
        unfold = frame.unfold,
        waveAmp = frame.waveAmp,
        scaleX = 1f,
        scaleY = 1f,
        alpha = frame.logoAlpha,
        lineWidth = 30f * s,
        useGrad = true,
        palette = palette,
        progress = progress,
    )
}

private fun DrawScope.drawWaveStroke(
    path: Path,
    s: Float,
    unfold: Float,
    waveAmp: Float,
    scaleX: Float,
    scaleY: Float,
    alpha: Float,
    lineWidth: Float,
    useGrad: Boolean,
    palette: SplashPalette,
    progress: Float,
) {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0.002f) return

    val wave = YaWaveSplashPath
    val mid = wave.totalLen * 0.5f
    val halfSpan = mid * unfold.coerceIn(0.01f, 1f)
    val minLen = mid - halfSpan
    val maxLen = mid + halfSpan

    path.reset()
    var started = false
    val xArr = wave.x
    val yArr = wave.y
    val cum = wave.cumLen
    val phaseBase = progress * 18f
    val piThree = (PI * 3.0).toFloat()

    for (i in xArr.indices) {
        val d = cum[i]
        if (d < minLen || d > maxLen) continue
        val rawX = xArr[i]
        val px = (rawX - 256f) * s
        val yRaw = yArr[i] - 256f
        val boost = if (waveAmp > 0.0005f) {
            1f + waveAmp * sin(phaseBase + (rawX / 512f) * piThree)
        } else {
            1f
        }
        val py = yRaw * boost * s
        if (!started) {
            path.moveTo(px, py)
            started = true
        } else {
            path.lineTo(px, py)
        }
    }
    if (!started) return

    val stroke = Stroke(
        width = max(1.5f, lineWidth),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )

    withTransform({
        scale(scaleX = scaleX, scaleY = scaleY, pivot = Offset.Zero)
    }) {
        if (useGrad) {
            val colors = listOf(
                palette.waveTop.copy(alpha = clampedAlpha),
                palette.waveMid.copy(alpha = clampedAlpha),
                palette.waveBottom.copy(alpha = clampedAlpha),
            )
            drawPath(
                path = path,
                brush = Brush.linearGradient(
                    colors = colors,
                    start = Offset(0f, -160f * s),
                    end = Offset(0f, 160f * s),
                ),
                style = stroke,
            )
        } else {
            val solid = palette.solid.copy(alpha = clampedAlpha)
            drawPath(path = path, color = solid, style = stroke)
        }
    }
}

private fun DrawScope.drawShimmerPass(
    path: Path,
    s: Float,
    shimmerPos: Float,
    alpha: Float,
) {
    val wave = YaWaveSplashPath
    val xArr = wave.x
    val yArr = wave.y

    path.reset()
    for (i in xArr.indices) {
        val px = (xArr[i] - 256f) * s
        val py = (yArr[i] - 256f) * s
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }

    val xCenter = lerp(-210f * s, 210f * s, shimmerPos)
    val band = 75f * s
    val peakAlpha = (0.55f * alpha).coerceIn(0f, 1f)

    drawPath(
        path = path,
        brush = Brush.linearGradient(
            0.0f to Color.Transparent,
            0.5f to Color.White.copy(alpha = peakAlpha),
            1.0f to Color.Transparent,
            start = Offset(xCenter - band, 0f),
            end = Offset(xCenter + band, 0f),
        ),
        style = Stroke(
            width = max(1.5f, 28f * s),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

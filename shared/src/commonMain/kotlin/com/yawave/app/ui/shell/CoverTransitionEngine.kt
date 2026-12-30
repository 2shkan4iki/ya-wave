package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.components.resolveEffectiveCoverPx
import com.yawave.app.ui.player.depthDissolveIncomingLayer
import com.yawave.app.ui.player.depthDissolveOutgoingLayer
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun coverTransitionAutoAnimationSpec(style: CoverTransitionStyle): AnimationSpec<Float> =
    when (style) {
        CoverTransitionStyle.DepthDissolve -> tween(
            durationMillis = 950,
            easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f),
        )
        CoverTransitionStyle.Spin -> spring(dampingRatio = 0.52f, stiffness = 480f)
        CoverTransitionStyle.CinemaWipe -> tween(
            durationMillis = 460,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.CoverFlow -> spring(dampingRatio = 0.82f, stiffness = 200f)
    }

internal fun trackTextAutoAnimationSpec(style: CoverTransitionStyle): AnimationSpec<Float> =
    tween(
        durationMillis = 175,
        easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
    )

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val u = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

internal data class DepthDissolveCoverFrame(
    val outgoingScale: Float,
    val outgoingAlpha: Float,
    val outgoingBlurDp: Float,
    val outgoingDissolve: Float,
    val incomingScale: Float,
    val incomingAlpha: Float,
    val incomingBlurDp: Float,
)

internal fun evaluateDepthDissolveCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection = MiniPlayerCoverSpinDirection.Left,
    compact: Boolean = false,
): DepthDissolveCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    val s = t * t * (3f - 2f * t)

    val maxOutExpand = if (compact) 0.045f else 0.06f
    val outgoingScale = 1f + maxOutExpand * s
    val maxOutBlur = if (compact) 2.2f else 5.0f
    val outgoingBlurDp = maxOutBlur * s.pow(1.05f)
    val outgoingAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0.06f, 1.0f, t)).pow(1.12f)
    val outgoingDissolve = s

    val maxInSettle = if (compact) 0.02f else 0.035f
    val incomingScale = 1f + maxInSettle * (1f - s)
    val maxInBlur = if (compact) 1.8f else 4.0f
    val incomingBlurDp = maxInBlur * (1f - s).pow(1.15f)
    val incomingAlpha = if (t <= 0.001f) 0f else smoothstep(0f, 0.08f, t)

    return DepthDissolveCoverFrame(
        outgoingScale = outgoingScale,
        outgoingAlpha = outgoingAlpha,
        outgoingBlurDp = outgoingBlurDp,
        outgoingDissolve = outgoingDissolve,
        incomingScale = incomingScale,
        incomingAlpha = incomingAlpha,
        incomingBlurDp = incomingBlurDp,
    )
}

/**
 * Smoothly attenuates beat-driven cover shake to zero while a [CoverTransitionStyle.DepthDissolve]
 * transition is actively playing so the blurred/zooming depth layers never tremble on the beat,
 * while seamlessly preserving beat shake at rest (`progress <= 0f` or `progress >= 1f`).
 */
internal fun depthDissolveBeatScaleWeight(progress: Float): Float {
    val t = progress.coerceIn(0f, 1f)
    if (t <= 0.001f || t >= 0.999f) return 1f
    val suppress = smoothstep(0f, 0.02f, t) * (1f - smoothstep(0.96f, 1f, t))
    return (1f - suppress).coerceIn(0f, 1f)
}

internal fun dampBeatCoverScale(
    beatScale: Float,
    style: CoverTransitionStyle,
    progress: Float,
): Float {
    if (style != CoverTransitionStyle.DepthDissolve) return beatScale
    return 1f + (beatScale - 1f) * depthDissolveBeatScaleWeight(progress)
}

internal data class CinemaWipeCoverFrame(
    val frameRotationYDeg: Float,
    val frameScale: Float,
    val outgoingTxFraction: Float,
    val outgoingScale: Float,
    val outgoingScrimAlpha: Float,
    val wipeFraction: Float,
    val incomingTxFraction: Float,
    val incomingScale: Float,
    val edgeGlowAlpha: Float,
)

internal fun evaluateCinemaWipeCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): CinemaWipeCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    val midArc = sin(t * PI).toFloat()
    return CinemaWipeCoverFrame(
        frameRotationYDeg = sign * 9f * midArc,
        frameScale = 1f - 0.035f * midArc,
        outgoingTxFraction = sign * 0.26f * t,
        outgoingScale = 1f - 0.08f * t,
        outgoingScrimAlpha = 0.55f * t,
        wipeFraction = t,
        incomingTxFraction = -sign * 0.22f * (1f - t),
        incomingScale = 1.14f - 0.14f * t,
        edgeGlowAlpha = 0.45f * midArc,
    )
}

internal data class CoverFlowCardState(
    val txFraction: Float,
    val rotationYDeg: Float,
    val scale: Float,
    val alpha: Float,
    val scrimAlpha: Float,
    val zIndex: Float,
)

internal data class CoverFlowFrame(
    val outgoing: CoverFlowCardState,
    val incoming: CoverFlowCardState,
    val wing: CoverFlowCardState,
    val wingUsesNextNeighbor: Boolean,
)

internal fun evaluateCoverFlowCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
    compact: Boolean = false,
): CoverFlowFrame {
    val t = progress.coerceIn(0f, 1f)
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    val spread = if (compact) 0.44f else 0.64f

    val outPos = sign * t
    val outAbs = abs(outPos)
    val outgoing = CoverFlowCardState(
        txFraction = outPos * spread,
        rotationYDeg = -outPos * 50f,
        scale = 1f - 0.24f * outAbs,
        alpha = if (t >= 0.995f) 0f else (1f - 0.85f * outAbs).coerceIn(0f, 1f),
        scrimAlpha = 0.46f * outAbs,
        zIndex = 2f - outAbs,
    )

    val inPos = -sign * (1f - t)
    val inAbs = abs(inPos)
    val incoming = CoverFlowCardState(
        txFraction = inPos * spread,
        rotationYDeg = -inPos * 50f,
        scale = 1f - 0.24f * inAbs,
        alpha = if (t <= 0.005f) 0f else (1f - 0.85f * inAbs).coerceIn(0f, 1f),
        scrimAlpha = 0.46f * inAbs,
        zIndex = 2f - inAbs,
    )

    val wingAlpha = if (compact) 0f else 0.32f * sin(t * PI).toFloat()
    val wing = CoverFlowCardState(
        txFraction = -sign * (spread * 1.15f),
        rotationYDeg = sign * 58f,
        scale = 0.68f,
        alpha = wingAlpha,
        scrimAlpha = 0.52f,
        zIndex = 0.5f,
    )

    return CoverFlowFrame(
        outgoing = outgoing,
        incoming = incoming,
        wing = wing,
        wingUsesNextNeighbor = direction == MiniPlayerCoverSpinDirection.Left,
    )
}

internal fun resolveCoverFlowQueueIndex(
    queueSize: Int,
    currentIndex: Int,
    delta: Int,
    repeatAll: Boolean,
    isWaveQueue: Boolean,
): Int? {
    if (queueSize <= 0 || currentIndex !in 0 until queueSize) return null
    if (delta == 0) return currentIndex
    if (queueSize == 1) return null
    val candidate = currentIndex + delta
    return when {
        candidate in 0 until queueSize -> candidate
        repeatAll && (delta < 0 || !isWaveQueue) -> candidate.mod(queueSize)
        else -> null
    }
}

internal fun evaluateCoverFlowSlot(
    offsetFromCenter: Float,
    compact: Boolean = false,
): CoverFlowCardState {
    val absOff = abs(offsetFromCenter)
    val sign = when {
        offsetFromCenter < -0.0001f -> -1f
        offsetFromCenter > 0.0001f -> 1f
        else -> 0f
    }
    if (compact) {
        return CoverFlowCardState(
            txFraction = sign * minOf(absOff, 1.4f) * 0.48f,
            rotationYDeg = -sign * minOf(absOff, 1f) * 48f,
            scale = (1f - 0.24f * minOf(absOff, 1.4f)).coerceAtLeast(0.62f),
            alpha = (1f - smoothstep(0.12f, 1.0f, absOff)).coerceIn(0f, 1f),
            scrimAlpha = (0.44f * minOf(absOff, 1f)).coerceIn(0f, 0.55f),
            zIndex = 10f - absOff,
        )
    }
    val txFraction: Float
    val rotationYDeg: Float
    val scale: Float
    val scrimAlpha: Float
    if (absOff <= 1f) {
        val u = absOff
        txFraction = sign * (0.68f * u)
        rotationYDeg = -sign * (52f * u)
        scale = 1f - 0.24f * u
        scrimAlpha = 0.28f * u
    } else {
        val extra = absOff - 1f
        txFraction = sign * (0.68f + 0.34f * extra)
        rotationYDeg = -sign * (52f + 10f * extra.coerceAtMost(1f))
        scale = (0.76f - 0.09f * extra).coerceAtLeast(0.54f)
        scrimAlpha = (0.28f + 0.18f * extra).coerceAtMost(0.66f)
    }
    val alpha = when {
        absOff <= 1.0f -> 1f - 0.10f * absOff
        absOff <= 2.0f -> 0.90f - 0.36f * (absOff - 1f)
        else -> (0.54f * (1f - smoothstep(2.0f, 2.75f, absOff))).coerceIn(0f, 1f)
    }
    return CoverFlowCardState(
        txFraction = txFraction,
        rotationYDeg = rotationYDeg,
        scale = scale,
        alpha = alpha,
        scrimAlpha = scrimAlpha,
        zIndex = 10f - absOff,
    )
}

internal fun computeCoverFlowCommitDelta(
    currentOffset: Float,
    velocityTracksPerSec: Float,
    minDelta: Int,
    maxDelta: Int,
    maxFlickTracks: Int = 8,
): Int {
    val clampedMin = minDelta.coerceAtMost(0)
    val clampedMax = maxDelta.coerceAtLeast(0)
    val projected = currentOffset + velocityTracksPerSec * 0.16f
    val rawTarget = round(projected).toInt()
    val delta = if (rawTarget == 0) {
        when {
            currentOffset >= 0.28f || (velocityTracksPerSec >= 1.5f && currentOffset >= 0.06f) -> 1
            currentOffset <= -0.28f || (velocityTracksPerSec <= -1.5f && currentOffset <= -0.06f) -> -1
            else -> 0
        }
    } else {
        rawTarget
    }
    val cap = maxFlickTracks.coerceAtLeast(0)
    return delta.coerceIn(maxOf(clampedMin, -cap), minOf(clampedMax, cap))
}

internal class StageCoverPainterCache(
    private val maxEntries: Int = 3,
) {
    private val entries = LinkedHashMap<String, Painter>()

    fun get(key: String): Painter? {
        val painter = entries.remove(key) ?: return null
        entries[key] = painter
        return painter
    }

    fun put(key: String, painter: Painter) {
        if (maxEntries <= 0) return
        entries.remove(key)
        while (entries.size >= maxEntries) {
            val oldestKey = entries.entries.firstOrNull()?.key ?: break
            entries.remove(oldestKey)
        }
        entries[key] = painter
    }

    fun clear() {
        entries.clear()
    }

    val size: Int
        get() = entries.size
}

@Composable
private fun StageCoverImage(
    url: String?,
    size: Dp,
    requestPx: Int,
    painterCache: StageCoverPainterCache,
    cornerRadius: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current.density
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val effectivePx = resolveEffectiveCoverPx(size, density, requestPx)
    val decodePx = run {
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        val oversample = if (safeDensity >= 2f) 1.0f else 1.5f
        maxOf((size.value * safeDensity * oversample).roundToInt(), requestPx).coerceIn(64, 1000)
    }
    val resolvedUrl = resolveCoverUrl(url, effectivePx)
    val cacheKey = resolvedUrl?.let { "$it@$decodePx" }
    val platformContext = LocalPlatformContext.current
    val imageRequest = remember(platformContext, resolvedUrl, decodePx) {
        resolvedUrl?.let { targetUrl ->
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .size(decodePx, decodePx)
                .precision(Precision.INEXACT)
                .build()
        }
    }

    val asyncPainter = rememberAsyncImagePainter(
        model = imageRequest,
        filterQuality = FilterQuality.High,
    )
    val painterState by asyncPainter.state.collectAsState()
    val currentSuccess = (painterState as? AsyncImagePainter.State.Success)
        ?.takeIf { it.result.request.data == resolvedUrl }

    if (currentSuccess != null && cacheKey != null) {
        remember(currentSuccess, cacheKey) {
            painterCache.put(cacheKey, currentSuccess.painter)
        }
    }

    val cachedPainter = cacheKey?.let { painterCache.get(it) }
    val displayPainter: Painter? = when {
        imageRequest == null -> null
        currentSuccess != null -> asyncPainter
        cachedPainter != null -> cachedPainter
        else -> null
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colors.controlsColorSecondaryDefaultEnabled),
        contentAlignment = Alignment.Center,
    ) {
        if (displayPainter != null) {
            Image(
                painter = displayPainter,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            YaIcon(
                icon = YaIconId.Note,
                size = (size * 0.42f).coerceIn(14.dp, 40.dp),
                tint = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.45f),
            )
        }
    }
}

@Composable
internal fun AnimatedCoverStage(
    style: CoverTransitionStyle,
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    isInteractive: Boolean,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    prevNeighborCoverUrl: String? = null,
    nextNeighborCoverUrl: String? = null,
    size: Dp,
    cornerRadius: Dp,
    requestPx: Int,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    baseScaleProvider: () -> Float = { 1f },
    shadowElevation: Dp = 0.dp,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val density = LocalDensity.current.density
    val shadowPx = with(LocalDensity.current) { shadowElevation.toPx() }
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val painterCache = remember { StageCoverPainterCache(maxEntries = 3) }
    DisposableEffect(painterCache) {
        onDispose { painterCache.clear() }
    }
    val isIdleSameCover by rememberUpdatedState(outgoingCoverUrl == incomingCoverUrl && !isInteractive)
    val effectiveProgressProvider = remember(progressProvider) {
        { if (isIdleSameCover) 1f else progressProvider() }
    }

    when (style) {
        CoverTransitionStyle.DepthDissolve -> {
            DepthDissolveCoverStage(
                progressProvider = effectiveProgressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                compact = compact,
                painterCache = painterCache,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.Spin -> {
            SpinCoverStage(
                progressProvider = effectiveProgressProvider,
                directionProvider = directionProvider,
                isInteractive = isInteractive,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                painterCache = painterCache,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.CinemaWipe -> {
            CinemaWipeCoverStage(
                progressProvider = effectiveProgressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                painterCache = painterCache,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.CoverFlow -> {
            CoverFlowCoverStage(
                progressProvider = effectiveProgressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                prevNeighborCoverUrl = prevNeighborCoverUrl,
                nextNeighborCoverUrl = nextNeighborCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                compact = compact,
                painterCache = painterCache,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }
    }
}

@Composable
internal fun DepthDissolveBitmapStage(
    progressProvider: () -> Float,
    outgoingBitmap: ImageBitmap?,
    incomingBitmap: ImageBitmap?,
    fallbackIncomingUrl: String?,
    modifier: Modifier = Modifier,
) {
    if (outgoingBitmap == null) {
        if (incomingBitmap != null) {
            Image(
                bitmap = incomingBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = modifier,
            )
        } else {
            Box(modifier = modifier) {
                CoverImage(
                    url = fallbackIncomingUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 0.dp,
                    requestPx = 1000,
                )
            }
        }
        return
    }

    val lightMode = LocalLightMode.current
    val density = LocalDensity.current.density
    val fxEnabled = !lightMode

    Box(modifier = modifier) {
        val incomingModifier = Modifier
            .fillMaxSize()
            .zIndex(0f)
            .depthDissolveIncomingLayer(
                blurRadiusPxProvider = {
                    evaluateDepthDissolveCoverTransition(
                        progress = progressProvider(),
                        compact = false,
                    ).incomingBlurDp * density
                },
                alphaProvider = {
                    evaluateDepthDissolveCoverTransition(
                        progress = progressProvider(),
                        compact = false,
                    ).incomingAlpha
                },
                scaleProvider = {
                    evaluateDepthDissolveCoverTransition(
                        progress = progressProvider(),
                        compact = false,
                    ).incomingScale
                },
                enabled = fxEnabled,
            )

        if (incomingBitmap != null) {
            Image(
                bitmap = incomingBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = incomingModifier,
            )
        } else {
            CoverImage(
                url = fallbackIncomingUrl,
                modifier = incomingModifier,
                cornerRadius = 0.dp,
                requestPx = 1000,
            )
        }

        Image(
            bitmap = outgoingBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
                .depthDissolveOutgoingLayer(
                    blurRadiusPxProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                        ).outgoingBlurDp * density
                    },
                    dissolveProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                        ).outgoingDissolve
                    },
                    overallAlphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                        ).outgoingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                        ).outgoingScale
                    },
                    enabled = fxEnabled,
                ),
        )
    }
}

@Composable
private fun DepthDissolveCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    compact: Boolean,
    painterCache: StageCoverPainterCache,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    val lightMode = LocalLightMode.current
    val fxEnabled = !lightMode

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = baseScaleProvider()
                scaleX = s
                scaleY = s
                this.shape = shape
                clip = true
                if (shadowPx > 0f) {
                    this.shadowElevation = shadowPx
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
                .depthDissolveIncomingLayer(
                    blurRadiusPxProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).incomingBlurDp * density
                    },
                    alphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).incomingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).incomingScale
                    },
                    enabled = fxEnabled,
                ),
        ) {
            StageCoverImage(
                url = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                painterCache = painterCache,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
                .depthDissolveOutgoingLayer(
                    blurRadiusPxProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).outgoingBlurDp * density
                    },
                    dissolveProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).outgoingDissolve
                    },
                    overallAlphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).outgoingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        ).outgoingScale
                    },
                    enabled = fxEnabled,
                ),
        ) {
            StageCoverImage(
                url = outgoingCoverUrl,
                size = size,
                requestPx = requestPx,
                painterCache = painterCache,
            )
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().zIndex(2f)) {
                overlayContent()
            }
        }
    }
}

@Composable
private fun SpinCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    isInteractive: Boolean,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    painterCache: StageCoverPainterCache,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val frame = if (isInteractive) {
                    evaluateInteractiveCoverSpin(progressProvider(), directionProvider())
                } else {
                    evaluateMiniPlayerCoverSpin(progressProvider(), directionProvider())
                }
                val s = baseScaleProvider() * frame.scale
                rotationY = frame.rotationYDeg
                scaleX = s
                scaleY = s
                cameraDistance = 12f * density
                if (shadowPx > 0f) {
                    this.shadowElevation = shadowPx
                    this.shape = shape
                    clip = true
                }
            }
            .clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        StageCoverImage(
            url = outgoingCoverUrl,
            size = size,
            requestPx = requestPx,
            painterCache = painterCache,
            cornerRadius = 0.dp,
            modifier = Modifier.graphicsLayer {
                val frame = if (isInteractive) {
                    evaluateInteractiveCoverSpin(progressProvider(), directionProvider())
                } else {
                    evaluateMiniPlayerCoverSpin(progressProvider(), directionProvider())
                }
                alpha = if (frame.showIncoming) 0f else 1f
            },
        )
        StageCoverImage(
            url = incomingCoverUrl,
            size = size,
            requestPx = requestPx,
            painterCache = painterCache,
            cornerRadius = 0.dp,
            modifier = Modifier.graphicsLayer {
                val frame = if (isInteractive) {
                    evaluateInteractiveCoverSpin(progressProvider(), directionProvider())
                } else {
                    evaluateMiniPlayerCoverSpin(progressProvider(), directionProvider())
                }
                alpha = if (frame.showIncoming) 1f else 0f
            },
        )
        overlayContent?.invoke(this)
    }
}

@Composable
private fun CinemaWipeCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    painterCache: StageCoverPainterCache,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val frame = evaluateCinemaWipeCoverTransition(progressProvider(), directionProvider())
                val s = baseScaleProvider() * frame.frameScale
                rotationY = frame.frameRotationYDeg
                scaleX = s
                scaleY = s
                cameraDistance = 9f * density
                if (shadowPx > 0f) {
                    this.shadowElevation = shadowPx
                    this.shape = shape
                    clip = true
                }
            }
            .clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val frame = evaluateCinemaWipeCoverTransition(progressProvider(), directionProvider())
                    translationX = this.size.width * frame.outgoingTxFraction
                    scaleX = frame.outgoingScale
                    scaleY = frame.outgoingScale
                }
                .drawWithContent {
                    val frame = evaluateCinemaWipeCoverTransition(progressProvider(), directionProvider())
                    if (frame.wipeFraction < 0.999f) {
                        drawContent()
                        if (frame.outgoingScrimAlpha > 0.002f) {
                            drawRect(Color.Black.copy(alpha = frame.outgoingScrimAlpha))
                        }
                    }
                },
        ) {
            StageCoverImage(
                url = outgoingCoverUrl,
                size = size,
                requestPx = requestPx,
                painterCache = painterCache,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = this.size.width
                    val h = this.size.height
                    val halfBand = (w * 0.07f).coerceIn(6f, 36f)
                    val glowWidth = halfBand * 0.55f
                    val shadowBrushLeft = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)),
                        startX = 0f,
                        endX = halfBand,
                    )
                    val shadowBrushRight = Brush.horizontalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent),
                        startX = 0f,
                        endX = halfBand,
                    )
                    val glowBrushLeft = Brush.horizontalGradient(
                        colors = listOf(Color.White, Color.Transparent),
                        startX = 0f,
                        endX = glowWidth,
                    )
                    val glowBrushRight = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.White),
                        startX = 0f,
                        endX = glowWidth,
                    )
                    onDrawWithContent {
                        val dir = directionProvider()
                        val frame = evaluateCinemaWipeCoverTransition(progressProvider(), dir)
                        if (frame.wipeFraction >= 0.999f) {
                            drawContent()
                            return@onDrawWithContent
                        }
                        val left = if (dir == MiniPlayerCoverSpinDirection.Left) w * (1f - frame.wipeFraction) else 0f
                        val right = if (dir == MiniPlayerCoverSpinDirection.Left) w else w * frame.wipeFraction
                        if (right - left > 0.5f) {
                            clipRect(left = left, top = 0f, right = right, bottom = h) {
                                this@onDrawWithContent.drawContent()
                            }
                        }
                        if (frame.edgeGlowAlpha > 0.002f && w > 1f) {
                            val isLeft = dir == MiniPlayerCoverSpinDirection.Left
                            val seamX = if (isLeft) left else right
                            val shadowStart = if (isLeft) seamX - halfBand else seamX
                            translate(left = shadowStart) {
                                drawRect(
                                    brush = if (isLeft) shadowBrushLeft else shadowBrushRight,
                                    topLeft = Offset.Zero,
                                    size = Size(halfBand, h),
                                    alpha = frame.edgeGlowAlpha,
                                )
                            }
                            val glowStart = if (isLeft) seamX else seamX - glowWidth
                            translate(left = glowStart) {
                                drawRect(
                                    brush = if (isLeft) glowBrushLeft else glowBrushRight,
                                    topLeft = Offset.Zero,
                                    size = Size(glowWidth, h),
                                    alpha = frame.edgeGlowAlpha,
                                )
                            }
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val frame = evaluateCinemaWipeCoverTransition(progressProvider(), directionProvider())
                        translationX = this.size.width * frame.incomingTxFraction
                        scaleX = frame.incomingScale
                        scaleY = frame.incomingScale
                    },
            ) {
                StageCoverImage(
                    url = incomingCoverUrl,
                    size = size,
                    requestPx = requestPx,
                    painterCache = painterCache,
                )
            }
        }

        overlayContent?.invoke(this)
    }
}

@Composable
private fun CoverFlowCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    prevNeighborCoverUrl: String?,
    nextNeighborCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    compact: Boolean,
    painterCache: StageCoverPainterCache,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    val incomingOnTop by remember(progressProvider) {
        derivedStateOf { progressProvider().coerceIn(0f, 1f) >= 0.5f }
    }
    val wingUsesNext by remember(directionProvider) {
        derivedStateOf { directionProvider() == MiniPlayerCoverSpinDirection.Left }
    }
    val wingUrl = if (wingUsesNext) nextNeighborCoverUrl else prevNeighborCoverUrl

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = baseScaleProvider()
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        if (!compact && wingUrl != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(0.5f)
                    .graphicsLayer {
                        val card = evaluateCoverFlowCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = false,
                        ).wing
                        translationX = this.size.width * card.txFraction
                        rotationY = card.rotationYDeg
                        scaleX = card.scale
                        scaleY = card.scale
                        alpha = card.alpha
                        cameraDistance = 10f * density
                        if (shadowPx > 0f && card.alpha > 0f) {
                            this.shadowElevation = shadowPx * 0.7f
                            this.shape = shape
                            clip = true
                        }
                    }
                    .clip(shape)
                    .drawWithContent {
                        drawContent()
                        val card = evaluateCoverFlowCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = false,
                        ).wing
                        if (card.scrimAlpha > 0.002f) {
                            drawRect(Color.Black.copy(alpha = card.scrimAlpha))
                        }
                    },
            ) {
                StageCoverImage(
                    url = wingUrl,
                    size = size,
                    requestPx = requestPx,
                    painterCache = painterCache,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (incomingOnTop) 1f else 2f)
                .graphicsLayer {
                    val card = evaluateCoverFlowCoverTransition(
                        progress = progressProvider(),
                        direction = directionProvider(),
                        compact = compact,
                    ).outgoing
                    translationX = this.size.width * card.txFraction
                    rotationY = card.rotationYDeg
                    scaleX = card.scale
                    scaleY = card.scale
                    alpha = card.alpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && card.alpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val card = evaluateCoverFlowCoverTransition(
                        progress = progressProvider(),
                        direction = directionProvider(),
                        compact = compact,
                    ).outgoing
                    if (card.scrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = card.scrimAlpha))
                    }
                },
        ) {
            StageCoverImage(
                url = outgoingCoverUrl,
                size = size,
                requestPx = requestPx,
                painterCache = painterCache,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (incomingOnTop) 2f else 1f)
                .graphicsLayer {
                    val card = evaluateCoverFlowCoverTransition(
                        progress = progressProvider(),
                        direction = directionProvider(),
                        compact = compact,
                    ).incoming
                    translationX = this.size.width * card.txFraction
                    rotationY = card.rotationYDeg
                    scaleX = card.scale
                    scaleY = card.scale
                    alpha = card.alpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && card.alpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val card = evaluateCoverFlowCoverTransition(
                        progress = progressProvider(),
                        direction = directionProvider(),
                        compact = compact,
                    ).incoming
                    if (card.scrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = card.scrimAlpha))
                    }
                },
        ) {
            StageCoverImage(
                url = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                painterCache = painterCache,
            )
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().zIndex(3f).clip(shape)) {
                overlayContent()
            }
        }
    }
}

private fun computeCoverFlowDeltaBounds(
    anchorIndex: Int,
    queueSize: Int,
    repeatAll: Boolean,
    isWaveQueue: Boolean,
    trailerMode: Boolean,
): Pair<Int, Int> {
    if (trailerMode || queueSize <= 1 || anchorIndex !in 0 until queueSize) return 0 to 0
    val maxForward = (queueSize - 1 - anchorIndex).coerceAtLeast(0)
    return when {
        repeatAll && !isWaveQueue -> -12 to 12
        repeatAll && isWaveQueue -> -12 to maxForward
        else -> -anchorIndex to maxForward
    }
}

@Composable
internal fun MultiTrackCoverFlowStage(
    queue: List<Track>,
    currentIndex: Int,
    repeatAll: Boolean,
    isWaveQueue: Boolean,
    trailerMode: Boolean,
    coverSize: Dp,
    cornerRadius: Dp,
    requestPx: Int,
    baseScaleProvider: () -> Float = { 1f },
    shadowElevation: Dp = 20.dp,
    compact: Boolean = false,
    interactive: Boolean = true,
    onSelectQueueIndex: (Int) -> Unit,
    onFocusedTrackChanged: (Track?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val density = LocalDensity.current
    val platformContext = LocalPlatformContext.current
    val coroutineScope = rememberCoroutineScope()

    val scrollOffsetAnim = remember { Animatable(0f) }
    var dragOffsetState by remember { mutableFloatStateOf(0f) }
    var useDragOffset by remember { mutableStateOf(false) }
    var anchorIndex by remember { mutableIntStateOf(currentIndex) }
    var anchorWorldPos by remember { mutableIntStateOf(currentIndex) }
    var isDragging by remember { mutableStateOf(false) }
    var isSettlingCommit by remember { mutableStateOf(false) }
    var pendingCommitTargetIndex by remember { mutableStateOf<Int?>(null) }
    var activeSettleTargetDelta by remember { mutableStateOf<Int?>(null) }
    var activeSettleTargetIndex by remember { mutableStateOf<Int?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var wheelCommitJob by remember { mutableStateOf<Job?>(null) }
    var wheelTargetDelta by remember { mutableIntStateOf(0) }
    var isWheelScrolling by remember { mutableStateOf(false) }

    val latestQueue by rememberUpdatedState(queue)
    val latestCurrentIndex by rememberUpdatedState(currentIndex)
    val latestRepeatAll by rememberUpdatedState(repeatAll)
    val latestIsWaveQueue by rememberUpdatedState(isWaveQueue)
    val latestTrailerMode by rememberUpdatedState(trailerMode)
    val latestInteractive by rememberUpdatedState(interactive)
    val latestOnSelectQueueIndex by rememberUpdatedState(onSelectQueueIndex)
    val latestOnFocusedTrackChanged by rememberUpdatedState(onFocusedTrackChanged)
    val latestLightMode by rememberUpdatedState(lightMode)

    fun currentVisualOffset(): Float = if (useDragOffset) dragOffsetState else scrollOffsetAnim.value

    fun interruptSettleAndRebase(): Float {
        val job = settleJob
        settleJob = null
        job?.cancel()
        val td = activeSettleTargetDelta
        val ti = activeSettleTargetIndex
        activeSettleTargetDelta = null
        activeSettleTargetIndex = null
        pendingCommitTargetIndex = null
        isSettlingCommit = false
        isWheelScrolling = false
        wheelTargetDelta = 0
        val currentOffset = currentVisualOffset()
        return if (td != null && ti != null) {
            val rebased = currentOffset - td.toFloat()
            anchorIndex = ti
            anchorWorldPos += td
            dragOffsetState = rebased
            useDragOffset = true
            rebased
        } else {
            currentOffset
        }
    }

    fun commitToDelta(targetDelta: Int, startOffset: Float? = null) {
        wheelCommitJob?.cancel()
        wheelCommitJob = null
        settleJob?.cancel()
        settleJob = null
        activeSettleTargetDelta = null
        activeSettleTargetIndex = null
        isWheelScrolling = false
        wheelTargetDelta = 0

        val q = latestQueue
        val targetIdx = resolveCoverFlowQueueIndex(
            queueSize = q.size,
            currentIndex = anchorIndex,
            delta = targetDelta,
            repeatAll = latestRepeatAll,
            isWaveQueue = latestIsWaveQueue,
        )

        if (targetDelta == 0 || targetIdx == null || targetIdx == latestCurrentIndex) {
            pendingCommitTargetIndex = null
            isSettlingCommit = false
            settleJob = coroutineScope.launch {
                try {
                    if (startOffset != null) {
                        scrollOffsetAnim.snapTo(startOffset)
                        useDragOffset = false
                    } else if (useDragOffset) {
                        scrollOffsetAnim.snapTo(dragOffsetState)
                        useDragOffset = false
                    }
                    if (latestLightMode) {
                        scrollOffsetAnim.snapTo(0f)
                    } else {
                        scrollOffsetAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 220f),
                        )
                    }
                } finally {
                    latestOnFocusedTrackChanged(null)
                }
            }
            return
        }

        pendingCommitTargetIndex = targetIdx
        isSettlingCommit = true
        activeSettleTargetDelta = targetDelta
        activeSettleTargetIndex = targetIdx
        latestOnSelectQueueIndex(targetIdx)

        settleJob = coroutineScope.launch {
            var completed = false
            try {
                if (startOffset != null) {
                    scrollOffsetAnim.snapTo(startOffset)
                    useDragOffset = false
                } else if (useDragOffset) {
                    scrollOffsetAnim.snapTo(dragOffsetState)
                    useDragOffset = false
                }
                if (latestLightMode) {
                    scrollOffsetAnim.snapTo(targetDelta.toFloat())
                } else {
                    scrollOffsetAnim.animateTo(
                        targetValue = targetDelta.toFloat(),
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 220f),
                    )
                }
                completed = true
            } finally {
                if (completed) {
                    anchorIndex = targetIdx
                    anchorWorldPos += targetDelta
                    scrollOffsetAnim.snapTo(0f)
                    useDragOffset = false
                    pendingCommitTargetIndex = null
                    activeSettleTargetDelta = null
                    activeSettleTargetIndex = null
                    isSettlingCommit = false
                    isWheelScrolling = false
                    wheelTargetDelta = 0
                    latestOnFocusedTrackChanged(null)
                }
            }
        }
    }

    LaunchedEffect(currentIndex, queue.size) {
        if (currentIndex == pendingCommitTargetIndex) {
            if (!isSettlingCommit) {
                anchorIndex = currentIndex
                useDragOffset = false
                scrollOffsetAnim.snapTo(0f)
                pendingCommitTargetIndex = null
                latestOnFocusedTrackChanged(null)
            }
            return@LaunchedEffect
        }
        if (!isDragging && currentIndex != anchorIndex && !lightMode && queue.isNotEmpty() && currentIndex in queue.indices) {
            wheelCommitJob?.cancel()
            wheelCommitJob = null
            settleJob?.cancel()
            settleJob = null
            activeSettleTargetDelta = null
            activeSettleTargetIndex = null
            pendingCommitTargetIndex = null
            isSettlingCommit = false
            isWheelScrolling = false
            wheelTargetDelta = 0

            var rawDelta = currentIndex - anchorIndex
            if (repeatAll && !isWaveQueue && queue.size > 2) {
                val wrapForward = rawDelta + queue.size
                val wrapBackward = rawDelta - queue.size
                if (abs(wrapForward) < abs(rawDelta)) rawDelta = wrapForward
                if (abs(wrapBackward) < abs(rawDelta)) rawDelta = wrapBackward
            }
            val visualDelta = rawDelta.coerceIn(-4, 4)
            anchorIndex = currentIndex
            anchorWorldPos += visualDelta
            useDragOffset = false
            if (visualDelta != 0) {
                scrollOffsetAnim.snapTo(-visualDelta.toFloat())
                scrollOffsetAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 210f),
                )
            } else {
                scrollOffsetAnim.snapTo(0f)
            }
        } else if (!isDragging && (!(isWheelScrolling || isSettlingCommit) || anchorIndex !in queue.indices)) {
            wheelCommitJob?.cancel()
            wheelCommitJob = null
            settleJob?.cancel()
            settleJob = null
            activeSettleTargetDelta = null
            activeSettleTargetIndex = null
            pendingCommitTargetIndex = null
            isSettlingCommit = false
            isWheelScrolling = false
            wheelTargetDelta = 0
            useDragOffset = false
            anchorIndex = currentIndex
            anchorWorldPos = currentIndex
            scrollOffsetAnim.snapTo(0f)
        }
    }

    LaunchedEffect(anchorIndex, queue.size, coverSize, requestPx, repeatAll, isWaveQueue) {
        if (queue.isEmpty()) return@LaunchedEffect
        val densityVal = density.density
        val safeDensity = if (densityVal.isFinite() && densityVal > 0f) densityVal else 1f
        val oversample = if (safeDensity >= 2f) 1.0f else 1.5f
        val effectivePx = resolveEffectiveCoverPx(coverSize, densityVal, requestPx)
        val decodePx = maxOf((coverSize.value * safeDensity * oversample).roundToInt(), requestPx).coerceIn(64, 1000)
        val imageLoader = SingletonImageLoader.get(platformContext)
        for (delta in -3..3) {
            val idx = resolveCoverFlowQueueIndex(
                queueSize = queue.size,
                currentIndex = anchorIndex,
                delta = delta,
                repeatAll = repeatAll,
                isWaveQueue = isWaveQueue,
            ) ?: continue
            val url = resolveCoverUrl(queue.getOrNull(idx)?.cover, effectivePx) ?: continue
            val request = ImageRequest.Builder(platformContext)
                .data(url)
                .size(decodePx, decodePx)
                .precision(Precision.INEXACT)
                .build()
            imageLoader.enqueue(request)
        }
    }

    val focusedPreviewTrack by remember(queue, repeatAll, isWaveQueue) {
        derivedStateOf {
            val offset = currentVisualOffset()
            val active = isDragging || isWheelScrolling || isSettlingCommit || abs(offset) > 0.05f
            if (!active) {
                null
            } else {
                val focusedDelta = round(offset).toInt()
                val focusedIdx = resolveCoverFlowQueueIndex(
                    queueSize = queue.size,
                    currentIndex = anchorIndex,
                    delta = focusedDelta,
                    repeatAll = repeatAll,
                    isWaveQueue = isWaveQueue,
                )
                focusedIdx?.let { queue.getOrNull(it) }
            }
        }
    }

    LaunchedEffect(focusedPreviewTrack?.id) {
        latestOnFocusedTrackChanged(focusedPreviewTrack)
    }

    DisposableEffect(Unit) {
        onDispose {
            latestOnFocusedTrackChanged(null)
        }
    }

    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val shadowPx = with(density) { shadowElevation.toPx() }
    val coverSizePx = with(density) { coverSize.toPx() }
    val stepPx = with(density) { (coverSize * 0.58f).coerceAtLeast(120.dp).toPx() }
    val latestStepPx by rememberUpdatedState(stepPx)
    val centerSlot by remember { derivedStateOf { round(currentVisualOffset()).toInt() } }

    val stageSizeModifier = if (compact) {
        Modifier.size(coverSize)
    } else {
        Modifier.fillMaxWidth().height(coverSize)
    }

    Box(
        modifier = modifier
            .then(stageSizeModifier)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestInteractive || latestTrailerMode || latestQueue.size <= 1) {
                        return@awaitEachGesture
                    }
                    val pointerId = down.id
                    val startPos = down.position
                    val touchSlop = viewConfiguration.touchSlop
                    val velocityTracker = VelocityTracker()
                    var dragStarted = false
                    var dragCommitted = false
                    var rawOffset = 0f

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) break

                            if (!dragStarted) {
                                val totalDx = change.position.x - startPos.x
                                val totalDy = change.position.y - startPos.y
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx) * 1.15f) {
                                    return@awaitEachGesture
                                }
                                if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                                    dragStarted = true
                                    wheelCommitJob?.cancel()
                                    wheelCommitJob = null
                                    val startOffset = interruptSettleAndRebase()
                                    dragOffsetState = startOffset
                                    useDragOffset = true
                                    rawOffset = startOffset
                                    isDragging = true
                                    velocityTracker.resetTracking()
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                }
                            }

                            if (dragStarted) {
                                val dx = change.positionChange().x
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                change.consume()
                                rawOffset += -dx / latestStepPx
                                val (minD, maxD) = computeCoverFlowDeltaBounds(
                                    anchorIndex = anchorIndex,
                                    queueSize = latestQueue.size,
                                    repeatAll = latestRepeatAll,
                                    isWaveQueue = latestIsWaveQueue,
                                    trailerMode = latestTrailerMode,
                                )
                                val visualOffset = when {
                                    rawOffset < minD -> minD + ((rawOffset - minD) * 0.22f).coerceAtLeast(-0.32f)
                                    rawOffset > maxD -> maxD + ((rawOffset - maxD) * 0.22f).coerceAtMost(0.32f)
                                    else -> rawOffset
                                }
                                dragOffsetState = visualOffset
                            }
                        }

                        if (dragStarted) {
                            val releaseOffset = dragOffsetState
                            isDragging = false
                            val velocityX = velocityTracker.calculateVelocity().x
                            val velocityTracksPerSec = -velocityX / latestStepPx
                            val (minD, maxD) = computeCoverFlowDeltaBounds(
                                anchorIndex = anchorIndex,
                                queueSize = latestQueue.size,
                                repeatAll = latestRepeatAll,
                                isWaveQueue = latestIsWaveQueue,
                                trailerMode = latestTrailerMode,
                            )
                            val commitDelta = computeCoverFlowCommitDelta(
                                currentOffset = releaseOffset,
                                velocityTracksPerSec = velocityTracksPerSec,
                                minDelta = minD,
                                maxDelta = maxD,
                            )
                            dragCommitted = true
                            commitToDelta(commitDelta, startOffset = releaseOffset)
                        }
                    } finally {
                        if (dragStarted && !dragCommitted) {
                            val cancelOffset = dragOffsetState
                            isDragging = false
                            commitToDelta(0, startOffset = cancelOffset)
                        } else if (isDragging) {
                            isDragging = false
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        if (!latestInteractive || latestTrailerMode || latestQueue.size <= 1) continue
                        if (isDragging) continue
                        val delta = event.changes.fold(Offset.Zero) { acc, c -> acc + c.scrollDelta }
                        val dominant = if (abs(delta.x) > abs(delta.y)) delta.x else delta.y
                        if (abs(dominant) < 0.01f) continue
                        event.changes.forEach { it.consume() }
                        val step = if (dominant > 0f) 1 else -1
                        coroutineScope.launch {
                            val baseDelta = if (isWheelScrolling && settleJob == null) {
                                wheelTargetDelta
                            } else {
                                round(interruptSettleAndRebase()).toInt()
                            }
                            val (minD, maxD) = computeCoverFlowDeltaBounds(
                                anchorIndex = anchorIndex,
                                queueSize = latestQueue.size,
                                repeatAll = latestRepeatAll,
                                isWaveQueue = latestIsWaveQueue,
                                trailerMode = latestTrailerMode,
                            )
                            val nextTarget = (baseDelta + step).coerceIn(minD, maxD)
                            wheelTargetDelta = nextTarget
                            isWheelScrolling = true
                            wheelCommitJob?.cancel()
                            wheelCommitJob = coroutineScope.launch {
                                if (useDragOffset) {
                                    scrollOffsetAnim.snapTo(dragOffsetState)
                                    useDragOffset = false
                                }
                                if (latestLightMode) {
                                    scrollOffsetAnim.snapTo(nextTarget.toFloat())
                                } else {
                                    scrollOffsetAnim.animateTo(
                                        targetValue = nextTarget.toFloat(),
                                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 260f),
                                    )
                                }
                                delay(220L)
                                commitToDelta(wheelTargetDelta)
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val visibleSlots = buildList(7) {
            for (slot in (centerSlot - 3)..(centerSlot + 3)) {
                val trackIdx = resolveCoverFlowQueueIndex(
                    queueSize = queue.size,
                    currentIndex = anchorIndex,
                    delta = slot,
                    repeatAll = repeatAll,
                    isWaveQueue = isWaveQueue,
                ) ?: continue
                val slotTrack = queue.getOrNull(trackIdx) ?: continue
                add((anchorWorldPos + slot) to slotTrack)
            }
        }
        for ((worldSlot, slotTrack) in visibleSlots) {
            key(worldSlot) {
                val cardZIndex by remember(worldSlot) {
                    derivedStateOf {
                        val offset = (worldSlot - anchorWorldPos).toFloat() - currentVisualOffset()
                        10f - round(abs(offset))
                    }
                }
                val interactionSource = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .zIndex(cardZIndex)
                        .size(coverSize)
                        .graphicsLayer {
                            val offset = (worldSlot - anchorWorldPos).toFloat() - currentVisualOffset()
                            val card = evaluateCoverFlowSlot(offset, compact = compact)
                            val centerWeight = (1f - abs(offset).coerceIn(0f, 1f))
                            val beatScale = 1f + (baseScaleProvider() - 1f) * centerWeight
                            val finalScale = card.scale * beatScale
                            translationX = coverSizePx * card.txFraction
                            rotationY = card.rotationYDeg
                            scaleX = finalScale
                            scaleY = finalScale
                            alpha = if (card.alpha <= 0.005f) 0f else card.alpha
                            cameraDistance = 11f * this.density
                            this.shape = shape
                            clip = true
                            this.shadowElevation = if (shadowPx > 0f) shadowPx * card.scale * card.alpha else 0f
                        }
                        .clickable(
                            enabled = !compact && interactive,
                            interactionSource = interactionSource,
                            indication = null,
                        ) {
                            val slotNow = worldSlot - anchorWorldPos
                            val off = slotNow.toFloat() - currentVisualOffset()
                            if (!isDragging && abs(off) >= 0.45f) {
                                commitToDelta(slotNow)
                            }
                        }
                        .drawWithContent {
                            drawContent()
                            val offset = (worldSlot - anchorWorldPos).toFloat() - currentVisualOffset()
                            val card = evaluateCoverFlowSlot(offset, compact = compact)
                            if (card.alpha > 0.005f && card.scrimAlpha > 0.002f) {
                                drawRect(Color.Black.copy(alpha = card.scrimAlpha))
                            }
                        },
                ) {
                    CoverImage(
                        url = slotTrack.cover,
                        size = coverSize,
                        cornerRadius = 0.dp,
                        requestPx = requestPx,
                    )
                }
            }
        }
    }
}

internal data class TrackTextTransitionFrame(
    val outgoingAlpha: Float,
    val outgoingTxDp: Float,
    val outgoingTyDp: Float,
    val outgoingScale: Float,
    val outgoingRotationXDeg: Float,
    val incomingAlpha: Float,
    val incomingTxDp: Float,
    val incomingTyDp: Float,
    val incomingScale: Float,
    val incomingRotationXDeg: Float,
)

/**
 * Evaluates a fast, crisp track title/artist crossfade with subtle vertical lift,
 * independent of [CoverTransitionStyle] and direction.
 */
internal fun evaluateTrackTextTransition(
    style: CoverTransitionStyle,
    progress: Float,
    direction: MiniPlayerCoverSpinDirection = MiniPlayerCoverSpinDirection.Left,
    compact: Boolean = false,
): TrackTextTransitionFrame {
    val t = progress.coerceIn(0f, 1f)
    val k = if (compact) 0.6f else 1f

    return TrackTextTransitionFrame(
        outgoingAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0f, 0.45f, t)),
        outgoingTxDp = 0f,
        outgoingTyDp = -4f * k * t,
        outgoingScale = 1f,
        outgoingRotationXDeg = 0f,
        incomingAlpha = if (t <= 0.002f) 0f else smoothstep(0.25f, 1f, t),
        incomingTxDp = 0f,
        incomingTyDp = 5f * k * (1f - t),
        incomingScale = 1f,
        incomingRotationXDeg = 0f,
    )
}

/**
 * Renders track title/artist metadata adapting to [style], driven by an external
 * [progressProvider] and [directionProvider] (synchronized 1:1 with cover spin/drag/mix).
 */
@Composable
internal fun AnimatedTrackTextStage(
    style: CoverTransitionStyle,
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingTrack: Track?,
    incomingTrack: Track?,
    compact: Boolean = false,
    contentAlignment: Alignment = Alignment.Center,
    modifier: Modifier = Modifier,
    content: @Composable (track: Track?, interactive: Boolean) -> Unit,
) {
    val lightMode = LocalLightMode.current
    val density = LocalDensity.current.density
    val hasDistinctTracks = !lightMode &&
        outgoingTrack != null &&
        incomingTrack != null &&
        outgoingTrack.id != incomingTrack.id

    Box(
        modifier = modifier,
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                if (!hasDistinctTracks) {
                    alpha = 1f
                    translationX = 0f
                    translationY = 0f
                    scaleX = 1f
                    scaleY = 1f
                    rotationX = 0f
                } else {
                    val frame = evaluateTrackTextTransition(
                        style = style,
                        progress = progressProvider(),
                        direction = directionProvider(),
                        compact = compact,
                    )
                    alpha = frame.incomingAlpha
                    translationX = frame.incomingTxDp * density
                    translationY = frame.incomingTyDp * density
                    scaleX = frame.incomingScale
                    scaleY = frame.incomingScale
                    rotationX = frame.incomingRotationXDeg
                    cameraDistance = 12f * density
                }
            },
            contentAlignment = contentAlignment,
        ) {
            content(incomingTrack, true)
        }

        if (hasDistinctTracks) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val frame = evaluateTrackTextTransition(
                            style = style,
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                        )
                        alpha = frame.outgoingAlpha
                        translationX = frame.outgoingTxDp * density
                        translationY = frame.outgoingTyDp * density
                        scaleX = frame.outgoingScale
                        scaleY = frame.outgoingScale
                        rotationX = frame.outgoingRotationXDeg
                        cameraDistance = 12f * density
                    },
                contentAlignment = contentAlignment,
            ) {
                content(outgoingTrack, false)
            }
        }
    }
}

/**
 * Self-animating track text transition that always swaps crisply (175ms),
 * independent of cover transition style/duration or DJ mix progress.
 */
@Composable
internal fun AutoAnimatedTrackText(
    track: Track?,
    style: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    skipAnimation: Boolean = false,
    compact: Boolean = false,
    contentAlignment: Alignment = Alignment.CenterStart,
    modifier: Modifier = Modifier,
    content: @Composable (track: Track?, interactive: Boolean) -> Unit,
) {
    val lightMode = LocalLightMode.current
    var lastTrackId by remember { mutableStateOf(track?.id) }
    var outgoingTrack by remember { mutableStateOf(track) }
    var incomingTrack by remember { mutableStateOf(track) }
    val anim = remember { Animatable(1f) }

    val latestStyle by rememberUpdatedState(style)
    val latestSkip by rememberUpdatedState(skipAnimation)

    LaunchedEffect(track?.id, lightMode) {
        val newId = track?.id
        val prevId = lastTrackId
        val prevDisplayed = incomingTrack ?: outgoingTrack
        lastTrackId = newId
        if (lightMode || latestSkip || prevId == null || prevId == newId || prevDisplayed == null || track == null) {
            outgoingTrack = track
            incomingTrack = track
            anim.snapTo(1f)
        } else {
            outgoingTrack = prevDisplayed
            incomingTrack = track
            anim.snapTo(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = trackTextAutoAnimationSpec(latestStyle),
            )
            outgoingTrack = track
        }
    }

    if (track != null && incomingTrack?.id == track.id && incomingTrack != track) {
        incomingTrack = track
        if (outgoingTrack?.id == track.id) {
            outgoingTrack = track
        }
    }

    AnimatedTrackTextStage(
        style = style,
        progressProvider = { anim.value },
        directionProvider = { MiniPlayerCoverSpinDirection.Left },
        outgoingTrack = outgoingTrack,
        incomingTrack = incomingTrack,
        compact = compact,
        contentAlignment = contentAlignment,
        modifier = modifier,
        content = content,
    )
}

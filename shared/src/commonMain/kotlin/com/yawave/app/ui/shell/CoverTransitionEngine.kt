package com.yawave.app.ui.shell

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.player.depthDissolveHighlightBloomLayer
import com.yawave.app.ui.player.depthDissolveIncomingLayer
import com.yawave.app.ui.player.depthDissolveOutgoingLayer
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

internal fun coverTransitionAutoAnimationSpec(style: CoverTransitionStyle): AnimationSpec<Float> =
    when (style) {
        CoverTransitionStyle.DepthDissolve -> tween(
            durationMillis = 2200,
            easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f),
        )
        CoverTransitionStyle.Spin -> spring(dampingRatio = 0.52f, stiffness = 480f)
        CoverTransitionStyle.Prism -> spring(dampingRatio = 0.84f, stiffness = 210f)
        CoverTransitionStyle.DeckPeel -> spring(dampingRatio = 0.82f, stiffness = 220f)
        CoverTransitionStyle.CinemaWipe -> tween(
            durationMillis = 460,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.Aperture -> tween(
            durationMillis = 520,
            easing = CubicBezierEasing(0.25f, 0.9f, 0.3f, 1f),
        )
        CoverTransitionStyle.CoverFlow -> spring(dampingRatio = 0.82f, stiffness = 200f)
    }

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
    val highlightBloomIntensity: Float,
    val highlightBloomBlurDp: Float,
    val highlightBloomProgress: Float,
)

internal fun evaluateDepthDissolveCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection = MiniPlayerCoverSpinDirection.Left,
    compact: Boolean = false,
    beatLevel: Float = 0f,
): DepthDissolveCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    val s = t * t * (3f - 2f * t)
    val midArc = sin(t * PI).toFloat().coerceAtLeast(0f)
    val beatBoost = beatLevel.coerceIn(0f, 1f) * midArc

    val maxOutExpand = if (compact) 0.045f else 0.06f
    val outgoingScale = (1f + maxOutExpand * s - 0.012f * beatBoost).coerceAtLeast(0.95f)
    val maxOutBlur = if (compact) 5.5f else 14f
    val outgoingBlurDp = maxOutBlur * s.pow(1.05f)
    val outgoingAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0.06f, 1.0f, t)).pow(1.12f)
    val outgoingDissolve = s

    val minInScale = if (compact) 0.955f else 0.94f
    val incomingScale = minInScale + (1f - minInScale) * s + 0.022f * beatBoost
    val maxInBlur = if (compact) 4.5f else 12f
    val incomingBlurDp = maxInBlur * (1f - s).pow(1.15f)
    val incomingAlpha = if (t <= 0.002f) 0f else smoothstep(0f, 0.72f, t)

    val highlightBloomIntensity = if (compact) 0f else (0.42f * midArc + 0.16f * beatBoost).coerceIn(0f, 0.62f)
    val highlightBloomBlurDp = if (compact) 0f else 6f * (1f - s * 0.65f)
    val highlightBloomProgress = t

    return DepthDissolveCoverFrame(
        outgoingScale = outgoingScale,
        outgoingAlpha = outgoingAlpha,
        outgoingBlurDp = outgoingBlurDp,
        outgoingDissolve = outgoingDissolve,
        incomingScale = incomingScale,
        incomingAlpha = incomingAlpha,
        incomingBlurDp = incomingBlurDp,
        highlightBloomIntensity = highlightBloomIntensity,
        highlightBloomBlurDp = highlightBloomBlurDp,
        highlightBloomProgress = highlightBloomProgress,
    )
}

internal data class PrismCoverFrame(
    val outgoingPivotX: Float,
    val outgoingTxFraction: Float,
    val outgoingRotationYDeg: Float,
    val outgoingScrimAlpha: Float,
    val outgoingAlpha: Float,
    val incomingPivotX: Float,
    val incomingTxFraction: Float,
    val incomingRotationYDeg: Float,
    val incomingScrimAlpha: Float,
    val incomingSheenAlpha: Float,
    val incomingAlpha: Float,
    val depthScale: Float,
)

internal fun evaluatePrismCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): PrismCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    val midArc = sin(t * PI).toFloat()
    val depthScale = 1f - 0.08f * midArc
    val sheenAlpha = 0.22f * midArc
    val outAlpha = if (t >= 0.995f) 0f else 1f
    val inAlpha = if (t <= 0.005f) 0f else 1f
    return if (direction == MiniPlayerCoverSpinDirection.Left) {
        PrismCoverFrame(
            outgoingPivotX = 1f,
            outgoingTxFraction = -t,
            outgoingRotationYDeg = -90f * t,
            outgoingScrimAlpha = 0.55f * t,
            outgoingAlpha = outAlpha,
            incomingPivotX = 0f,
            incomingTxFraction = 1f - t,
            incomingRotationYDeg = 90f * (1f - t),
            incomingScrimAlpha = 0.50f * (1f - t),
            incomingSheenAlpha = sheenAlpha,
            incomingAlpha = inAlpha,
            depthScale = depthScale,
        )
    } else {
        PrismCoverFrame(
            outgoingPivotX = 0f,
            outgoingTxFraction = t,
            outgoingRotationYDeg = 90f * t,
            outgoingScrimAlpha = 0.55f * t,
            outgoingAlpha = outAlpha,
            incomingPivotX = 1f,
            incomingTxFraction = -(1f - t),
            incomingRotationYDeg = -90f * (1f - t),
            incomingScrimAlpha = 0.50f * (1f - t),
            incomingSheenAlpha = sheenAlpha,
            incomingAlpha = inAlpha,
            depthScale = depthScale,
        )
    }
}

internal data class DeckPeelCoverFrame(
    val incomingOnTop: Boolean,
    val outgoingTxFraction: Float,
    val outgoingTyFraction: Float,
    val outgoingRotationZDeg: Float,
    val outgoingRotationYDeg: Float,
    val outgoingScale: Float,
    val outgoingAlpha: Float,
    val outgoingScrimAlpha: Float,
    val outgoingBlurDp: Float,
    val incomingTxFraction: Float,
    val incomingTyFraction: Float,
    val incomingRotationZDeg: Float,
    val incomingRotationYDeg: Float,
    val incomingScale: Float,
    val incomingAlpha: Float,
    val incomingScrimAlpha: Float,
    val incomingBlurDp: Float,
)

internal fun evaluateDeckPeelCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): DeckPeelCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    return if (direction == MiniPlayerCoverSpinDirection.Left) {
        DeckPeelCoverFrame(
            incomingOnTop = false,
            outgoingTxFraction = -1.08f * t,
            outgoingTyFraction = -0.08f * sin(t * PI).toFloat() + 0.06f * t * t,
            outgoingRotationZDeg = -14f * t,
            outgoingRotationYDeg = -22f * t,
            outgoingScale = 1f - 0.06f * t,
            outgoingAlpha = 1f - ((t - 0.45f) / 0.55f).coerceIn(0f, 1f),
            outgoingScrimAlpha = 0.12f * t,
            outgoingBlurDp = 0f,
            incomingTxFraction = 0f,
            incomingTyFraction = 0.05f * (1f - t),
            incomingRotationZDeg = 0f,
            incomingRotationYDeg = 0f,
            incomingScale = 0.85f + 0.15f * t,
            incomingAlpha = 0.35f + 0.65f * t,
            incomingScrimAlpha = 0.42f * (1f - t),
            incomingBlurDp = 8f * (1f - t),
        )
    } else {
        val u = 1f - t
        DeckPeelCoverFrame(
            incomingOnTop = true,
            outgoingTxFraction = 0f,
            outgoingTyFraction = 0.05f * t,
            outgoingRotationZDeg = 0f,
            outgoingRotationYDeg = 0f,
            outgoingScale = 1f - 0.15f * t,
            outgoingAlpha = 1f - 0.65f * t,
            outgoingScrimAlpha = 0.42f * t,
            outgoingBlurDp = 8f * t,
            incomingTxFraction = -1.08f * u,
            incomingTyFraction = -0.08f * sin(u * PI).toFloat() + 0.06f * u * u,
            incomingRotationZDeg = -14f * u,
            incomingRotationYDeg = -22f * u,
            incomingScale = 1f - 0.06f * u,
            incomingAlpha = (t / 0.35f).coerceIn(0f, 1f),
            incomingScrimAlpha = 0.12f * u,
            incomingBlurDp = 0f,
        )
    }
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

internal data class ApertureCoverFrame(
    val outgoingScale: Float,
    val outgoingTxFraction: Float,
    val outgoingScrimAlpha: Float,
    val centerXFraction: Float,
    val centerYFraction: Float,
    val radiusFraction: Float,
    val incomingScale: Float,
    val rimGlowAlpha: Float,
)

internal fun evaluateApertureCoverTransition(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): ApertureCoverFrame {
    val t = progress.coerceIn(0f, 1f)
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    val centerX = if (direction == MiniPlayerCoverSpinDirection.Left) {
        0.88f - 0.38f * t
    } else {
        0.12f + 0.38f * t
    }
    val smoothRadius = t * t * (3f - 2f * t)
    return ApertureCoverFrame(
        outgoingScale = 1f - 0.08f * t,
        outgoingTxFraction = sign * 0.06f * t,
        outgoingScrimAlpha = 0.38f * t,
        centerXFraction = centerX,
        centerYFraction = 0.5f,
        radiusFraction = smoothRadius,
        incomingScale = 1.12f - 0.12f * t,
        rimGlowAlpha = 0.78f * sin(t * PI).toFloat(),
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
    beatLevelProvider: () -> Float = { 0f },
    shadowElevation: Dp = 0.dp,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val density = LocalDensity.current.density
    val shadowPx = with(LocalDensity.current) { shadowElevation.toPx() }
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    if (outgoingCoverUrl == incomingCoverUrl && !isInteractive) {
        Box(
            modifier = modifier
                .size(size)
                .graphicsLayer {
                    val s = baseScaleProvider()
                    scaleX = s
                    scaleY = s
                    if (shadowPx > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape),
            contentAlignment = Alignment.Center,
        ) {
            CoverImage(
                url = incomingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
            overlayContent?.invoke(this)
        }
        return
    }

    when (style) {
        CoverTransitionStyle.DepthDissolve -> {
            DepthDissolveCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                beatLevelProvider = beatLevelProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                compact = compact,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.Spin -> {
            SpinCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                isInteractive = isInteractive,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                cornerRadius = cornerRadius,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.Prism -> {
            PrismCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.DeckPeel -> {
            DeckPeelCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.CinemaWipe -> {
            CinemaWipeCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                density = density,
                shadowPx = shadowPx,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.Aperture -> {
            ApertureCoverStage(
                progressProvider = progressProvider,
                directionProvider = directionProvider,
                outgoingCoverUrl = outgoingCoverUrl,
                incomingCoverUrl = incomingCoverUrl,
                size = size,
                requestPx = requestPx,
                shape = shape,
                accentColor = accentColor,
                shadowPx = shadowPx,
                baseScaleProvider = baseScaleProvider,
                modifier = modifier,
                overlayContent = overlayContent,
            )
        }

        CoverTransitionStyle.CoverFlow -> {
            CoverFlowCoverStage(
                progressProvider = progressProvider,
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
    beatLevelProvider: () -> Float = { 0f },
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
                        beatLevel = beatLevelProvider(),
                    ).incomingBlurDp * density
                },
                alphaProvider = {
                    evaluateDepthDissolveCoverTransition(
                        progress = progressProvider(),
                        compact = false,
                        beatLevel = beatLevelProvider(),
                    ).incomingAlpha
                },
                scaleProvider = {
                    evaluateDepthDissolveCoverTransition(
                        progress = progressProvider(),
                        compact = false,
                        beatLevel = beatLevelProvider(),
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
                            beatLevel = beatLevelProvider(),
                        ).outgoingBlurDp * density
                    },
                    dissolveProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).outgoingDissolve
                    },
                    overallAlphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).outgoingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).outgoingScale
                    },
                    enabled = fxEnabled,
                ),
        )

        if (fxEnabled) {
            val bloomModifier = Modifier
                .fillMaxSize()
                .zIndex(1.5f)
                .depthDissolveHighlightBloomLayer(
                    blurRadiusPxProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).highlightBloomBlurDp * density
                    },
                    progressProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).highlightBloomProgress
                    },
                    intensityProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).highlightBloomIntensity
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            compact = false,
                            beatLevel = beatLevelProvider(),
                        ).incomingScale
                    },
                    enabled = true,
                )

            if (incomingBitmap != null) {
                Image(
                    bitmap = incomingBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.High,
                    modifier = bloomModifier,
                )
            } else {
                CoverImage(
                    url = fallbackIncomingUrl,
                    modifier = bloomModifier,
                    cornerRadius = 0.dp,
                    requestPx = 1000,
                )
            }
        }
    }
}

@Composable
private fun DepthDissolveCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    beatLevelProvider: () -> Float,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    compact: Boolean,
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
                .zIndex(0f)
                .depthDissolveIncomingLayer(
                    blurRadiusPxProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).incomingBlurDp * density
                    },
                    alphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).incomingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).incomingScale
                    },
                    enabled = fxEnabled,
                ),
        ) {
            CoverImage(
                url = incomingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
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
                            beatLevel = beatLevelProvider(),
                        ).outgoingBlurDp * density
                    },
                    dissolveProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).outgoingDissolve
                    },
                    overallAlphaProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).outgoingAlpha
                    },
                    scaleProvider = {
                        evaluateDepthDissolveCoverTransition(
                            progress = progressProvider(),
                            direction = directionProvider(),
                            compact = compact,
                            beatLevel = beatLevelProvider(),
                        ).outgoingScale
                    },
                    enabled = fxEnabled,
                ),
        ) {
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        if (!compact && fxEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1.5f)
                    .depthDissolveHighlightBloomLayer(
                        blurRadiusPxProvider = {
                            evaluateDepthDissolveCoverTransition(
                                progress = progressProvider(),
                                direction = directionProvider(),
                                compact = false,
                                beatLevel = beatLevelProvider(),
                            ).highlightBloomBlurDp * density
                        },
                        progressProvider = {
                            evaluateDepthDissolveCoverTransition(
                                progress = progressProvider(),
                                direction = directionProvider(),
                                compact = false,
                                beatLevel = beatLevelProvider(),
                            ).highlightBloomProgress
                        },
                        intensityProvider = {
                            evaluateDepthDissolveCoverTransition(
                                progress = progressProvider(),
                                direction = directionProvider(),
                                compact = false,
                                beatLevel = beatLevelProvider(),
                            ).highlightBloomIntensity
                        },
                        scaleProvider = {
                            evaluateDepthDissolveCoverTransition(
                                progress = progressProvider(),
                                direction = directionProvider(),
                                compact = false,
                                beatLevel = beatLevelProvider(),
                            ).incomingScale
                        },
                        enabled = true,
                    ),
            ) {
                CoverImage(
                    url = incomingCoverUrl,
                    size = size,
                    cornerRadius = 0.dp,
                    requestPx = requestPx,
                )
            }
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().zIndex(2f).clip(shape)) {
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
    cornerRadius: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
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
        CoverImage(
            url = outgoingCoverUrl,
            size = size,
            cornerRadius = cornerRadius,
            requestPx = requestPx,
            modifier = Modifier.graphicsLayer {
                val frame = if (isInteractive) {
                    evaluateInteractiveCoverSpin(progressProvider(), directionProvider())
                } else {
                    evaluateMiniPlayerCoverSpin(progressProvider(), directionProvider())
                }
                alpha = if (frame.showIncoming) 0f else 1f
            },
        )
        CoverImage(
            url = incomingCoverUrl,
            size = size,
            cornerRadius = cornerRadius,
            requestPx = requestPx,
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
private fun PrismCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val frame = evaluatePrismCoverTransition(progressProvider(), directionProvider())
                val s = baseScaleProvider() * frame.depthScale
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val frame = evaluatePrismCoverTransition(progressProvider(), directionProvider())
                    transformOrigin = TransformOrigin(frame.outgoingPivotX, 0.5f)
                    translationX = this.size.width * frame.outgoingTxFraction
                    rotationY = frame.outgoingRotationYDeg
                    alpha = frame.outgoingAlpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && frame.outgoingAlpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val frame = evaluatePrismCoverTransition(progressProvider(), directionProvider())
                    if (frame.outgoingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.outgoingScrimAlpha))
                    }
                },
        ) {
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val frame = evaluatePrismCoverTransition(progressProvider(), directionProvider())
                    transformOrigin = TransformOrigin(frame.incomingPivotX, 0.5f)
                    translationX = this.size.width * frame.incomingTxFraction
                    rotationY = frame.incomingRotationYDeg
                    alpha = frame.incomingAlpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && frame.incomingAlpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val dir = directionProvider()
                    val frame = evaluatePrismCoverTransition(progressProvider(), dir)
                    if (frame.incomingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.incomingScrimAlpha))
                    }
                    if (frame.incomingSheenAlpha > 0.002f) {
                        val sheenColors = if (dir == MiniPlayerCoverSpinDirection.Left) {
                            listOf(
                                Color.White.copy(alpha = frame.incomingSheenAlpha),
                                Color.Transparent,
                            )
                        } else {
                            listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = frame.incomingSheenAlpha),
                            )
                        }
                        drawRect(brush = Brush.horizontalGradient(colors = sheenColors))
                    }
                },
        ) {
            CoverImage(
                url = incomingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().clip(shape)) {
                overlayContent()
            }
        }
    }
}

@Composable
private fun DeckPeelCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    density: Float,
    shadowPx: Float,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    val incomingOnTop by remember(directionProvider) {
        derivedStateOf { directionProvider() == MiniPlayerCoverSpinDirection.Right }
    }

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (incomingOnTop) 0f else 1f)
                .graphicsLayer {
                    val frame = evaluateDeckPeelCoverTransition(progressProvider(), directionProvider())
                    translationX = this.size.width * frame.outgoingTxFraction
                    translationY = this.size.height * frame.outgoingTyFraction
                    rotationZ = frame.outgoingRotationZDeg
                    rotationY = frame.outgoingRotationYDeg
                    scaleX = frame.outgoingScale
                    scaleY = frame.outgoingScale
                    alpha = frame.outgoingAlpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && frame.outgoingAlpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val frame = evaluateDeckPeelCoverTransition(progressProvider(), directionProvider())
                    if (frame.outgoingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.outgoingScrimAlpha))
                    }
                },
        ) {
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (incomingOnTop) 1f else 0f)
                .graphicsLayer {
                    val frame = evaluateDeckPeelCoverTransition(progressProvider(), directionProvider())
                    translationX = this.size.width * frame.incomingTxFraction
                    translationY = this.size.height * frame.incomingTyFraction
                    rotationZ = frame.incomingRotationZDeg
                    rotationY = frame.incomingRotationYDeg
                    scaleX = frame.incomingScale
                    scaleY = frame.incomingScale
                    alpha = frame.incomingAlpha
                    cameraDistance = 10f * density
                    if (shadowPx > 0f && frame.incomingAlpha > 0f) {
                        this.shadowElevation = shadowPx
                        this.shape = shape
                        clip = true
                    }
                }
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val frame = evaluateDeckPeelCoverTransition(progressProvider(), directionProvider())
                    if (frame.incomingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.incomingScrimAlpha))
                    }
                },
        ) {
            CoverImage(
                url = incomingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().zIndex(2f).clip(shape)) {
                overlayContent()
            }
        }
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
                    drawContent()
                    val frame = evaluateCinemaWipeCoverTransition(progressProvider(), directionProvider())
                    if (frame.outgoingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.outgoingScrimAlpha))
                    }
                },
        ) {
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val dir = directionProvider()
                    val frame = evaluateCinemaWipeCoverTransition(progressProvider(), dir)
                    val w = this.size.width
                    val h = this.size.height
                    val left = if (dir == MiniPlayerCoverSpinDirection.Left) w * (1f - frame.wipeFraction) else 0f
                    val right = if (dir == MiniPlayerCoverSpinDirection.Left) w else w * frame.wipeFraction
                    if (right - left > 0.5f) {
                        clipRect(left = left, top = 0f, right = right, bottom = h) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    if (frame.edgeGlowAlpha > 0.002f && w > 1f) {
                        val seamX = if (dir == MiniPlayerCoverSpinDirection.Left) left else right
                        val halfBand = (w * 0.07f).coerceIn(6f, 36f)
                        val shadowStart = if (dir == MiniPlayerCoverSpinDirection.Left) seamX - halfBand else seamX
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = if (dir == MiniPlayerCoverSpinDirection.Left) {
                                    listOf(Color.Transparent, Color.Black.copy(alpha = frame.edgeGlowAlpha * 0.7f))
                                } else {
                                    listOf(Color.Black.copy(alpha = frame.edgeGlowAlpha * 0.7f), Color.Transparent)
                                },
                                startX = shadowStart,
                                endX = shadowStart + halfBand,
                            ),
                            topLeft = Offset(shadowStart, 0f),
                            size = Size(halfBand, h),
                        )
                        val glowStart = if (dir == MiniPlayerCoverSpinDirection.Left) seamX else seamX - halfBand * 0.55f
                        val glowWidth = halfBand * 0.55f
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = if (dir == MiniPlayerCoverSpinDirection.Left) {
                                    listOf(Color.White.copy(alpha = frame.edgeGlowAlpha), Color.Transparent)
                                } else {
                                    listOf(Color.Transparent, Color.White.copy(alpha = frame.edgeGlowAlpha))
                                },
                                startX = glowStart,
                                endX = glowStart + glowWidth,
                            ),
                            topLeft = Offset(glowStart, 0f),
                            size = Size(glowWidth, h),
                        )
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
                CoverImage(
                    url = incomingCoverUrl,
                    size = size,
                    cornerRadius = 0.dp,
                    requestPx = requestPx,
                )
            }
        }

        overlayContent?.invoke(this)
    }
}

@Composable
private fun ApertureCoverStage(
    progressProvider: () -> Float,
    directionProvider: () -> MiniPlayerCoverSpinDirection,
    outgoingCoverUrl: String?,
    incomingCoverUrl: String?,
    size: Dp,
    requestPx: Int,
    shape: RoundedCornerShape,
    accentColor: Color,
    shadowPx: Float,
    baseScaleProvider: () -> Float,
    modifier: Modifier,
    overlayContent: (@Composable BoxScope.() -> Unit)?,
) {
    val irisPath = remember { Path() }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = baseScaleProvider()
                scaleX = s
                scaleY = s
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
                    val frame = evaluateApertureCoverTransition(progressProvider(), directionProvider())
                    scaleX = frame.outgoingScale
                    scaleY = frame.outgoingScale
                    translationX = this.size.width * frame.outgoingTxFraction
                }
                .drawWithContent {
                    drawContent()
                    val frame = evaluateApertureCoverTransition(progressProvider(), directionProvider())
                    if (frame.outgoingScrimAlpha > 0.002f) {
                        drawRect(Color.Black.copy(alpha = frame.outgoingScrimAlpha))
                    }
                },
        ) {
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val frame = evaluateApertureCoverTransition(progressProvider(), directionProvider())
                    val w = this.size.width
                    val h = this.size.height
                    val maxRadius = hypot(w, h) * 0.86f
                    val radius = maxRadius * frame.radiusFraction
                    val cx = w * frame.centerXFraction
                    val cy = h * frame.centerYFraction
                    val center = Offset(cx, cy)

                    if (radius > 0.5f) {
                        irisPath.reset()
                        irisPath.addOval(
                            Rect(
                                left = cx - radius,
                                top = cy - radius,
                                right = cx + radius,
                                bottom = cy + radius,
                            ),
                        )
                        clipPath(irisPath) {
                            this@drawWithContent.drawContent()
                        }
                    }

                    if (frame.rimGlowAlpha > 0.002f && radius > 0.5f) {
                        val baseStroke = (w * 0.025f).coerceIn(2f, 10f)
                        drawCircle(
                            color = accentColor.copy(alpha = frame.rimGlowAlpha),
                            radius = radius,
                            center = center,
                            style = Stroke(width = baseStroke),
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = frame.rimGlowAlpha * 0.85f),
                            radius = radius,
                            center = center,
                            style = Stroke(width = (baseStroke * 0.38f).coerceAtLeast(1f)),
                        )
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val frame = evaluateApertureCoverTransition(progressProvider(), directionProvider())
                        scaleX = frame.incomingScale
                        scaleY = frame.incomingScale
                    },
            ) {
                CoverImage(
                    url = incomingCoverUrl,
                    size = size,
                    cornerRadius = 0.dp,
                    requestPx = requestPx,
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
                CoverImage(
                    url = wingUrl,
                    size = size,
                    cornerRadius = 0.dp,
                    requestPx = requestPx,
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
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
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
            CoverImage(
                url = incomingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
            )
        }

        if (overlayContent != null) {
            Box(modifier = Modifier.fillMaxSize().zIndex(3f).clip(shape)) {
                overlayContent()
            }
        }
    }
}

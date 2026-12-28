package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.player.depthDissolveIncomingLayer
import com.yawave.app.ui.player.depthDissolveOutgoingLayer
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

internal fun coverTransitionAutoAnimationSpec(style: CoverTransitionStyle): AnimationSpec<Float> =
    when (style) {
        CoverTransitionStyle.DepthDissolve -> tween(
            durationMillis = 950,
            easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f),
        )
        CoverTransitionStyle.Spin -> spring(dampingRatio = 0.52f, stiffness = 480f)
        CoverTransitionStyle.DeckPeel -> spring(dampingRatio = 0.82f, stiffness = 220f)
        CoverTransitionStyle.CinemaWipe -> tween(
            durationMillis = 460,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.CoverFlow -> spring(dampingRatio = 0.82f, stiffness = 200f)
    }

internal fun trackTextAutoAnimationSpec(style: CoverTransitionStyle): AnimationSpec<Float> =
    when (style) {
        CoverTransitionStyle.DepthDissolve -> tween(
            durationMillis = 760,
            easing = CubicBezierEasing(0.35f, 0f, 0.2f, 1f),
        )
        CoverTransitionStyle.DeckPeel -> tween(
            durationMillis = 440,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.CinemaWipe -> tween(
            durationMillis = 440,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.CoverFlow -> tween(
            durationMillis = 460,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
        CoverTransitionStyle.Spin -> tween(
            durationMillis = 420,
            easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
        )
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
            CoverImage(
                url = outgoingCoverUrl,
                size = size,
                cornerRadius = 0.dp,
                requestPx = requestPx,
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
 * Evaluates style-matched track title/artist typography motion synchronized with
 * [CoverTransitionStyle] so text transitions mirror the cover animation.
 */
internal fun evaluateTrackTextTransition(
    style: CoverTransitionStyle,
    progress: Float,
    direction: MiniPlayerCoverSpinDirection = MiniPlayerCoverSpinDirection.Left,
    compact: Boolean = false,
): TrackTextTransitionFrame {
    val t = progress.coerceIn(0f, 1f)
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    val k = if (compact) 0.55f else 1f

    return when (style) {
        CoverTransitionStyle.DepthDissolve -> {
            val outAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0f, 0.62f, t))
            val inAlpha = if (t <= 0.002f) 0f else smoothstep(0.24f, 0.95f, t)
            val scaleDelta = if (compact) 0.015f else 0.025f
            TrackTextTransitionFrame(
                outgoingAlpha = outAlpha,
                outgoingTxDp = 0f,
                outgoingTyDp = -5f * k * t,
                outgoingScale = 1f + scaleDelta * t,
                outgoingRotationXDeg = 0f,
                incomingAlpha = inAlpha,
                incomingTxDp = 0f,
                incomingTyDp = 6f * k * (1f - t),
                incomingScale = (1f - scaleDelta) + scaleDelta * t,
                incomingRotationXDeg = 0f,
            )
        }

        CoverTransitionStyle.DeckPeel -> {
            val outAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0f, 0.56f, t))
            val inAlpha = if (t <= 0.002f) 0f else smoothstep(0.22f, 0.92f, t)
            TrackTextTransitionFrame(
                outgoingAlpha = outAlpha,
                outgoingTxDp = sign * 28f * k * t,
                outgoingTyDp = -6f * k * sin(t * PI).toFloat(),
                outgoingScale = 1f - 0.025f * t,
                outgoingRotationXDeg = 0f,
                incomingAlpha = inAlpha,
                incomingTxDp = 0f,
                incomingTyDp = 10f * k * (1f - t),
                incomingScale = 0.96f + 0.04f * t,
                incomingRotationXDeg = 0f,
            )
        }

        CoverTransitionStyle.CinemaWipe -> {
            val outAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0f, 0.54f, t))
            val inAlpha = if (t <= 0.002f) 0f else smoothstep(0.20f, 0.88f, t)
            TrackTextTransitionFrame(
                outgoingAlpha = outAlpha,
                outgoingTxDp = sign * 34f * k * t,
                outgoingTyDp = 0f,
                outgoingScale = 1f,
                outgoingRotationXDeg = 0f,
                incomingAlpha = inAlpha,
                incomingTxDp = -sign * 34f * k * (1f - t),
                incomingTyDp = 0f,
                incomingScale = 1f,
                incomingRotationXDeg = 0f,
            )
        }

        CoverTransitionStyle.CoverFlow -> {
            val outAlpha = if (t >= 0.998f) 0f else (1f - smoothstep(0f, 0.58f, t))
            val inAlpha = if (t <= 0.002f) 0f else smoothstep(0.22f, 0.92f, t)
            TrackTextTransitionFrame(
                outgoingAlpha = outAlpha,
                outgoingTxDp = sign * 40f * k * t,
                outgoingTyDp = 0f,
                outgoingScale = 1f - 0.06f * t,
                outgoingRotationXDeg = 0f,
                incomingAlpha = inAlpha,
                incomingTxDp = -sign * 40f * k * (1f - t),
                incomingTyDp = 0f,
                incomingScale = 0.94f + 0.06f * t,
                incomingRotationXDeg = 0f,
            )
        }

        CoverTransitionStyle.Spin -> {
            val outAlpha = if (t >= 0.52f) 0f else (1f - smoothstep(0f, 0.48f, t))
            val inAlpha = if (t <= 0.38f) 0f else smoothstep(0.42f, 0.92f, t)
            val outRotT = (t / 0.52f).coerceIn(0f, 1f)
            val inRotT = ((t - 0.38f) / 0.62f).coerceIn(0f, 1f)
            TrackTextTransitionFrame(
                outgoingAlpha = outAlpha,
                outgoingTxDp = 0f,
                outgoingTyDp = -6f * k * outRotT,
                outgoingScale = 1f - 0.04f * outRotT,
                outgoingRotationXDeg = -38f * outRotT,
                incomingAlpha = inAlpha,
                incomingTxDp = 0f,
                incomingTyDp = 6f * k * (1f - inRotT),
                incomingScale = 0.96f + 0.04f * inRotT,
                incomingRotationXDeg = 38f * (1f - inRotT),
            )
        }
    }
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
 * Snapshots `(track, prevTrack, nextTrack)` at the moment an interactive cover drag begins
 * and holds them frozen across the 0.5f commit point until [isInteracting] returns to `false`,
 * preventing track text from flashing track N+2 during the second half of the settle animation.
 */
@Composable
internal fun rememberLockedInteractiveTracks(
    isInteracting: Boolean,
    track: Track?,
    prevTrack: Track?,
    nextTrack: Track?,
): Triple<Track?, Track?, Track?> {
    var wasInteracting by remember { mutableStateOf(false) }
    var lockedCurrent by remember { mutableStateOf(track) }
    var lockedPrev by remember { mutableStateOf(prevTrack) }
    var lockedNext by remember { mutableStateOf(nextTrack) }
    if (isInteracting) {
        if (!wasInteracting) {
            lockedCurrent = track
            lockedPrev = prevTrack
            lockedNext = nextTrack
            wasInteracting = true
        }
        return Triple(lockedCurrent, lockedPrev, lockedNext)
    }
    if (wasInteracting) {
        wasInteracting = false
    }
    return Triple(track, prevTrack, nextTrack)
}

/**
 * Self-animating track text transition for views without a paired cover Animatable
 * (e.g., Cinematic editorial info or mobile metadata row on programmatic/mix switches).
 */
@Composable
internal fun AutoAnimatedTrackText(
    track: Track?,
    trackIndex: Int,
    queueIds: List<String>,
    style: CoverTransitionStyle,
    pendingDir: MiniPlayerCoverSpinDirection? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    mixSyncProgressState: State<Float?> = remember { mutableStateOf(null) },
    skipAnimation: Boolean = false,
    compact: Boolean = false,
    contentAlignment: Alignment = Alignment.CenterStart,
    modifier: Modifier = Modifier,
    content: @Composable (track: Track?, interactive: Boolean) -> Unit,
) {
    val lightMode = LocalLightMode.current
    var lastTrackId by remember { mutableStateOf(track?.id) }
    var lastTrackIndex by remember { mutableIntStateOf(trackIndex) }
    var outgoingTrack by remember { mutableStateOf(track) }
    var incomingTrack by remember { mutableStateOf(track) }
    var activeDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    var isMixDriven by remember { mutableStateOf(false) }
    val anim = remember { Animatable(1f) }

    val latestPendingDir by rememberUpdatedState(pendingDir)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)
    val latestStyle by rememberUpdatedState(style)
    val latestSkip by rememberUpdatedState(skipAnimation)

    LaunchedEffect(track?.id, lightMode) {
        val newId = track?.id
        val prevId = lastTrackId
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = prevId,
            nextTrackId = newId,
            prevIndex = lastTrackIndex,
            nextIndex = trackIndex,
            queueIds = queueIds,
            explicitSwipeDir = latestPendingDir,
        )
        val prevDisplayed = incomingTrack ?: outgoingTrack
        val mix = latestActiveMixVisual
        val mixActive = latestMixTransitionAnimation &&
            !lightMode &&
            mix != null &&
            !mix.isLeadIn &&
            (mix.incomingTrackId.isEmpty() || mix.incomingTrackId == newId)
        val initialMixP = if (mixActive) mixSyncProgressState.value else null
        lastTrackId = newId
        lastTrackIndex = trackIndex
        if (lightMode || latestSkip || prevId == null || prevId == newId || prevDisplayed == null || track == null) {
            isMixDriven = false
            outgoingTrack = track
            incomingTrack = track
            anim.snapTo(1f)
        } else if (initialMixP != null) {
            isMixDriven = true
            outgoingTrack = prevDisplayed
            incomingTrack = track
            activeDir = dir ?: MiniPlayerCoverSpinDirection.Left
            anim.snapTo(initialMixP.coerceIn(0f, 1f))
        } else {
            isMixDriven = false
            outgoingTrack = prevDisplayed
            incomingTrack = track
            activeDir = dir ?: MiniPlayerCoverSpinDirection.Left
            anim.snapTo(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = trackTextAutoAnimationSpec(latestStyle),
            )
            outgoingTrack = track
        }
    }

    val mixSyncValue = mixSyncProgressState.value
    LaunchedEffect(mixSyncValue, lightMode) {
        if (lightMode) {
            anim.snapTo(1f)
            outgoingTrack = incomingTrack
            isMixDriven = false
            return@LaunchedEffect
        }
        if (mixSyncValue != null) {
            if (outgoingTrack?.id != incomingTrack?.id) {
                isMixDriven = true
                if (mixSyncValue >= 0.999f) {
                    anim.snapTo(1f)
                    outgoingTrack = incomingTrack
                    isMixDriven = false
                } else {
                    anim.snapTo(mixSyncValue.coerceIn(0f, 1f))
                }
            }
        } else if (isMixDriven) {
            isMixDriven = false
            if (anim.value < 0.999f) {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = trackTextAutoAnimationSpec(latestStyle),
                )
            } else {
                anim.snapTo(1f)
            }
            outgoingTrack = incomingTrack
        } else if (anim.value < 0.999f && !anim.isRunning) {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = trackTextAutoAnimationSpec(latestStyle),
            )
            outgoingTrack = incomingTrack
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
        directionProvider = { activeDir },
        outgoingTrack = outgoingTrack,
        incomingTrack = incomingTrack,
        compact = compact,
        contentAlignment = contentAlignment,
        modifier = modifier,
        content = content,
    )
}

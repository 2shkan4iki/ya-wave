package com.yawave.app.ui.player

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.max
import kotlin.math.roundToInt
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val cachedProgressiveEdgeBlurEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_EDGE_BLUR_PYRAMID_SHADER) }.getOrNull()
}

private val EDGE_BLUR_SHADER_NAMES: Array<String> = arrayOf(
    "content",
    "blurLow",
    "blurMid",
    "blurHigh",
)

private class ProgressiveEdgeBlurCache(
    effect: RuntimeEffect,
) {
    private val builder = RuntimeShaderBuilder(effect)
    private var closed: Boolean = false
    private var cachedWidthPx: Int = -1
    private var cachedHeightPx: Int = -1
    private var cachedTopHeightPx: Int = -1
    private var cachedBottomHeightPx: Int = -1
    private var cachedTopRadiusHalfPx: Int = -1
    private var cachedBottomRadiusHalfPx: Int = -1
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(
        width: Float,
        height: Float,
        topHeightPx: Float,
        bottomHeightPx: Float,
        topMaxRadiusPx: Float,
        bottomMaxRadiusPx: Float,
    ): RenderEffect? {
        if (closed) return null
        if (
            !width.isFinite() ||
            !height.isFinite() ||
            !topHeightPx.isFinite() ||
            !bottomHeightPx.isFinite() ||
            !topMaxRadiusPx.isFinite() ||
            !bottomMaxRadiusPx.isFinite() ||
            width <= 0f ||
            height <= 0f
        ) {
            clear()
            return null
        }

        val effTopHeight = if (topHeightPx > 0.5f && topMaxRadiusPx > 0.5f) topHeightPx else 0f
        val effBottomHeight = if (bottomHeightPx > 0.5f && bottomMaxRadiusPx > 0.5f) bottomHeightPx else 0f
        val effTopRadius = if (effTopHeight > 0f) topMaxRadiusPx else 0f
        val effBottomRadius = if (effBottomHeight > 0f) bottomMaxRadiusPx else 0f
        val maxRadius = max(effTopRadius, effBottomRadius)
        if (maxRadius <= 0.5f) {
            clear()
            return null
        }

        val widthPx = width.roundToInt().coerceAtLeast(1)
        val heightPx = height.roundToInt().coerceAtLeast(1)
        val qTopHeight = effTopHeight.roundToInt()
        val qBottomHeight = effBottomHeight.roundToInt()
        val qTopRadiusHalf = (effTopRadius * 2f).roundToInt()
        val qBottomRadiusHalf = (effBottomRadius * 2f).roundToInt()

        if (
            cachedRenderEffect != null &&
            cachedWidthPx == widthPx &&
            cachedHeightPx == heightPx &&
            cachedTopHeightPx == qTopHeight &&
            cachedBottomHeightPx == qBottomHeight &&
            cachedTopRadiusHalfPx == qTopRadiusHalf &&
            cachedBottomRadiusHalfPx == qBottomRadiusHalf
        ) {
            return cachedRenderEffect
        }

        val qTopRadius = qTopRadiusHalf / 2f
        val qBottomRadius = qBottomRadiusHalf / 2f
        val qMaxRadius = max(qTopRadius, qBottomRadius).coerceAtLeast(0.5f)
        val maxSigma = (qMaxRadius * 0.55f).coerceAtLeast(0.5f)
        val sigmaLow = (maxSigma * 0.22f).coerceAtLeast(0.3f)
        val sigmaMid = (maxSigma * 0.52f).coerceAtLeast(0.5f)
        val topStrength = if (qTopHeight > 0) (qTopRadius / qMaxRadius).coerceIn(0f, 1f) else 0f
        val bottomStrength = if (qBottomHeight > 0) (qBottomRadius / qMaxRadius).coerceIn(0f, 1f) else 0f

        val next = runCatching {
            val blurLow = ImageFilter.makeBlur(sigmaLow, sigmaLow, FilterTileMode.CLAMP, null, null)
            val blurMid = ImageFilter.makeBlur(sigmaMid, sigmaMid, FilterTileMode.CLAMP, null, null)
            val blurHigh = ImageFilter.makeBlur(maxSigma, maxSigma, FilterTileMode.CLAMP, null, null)
            try {
                builder.uniform("resolution", widthPx.toFloat(), heightPx.toFloat())
                builder.uniform("topHeight", qTopHeight.toFloat())
                builder.uniform("bottomHeight", qBottomHeight.toFloat())
                builder.uniform("topStrength", topStrength)
                builder.uniform("bottomStrength", bottomStrength)

                ImageFilter
                    .makeRuntimeShader(
                        runtimeShaderBuilder = builder,
                        shaderNames = EDGE_BLUR_SHADER_NAMES,
                        inputs = arrayOf(null, blurLow, blurMid, blurHigh),
                    )
                    .asComposeRenderEffect()
            } finally {
                blurLow.close()
                blurMid.close()
                blurHigh.close()
            }
        }.getOrNull()

        cachedWidthPx = widthPx
        cachedHeightPx = heightPx
        cachedTopHeightPx = qTopHeight
        cachedBottomHeightPx = qBottomHeight
        cachedTopRadiusHalfPx = qTopRadiusHalf
        cachedBottomRadiusHalfPx = qBottomRadiusHalf
        cachedRenderEffect = next
        return next
    }

    fun close() {
        if (closed) return
        closed = true
        clear()
        runCatching { builder.close() }
    }

    private fun clear() {
        cachedWidthPx = -1
        cachedHeightPx = -1
        cachedTopHeightPx = -1
        cachedBottomHeightPx = -1
        cachedTopRadiusHalfPx = -1
        cachedBottomRadiusHalfPx = -1
        cachedRenderEffect = null
    }
}

actual fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float,
    bottomHeightPx: Float,
    topMaxRadiusPx: Float,
    bottomMaxRadiusPx: Float,
): Modifier = composed {
    val effect = cachedProgressiveEdgeBlurEffect ?: return@composed this
    val cache = remember(effect) { ProgressiveEdgeBlurCache(effect) }
    DisposableEffect(cache) {
        onDispose { cache.close() }
    }
    val safeTopH = topHeightPx.coerceAtLeast(0f)
    val safeBottomH = bottomHeightPx.coerceAtLeast(0f)
    val safeTopR = topMaxRadiusPx.coerceAtLeast(0f)
    val safeBottomR = bottomMaxRadiusPx.coerceAtLeast(0f)
    if ((safeTopH <= 0.5f || safeTopR <= 0.5f) && (safeBottomH <= 0.5f || safeBottomR <= 0.5f)) {
        return@composed this
    }

    this.graphicsLayer {
        clip = true
        renderEffect = cache.resolve(size.width, size.height, safeTopH, safeBottomH, safeTopR, safeBottomR)
    }
}

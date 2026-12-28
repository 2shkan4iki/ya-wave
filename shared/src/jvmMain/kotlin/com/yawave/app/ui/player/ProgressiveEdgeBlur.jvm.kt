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

internal fun buildProgressiveEdgeBlurImageFilter(
    builder: RuntimeShaderBuilder,
    width: Float,
    height: Float,
    topHeightPx: Float,
    bottomHeightPx: Float,
    topMaxRadiusPx: Float,
    bottomMaxRadiusPx: Float,
): ImageFilter? {
    val effTopHeight = if (topHeightPx > 0.5f && topMaxRadiusPx > 0.5f) topHeightPx else 0f
    val effBottomHeight = if (bottomHeightPx > 0.5f && bottomMaxRadiusPx > 0.5f) bottomHeightPx else 0f
    val effTopRadius = if (effTopHeight > 0f) topMaxRadiusPx else 0f
    val effBottomRadius = if (effBottomHeight > 0f) bottomMaxRadiusPx else 0f
    val maxRadius = max(effTopRadius, effBottomRadius)
    if (width <= 0f || height <= 0f || maxRadius <= 0.5f) return null

    val maxSigma = (maxRadius * 0.55f).coerceAtLeast(0.5f)
    val sigmaLow = (maxSigma * 0.22f).coerceAtLeast(0.3f)
    val sigmaMid = (maxSigma * 0.52f).coerceAtLeast(0.5f)
    val topStrength = if (effTopHeight > 0f) (effTopRadius / maxRadius).coerceIn(0f, 1f) else 0f
    val bottomStrength = if (effBottomHeight > 0f) (effBottomRadius / maxRadius).coerceIn(0f, 1f) else 0f

    val blurLow = ImageFilter.makeBlur(sigmaLow, sigmaLow, FilterTileMode.CLAMP, null, null)
    val blurMid = ImageFilter.makeBlur(sigmaMid, sigmaMid, FilterTileMode.CLAMP, null, null)
    val blurHigh = ImageFilter.makeBlur(maxSigma, maxSigma, FilterTileMode.CLAMP, null, null)
    return try {
        builder.uniform("resolution", width, height)
        builder.uniform("topHeight", effTopHeight)
        builder.uniform("bottomHeight", effBottomHeight)
        builder.uniform("topStrength", topStrength)
        builder.uniform("bottomStrength", bottomStrength)

        ImageFilter.makeRuntimeShader(
            runtimeShaderBuilder = builder,
            shaderNames = EDGE_BLUR_SHADER_NAMES,
            inputs = arrayOf(null, blurLow, blurMid, blurHigh),
        )
    } finally {
        blurLow.close()
        blurMid.close()
        blurHigh.close()
    }
}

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
    private var cachedTopStrengthStep: Int = -1
    private var cachedBottomStrengthStep: Int = -1
    private var cachedBlurRadiusHalfPx: Int = -1
    private var cachedBlurLow: ImageFilter? = null
    private var cachedBlurMid: ImageFilter? = null
    private var cachedBlurHigh: ImageFilter? = null
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(
        width: Float,
        height: Float,
        topHeightPx: Float,
        bottomHeightPx: Float,
        topMaxRadiusPx: Float,
        bottomMaxRadiusPx: Float,
        topStrengthFactor: Float,
        bottomStrengthFactor: Float,
    ): RenderEffect? {
        if (closed) return null
        if (
            !width.isFinite() ||
            !height.isFinite() ||
            !topHeightPx.isFinite() ||
            !bottomHeightPx.isFinite() ||
            !topMaxRadiusPx.isFinite() ||
            !bottomMaxRadiusPx.isFinite() ||
            !topStrengthFactor.isFinite() ||
            !bottomStrengthFactor.isFinite() ||
            width <= 0f ||
            height <= 0f
        ) {
            clearEffect()
            return null
        }

        val effTopHeight = if (topHeightPx > 0.5f && topMaxRadiusPx > 0.5f) topHeightPx else 0f
        val effBottomHeight = if (bottomHeightPx > 0.5f && bottomMaxRadiusPx > 0.5f) bottomHeightPx else 0f
        val effTopRadius = if (effTopHeight > 0f) topMaxRadiusPx else 0f
        val effBottomRadius = if (effBottomHeight > 0f) bottomMaxRadiusPx else 0f
        val maxRadius = max(effTopRadius, effBottomRadius)
        if (maxRadius <= 0.5f) {
            clearEffect()
            return null
        }

        val topStrength = if (effTopHeight > 0f) ((effTopRadius / maxRadius) * topStrengthFactor.coerceIn(0f, 1f)).coerceIn(0f, 1f) else 0f
        val bottomStrength = if (effBottomHeight > 0f) ((effBottomRadius / maxRadius) * bottomStrengthFactor.coerceIn(0f, 1f)).coerceIn(0f, 1f) else 0f
        if (topStrength <= 0.005f && bottomStrength <= 0.005f) {
            return null
        }

        val widthPx = width.roundToInt().coerceAtLeast(1)
        val heightPx = height.roundToInt().coerceAtLeast(1)
        val qTopHeight = effTopHeight.roundToInt()
        val qBottomHeight = effBottomHeight.roundToInt()
        val qTopRadiusHalf = (effTopRadius * 2f).roundToInt()
        val qBottomRadiusHalf = (effBottomRadius * 2f).roundToInt()
        val qTopStrengthStep = (topStrength * 32f).roundToInt().coerceIn(0, 32)
        val qBottomStrengthStep = (bottomStrength * 32f).roundToInt().coerceIn(0, 32)
        val maxRadiusHalfPx = max(qTopRadiusHalf, qBottomRadiusHalf).coerceAtLeast(2)

        if (
            cachedRenderEffect != null &&
            cachedWidthPx == widthPx &&
            cachedHeightPx == heightPx &&
            cachedTopHeightPx == qTopHeight &&
            cachedBottomHeightPx == qBottomHeight &&
            cachedTopRadiusHalfPx == qTopRadiusHalf &&
            cachedBottomRadiusHalfPx == qBottomRadiusHalf &&
            cachedTopStrengthStep == qTopStrengthStep &&
            cachedBottomStrengthStep == qBottomStrengthStep
        ) {
            return cachedRenderEffect
        }

        val next = runCatching {
            if (cachedBlurRadiusHalfPx != maxRadiusHalfPx || cachedBlurLow == null || cachedBlurMid == null || cachedBlurHigh == null) {
                clearBlurFilters()
                val qMaxRadius = (maxRadiusHalfPx / 2f).coerceAtLeast(0.5f)
                val maxSigma = (qMaxRadius * 0.55f).coerceAtLeast(0.5f)
                val sigmaLow = (maxSigma * 0.22f).coerceAtLeast(0.3f)
                val sigmaMid = (maxSigma * 0.52f).coerceAtLeast(0.5f)
                cachedBlurLow = ImageFilter.makeBlur(sigmaLow, sigmaLow, FilterTileMode.CLAMP, null, null)
                cachedBlurMid = ImageFilter.makeBlur(sigmaMid, sigmaMid, FilterTileMode.CLAMP, null, null)
                cachedBlurHigh = ImageFilter.makeBlur(maxSigma, maxSigma, FilterTileMode.CLAMP, null, null)
                cachedBlurRadiusHalfPx = maxRadiusHalfPx
            }
            val blurLow = cachedBlurLow ?: return@runCatching null
            val blurMid = cachedBlurMid ?: return@runCatching null
            val blurHigh = cachedBlurHigh ?: return@runCatching null

            builder.uniform("resolution", widthPx.toFloat(), heightPx.toFloat())
            builder.uniform("topHeight", qTopHeight.toFloat())
            builder.uniform("bottomHeight", qBottomHeight.toFloat())
            builder.uniform("topStrength", qTopStrengthStep / 32f)
            builder.uniform("bottomStrength", qBottomStrengthStep / 32f)

            ImageFilter.makeRuntimeShader(
                runtimeShaderBuilder = builder,
                shaderNames = EDGE_BLUR_SHADER_NAMES,
                inputs = arrayOf(null, blurLow, blurMid, blurHigh),
            ).asComposeRenderEffect()
        }.getOrNull()

        cachedWidthPx = widthPx
        cachedHeightPx = heightPx
        cachedTopHeightPx = qTopHeight
        cachedBottomHeightPx = qBottomHeight
        cachedTopRadiusHalfPx = qTopRadiusHalf
        cachedBottomRadiusHalfPx = qBottomRadiusHalf
        cachedTopStrengthStep = qTopStrengthStep
        cachedBottomStrengthStep = qBottomStrengthStep
        cachedRenderEffect = next
        return next
    }

    fun close() {
        if (closed) return
        closed = true
        clearEffect()
        clearBlurFilters()
        runCatching { builder.close() }
    }

    private fun clearEffect() {
        cachedWidthPx = -1
        cachedHeightPx = -1
        cachedTopHeightPx = -1
        cachedBottomHeightPx = -1
        cachedTopRadiusHalfPx = -1
        cachedBottomRadiusHalfPx = -1
        cachedTopStrengthStep = -1
        cachedBottomStrengthStep = -1
        cachedRenderEffect = null
    }

    private fun clearBlurFilters() {
        cachedBlurRadiusHalfPx = -1
        cachedBlurLow?.let { runCatching { it.close() } }
        cachedBlurMid?.let { runCatching { it.close() } }
        cachedBlurHigh?.let { runCatching { it.close() } }
        cachedBlurLow = null
        cachedBlurMid = null
        cachedBlurHigh = null
    }
}

actual fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float,
    bottomHeightPx: Float,
    topMaxRadiusPx: Float,
    bottomMaxRadiusPx: Float,
    topStrengthProvider: (() -> Float)?,
    bottomStrengthProvider: (() -> Float)?,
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
        val topS = topStrengthProvider?.invoke() ?: 1f
        val bottomS = bottomStrengthProvider?.invoke() ?: 1f
        val resolved = cache.resolve(
            width = size.width,
            height = size.height,
            topHeightPx = safeTopH,
            bottomHeightPx = safeBottomH,
            topMaxRadiusPx = safeTopR,
            bottomMaxRadiusPx = safeBottomR,
            topStrengthFactor = topS,
            bottomStrengthFactor = bottomS,
        )
        clip = resolved != null
        renderEffect = resolved
    }
}

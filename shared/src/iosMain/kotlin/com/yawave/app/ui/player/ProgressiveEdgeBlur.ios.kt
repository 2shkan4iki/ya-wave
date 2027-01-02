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

private const val IOS_PROGRESSIVE_EDGE_BLUR_SHADER: String = """
uniform shader content;
uniform shader blur;
uniform float2 resolution;
uniform float topHeight;
uniform float bottomHeight;
uniform float topStrength;
uniform float bottomStrength;

half4 main(float2 fragCoord) {
    float safeHeight = max(resolution.y, 1.0);

    float tTop = 0.0;
    if (topHeight > 1.0 && topStrength > 0.001 && fragCoord.y < topHeight) {
        float u = 1.0 - clamp(fragCoord.y / topHeight, 0.0, 1.0);
        tTop = smoothstep(0.0, 0.85, u) * topStrength;
    }

    float tBottom = 0.0;
    if (bottomHeight > 1.0 && bottomStrength > 0.001 && fragCoord.y > safeHeight - bottomHeight) {
        float u = clamp((fragCoord.y - (safeHeight - bottomHeight)) / bottomHeight, 0.0, 1.0);
        tBottom = smoothstep(0.0, 0.85, u) * bottomStrength;
    }

    float t = clamp(max(tTop, tBottom), 0.0, 1.0);
    if (t <= 0.001) {
        return content.eval(fragCoord);
    }

    return mix(content.eval(fragCoord), blur.eval(fragCoord), half(t));
}
"""

private val cachedProgressiveEdgeBlurEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(IOS_PROGRESSIVE_EDGE_BLUR_SHADER) }.getOrNull()
}

private val EDGE_BLUR_SHADER_NAMES: Array<String> = arrayOf(
    "content",
    "blur",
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
    private var cachedTopStrengthStep: Int = -1
    private var cachedBottomStrengthStep: Int = -1
    private var cachedBlurRadiusHalfPx: Int = -1
    private var cachedBlur: ImageFilter? = null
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
        val qTopStrengthStep = (topStrength * 8f).roundToInt().coerceIn(0, 8)
        val qBottomStrengthStep = (bottomStrength * 8f).roundToInt().coerceIn(0, 8)
        if (qTopStrengthStep == 0 && qBottomStrengthStep == 0) {
            return null
        }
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
            if (cachedBlurRadiusHalfPx != maxRadiusHalfPx || cachedBlur == null) {
                clearBlurFilters()
                val qMaxRadius = (maxRadiusHalfPx / 2f).coerceAtLeast(0.5f)
                val maxSigma = (qMaxRadius * 0.55f).coerceAtLeast(0.5f)
                cachedBlur = ImageFilter.makeBlur(maxSigma, maxSigma, FilterTileMode.CLAMP, null, null)
                cachedBlurRadiusHalfPx = maxRadiusHalfPx
            }
            val blur = cachedBlur ?: return@runCatching null

            builder.uniform("resolution", widthPx.toFloat(), heightPx.toFloat())
            builder.uniform("topHeight", qTopHeight.toFloat())
            builder.uniform("bottomHeight", qBottomHeight.toFloat())
            builder.uniform("topStrength", qTopStrengthStep / 8f)
            builder.uniform("bottomStrength", qBottomStrengthStep / 8f)

            ImageFilter
                .makeRuntimeShader(
                    runtimeShaderBuilder = builder,
                    shaderNames = EDGE_BLUR_SHADER_NAMES,
                    inputs = arrayOf(null, blur),
                )
                .asComposeRenderEffect()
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
        cachedBlur?.let { runCatching { it.close() } }
        cachedBlur = null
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

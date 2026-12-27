package com.yawave.app.ui.player

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private const val BLUR_TO_SIGMA = 0.52f
private const val MIN_BLUR_SIGMA = 0.25f

private val SINGLE_CONTENT_SHADER_NAMES: Array<String> = arrayOf("content")

private val cachedOutgoingEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(DEPTH_DISSOLVE_OUTGOING_SHADER) }.getOrNull()
}

private val cachedHighlightBloomEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(DEPTH_DISSOLVE_HIGHLIGHT_BLOOM_SHADER) }.getOrNull()
}

private fun sanitizeUnit(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

private fun sanitizeSigma(blurRadiusPx: Float): Float =
    if (blurRadiusPx.isFinite()) (blurRadiusPx * BLUR_TO_SIGMA).coerceAtLeast(0f) else 0f

private fun sanitizeScale(scale: Float): Float =
    if (scale.isFinite()) scale else 1f

private class DepthBlurCache {
    private var cachedSigmaQ: Int = -1
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(sigma: Float): RenderEffect? {
        if (sigma <= MIN_BLUR_SIGMA) {
            cachedSigmaQ = -1
            cachedRenderEffect = null
            return null
        }
        val sigmaQ = (sigma * 4f).roundToInt().coerceAtLeast(1)
        if (cachedRenderEffect != null && cachedSigmaQ == sigmaQ) {
            return cachedRenderEffect
        }
        val qSigma = sigmaQ / 4f
        val next = runCatching {
            ImageFilter.makeBlur(qSigma, qSigma, FilterTileMode.CLAMP, null, null).asComposeRenderEffect()
        }.getOrNull()
        cachedSigmaQ = sigmaQ
        cachedRenderEffect = next
        return next
    }
}

private class DepthDissolveOutgoingCache(
    effect: RuntimeEffect,
) {
    private val builder = RuntimeShaderBuilder(effect)
    private var closed: Boolean = false
    private var cachedSigmaQ: Int = -1
    private var cachedDissolveQ: Int = -1
    private var cachedAlphaQ: Int = -1
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(
        sigma: Float,
        dissolve: Float,
        overallAlpha: Float,
    ): RenderEffect? {
        if (closed) return null
        val sigmaQ = if (sigma > MIN_BLUR_SIGMA) (sigma * 4f).roundToInt().coerceAtLeast(1) else 0
        val dissolveQ = (dissolve * 120f).roundToInt().coerceIn(0, 120)
        val alphaQ = (overallAlpha * 120f).roundToInt().coerceIn(0, 120)

        if (
            cachedRenderEffect != null &&
            cachedSigmaQ == sigmaQ &&
            cachedDissolveQ == dissolveQ &&
            cachedAlphaQ == alphaQ
        ) {
            return cachedRenderEffect
        }

        val next = runCatching {
            val blur = if (sigmaQ > 0) {
                val qSigma = sigmaQ / 4f
                ImageFilter.makeBlur(qSigma, qSigma, FilterTileMode.CLAMP, null, null)
            } else {
                null
            }
            try {
                builder.uniform("dissolve", dissolveQ / 120f)
                builder.uniform("overallAlpha", alphaQ / 120f)
                ImageFilter
                    .makeRuntimeShader(
                        runtimeShaderBuilder = builder,
                        shaderNames = SINGLE_CONTENT_SHADER_NAMES,
                        inputs = arrayOf<ImageFilter?>(blur),
                    )
                    .asComposeRenderEffect()
            } finally {
                blur?.close()
            }
        }.getOrNull()

        cachedSigmaQ = sigmaQ
        cachedDissolveQ = dissolveQ
        cachedAlphaQ = alphaQ
        cachedRenderEffect = next
        return next
    }

    fun close() {
        if (closed) return
        closed = true
        cachedSigmaQ = -1
        cachedDissolveQ = -1
        cachedAlphaQ = -1
        cachedRenderEffect = null
        runCatching { builder.close() }
    }
}

private class DepthDissolveHighlightBloomCache(
    effect: RuntimeEffect,
) {
    private val builder = RuntimeShaderBuilder(effect)
    private var closed: Boolean = false
    private var cachedSigmaQ: Int = -1
    private var cachedProgressQ: Int = -1
    private var cachedIntensityQ: Int = -1
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(
        sigma: Float,
        progress: Float,
        intensity: Float,
    ): RenderEffect? {
        if (closed) return null
        val sigmaQ = if (sigma > MIN_BLUR_SIGMA) (sigma * 4f).roundToInt().coerceAtLeast(1) else 0
        val progressQ = (progress * 120f).roundToInt().coerceIn(0, 120)
        val intensityQ = (intensity * 120f).roundToInt().coerceIn(0, 120)

        if (
            cachedRenderEffect != null &&
            cachedSigmaQ == sigmaQ &&
            cachedProgressQ == progressQ &&
            cachedIntensityQ == intensityQ
        ) {
            return cachedRenderEffect
        }

        val next = runCatching {
            val blur = if (sigmaQ > 0) {
                val qSigma = sigmaQ / 4f
                ImageFilter.makeBlur(qSigma, qSigma, FilterTileMode.CLAMP, null, null)
            } else {
                null
            }
            try {
                builder.uniform("progress", progressQ / 120f)
                builder.uniform("intensity", intensityQ / 120f)
                ImageFilter
                    .makeRuntimeShader(
                        runtimeShaderBuilder = builder,
                        shaderNames = SINGLE_CONTENT_SHADER_NAMES,
                        inputs = arrayOf<ImageFilter?>(blur),
                    )
                    .asComposeRenderEffect()
            } finally {
                blur?.close()
            }
        }.getOrNull()

        cachedSigmaQ = sigmaQ
        cachedProgressQ = progressQ
        cachedIntensityQ = intensityQ
        cachedRenderEffect = next
        return next
    }

    fun close() {
        if (closed) return
        closed = true
        cachedSigmaQ = -1
        cachedProgressQ = -1
        cachedIntensityQ = -1
        cachedRenderEffect = null
        runCatching { builder.close() }
    }
}

actual fun Modifier.depthDissolveOutgoingLayer(
    blurRadiusPxProvider: () -> Float,
    dissolveProvider: () -> Float,
    overallAlphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = composed {
    val effect = if (enabled) cachedOutgoingEffect else null
    val shaderCache = remember(effect) { effect?.let { DepthDissolveOutgoingCache(it) } }
    val blurCache = remember(enabled) { if (enabled) DepthBlurCache() else null }
    DisposableEffect(shaderCache) {
        onDispose { shaderCache?.close() }
    }

    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s

        val overallAlpha = sanitizeUnit(overallAlphaProvider())
        if (overallAlpha <= 0.001f) {
            alpha = 0f
            renderEffect = null
            return@graphicsLayer
        }

        if (!enabled) {
            alpha = overallAlpha
            renderEffect = null
            return@graphicsLayer
        }

        val sigma = sanitizeSigma(blurRadiusPxProvider())
        val dissolve = sanitizeUnit(dissolveProvider())
        if (dissolve <= 0.001f && sigma <= MIN_BLUR_SIGMA) {
            alpha = overallAlpha
            renderEffect = null
            return@graphicsLayer
        }

        val shaderEffect = shaderCache?.resolve(sigma, dissolve, overallAlpha)
        if (shaderEffect != null) {
            alpha = 1f
            renderEffect = shaderEffect
        } else {
            alpha = overallAlpha
            renderEffect = blurCache?.resolve(sigma)
        }
    }
}

actual fun Modifier.depthDissolveIncomingLayer(
    blurRadiusPxProvider: () -> Float,
    alphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = composed {
    val blurCache = remember(enabled) { if (enabled) DepthBlurCache() else null }

    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = sanitizeUnit(alphaProvider())
        renderEffect = if (enabled) {
            blurCache?.resolve(sanitizeSigma(blurRadiusPxProvider()))
        } else {
            null
        }
    }
}

actual fun Modifier.depthDissolveHighlightBloomLayer(
    blurRadiusPxProvider: () -> Float,
    progressProvider: () -> Float,
    intensityProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = composed {
    val effect = if (enabled) cachedHighlightBloomEffect else null
    val shaderCache = remember(effect) { effect?.let { DepthDissolveHighlightBloomCache(it) } }
    DisposableEffect(shaderCache) {
        onDispose { shaderCache?.close() }
    }

    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s

        val intensity = sanitizeUnit(intensityProvider())
        if (!enabled || shaderCache == null || intensity <= 0.002f) {
            alpha = 0f
            renderEffect = null
            return@graphicsLayer
        }

        val sigma = sanitizeSigma(blurRadiusPxProvider())
        val progress = sanitizeUnit(progressProvider())
        val shaderEffect = shaderCache.resolve(sigma, progress, intensity)
        if (shaderEffect != null) {
            alpha = 1f
            renderEffect = shaderEffect
        } else {
            alpha = 0f
            renderEffect = null
        }
    }
}

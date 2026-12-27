package com.yawave.app.ui.player

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt

private const val BLUR_TO_SIGMA = 0.52f
private const val MIN_BLUR_SIGMA = 0.25f

private fun sanitizeUnit(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

private fun sanitizeSigma(blurRadiusPx: Float): Float =
    if (blurRadiusPx.isFinite()) (blurRadiusPx * BLUR_TO_SIGMA).coerceAtLeast(0f) else 0f

private fun sanitizeScale(scale: Float): Float =
    if (scale.isFinite()) scale else 1f

@RequiresApi(Build.VERSION_CODES.S)
private class AndroidDepthBlurCache {
    private var cachedSigmaQ: Int = -1
    private var cachedRenderEffect: ComposeRenderEffect? = null

    fun resolve(sigma: Float): ComposeRenderEffect? {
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
            RenderEffect
                .createBlurEffect(qSigma, qSigma, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
        }.getOrNull()
        cachedSigmaQ = sigmaQ
        cachedRenderEffect = next
        return next
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidDepthDissolveOutgoingCache {
    private val shader: RuntimeShader? = runCatching {
        RuntimeShader(DEPTH_DISSOLVE_OUTGOING_SHADER)
    }.getOrNull()
    private var failed: Boolean = shader == null
    private var cachedSigmaQ: Int = -1
    private var cachedDissolveQ: Int = -1
    private var cachedAlphaQ: Int = -1
    private var cachedRenderEffect: ComposeRenderEffect? = null

    fun resolve(
        sigma: Float,
        dissolve: Float,
        overallAlpha: Float,
    ): ComposeRenderEffect? {
        val activeShader = shader ?: return null
        if (failed) return null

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
            activeShader.setFloatUniform("dissolve", dissolveQ / 120f)
            activeShader.setFloatUniform("overallAlpha", alphaQ / 120f)
            val shaderEffect = RenderEffect.createRuntimeShaderEffect(activeShader, "content")
            val combined = if (sigmaQ > 0) {
                val qSigma = sigmaQ / 4f
                val blurEffect = RenderEffect.createBlurEffect(qSigma, qSigma, Shader.TileMode.CLAMP)
                RenderEffect.createChainEffect(shaderEffect, blurEffect)
            } else {
                shaderEffect
            }
            combined.asComposeRenderEffect()
        }.getOrElse {
            failed = true
            null
        }

        cachedSigmaQ = sigmaQ
        cachedDissolveQ = dissolveQ
        cachedAlphaQ = alphaQ
        cachedRenderEffect = next
        return next
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidDepthDissolveHighlightBloomCache {
    private val shader: RuntimeShader? = runCatching {
        RuntimeShader(DEPTH_DISSOLVE_HIGHLIGHT_BLOOM_SHADER)
    }.getOrNull()
    private var failed: Boolean = shader == null
    private var cachedSigmaQ: Int = -1
    private var cachedProgressQ: Int = -1
    private var cachedIntensityQ: Int = -1
    private var cachedRenderEffect: ComposeRenderEffect? = null

    fun resolve(
        sigma: Float,
        progress: Float,
        intensity: Float,
    ): ComposeRenderEffect? {
        val activeShader = shader ?: return null
        if (failed) return null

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
            activeShader.setFloatUniform("progress", progressQ / 120f)
            activeShader.setFloatUniform("intensity", intensityQ / 120f)
            val shaderEffect = RenderEffect.createRuntimeShaderEffect(activeShader, "content")
            val combined = if (sigmaQ > 0) {
                val qSigma = sigmaQ / 4f
                val blurEffect = RenderEffect.createBlurEffect(qSigma, qSigma, Shader.TileMode.CLAMP)
                RenderEffect.createChainEffect(shaderEffect, blurEffect)
            } else {
                shaderEffect
            }
            combined.asComposeRenderEffect()
        }.getOrElse {
            failed = true
            null
        }

        cachedSigmaQ = sigmaQ
        cachedProgressQ = progressQ
        cachedIntensityQ = intensityQ
        cachedRenderEffect = next
        return next
    }
}

actual fun Modifier.depthDissolveOutgoingLayer(
    blurRadiusPxProvider: () -> Float,
    dissolveProvider: () -> Float,
    overallAlphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = when {
    !enabled -> graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = sanitizeUnit(overallAlphaProvider())
        renderEffect = null
    }
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> depthDissolveOutgoingApi33(
        blurRadiusPxProvider = blurRadiusPxProvider,
        dissolveProvider = dissolveProvider,
        overallAlphaProvider = overallAlphaProvider,
        scaleProvider = scaleProvider,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> depthDissolveOutgoingApi31(
        blurRadiusPxProvider = blurRadiusPxProvider,
        overallAlphaProvider = overallAlphaProvider,
        scaleProvider = scaleProvider,
    )
    else -> graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = sanitizeUnit(overallAlphaProvider())
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.depthDissolveOutgoingApi33(
    blurRadiusPxProvider: () -> Float,
    dissolveProvider: () -> Float,
    overallAlphaProvider: () -> Float,
    scaleProvider: () -> Float,
): Modifier = composed {
    val shaderCache = remember { AndroidDepthDissolveOutgoingCache() }
    val blurCache = remember { AndroidDepthBlurCache() }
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

        val sigma = sanitizeSigma(blurRadiusPxProvider())
        val dissolve = sanitizeUnit(dissolveProvider())
        if (dissolve <= 0.001f && sigma <= MIN_BLUR_SIGMA) {
            alpha = overallAlpha
            renderEffect = null
            return@graphicsLayer
        }

        val shaderEffect = shaderCache.resolve(sigma, dissolve, overallAlpha)
        if (shaderEffect != null) {
            alpha = 1f
            renderEffect = shaderEffect
        } else {
            alpha = overallAlpha
            renderEffect = blurCache.resolve(sigma)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.depthDissolveOutgoingApi31(
    blurRadiusPxProvider: () -> Float,
    overallAlphaProvider: () -> Float,
    scaleProvider: () -> Float,
): Modifier = composed {
    val blurCache = remember { AndroidDepthBlurCache() }
    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s

        val overallAlpha = sanitizeUnit(overallAlphaProvider())
        alpha = overallAlpha
        renderEffect = if (overallAlpha <= 0.001f) {
            null
        } else {
            blurCache.resolve(sanitizeSigma(blurRadiusPxProvider()))
        }
    }
}

actual fun Modifier.depthDissolveIncomingLayer(
    blurRadiusPxProvider: () -> Float,
    alphaProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    depthDissolveIncomingApi31(
        blurRadiusPxProvider = blurRadiusPxProvider,
        alphaProvider = alphaProvider,
        scaleProvider = scaleProvider,
    )
} else {
    graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = sanitizeUnit(alphaProvider())
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.depthDissolveIncomingApi31(
    blurRadiusPxProvider: () -> Float,
    alphaProvider: () -> Float,
    scaleProvider: () -> Float,
): Modifier = composed {
    val blurCache = remember { AndroidDepthBlurCache() }
    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = sanitizeUnit(alphaProvider())
        renderEffect = blurCache.resolve(sanitizeSigma(blurRadiusPxProvider()))
    }
}

actual fun Modifier.depthDissolveHighlightBloomLayer(
    blurRadiusPxProvider: () -> Float,
    progressProvider: () -> Float,
    intensityProvider: () -> Float,
    scaleProvider: () -> Float,
    enabled: Boolean,
): Modifier = when {
    !enabled -> graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        alpha = 0f
        renderEffect = null
    }
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> depthDissolveHighlightBloomApi33(
        blurRadiusPxProvider = blurRadiusPxProvider,
        progressProvider = progressProvider,
        intensityProvider = intensityProvider,
        scaleProvider = scaleProvider,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> depthDissolveHighlightBloomApi31(
        blurRadiusPxProvider = blurRadiusPxProvider,
        intensityProvider = intensityProvider,
        scaleProvider = scaleProvider,
    )
    else -> graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s
        val intensity = sanitizeUnit(intensityProvider())
        alpha = if (intensity <= 0.002f) 0f else (intensity * 0.35f).coerceIn(0f, 0.35f)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.depthDissolveHighlightBloomApi33(
    blurRadiusPxProvider: () -> Float,
    progressProvider: () -> Float,
    intensityProvider: () -> Float,
    scaleProvider: () -> Float,
): Modifier = composed {
    val shaderCache = remember { AndroidDepthDissolveHighlightBloomCache() }
    val blurCache = remember { AndroidDepthBlurCache() }
    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s

        val intensity = sanitizeUnit(intensityProvider())
        if (intensity <= 0.002f) {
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
            alpha = (intensity * 0.35f).coerceIn(0f, 0.35f)
            renderEffect = blurCache.resolve(sigma)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.depthDissolveHighlightBloomApi31(
    blurRadiusPxProvider: () -> Float,
    intensityProvider: () -> Float,
    scaleProvider: () -> Float,
): Modifier = composed {
    val blurCache = remember { AndroidDepthBlurCache() }
    this.graphicsLayer {
        val s = sanitizeScale(scaleProvider())
        scaleX = s
        scaleY = s

        val intensity = sanitizeUnit(intensityProvider())
        if (intensity <= 0.002f) {
            alpha = 0f
            renderEffect = null
        } else {
            alpha = (intensity * 0.35f).coerceIn(0f, 0.35f)
            renderEffect = blurCache.resolve(sanitizeSigma(blurRadiusPxProvider()))
        }
    }
}

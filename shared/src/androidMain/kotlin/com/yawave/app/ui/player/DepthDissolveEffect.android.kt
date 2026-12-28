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
private const val MIN_BLUR_SIGMA = 0.06f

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
        val sigmaQ = (sigma * 16f).roundToInt().coerceAtLeast(1)
        if (cachedRenderEffect != null && cachedSigmaQ == sigmaQ) {
            return cachedRenderEffect
        }
        val qSigma = sigmaQ / 16f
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

        val sigmaQ = if (sigma > MIN_BLUR_SIGMA) (sigma * 16f).roundToInt().coerceAtLeast(1) else 0
        val dissolveQ = (dissolve * 200f).roundToInt().coerceIn(0, 200)
        val alphaQ = (overallAlpha * 200f).roundToInt().coerceIn(0, 200)

        if (
            cachedRenderEffect != null &&
            cachedSigmaQ == sigmaQ &&
            cachedDissolveQ == dissolveQ &&
            cachedAlphaQ == alphaQ
        ) {
            return cachedRenderEffect
        }

        val next = runCatching {
            activeShader.setFloatUniform("dissolve", dissolveQ / 200f)
            activeShader.setFloatUniform("overallAlpha", alphaQ / 200f)
            val shaderEffect = RenderEffect.createRuntimeShaderEffect(activeShader, "content")
            val combined = if (sigmaQ > 0) {
                val qSigma = sigmaQ / 16f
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

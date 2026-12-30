package com.yawave.app.ui.player

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val cachedProgressiveBlurEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BOTTOM_BLUR_SHADER) }.getOrNull()
}

private class ProgressiveBottomBlurCache(
    effect: RuntimeEffect,
) {
    private val builder = RuntimeShaderBuilder(effect)
    private var closed: Boolean = false
    private var cachedWidthPx: Int = -1
    private var cachedHeightPx: Int = -1
    private var cachedStartMilli: Int = -1
    private var cachedRadiusHalfPx: Int = -1
    private var cachedRenderEffect: RenderEffect? = null

    fun resolve(
        width: Float,
        height: Float,
        clampedStart: Float,
        safeRadius: Float,
    ): RenderEffect? {
        if (closed) return null
        if (
            !width.isFinite() ||
            !height.isFinite() ||
            !clampedStart.isFinite() ||
            !safeRadius.isFinite() ||
            width <= 0f ||
            height <= 0f ||
            safeRadius <= 0.5f
        ) {
            cachedWidthPx = -1
            cachedHeightPx = -1
            cachedStartMilli = -1
            cachedRadiusHalfPx = -1
            cachedRenderEffect = null
            return null
        }
        val widthPx = width.roundToInt().coerceAtLeast(1)
        val heightPx = height.roundToInt().coerceAtLeast(1)
        val startMilli = (clampedStart * 1000f).roundToInt()
        val radiusHalfPx = (safeRadius * 2f).roundToInt()
        if (
            cachedRenderEffect != null &&
            cachedWidthPx == widthPx &&
            cachedHeightPx == heightPx &&
            cachedStartMilli == startMilli &&
            cachedRadiusHalfPx == radiusHalfPx
        ) {
            return cachedRenderEffect
        }
        val next = runCatching {
            builder.uniform("resolution", widthPx.toFloat(), heightPx.toFloat())
            builder.uniform("startYFraction", startMilli / 1000f)
            builder.uniform("maxRadius", radiusHalfPx / 2f)
            ImageFilter
                .makeRuntimeShader(builder, "content", null)
                .asComposeRenderEffect()
        }.getOrNull()
        cachedWidthPx = widthPx
        cachedHeightPx = heightPx
        cachedStartMilli = startMilli
        cachedRadiusHalfPx = radiusHalfPx
        cachedRenderEffect = next
        return next
    }

    fun close() {
        if (closed) return
        closed = true
        cachedWidthPx = -1
        cachedHeightPx = -1
        cachedStartMilli = -1
        cachedRadiusHalfPx = -1
        cachedRenderEffect = null
        runCatching { builder.close() }
    }
}

actual fun Modifier.progressiveBottomBlur(
    startYFraction: Float,
    maxRadiusPx: Float,
): Modifier = composed {
    val effect = cachedProgressiveBlurEffect ?: return@composed this
    val cache = remember(effect) { ProgressiveBottomBlurCache(effect) }
    DisposableEffect(cache) {
        onDispose { cache.close() }
    }
    val clampedStart = startYFraction.coerceIn(0f, 0.999f)
    val safeRadius = maxRadiusPx.coerceAtLeast(0f)

    this.graphicsLayer {
        renderEffect = cache.resolve(size.width, size.height, clampedStart, safeRadius)
    }
}

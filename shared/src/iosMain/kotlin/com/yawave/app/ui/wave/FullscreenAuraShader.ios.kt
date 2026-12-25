package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import kotlin.math.ceil
import org.jetbrains.skia.IRect
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader

private const val DOWNSCALE_THRESHOLD_PX = 320f
private const val DOWNSCALE_FACTOR = 0.42f
private const val DOWNSCALE_MIN_PX = 128f
private const val DOWNSCALE_MAX_PX = 512f

private class SkiaFullscreenAuraGpuShader(
    effect: RuntimeEffect,
) : FullscreenAuraGpuShader {
    private val builder = RuntimeShaderBuilder(effect)
    private val paint = Paint()

    private fun buildSkiaShader(
        centerX: Float,
        centerY: Float,
        side: Float,
        time: Float,
        beat: Float,
        opacity: Float,
        colorTop: Color,
        colorMid: Color,
        colorBot: Color,
        topFadeStartY: Float,
        topFadeEndY: Float,
    ): Shader {
        builder.uniform("uCenter", centerX, centerY)
        builder.uniform("uSide", side)
        builder.uniform("uTime", time)
        builder.uniform("uBeat", beat)
        builder.uniform("uOpacity", opacity)
        builder.uniform("uColorTop", colorTop.red, colorTop.green, colorTop.blue)
        builder.uniform("uColorMid", colorMid.red, colorMid.green, colorMid.blue)
        builder.uniform("uColorBot", colorBot.red, colorBot.green, colorBot.blue)
        builder.uniform("uVerticalMask", topFadeStartY, topFadeEndY)
        return builder.makeShader()
    }

    override fun draw(
        scope: DrawScope,
        centerX: Float,
        centerY: Float,
        side: Float,
        time: Float,
        beat: Float,
        opacity: Float,
        colorTop: Color,
        colorMid: Color,
        colorBot: Color,
        topFadeStartY: Float,
        topFadeEndY: Float,
    ) {
        val canvasW = scope.size.width
        val canvasH = scope.size.height
        if (canvasW <= 0f || canvasH <= 0f) return

        val dstRect = Rect.makeWH(canvasW, canvasH)
        val maxDim = maxOf(canvasW, canvasH)
        if (maxDim > DOWNSCALE_THRESHOLD_PX) {
            val renderScale = minOf(DOWNSCALE_FACTOR, DOWNSCALE_MAX_PX / maxDim)
                .coerceAtLeast(DOWNSCALE_MIN_PX / maxDim)
            val offW = ceil(canvasW * renderScale).toInt().coerceAtLeast(1)
            val offH = ceil(canvasH * renderScale).toInt().coerceAtLeast(1)
            val skiaShader = buildSkiaShader(
                centerX = centerX * renderScale,
                centerY = centerY * renderScale,
                side = side * renderScale,
                time = time,
                beat = beat,
                opacity = opacity,
                colorTop = colorTop,
                colorMid = colorMid,
                colorBot = colorBot,
                topFadeStartY = topFadeStartY * renderScale,
                topFadeEndY = topFadeEndY * renderScale,
            )
            var shaderFilter: ImageFilter? = null
            var upscaleFilter: ImageFilter? = null
            try {
                shaderFilter = ImageFilter.makeShader(
                    shader = skiaShader,
                    dither = false,
                    crop = IRect.makeWH(offW, offH),
                )
                val invScale = 1f / renderScale
                val matrix = Matrix33.makeTranslate(0f, 0f)
                    .makePreScale(invScale, invScale)
                upscaleFilter = ImageFilter.makeMatrixTransform(
                    matrix = matrix,
                    mode = SamplingMode.LINEAR,
                    input = shaderFilter,
                )
                paint.shader = null
                paint.imageFilter = upscaleFilter
                scope.drawIntoCanvas { canvas ->
                    canvas.skiaCanvas.drawRect(dstRect, paint)
                }
            } finally {
                paint.imageFilter = null
                upscaleFilter?.close()
                shaderFilter?.close()
                skiaShader.close()
            }
        } else {
            val skiaShader = buildSkiaShader(
                centerX = centerX,
                centerY = centerY,
                side = side,
                time = time,
                beat = beat,
                opacity = opacity,
                colorTop = colorTop,
                colorMid = colorMid,
                colorBot = colorBot,
                topFadeStartY = topFadeStartY,
                topFadeEndY = topFadeEndY,
            )
            try {
                paint.imageFilter = null
                paint.shader = skiaShader
                scope.drawIntoCanvas { canvas ->
                    canvas.skiaCanvas.drawRect(dstRect, paint)
                }
            } finally {
                paint.shader = null
                skiaShader.close()
            }
        }
    }
}

private val cachedFullscreenAuraRuntimeEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(FULLSCREEN_AURA_SKSL) }.getOrNull()
}

actual fun createFullscreenAuraGpuShader(): FullscreenAuraGpuShader? {
    val effect = cachedFullscreenAuraRuntimeEffect ?: return null
    return SkiaFullscreenAuraGpuShader(effect)
}

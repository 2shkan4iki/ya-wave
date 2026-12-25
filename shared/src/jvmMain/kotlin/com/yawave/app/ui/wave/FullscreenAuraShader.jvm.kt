package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Shader

internal class SkiaFullscreenAuraGpuShader(
    effect: RuntimeEffect,
) : FullscreenAuraGpuShader {
    private val builder = RuntimeShaderBuilder(effect)
    private val paint = Paint()

    internal fun buildSkiaShader(
        centerX: Float,
        centerY: Float,
        side: Float,
        time: Float,
        beat: Float,
        opacity: Float,
        colorTop: Color,
        colorMid: Color,
        colorBot: Color,
        topFadeStartY: Float = 0f,
        topFadeEndY: Float = 0f,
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
        paint.shader = skiaShader
        try {
            scope.drawIntoCanvas { canvas ->
                canvas.skiaCanvas.drawRect(
                    Rect.makeWH(scope.size.width, scope.size.height),
                    paint,
                )
            }
        } finally {
            paint.shader = null
            skiaShader.close()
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

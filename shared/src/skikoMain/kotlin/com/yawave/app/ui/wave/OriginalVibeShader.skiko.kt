package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Shader

private const val VIBE_DOWNSCALE_FACTOR = 0.45f

internal class SkiaOriginalVibeGpuShader(
    effect: RuntimeEffect,
) : OriginalVibeGpuShader {
    private val builder = RuntimeShaderBuilder(effect)
    private val paint = Paint()
    private var closed: Boolean = false

    internal fun buildSkiaShader(
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float = 0.8f,
    ): Shader {
        builder.uniform("uCenter", centerX, centerY)
        builder.uniform("uSide", side)
        builder.uniform("uTime", uniforms.time)
        builder.uniform("uOpacity", opacity)
        builder.uniform("uAudio", uniforms.audio[0], uniforms.audio[1], uniforms.audio[2])
        builder.uniform("uReact", uniforms.react[0], uniforms.react[1], uniforms.react[2])
        val c = uniforms.colors
        builder.uniform("uColor0", c[0], c[1], c[2])
        builder.uniform("uColor1", c[3], c[4], c[5])
        builder.uniform("uColor2", c[6], c[7], c[8])
        builder.uniform("uColor3", c[9], c[10], c[11])
        builder.uniform("uColor4", c[12], c[13], c[14])
        builder.uniform("uColor5", c[15], c[16], c[17])
        return builder.makeShader()
    }

    internal fun drawOnCanvas(
        canvas: Canvas,
        canvasW: Float,
        canvasH: Float,
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float = 0.8f,
    ) {
        if (closed) return
        val bounds = computeVibeBoundingRect(canvasW, canvasH, centerX, centerY, side, uniforms)
        if (bounds.isEmpty) return

        drawSkiaShader(
            canvas = canvas,
            paint = paint,
            boundsLeft = bounds.left,
            boundsTop = bounds.top,
            boundsWidth = bounds.width,
            boundsHeight = bounds.height,
            downscaleLargeCanvas = true,
            downscaleFactor = VIBE_DOWNSCALE_FACTOR,
        ) { downscaled, renderScale ->
            if (downscaled) {
                buildSkiaShader(
                    uniforms = uniforms,
                    centerX = (centerX - bounds.left) * renderScale,
                    centerY = (centerY - bounds.top) * renderScale,
                    side = side * renderScale,
                    opacity = opacity,
                )
            } else {
                buildSkiaShader(uniforms, centerX, centerY, side, opacity)
            }
        }
    }

    override fun draw(
        scope: DrawScope,
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float,
    ) {
        if (closed) return
        scope.drawIntoCanvas { canvas ->
            drawOnCanvas(
                canvas = canvas.skiaCanvas,
                canvasW = scope.size.width,
                canvasH = scope.size.height,
                uniforms = uniforms,
                centerX = centerX,
                centerY = centerY,
                side = side,
                opacity = opacity,
            )
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { builder.close() }
        runCatching { paint.close() }
    }
}

private val cachedVibeRuntimeEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(ORIGINAL_VIBE_SKSL) }.getOrNull()
}

actual fun createOriginalVibeGpuShader(): OriginalVibeGpuShader? {
    val effect = cachedVibeRuntimeEffect ?: return null
    return SkiaOriginalVibeGpuShader(effect)
}

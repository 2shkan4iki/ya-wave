package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import kotlin.math.ceil
import org.jetbrains.skia.Canvas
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
private const val DOWNSCALE_FACTOR = 0.45f
private const val DOWNSCALE_MIN_PX = 128f
private const val DOWNSCALE_MAX_PX = 512f

internal class SkiaOriginalVibeGpuShader(
    effect: RuntimeEffect,
) : OriginalVibeGpuShader {
    private val builder = RuntimeShaderBuilder(effect)
    private val paint = Paint()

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
        val bounds = computeVibeBoundingRect(canvasW, canvasH, centerX, centerY, side, uniforms)
        if (bounds.isEmpty) return

        val dstRect = Rect.makeLTRB(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val maxDim = maxOf(bounds.width, bounds.height)
        if (maxDim > DOWNSCALE_THRESHOLD_PX) {
            val renderScale = minOf(DOWNSCALE_FACTOR, DOWNSCALE_MAX_PX / maxDim)
                .coerceAtLeast(DOWNSCALE_MIN_PX / maxDim)
            val offW = ceil(bounds.width * renderScale).toInt().coerceAtLeast(1)
            val offH = ceil(bounds.height * renderScale).toInt().coerceAtLeast(1)
            val skiaShader = buildSkiaShader(
                uniforms = uniforms,
                centerX = (centerX - bounds.left) * renderScale,
                centerY = (centerY - bounds.top) * renderScale,
                side = side * renderScale,
                opacity = opacity,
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
                val matrix = Matrix33.makeTranslate(bounds.left, bounds.top)
                    .makePreScale(invScale, invScale)
                upscaleFilter = ImageFilter.makeMatrixTransform(
                    matrix = matrix,
                    mode = SamplingMode.LINEAR,
                    input = shaderFilter,
                )
                paint.shader = null
                paint.imageFilter = upscaleFilter
                canvas.drawRect(dstRect, paint)
            } finally {
                paint.imageFilter = null
                upscaleFilter?.close()
                shaderFilter?.close()
                skiaShader.close()
            }
        } else {
            val skiaShader = buildSkiaShader(uniforms, centerX, centerY, side, opacity)
            try {
                paint.imageFilter = null
                paint.shader = skiaShader
                canvas.drawRect(dstRect, paint)
            } finally {
                paint.shader = null
                skiaShader.close()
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
}

private val cachedVibeRuntimeEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(ORIGINAL_VIBE_SKSL) }.getOrNull()
}

actual fun createOriginalVibeGpuShader(): OriginalVibeGpuShader? {
    val effect = cachedVibeRuntimeEffect ?: return null
    return SkiaOriginalVibeGpuShader(effect)
}

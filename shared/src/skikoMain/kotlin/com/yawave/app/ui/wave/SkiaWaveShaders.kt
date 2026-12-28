package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.Color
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
private const val DOWNSCALE_MIN_PX = 128f
private const val DOWNSCALE_MAX_PX = 512f
private const val FULLSCREEN_AURA_DOWNSCALE_FACTOR = 0.42f

internal fun drawSkiaShader(
    canvas: Canvas,
    paint: Paint,
    boundsLeft: Float,
    boundsTop: Float,
    boundsWidth: Float,
    boundsHeight: Float,
    downscaleLargeCanvas: Boolean,
    downscaleFactor: Float,
    buildShader: (downscaled: Boolean, renderScale: Float) -> Shader,
) {
    if (boundsWidth <= 0f || boundsHeight <= 0f) return
    val dstRect = Rect.makeLTRB(
        boundsLeft,
        boundsTop,
        boundsLeft + boundsWidth,
        boundsTop + boundsHeight,
    )
    val maxDim = maxOf(boundsWidth, boundsHeight)
    if (downscaleLargeCanvas && maxDim > DOWNSCALE_THRESHOLD_PX) {
        val renderScale = minOf(downscaleFactor, DOWNSCALE_MAX_PX / maxDim)
            .coerceAtLeast(DOWNSCALE_MIN_PX / maxDim)
        val offW = ceil(boundsWidth * renderScale).toInt().coerceAtLeast(1)
        val offH = ceil(boundsHeight * renderScale).toInt().coerceAtLeast(1)
        val skiaShader = buildShader(true, renderScale)
        var shaderFilter: ImageFilter? = null
        var upscaleFilter: ImageFilter? = null
        try {
            shaderFilter = ImageFilter.makeShader(
                shader = skiaShader,
                dither = false,
                crop = IRect.makeWH(offW, offH),
            )
            val invScale = 1f / renderScale
            val matrix = Matrix33.makeTranslate(boundsLeft, boundsTop)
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
        val skiaShader = buildShader(false, 1f)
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

internal class SkiaFullscreenAuraGpuShader(
    effect: RuntimeEffect,
    private val downscaleLargeCanvas: Boolean = false,
) : FullscreenAuraGpuShader {
    private val builder = RuntimeShaderBuilder(effect)
    private val paint = Paint()
    private var closed: Boolean = false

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
        if (closed) return
        val canvasW = scope.size.width
        val canvasH = scope.size.height
        if (canvasW <= 0f || canvasH <= 0f) return
        scope.drawIntoCanvas { canvas ->
            drawSkiaShader(
                canvas = canvas.skiaCanvas,
                paint = paint,
                boundsLeft = 0f,
                boundsTop = 0f,
                boundsWidth = canvasW,
                boundsHeight = canvasH,
                downscaleLargeCanvas = downscaleLargeCanvas,
                downscaleFactor = FULLSCREEN_AURA_DOWNSCALE_FACTOR,
            ) { _, renderScale ->
                buildSkiaShader(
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
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { builder.close() }
        runCatching { paint.close() }
    }
}

private val cachedFullscreenAuraRuntimeEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(FULLSCREEN_AURA_SKSL) }.getOrNull()
}

internal fun createSkiaFullscreenAuraGpuShader(
    downscaleLargeCanvas: Boolean,
): FullscreenAuraGpuShader? {
    val effect = cachedFullscreenAuraRuntimeEffect ?: return null
    return SkiaFullscreenAuraGpuShader(effect, downscaleLargeCanvas = downscaleLargeCanvas)
}

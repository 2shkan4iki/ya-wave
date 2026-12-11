package com.yawave.app.ui.wave

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Shader

internal class SkiaOriginalVibeGpuShader(
    effect: RuntimeEffect,
) : OriginalVibeGpuShader {
    private val builder = RuntimeShaderBuilder(effect)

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

    override fun draw(
        scope: DrawScope,
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float,
    ) {
        val skiaShader = buildSkiaShader(uniforms, centerX, centerY, side, opacity)
        val paint = Paint().apply { shader = skiaShader }
        try {
            scope.drawIntoCanvas { canvas ->
                canvas.skiaCanvas.drawRect(
                    Rect.makeWH(scope.size.width, scope.size.height),
                    paint,
                )
            }
        } finally {
            paint.close()
            skiaShader.close()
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

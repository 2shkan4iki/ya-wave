package com.yawave.app.ui.wave

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidOriginalVibeGpuShader(
    private val shader: RuntimeShader,
) : OriginalVibeGpuShader {
    private val brush = ShaderBrush(shader)

    override fun draw(
        scope: DrawScope,
        uniforms: VibeUniforms,
        centerX: Float,
        centerY: Float,
        side: Float,
        opacity: Float,
    ) {
        val bounds = computeVibeBoundingRect(
            canvasW = scope.size.width,
            canvasH = scope.size.height,
            centerX = centerX,
            centerY = centerY,
            side = side,
            uniforms = uniforms,
        )
        if (bounds.isEmpty) return

        shader.setFloatUniform("uCenter", centerX, centerY)
        shader.setFloatUniform("uSide", side)
        shader.setFloatUniform("uTime", uniforms.time)
        shader.setFloatUniform("uOpacity", opacity)
        shader.setFloatUniform("uAudio", uniforms.audio[0], uniforms.audio[1], uniforms.audio[2])
        shader.setFloatUniform("uReact", uniforms.react[0], uniforms.react[1], uniforms.react[2])
        val c = uniforms.colors
        shader.setFloatUniform("uColor0", c[0], c[1], c[2])
        shader.setFloatUniform("uColor1", c[3], c[4], c[5])
        shader.setFloatUniform("uColor2", c[6], c[7], c[8])
        shader.setFloatUniform("uColor3", c[9], c[10], c[11])
        shader.setFloatUniform("uColor4", c[12], c[13], c[14])
        shader.setFloatUniform("uColor5", c[15], c[16], c[17])
        scope.drawRect(
            brush = brush,
            topLeft = Offset(bounds.left, bounds.top),
            size = Size(bounds.width, bounds.height),
        )
    }
}

actual fun createOriginalVibeGpuShader(): OriginalVibeGpuShader? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return runCatching {
        AndroidOriginalVibeGpuShader(RuntimeShader(ORIGINAL_VIBE_SKSL))
    }.getOrNull()
}

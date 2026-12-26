package com.yawave.app.ui.wave

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidFullscreenAuraGpuShader(
    private val shader: RuntimeShader,
) : FullscreenAuraGpuShader {
    private val brush = ShaderBrush(shader)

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
        shader.setFloatUniform("uCenter", centerX, centerY)
        shader.setFloatUniform("uSide", side)
        shader.setFloatUniform("uTime", time)
        shader.setFloatUniform("uBeat", beat)
        shader.setFloatUniform("uOpacity", opacity)
        shader.setFloatUniform("uColorTop", colorTop.red, colorTop.green, colorTop.blue)
        shader.setFloatUniform("uColorMid", colorMid.red, colorMid.green, colorMid.blue)
        shader.setFloatUniform("uColorBot", colorBot.red, colorBot.green, colorBot.blue)
        shader.setFloatUniform("uVerticalMask", topFadeStartY, topFadeEndY)
        scope.drawRect(brush = brush)
    }
}

actual fun createFullscreenAuraGpuShader(): FullscreenAuraGpuShader? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return runCatching {
        AndroidFullscreenAuraGpuShader(RuntimeShader(FULLSCREEN_AURA_SKSL))
    }.getOrNull()
}

package com.yawave.app.ui.player

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val cachedProgressiveBlurEffect: RuntimeEffect? by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BOTTOM_BLUR_SHADER) }.getOrNull()
}

actual fun Modifier.progressiveBottomBlur(
    startYFraction: Float,
    maxRadiusPx: Float,
): Modifier = composed {
    val effect = cachedProgressiveBlurEffect ?: return@composed this
    val builder = remember(effect) { RuntimeShaderBuilder(effect) }
    val clampedStart = startYFraction.coerceIn(0f, 0.999f)
    val safeRadius = maxRadiusPx.coerceAtLeast(0f)

    this.graphicsLayer {
        clip = true
        if (size.width > 0f && size.height > 0f && safeRadius > 0f) {
            renderEffect = runCatching {
                builder.uniform("resolution", size.width, size.height)
                builder.uniform("startYFraction", clampedStart)
                builder.uniform("maxRadius", safeRadius)
                ImageFilter
                    .makeRuntimeShader(builder, "content", null)
                    .asComposeRenderEffect()
            }.getOrNull()
        } else {
            renderEffect = null
        }
    }
}

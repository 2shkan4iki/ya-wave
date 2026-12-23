package com.yawave.app.ui.player

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

actual fun Modifier.progressiveBottomBlur(
    startYFraction: Float,
    maxRadiusPx: Float,
): Modifier = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
        progressiveBottomBlurApi33(startYFraction, maxRadiusPx)
    }
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        progressiveBottomBlurApi31(startYFraction, maxRadiusPx)
    }
    else -> {
        progressiveBottomBlurLegacy(startYFraction)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.progressiveBottomBlurApi33(
    startYFraction: Float,
    maxRadiusPx: Float,
): Modifier = composed {
    val shader = remember {
        runCatching { RuntimeShader(PROGRESSIVE_BOTTOM_BLUR_SHADER) }.getOrNull()
    }
    if (shader == null) {
        this
    } else {
        val clampedStart = startYFraction.coerceIn(0f, 0.999f)
        val safeRadius = maxRadiusPx.coerceAtLeast(0f)
        this.graphicsLayer {
            clip = true
            if (size.width > 0f && size.height > 0f && safeRadius > 0f) {
                shader.setFloatUniform("resolution", size.width, size.height)
                shader.setFloatUniform("startYFraction", clampedStart)
                shader.setFloatUniform("maxRadius", safeRadius)
                renderEffect = RenderEffect
                    .createRuntimeShaderEffect(shader, "content")
                    .asComposeRenderEffect()
            } else {
                renderEffect = null
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.progressiveBottomBlurApi31(
    startYFraction: Float,
    maxRadiusPx: Float,
): Modifier = composed {
    val safeRadius = maxRadiusPx.coerceAtLeast(0f)
    if (safeRadius <= 0f) {
        this
    } else {
        val clampedStart = startYFraction.coerceIn(0f, 0.999f)
        val sourceLayer = rememberGraphicsLayer()
        val blurredLayer = rememberGraphicsLayer()
        val blurEffect = remember(safeRadius) {
            val radius = safeRadius.coerceAtLeast(1f)
            RenderEffect
                .createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
        }
        val maskBrush = remember(clampedStart) {
            Brush.verticalGradient(
                0f to Color.Transparent,
                clampedStart to Color.Transparent,
                1f to Color.Black,
            )
        }
        val offscreenPaint = remember { Paint() }

        this.drawWithContent {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) {
                drawContent()
                return@drawWithContent
            }

            sourceLayer.record {
                this@drawWithContent.drawContent()
            }
            drawLayer(sourceLayer)

            blurredLayer.renderEffect = blurEffect
            blurredLayer.record {
                drawLayer(sourceLayer)
            }

            drawIntoCanvas { canvas ->
                canvas.saveLayer(Rect(0f, 0f, w, h), offscreenPaint)
                try {
                    drawLayer(blurredLayer)
                    drawRect(
                        brush = maskBrush,
                        blendMode = BlendMode.DstIn,
                    )
                } finally {
                    canvas.restore()
                }
            }
        }
    }
}

private fun Modifier.progressiveBottomBlurLegacy(
    startYFraction: Float,
): Modifier = composed {
    val fallbackBitmap = LocalProgressiveBlurFallbackBitmap.current ?: return@composed this
    val clampedStart = startYFraction.coerceIn(0f, 0.999f)
    val maskBrush = remember(clampedStart) {
        Brush.verticalGradient(
            0f to Color.Transparent,
            clampedStart to Color.Transparent,
            1f to Color.Black,
        )
    }
    val offscreenPaint = remember { Paint() }

    this.drawWithContent {
        drawContent()

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawWithContent

        val startY = (h * clampedStart).roundToInt()
        val dstWidth = w.roundToInt().coerceAtLeast(1)
        val dstHeight = (h.roundToInt() - startY).coerceAtLeast(1)

        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(0f, startY.toFloat(), w, h), offscreenPaint)
            try {
                drawImage(
                    image = fallbackBitmap,
                    dstOffset = IntOffset(0, startY),
                    dstSize = IntSize(dstWidth, dstHeight),
                )
                drawRect(
                    brush = maskBrush,
                    blendMode = BlendMode.DstIn,
                )
            } finally {
                canvas.restore()
            }
        }
    }
}

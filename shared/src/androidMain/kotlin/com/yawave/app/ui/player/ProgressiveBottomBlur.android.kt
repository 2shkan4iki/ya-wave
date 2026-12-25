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
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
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
): Modifier = this then ProgressiveBottomBlurApi33Element(
    startYFraction = startYFraction,
    maxRadiusPx = maxRadiusPx,
)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private data class ProgressiveBottomBlurApi33Element(
    val startYFraction: Float,
    val maxRadiusPx: Float,
) : ModifierNodeElement<ProgressiveBottomBlurApi33Node>() {
    override fun create(): ProgressiveBottomBlurApi33Node =
        ProgressiveBottomBlurApi33Node(startYFraction, maxRadiusPx)

    override fun update(node: ProgressiveBottomBlurApi33Node) {
        node.updateParams(startYFraction, maxRadiusPx)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "progressiveBottomBlurApi33"
        properties["startYFraction"] = startYFraction
        properties["maxRadiusPx"] = maxRadiusPx
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ProgressiveBottomBlurApi33Node(
    private var startYFraction: Float,
    private var maxRadiusPx: Float,
) : Modifier.Node(), LayoutModifierNode {
    private val shader: RuntimeShader? =
        runCatching { RuntimeShader(PROGRESSIVE_BOTTOM_BLUR_SHADER) }.getOrNull()
    private var cachedWidth: Float = -1f
    private var cachedHeight: Float = -1f
    private var cachedStart: Float = -1f
    private var cachedRadius: Float = -1f
    private var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null

    fun updateParams(startYFraction: Float, maxRadiusPx: Float) {
        if (this.startYFraction != startYFraction || this.maxRadiusPx != maxRadiusPx) {
            this.startYFraction = startYFraction
            this.maxRadiusPx = maxRadiusPx
            invalidatePlacement()
        }
    }

    private fun resolveEffect(width: Float, height: Float): androidx.compose.ui.graphics.RenderEffect? {
        val runtimeShader = shader ?: return null
        val clampedStart = startYFraction.coerceIn(0f, 0.999f)
        val safeRadius = maxRadiusPx.coerceAtLeast(0f)
        if (width <= 0f || height <= 0f || safeRadius <= 0f) {
            cachedWidth = width
            cachedHeight = height
            cachedStart = clampedStart
            cachedRadius = safeRadius
            cachedEffect = null
            return null
        }
        if (
            cachedEffect != null &&
            cachedWidth == width &&
            cachedHeight == height &&
            cachedStart == clampedStart &&
            cachedRadius == safeRadius
        ) {
            return cachedEffect
        }
        runtimeShader.setFloatUniform("resolution", width, height)
        runtimeShader.setFloatUniform("startYFraction", clampedStart)
        runtimeShader.setFloatUniform("maxRadius", safeRadius)
        val effect = RenderEffect
            .createRuntimeShaderEffect(runtimeShader, "content")
            .asComposeRenderEffect()
        cachedWidth = width
        cachedHeight = height
        cachedStart = clampedStart
        cachedRadius = safeRadius
        cachedEffect = effect
        return effect
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                clip = true
                renderEffect = resolveEffect(size.width, size.height)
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

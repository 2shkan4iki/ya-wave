package com.yawave.app.ui.player

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlin.math.max
import kotlin.math.roundToInt

actual fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float,
    bottomHeightPx: Float,
    topMaxRadiusPx: Float,
    bottomMaxRadiusPx: Float,
    topStrengthProvider: (() -> Float)?,
    bottomStrengthProvider: (() -> Float)?,
): Modifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    progressiveEdgeBlurApi31(
        topHeightPx = topHeightPx,
        bottomHeightPx = bottomHeightPx,
        topMaxRadiusPx = topMaxRadiusPx,
        bottomMaxRadiusPx = bottomMaxRadiusPx,
        topStrengthProvider = topStrengthProvider,
        bottomStrengthProvider = bottomStrengthProvider,
    )
} else {
    this
}

private class EdgeBlurMaskCache {
    private var cachedHeightPx: Int = -1
    private var cachedTopHeightPx: Int = -1
    private var cachedBottomHeightPx: Int = -1
    private var cachedTopStrengthMilli: Int = -1
    private var cachedBottomStrengthMilli: Int = -1
    var topMaskBrush: Brush? = null
        private set
    var bottomMaskBrush: Brush? = null
        private set

    fun resolve(
        height: Float,
        topHeightPx: Float,
        bottomHeightPx: Float,
        topStrength: Float,
        bottomStrength: Float,
    ) {
        val qHeight = height.roundToInt().coerceAtLeast(1)
        val qTopH = topHeightPx.roundToInt().coerceIn(0, qHeight)
        val qBottomH = bottomHeightPx.roundToInt().coerceIn(0, qHeight)
        val qTopS = (topStrength * 32f).roundToInt().coerceIn(0, 32)
        val qBottomS = (bottomStrength * 32f).roundToInt().coerceIn(0, 32)

        if (
            cachedHeightPx == qHeight &&
            cachedTopHeightPx == qTopH &&
            cachedBottomHeightPx == qBottomH &&
            cachedTopStrengthMilli == qTopS &&
            cachedBottomStrengthMilli == qBottomS
        ) {
            return
        }

        val h = qHeight.toFloat()
        val topS = qTopS / 32f
        val bottomS = qBottomS / 32f

        topMaskBrush = if (qTopH > 0 && qTopS > 0) {
            buildTopBandMaskBrush(bandHeightPx = qTopH.toFloat(), strength = topS)
        } else {
            null
        }
        bottomMaskBrush = if (qBottomH > 0 && qBottomS > 0) {
            buildBottomBandMaskBrush(
                startY = (h - qBottomH.toFloat()).coerceAtLeast(0f),
                endY = h,
                strength = bottomS,
            )
        } else {
            null
        }

        cachedHeightPx = qHeight
        cachedTopHeightPx = qTopH
        cachedBottomHeightPx = qBottomH
        cachedTopStrengthMilli = qTopS
        cachedBottomStrengthMilli = qBottomS
    }
}

private fun buildTopBandMaskBrush(
    bandHeightPx: Float,
    strength: Float,
): Brush {
    val s = strength.coerceIn(0f, 1f)
    return Brush.verticalGradient(
        0.00f to Color.Black.copy(alpha = s),
        0.25f to Color.Black.copy(alpha = s),
        0.62f to Color.Black.copy(alpha = s * 0.5f),
        1.00f to Color.Transparent,
        startY = 0f,
        endY = bandHeightPx,
    )
}

private fun buildBottomBandMaskBrush(
    startY: Float,
    endY: Float,
    strength: Float,
): Brush {
    val s = strength.coerceIn(0f, 1f)
    return Brush.verticalGradient(
        0.00f to Color.Transparent,
        0.38f to Color.Black.copy(alpha = s * 0.5f),
        0.75f to Color.Black.copy(alpha = s),
        1.00f to Color.Black.copy(alpha = s),
        startY = startY,
        endY = endY,
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.progressiveEdgeBlurApi31(
    topHeightPx: Float,
    bottomHeightPx: Float,
    topMaxRadiusPx: Float,
    bottomMaxRadiusPx: Float,
    topStrengthProvider: (() -> Float)?,
    bottomStrengthProvider: (() -> Float)?,
): Modifier = composed {
    val effTopH = if (topHeightPx > 0.5f && topMaxRadiusPx > 0.5f) topHeightPx else 0f
    val effBottomH = if (bottomHeightPx > 0.5f && bottomMaxRadiusPx > 0.5f) bottomHeightPx else 0f
    val effTopR = if (effTopH > 0f) topMaxRadiusPx else 0f
    val effBottomR = if (effBottomH > 0f) bottomMaxRadiusPx else 0f
    val maxRadius = max(effTopR, effBottomR)
    if (maxRadius <= 0.5f) {
        return@composed this
    }

    val maxRadiusHalfPx = (maxRadius * 2f).roundToInt().coerceAtLeast(2)
    val baseTopStrength = if (effTopH > 0f) (effTopR / maxRadius).coerceIn(0f, 1f) else 0f
    val baseBottomStrength = if (effBottomH > 0f) (effBottomR / maxRadius).coerceIn(0f, 1f) else 0f

    val sourceLayer = rememberGraphicsLayer()
    val blurLayer = rememberGraphicsLayer()
    val blurEffect = remember(maxRadiusHalfPx) {
        val r = (maxRadiusHalfPx / 2f).coerceAtLeast(1f)
        RenderEffect
            .createBlurEffect(r, r, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
    }
    val maskCache = remember { EdgeBlurMaskCache() }
    val offscreenPaint = remember { Paint() }

    this.drawWithContent {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) {
            drawContent()
            return@drawWithContent
        }

        val dynTop = (topStrengthProvider?.invoke() ?: 1f).coerceIn(0f, 1f)
        val dynBottom = (bottomStrengthProvider?.invoke() ?: 1f).coerceIn(0f, 1f)
        val topStrength = (baseTopStrength * dynTop).coerceIn(0f, 1f)
        val bottomStrength = (baseBottomStrength * dynBottom).coerceIn(0f, 1f)
        if (topStrength <= 0.005f && bottomStrength <= 0.005f) {
            drawContent()
            return@drawWithContent
        }

        sourceLayer.record {
            this@drawWithContent.drawContent()
        }
        drawLayer(sourceLayer)

        maskCache.resolve(
            height = h,
            topHeightPx = effTopH,
            bottomHeightPx = effBottomH,
            topStrength = topStrength,
            bottomStrength = bottomStrength,
        )
        val topBrush = maskCache.topMaskBrush
        val bottomBrush = maskCache.bottomMaskBrush
        if (topBrush == null && bottomBrush == null) {
            return@drawWithContent
        }

        blurLayer.renderEffect = blurEffect
        blurLayer.record {
            drawLayer(sourceLayer)
        }

        drawIntoCanvas { canvas ->
            if (topBrush != null) {
                val topBandPx = effTopH.coerceAtMost(h)
                if (topBandPx > 0.5f) {
                    canvas.saveLayer(Rect(0f, 0f, w, topBandPx), offscreenPaint)
                    try {
                        drawLayer(blurLayer)
                        drawRect(
                            brush = topBrush,
                            topLeft = Offset.Zero,
                            size = Size(w, topBandPx),
                            blendMode = BlendMode.DstIn,
                        )
                    } finally {
                        canvas.restore()
                    }
                }
            }

            if (bottomBrush != null) {
                val bottomBandPx = effBottomH.coerceAtMost(h)
                val bottomTop = (h - bottomBandPx).coerceAtLeast(0f)
                val bottomH = (h - bottomTop).coerceAtLeast(0f)
                if (bottomH > 0.5f) {
                    canvas.saveLayer(Rect(0f, bottomTop, w, h), offscreenPaint)
                    try {
                        drawLayer(blurLayer)
                        drawRect(
                            brush = bottomBrush,
                            topLeft = Offset(0f, bottomTop),
                            size = Size(w, bottomH),
                            blendMode = BlendMode.DstIn,
                        )
                    } finally {
                        canvas.restore()
                    }
                }
            }
        }
    }
}

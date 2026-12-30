package com.yawave.app.ui.player

import android.graphics.RenderEffect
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
    var midMaskBrush: Brush? = null
        private set
    var highMaskBrush: Brush? = null
        private set

    fun resolve(
        height: Float,
        topHeightPx: Float,
        bottomHeightPx: Float,
        topStrength: Float,
        bottomStrength: Float,
    ) {
        val qHeight = height.roundToInt().coerceAtLeast(1)
        val qTopH = topHeightPx.roundToInt().coerceAtLeast(0)
        val qBottomH = bottomHeightPx.roundToInt().coerceAtLeast(0)
        val qTopS = (topStrength * 32f).roundToInt().coerceIn(0, 32)
        val qBottomS = (bottomStrength * 32f).roundToInt().coerceIn(0, 32)

        if (
            midMaskBrush != null &&
            highMaskBrush != null &&
            cachedHeightPx == qHeight &&
            cachedTopHeightPx == qTopH &&
            cachedBottomHeightPx == qBottomH &&
            cachedTopStrengthMilli == qTopS &&
            cachedBottomStrengthMilli == qBottomS
        ) {
            return
        }

        val h = qHeight.toFloat()
        val topFrac = (qTopH / h).coerceIn(0f, 1f)
        val bottomFrac = (qBottomH / h).coerceIn(0f, 1f)
        val topS = qTopS / 32f
        val bottomS = qBottomS / 32f

        midMaskBrush = buildEdgeMaskBrush(
            topFrac = topFrac,
            bottomFrac = bottomFrac,
            topStrength = topS,
            bottomStrength = bottomS,
            outerFadeFraction = 1.0f,
            fullHoldFraction = 0.35f,
        )
        highMaskBrush = buildEdgeMaskBrush(
            topFrac = topFrac,
            bottomFrac = bottomFrac,
            topStrength = topS,
            bottomStrength = bottomS,
            outerFadeFraction = 0.65f,
            fullHoldFraction = 0.15f,
        )

        cachedHeightPx = qHeight
        cachedTopHeightPx = qTopH
        cachedBottomHeightPx = qBottomH
        cachedTopStrengthMilli = qTopS
        cachedBottomStrengthMilli = qBottomS
    }
}

private fun buildEdgeMaskBrush(
    topFrac: Float,
    bottomFrac: Float,
    topStrength: Float,
    bottomStrength: Float,
    outerFadeFraction: Float,
    fullHoldFraction: Float,
): Brush {
    val topEnd = (topFrac * outerFadeFraction).coerceIn(0f, 1f)
    val topHold = (topFrac * fullHoldFraction).coerceIn(0f, topEnd)
    val bottomStart = (1f - bottomFrac * outerFadeFraction).coerceIn(0f, 1f)
    val bottomHold = (1f - bottomFrac * fullHoldFraction).coerceIn(bottomStart, 1f)

    fun evalAlpha(y: Float): Float {
        val aTop = if (topEnd > 0.0001f && topStrength > 0.001f && y < topEnd) {
            if (y <= topHold) {
                topStrength
            } else {
                val u = 1f - ((y - topHold) / (topEnd - topHold)).coerceIn(0f, 1f)
                (u * u * (3f - 2f * u)) * topStrength
            }
        } else {
            0f
        }
        val aBottom = if (bottomStart < 0.9999f && bottomStrength > 0.001f && y > bottomStart) {
            if (y >= bottomHold) {
                bottomStrength
            } else {
                val u = ((y - bottomStart) / (bottomHold - bottomStart)).coerceIn(0f, 1f)
                (u * u * (3f - 2f * u)) * bottomStrength
            }
        } else {
            0f
        }
        return max(aTop, aBottom).coerceIn(0f, 1f)
    }

    val rawStops = mutableListOf(0f, 1f)
    if (topEnd > 0.0001f && topStrength > 0.001f) {
        rawStops.add(topHold)
        rawStops.add((topHold + topEnd) * 0.5f)
        rawStops.add(topEnd)
    }
    if (bottomStart < 0.9999f && bottomStrength > 0.001f) {
        rawStops.add(bottomStart)
        rawStops.add((bottomStart + bottomHold) * 0.5f)
        rawStops.add(bottomHold)
    }
    rawStops.sort()

    val stops = ArrayList<Pair<Float, Color>>(rawStops.size)
    var lastPos = -1f
    for (pos in rawStops) {
        val clamped = pos.coerceIn(0f, 1f)
        if (clamped - lastPos >= 0.0005f || stops.isEmpty()) {
            stops.add(clamped to Color.Black.copy(alpha = evalAlpha(clamped)))
            lastPos = clamped
        }
    }
    if (stops.last().first < 1f) {
        stops.add(1f to Color.Black.copy(alpha = evalAlpha(1f)))
    }
    return Brush.verticalGradient(colorStops = stops.toTypedArray())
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
    val blurMidLayer = rememberGraphicsLayer()
    val blurHighLayer = rememberGraphicsLayer()
    val blurMidEffect = remember(maxRadiusHalfPx) {
        val r = ((maxRadiusHalfPx / 2f) * 0.45f).coerceAtLeast(1f)
        RenderEffect
            .createBlurEffect(r, r, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
    }
    val blurHighEffect = remember(maxRadiusHalfPx) {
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
        val midBrush = maskCache.midMaskBrush ?: return@drawWithContent
        val highBrush = maskCache.highMaskBrush ?: return@drawWithContent

        blurMidLayer.renderEffect = blurMidEffect
        blurMidLayer.record {
            drawLayer(sourceLayer)
        }

        blurHighLayer.renderEffect = blurHighEffect
        blurHighLayer.record {
            drawLayer(sourceLayer)
        }

        val bounds = Rect(0f, 0f, w, h)
        drawIntoCanvas { canvas ->
            canvas.saveLayer(bounds, offscreenPaint)
            try {
                drawLayer(blurMidLayer)
                drawRect(brush = midBrush, blendMode = BlendMode.DstIn)
            } finally {
                canvas.restore()
            }

            canvas.saveLayer(bounds, offscreenPaint)
            try {
                drawLayer(blurHighLayer)
                drawRect(brush = highBrush, blendMode = BlendMode.DstIn)
            } finally {
                canvas.restore()
            }
        }
    }
}

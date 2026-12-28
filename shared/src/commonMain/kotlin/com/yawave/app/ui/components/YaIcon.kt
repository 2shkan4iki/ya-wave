package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun YaIcon(
    icon: YaIconId,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    width: Dp = size,
    height: Dp = size,
    tint: Color = YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant,
    vars: Map<String, String> = emptyMap(),
    contentDescription: String? = null,
) {
    val sprite = LocalSpriteSheet.current
    val platformContext = LocalPlatformContext.current
    val density = LocalDensity.current
    val wPx = with(density) { width.roundToPx() }.coerceAtLeast(1)
    val hPx = with(density) { height.roundToPx() }.coerceAtLeast(1)

    val svgBytes = remember(sprite, icon, vars) {
        sprite?.svgBytes(icon.symbolId, vars)
    }

    val imageRequest = remember(platformContext, svgBytes, icon, vars, wPx, hPx) {
        svgBytes?.let { bytes ->
            val varsKey = if (vars.isEmpty()) {
                ""
            } else {
                vars.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }
            }
            val cacheKey = "ya_icon:${icon.symbolId}:$varsKey:${wPx}x${hPx}"
            ImageRequest.Builder(platformContext)
                .data(bytes)
                .memoryCacheKey(cacheKey)
                .placeholderMemoryCacheKey(cacheKey)
                .size(wPx, hPx)
                .precision(Precision.EXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        }
    }

    if (imageRequest != null) {
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            modifier = modifier.size(width = width, height = height),
            contentScale = ContentScale.Fit,
            colorFilter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null,
        )
    } else {
        FallbackVectorIcon(
            icon = icon,
            tint = if (tint != Color.Unspecified) tint else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant,
            modifier = modifier.size(width = width, height = height),
        )
    }
}

@Composable
private fun FallbackVectorIcon(
    icon: YaIconId,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = (w * 0.1f).coerceAtLeast(1.5f), cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (icon) {
            YaIconId.Play, YaIconId.PlayFilled, YaIconId.PlaySmall, YaIconId.PlayFilledXs,
            YaIconId.PlayFilledM, YaIconId.PlayBig -> {
                val p = Path().apply {
                    moveTo(w * 0.28f, h * 0.18f)
                    lineTo(w * 0.82f, h * 0.50f)
                    lineTo(w * 0.28f, h * 0.82f)
                    close()
                }
                drawPath(p, color = tint)
            }

            YaIconId.Pause, YaIconId.PauseFilled, YaIconId.PauseSmall, YaIconId.PauseFilledXs,
            YaIconId.PauseBig -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.18f),
                    size = Size(w * 0.2f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.06f),
                )

                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.58f, h * 0.18f),
                    size = Size(w * 0.2f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.06f),
                )
            }

            YaIconId.Next, YaIconId.NextSmall -> {
                val p = Path().apply {
                    moveTo(w * 0.2f, h * 0.22f)
                    lineTo(w * 0.62f, h * 0.5f)
                    lineTo(w * 0.2f, h * 0.78f)
                    close()
                }
                drawPath(p, color = tint)
                drawLine(tint, Offset(w * 0.75f, h * 0.22f), Offset(w * 0.75f, h * 0.78f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.Prev, YaIconId.PrevSmall -> {
                val p = Path().apply {
                    moveTo(w * 0.8f, h * 0.22f)
                    lineTo(w * 0.38f, h * 0.5f)
                    lineTo(w * 0.8f, h * 0.78f)
                    close()
                }
                drawPath(p, color = tint)
                drawLine(tint, Offset(w * 0.25f, h * 0.22f), Offset(w * 0.25f, h * 0.78f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.Like, YaIconId.LikeSmall, YaIconId.Liked, YaIconId.LikedSmall -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.82f)
                    cubicTo(w * 0.12f, h * 0.55f, w * 0.12f, h * 0.22f, w * 0.34f, h * 0.22f)
                    cubicTo(w * 0.44f, h * 0.22f, w * 0.5f, h * 0.31f, w * 0.5f, h * 0.36f)
                    cubicTo(w * 0.5f, h * 0.31f, w * 0.56f, h * 0.22f, w * 0.66f, h * 0.22f)
                    cubicTo(w * 0.88f, h * 0.22f, w * 0.88f, h * 0.55f, w * 0.5f, h * 0.82f)
                    close()
                }

                if (icon == YaIconId.Liked || icon == YaIconId.LikedSmall) {
                    drawPath(p, color = tint)
                } else {
                    drawPath(p, color = tint, style = stroke)
                }
            }

            YaIconId.Search, YaIconId.NavSearch -> {
                drawCircle(tint, radius = w * 0.28f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(tint, Offset(w * 0.65f, h * 0.65f), Offset(w * 0.84f, h * 0.84f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.ArrowLeft, YaIconId.ArrowLeftSmall -> {
                val p = Path().apply {
                    moveTo(w * 0.62f, h * 0.2f)
                    lineTo(w * 0.32f, h * 0.5f)
                    lineTo(w * 0.62f, h * 0.8f)
                }
                drawPath(p, color = tint, style = stroke)
            }

            YaIconId.ArrowRight, YaIconId.ArrowRightSmall -> {
                val p = Path().apply {
                    moveTo(w * 0.38f, h * 0.2f)
                    lineTo(w * 0.68f, h * 0.5f)
                    lineTo(w * 0.38f, h * 0.8f)
                }
                drawPath(p, color = tint, style = stroke)
            }

            YaIconId.ArrowDown -> {
                val p = Path().apply {
                    moveTo(w * 0.2f, h * 0.38f)
                    lineTo(w * 0.5f, h * 0.68f)
                    lineTo(w * 0.8f, h * 0.38f)
                }
                drawPath(p, color = tint, style = stroke)
            }

            YaIconId.CloseSmall -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.More, YaIconId.MoreSmall -> {
                val r = w * 0.08f
                drawCircle(tint, r, Offset(w * 0.25f, h * 0.5f))
                drawCircle(tint, r, Offset(w * 0.50f, h * 0.5f))
                drawCircle(tint, r, Offset(w * 0.75f, h * 0.5f))
            }

            YaIconId.Add, YaIconId.AddLarge -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.2f), Offset(w * 0.5f, h * 0.8f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.5f), Offset(w * 0.8f, h * 0.5f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.Queue -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.3f), Offset(w * 0.82f, h * 0.3f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.5f), Offset(w * 0.82f, h * 0.5f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.7f), Offset(w * 0.62f, h * 0.7f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            YaIconId.Exclamation -> {
                drawCircle(tint, radius = w * 0.42f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.28f), Offset(w * 0.5f, h * 0.55f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(tint, radius = (w * 0.06f).coerceAtLeast(1f), center = Offset(w * 0.5f, h * 0.71f))
            }

            else -> {
                drawCircle(tint, radius = w * 0.28f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            }
        }
    }
}

package com.yawave.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.model.pic
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt

internal fun resolveEffectiveCoverPx(size: Dp?, density: Float, requestPx: Int): Int {
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val oversample = if (safeDensity >= 2f) 1.0f else 1.5f

    val fromSize = if (size != null) {
        (size.value * safeDensity * oversample).roundToInt()
    } else {
        (requestPx * safeDensity * oversample).roundToInt()
    }

    return maxOf(requestPx, fromSize, 200).coerceAtMost(1000)
}

fun resolveCoverUrl(url: String?, requestPx: Int = 200): String? = url?.let { raw ->
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null

    when {
        trimmed.contains("%%") -> pic(trimmed, requestPx)
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        else -> pic(trimmed, requestPx)
    }
}

@Composable
fun CoverImage(
    url: String?,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    round: Boolean = false,
    cornerRadius: Dp = YaWaveTheme.sizes.radiusSizeS,
    requestPx: Int = 200,
    contentDescription: String? = null,
    transparentBackground: Boolean = false,
    colorFilter: ColorFilter? = null,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current.density
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(cornerRadius)
    val effectivePx = resolveEffectiveCoverPx(size, density, requestPx)
    val decodePx = if (size != null) {
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        (size.value * safeDensity).roundToInt().coerceIn(48, 800)
    } else {
        effectivePx.coerceAtMost(800)
    }
    val resolvedUrl = resolveCoverUrl(url, effectivePx)
    val clearBackdrop = transparentBackground && !resolvedUrl.isNullOrBlank()
    val platformContext = LocalPlatformContext.current
    val imageRequest = remember(platformContext, resolvedUrl, decodePx) {
        resolvedUrl?.let { targetUrl ->
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .size(decodePx, decodePx)
                .precision(Precision.INEXACT)
                .build()
        }
    }

    val boxModifier = (if (size != null) modifier.size(size) else modifier)
        .then(if (clearBackdrop) Modifier else Modifier.clip(shape).background(colors.controlsColorSecondaryDefaultEnabled))

    Box(modifier = boxModifier, contentAlignment = Alignment.Center) {
        if (!clearBackdrop) {
            YaIcon(
                icon = YaIconId.Note,
                size = ((size ?: 48.dp) * 0.42f).coerceIn(14.dp, 40.dp),
                tint = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.45f),
            )
        }

        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (clearBackdrop) ContentScale.Fit else ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                colorFilter = colorFilter,
            )
        }
    }
}

fun isLikesTarget(target: String, playlistKind: String? = null): Boolean {
    if (target == "likes" || playlistKind == "3") return true
    if (!target.startsWith("playlist:")) return false
    val parts = target.removePrefix("playlist:").split(':')
    return parts.size == 2 && parts[0].isNotEmpty() && parts[1] == "3"
}

fun isTargetPinned(pins: List<com.yawave.app.network.model.Pin>, target: String): Boolean =
    if (isLikesTarget(target)) {
        pins.any { it.target == target || isLikesTarget(it.target) }
    } else {
        pins.any { it.target == target }
    }

@Composable
fun LikesCover(
    url: String?,
    size: Dp,
    cornerRadius: Dp = 10.dp,
    requestPx: Int = 200,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val density = LocalDensity.current.density
    val effectivePx = resolveEffectiveCoverPx(size, density, requestPx)
    val decodePx = run {
        val safeDensity = if (density.isFinite() && density > 0f) density else 1f
        (size.value * safeDensity).roundToInt().coerceIn(48, 800)
    }
    val resolvedUrl = resolveCoverUrl(url, effectivePx)
    val platformContext = LocalPlatformContext.current
    val imageRequest = remember(platformContext, resolvedUrl, decodePx) {
        resolvedUrl?.let { targetUrl ->
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .size(decodePx, decodePx)
                .precision(Precision.INEXACT)
                .build()
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(Brush.linearGradient(listOf(Color(0xFFFF4E50), Color(0xFFD9264E)))),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = YaIconId.Liked,
            size = (size * 0.45f).coerceIn(18.dp, 80.dp),
            tint = Color.White,
        )

        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = strings.likesTitle,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

@Composable
fun PlaylistCollage(
    covers: List<String>,
    modifier: Modifier = Modifier,
    size: Dp = 186.dp,
    round: Boolean = false,
    cornerRadius: Dp = YaWaveTheme.sizes.radiusSizeM,
    requestPx: Int = 200,
) {
    if (covers.size < 4 || round) {
        CoverImage(
            url = covers.firstOrNull(),
            modifier = modifier,
            size = size,
            round = round,
            cornerRadius = cornerRadius,
            requestPx = requestPx,
        )
        return
    }

    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(YaWaveTheme.colors.controlsColorSecondaryDefaultEnabled),
    ) {
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CoverImage(url = covers[0], modifier = Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, requestPx = requestPx)
            CoverImage(url = covers[1], modifier = Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, requestPx = requestPx)
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CoverImage(url = covers[2], modifier = Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, requestPx = requestPx)
            CoverImage(url = covers[3], modifier = Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, requestPx = requestPx)
        }
    }
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = YaWaveTheme.sizes.radiusSizeS,
) {
    if (LocalLightMode.current) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .alpha(0.65f)
                .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledShimmer),
        )
        return
    }
    val transition = rememberInfiniteTransition()
    val alphaState = transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
    )

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .graphicsLayer { this.alpha = alphaState.value }
            .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledShimmer),
    )
}

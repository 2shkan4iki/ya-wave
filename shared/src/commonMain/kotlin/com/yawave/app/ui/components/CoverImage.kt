package com.yawave.app.ui.components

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.model.pic
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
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

internal fun resolveCoverDecodePx(size: Dp?, density: Float, requestPx: Int): Int {
    if (size == null) return resolveEffectiveCoverPx(null, density, requestPx)
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val oversample = when {
        safeDensity >= 2f -> 1.0f
        safeDensity >= 1.5f -> 1.5f
        else -> 2.0f
    }
    val maxDecodePx = resolveEffectiveCoverPx(size, safeDensity, requestPx)
    return (size.value * safeDensity * oversample).roundToInt().coerceIn(48, maxDecodePx)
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
    CoverImageContent(
        url = url,
        modifier = modifier,
        layoutSize = size,
        decodeSize = size,
        round = round,
        cornerRadius = cornerRadius,
        requestPx = requestPx,
        contentDescription = contentDescription,
        transparentBackground = transparentBackground,
        colorFilter = colorFilter,
    )
}

@Composable
private fun CoverImageContent(
    url: String?,
    modifier: Modifier = Modifier,
    layoutSize: Dp? = null,
    decodeSize: Dp? = layoutSize,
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
    val effectivePx = resolveEffectiveCoverPx(decodeSize, density, requestPx)
    val decodePx = resolveCoverDecodePx(decodeSize, density, requestPx)
    val resolvedUrl = resolveCoverUrl(url, effectivePx)
    val clearBackdrop = transparentBackground && !resolvedUrl.isNullOrBlank()
    val platformContext = LocalPlatformContext.current
    val cacheKey = resolvedUrl?.let { "cover:$it:$decodePx" }
    val imageRequest = remember(platformContext, resolvedUrl, decodePx, cacheKey) {
        resolvedUrl?.let { targetUrl ->
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .memoryCacheKey(cacheKey)
                .placeholderMemoryCacheKey(cacheKey)
                .size(decodePx, decodePx)
                .precision(Precision.INEXACT)
                .build()
        }
    }
    val initiallyCached = remember(platformContext, imageRequest, cacheKey) {
        cacheKey != null && SingletonImageLoader.get(platformContext).memoryCache?.get(MemoryCache.Key(cacheKey)) != null
    }
    var loaded by remember(imageRequest) { mutableStateOf(initiallyCached) }

    val boxModifier = (if (layoutSize != null) modifier.size(layoutSize) else modifier)
        .then(if (clearBackdrop) Modifier else Modifier.clip(shape).background(colors.controlsColorSecondaryDefaultEnabled))

    Box(modifier = boxModifier, contentAlignment = Alignment.Center) {
        if (!clearBackdrop && !loaded) {
            YaIcon(
                icon = YaIconId.Note,
                size = ((layoutSize ?: decodeSize ?: 48.dp) * 0.42f).coerceIn(14.dp, 40.dp),
                tint = colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.45f),
            )
        }

        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (clearBackdrop) ContentScale.Fit else ContentScale.Crop,
                // Skiko maps FilterQuality.High to un-mipmapped CubicResampler (>2x downscale aliasing/ringing),
                // whereas FilterQuality.Medium enables mipmapped filtering.
                filterQuality = FilterQuality.Medium,
                colorFilter = colorFilter,
                onSuccess = { loaded = true },
                onError = { loaded = false },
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
    val decodePx = resolveCoverDecodePx(size, density, requestPx)
    val resolvedUrl = resolveCoverUrl(url, effectivePx)
    val platformContext = LocalPlatformContext.current
    val imageRequest = remember(platformContext, resolvedUrl, decodePx) {
        resolvedUrl?.let { targetUrl ->
            val key = "cover:$targetUrl:$decodePx"
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .memoryCacheKey(key)
                .placeholderMemoryCacheKey(key)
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
                // Skiko maps FilterQuality.High to un-mipmapped CubicResampler (>2x downscale aliasing/ringing),
                // whereas FilterQuality.Medium enables mipmapped filtering.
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
    val quadrantSize = size / 2
    val quadrantRequestPx = (requestPx / 2).coerceAtLeast(150)
    Column(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(YaWaveTheme.colors.controlsColorSecondaryDefaultEnabled),
    ) {
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CoverImageContent(
                url = covers[0],
                modifier = Modifier.weight(1f).fillMaxHeight(),
                layoutSize = null,
                decodeSize = quadrantSize,
                cornerRadius = 0.dp,
                requestPx = quadrantRequestPx,
            )
            CoverImageContent(
                url = covers[1],
                modifier = Modifier.weight(1f).fillMaxHeight(),
                layoutSize = null,
                decodeSize = quadrantSize,
                cornerRadius = 0.dp,
                requestPx = quadrantRequestPx,
            )
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CoverImageContent(
                url = covers[2],
                modifier = Modifier.weight(1f).fillMaxHeight(),
                layoutSize = null,
                decodeSize = quadrantSize,
                cornerRadius = 0.dp,
                requestPx = quadrantRequestPx,
            )
            CoverImageContent(
                url = covers[3],
                modifier = Modifier.weight(1f).fillMaxHeight(),
                layoutSize = null,
                decodeSize = quadrantSize,
                cornerRadius = 0.dp,
                requestPx = quadrantRequestPx,
            )
        }
    }
}

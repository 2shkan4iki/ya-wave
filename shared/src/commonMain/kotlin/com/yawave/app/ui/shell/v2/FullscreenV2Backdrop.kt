package com.yawave.app.ui.shell.v2

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.getPlatform
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.components.BeatAuraCanvas
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.player.CoverAuraColors
import com.yawave.app.ui.player.DefaultPlayerBackgroundColor
import com.yawave.app.ui.player.LocalProgressiveBlurFallbackBitmap
import com.yawave.app.ui.player.createBlurredBottomBitmap
import com.yawave.app.ui.player.createBlurredFullBitmap
import com.yawave.app.ui.player.createEaseInOutScrimStops
import com.yawave.app.ui.player.disableHardwareBitmaps
import com.yawave.app.ui.player.extractBottomAverageColor
import com.yawave.app.ui.player.extractCoverAuraColors
import com.yawave.app.ui.player.extractTopRegionLuminance
import com.yawave.app.ui.player.needsCpuBlurFallback
import com.yawave.app.ui.player.progressiveBottomBlur
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.player.toReadableImageBitmap
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.InteractiveTrackSwipeController
import com.yawave.app.ui.shell.MixTransitionOverlay
import com.yawave.app.ui.shell.MixVisualSurface
import com.yawave.app.ui.shell.computeMobileHeroSwipeCornerRadiusDp
import com.yawave.app.ui.shell.evaluateMobileCoverCarouselSlot
import com.yawave.app.ui.shell.fullscreenTintColor
import com.yawave.app.ui.shell.rememberMixSyncedTransitionProgress
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.RgbColor as ThemeRgbColor
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.WaveClipVideoSurface
import com.yawave.app.ui.wave.rememberWaveClipFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

private const val V2_COVER_CACHE_LIMIT = 3
private val DepthDissolveBackdropEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

private data class V2LyricsZoneMetrics(
    val luminance: Float = 0f,
    val peakLuminance: Float = 0f,
    val contrast: Float = 0f,
)

private data class V2ProcessedBackdrop(
    val coverUrl: String,
    val rawBitmap: ImageBitmap,
    val blurredBackdrop: ImageBitmap?,
    val blurredBottom: ImageBitmap?,
    val dominantColor: Color,
    val auraColors: CoverAuraColors?,
    val topLuminance: Float,
    val lyricsZoneMetrics: V2LyricsZoneMetrics,
)

/**
 * Samples perceptual luminance, bright-peak luminance (90th percentile), and contrast spread
 * across the central lyrics region (`y in 0.15..0.85`). Detects both bright covers AND dark
 * covers with bright neon / high-contrast artwork behind the lyrics.
 */
private fun extractV2LyricsZoneMetrics(bitmap: ImageBitmap): V2LyricsZoneMetrics {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return V2LyricsZoneMetrics()
    val startY = (h * 0.15f).toInt().coerceIn(0, h - 1)
    val endY = (h * 0.85f).toInt().coerceIn(startY + 1, h)
    val stepX = (w / 24).coerceAtLeast(1)
    val stepY = ((endY - startY) / 24).coerceAtLeast(1)
    val rowBuffer = IntArray(w)
    val samples = FloatArray(625)
    var count = 0
    var sum = 0f

    var y = startY
    while (y < endY && count < samples.size) {
        bitmap.readPixels(
            buffer = rowBuffer,
            startX = 0,
            startY = y,
            width = w,
            height = 1,
            bufferOffset = 0,
            stride = w,
        )
        var x = 0
        while (x < w && count < samples.size) {
            val argb = rowBuffer[x]
            val a = (argb ushr 24) and 0xFF
            if (a > 16) {
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                samples[count++] = lum
                sum += lum
            }
            x += stepX
        }
        y += stepY
    }
    if (count == 0) return V2LyricsZoneMetrics()
    val mean = sum / count
    val sorted = samples.copyOf(count)
    sorted.sort()
    val median = sorted[count / 2]
    val p90 = sorted[((count - 1) * 90) / 100]
    val qStart = (count * 3) / 4
    var brightSum = 0f
    var brightCount = 0
    for (i in qStart until count) {
        brightSum += sorted[i]
        brightCount++
    }
    val brightMean = if (brightCount > 0) brightSum / brightCount else mean
    val combinedLum = (0.55f * mean + 0.45f * brightMean).coerceIn(0f, 1f)
    val contrastSpread = (p90 - median).coerceIn(0f, 1f)
    return V2LyricsZoneMetrics(
        luminance = combinedLum,
        peakLuminance = p90.coerceIn(0f, 1f),
        contrast = contrastSpread,
    )
}

/**
 * Shared artwork, palette, and ambient backdrop state for Fullscreen Player V2.
 * Holds an LRU-cached bitmap pool across hero, previous, and next covers so
 * interactive swipes never snap back or flash blank.
 */
@Stable
data class V2ArtworkState(
    val coverUrl: String?,
    val heroBitmap: ImageBitmap?,
    val prevBitmap: ImageBitmap?,
    val nextBitmap: ImageBitmap?,
    val blurredBackdrop: ImageBitmap?,
    val previousBlurredBackdrop: ImageBitmap?,
    val blurredBottom: ImageBitmap? = null,
    val previousBlurredBottom: ImageBitmap? = null,
    val previousRawBitmap: ImageBitmap?,
    val backdropCrossfadeProgress: Float,
    val skipHeroCrossfade: Boolean,
    val auraColors: CoverAuraColors?,
    val dominantColor: Color,
    val accentColor: Color,
    val readableAccent: Color,
    val isDarkBackdrop: Boolean,
    val topLuminance: Float,
    val lyricsZoneLuminance: Float = 0f,
    val lyricsZonePeakLuminance: Float = 0f,
    val lyricsZoneContrast: Float = 0f,
    val coverBitmapCache: Map<String, ImageBitmap>,
    val backdropCrossfadeProgressProvider: () -> Float = { backdropCrossfadeProgress },
    val blurredBgEnabled: Boolean = true,
    val settledCoverUrl: String? = null,
    val previousDominantColor: Color? = null,
)

/**
 * Loads and caches hero + adjacent covers with Coil 3 (12-entry LRU), and asynchronously
 * extracts [CoverAuraColors], dominant tint, and blurred ambient backdrop on [Dispatchers.Default].
 */
@Composable
fun rememberV2ArtworkState(
    coverUrl: String?,
    prevCoverUrl: String? = null,
    nextCoverUrl: String? = null,
    fallbackAccent: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    trackRgbColor: RgbColor? = null,
    blurredBg: Boolean = true,
    lightMode: Boolean = LocalLightMode.current,
    stageStyle: FullscreenV2StageStyle = FullscreenV2StageStyle.FluidGlass,
    preloadAdjacent: Boolean = true,
    swipeCommittedCoverUrl: String? = null,
    onConsumeSwipeCommittedCoverUrl: () -> Unit = {},
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    trackId: String? = null,
    isPlaying: Boolean = true,
): V2ArtworkState {
    val platformContext = LocalPlatformContext.current
    val isDarkTheme = YaWaveTheme.isDark
    val latestLightMode by rememberUpdatedState(lightMode)
    val latestBlurredBg by rememberUpdatedState(blurredBg)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)
    val latestCoverTransitionStyle by rememberUpdatedState(coverTransitionStyle)
    val latestStageStyle by rememberUpdatedState(stageStyle)
    val latestSwipeCommittedUrl by rememberUpdatedState(swipeCommittedCoverUrl)
    val latestOnConsumeSwipeUrl by rememberUpdatedState(onConsumeSwipeCommittedCoverUrl)
    val mixSyncProgressState = rememberMixSyncedTransitionProgress(
        activeMix = activeMixVisual,
        currentTrackId = trackId,
        isPlaying = isPlaying,
        enabled = mixTransitionAnimation && !lightMode,
    )

    val heroRequest = remember(platformContext, coverUrl) {
        coverUrl?.let { url ->
            ImageRequest.Builder(platformContext)
                .data(url)
                .size(1000, 1000)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        }
    }
    val prevRequest = remember(platformContext, prevCoverUrl, preloadAdjacent) {
        if (preloadAdjacent && prevCoverUrl != null) {
            ImageRequest.Builder(platformContext)
                .data(prevCoverUrl)
                .size(1000, 1000)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        } else {
            null
        }
    }
    val nextRequest = remember(platformContext, nextCoverUrl, preloadAdjacent) {
        if (preloadAdjacent && nextCoverUrl != null) {
            ImageRequest.Builder(platformContext)
                .data(nextCoverUrl)
                .size(1000, 1000)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        } else {
            null
        }
    }

    LaunchedEffect(platformContext, preloadAdjacent, prevRequest, nextRequest) {
        if (preloadAdjacent) {
            val imageLoader = SingletonImageLoader.get(platformContext)
            prevRequest?.let { imageLoader.enqueue(it) }
            nextRequest?.let { imageLoader.enqueue(it) }
        }
    }

    val heroPainter = rememberAsyncImagePainter(model = heroRequest)
    val prevPainter = rememberAsyncImagePainter(model = prevRequest)
    val nextPainter = rememberAsyncImagePainter(model = nextRequest)
    val heroPainterState by heroPainter.state.collectAsState()
    val prevPainterState by prevPainter.state.collectAsState()
    val nextPainterState by nextPainter.state.collectAsState()

    val coverBitmapCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val cacheOrder = remember { ArrayDeque<String>() }
    DisposableEffect(Unit) {
        onDispose {
            coverBitmapCache.clear()
            cacheOrder.clear()
        }
    }

    fun putCachedBitmap(url: String, bitmap: ImageBitmap) {
        if (url in coverBitmapCache) {
            cacheOrder.remove(url)
        } else {
            while (cacheOrder.size >= V2_COVER_CACHE_LIMIT) {
                val oldest = cacheOrder.removeFirstOrNull() ?: break
                coverBitmapCache.remove(oldest)
            }
        }
        cacheOrder.addLast(url)
        coverBitmapCache[url] = bitmap
    }

    LaunchedEffect(prevPainterState, prevCoverUrl) {
        val url = prevCoverUrl ?: return@LaunchedEffect
        val state = prevPainterState
        if (state is AsyncImagePainter.State.Success && state.result.request.data == url && url !in coverBitmapCache) {
            val bmp = withContext(Dispatchers.Default) { state.result.image.toReadableImageBitmap() }
            if (bmp != null) putCachedBitmap(url, bmp)
        }
    }

    LaunchedEffect(nextPainterState, nextCoverUrl) {
        val url = nextCoverUrl ?: return@LaunchedEffect
        val state = nextPainterState
        if (state is AsyncImagePainter.State.Success && state.result.request.data == url && url !in coverBitmapCache) {
            val bmp = withContext(Dispatchers.Default) { state.result.image.toReadableImageBitmap() }
            if (bmp != null) putCachedBitmap(url, bmp)
        }
    }

    var currentBackdrop by remember { mutableStateOf<V2ProcessedBackdrop?>(null) }
    var previousBackdrop by remember { mutableStateOf<V2ProcessedBackdrop?>(null) }
    var crossfadeDurationMs by remember { mutableIntStateOf(720) }
    var skipCrossfadeForUrl by remember { mutableStateOf<String?>(null) }
    val backdropCrossfade = remember { Animatable(1f) }
    val cachedHeroBitmap = coverUrl?.let { coverBitmapCache[it] }

    LaunchedEffect(heroPainterState, coverUrl, cachedHeroBitmap, blurredBg, lightMode) {
        if (coverUrl == null) {
            previousBackdrop = null
            currentBackdrop = null
            skipCrossfadeForUrl = null
            backdropCrossfade.snapTo(1f)
            return@LaunchedEffect
        }
        val existing = currentBackdrop
        val cpuBlurFallback = needsCpuBlurFallback()
        val preferPreBlurredBackdrop = cpuBlurFallback || getPlatform().isMobile
        if (
            existing != null &&
            existing.coverUrl == coverUrl &&
            (lightMode || (!blurredBg && !preferPreBlurredBackdrop) || existing.blurredBackdrop != null) &&
            (lightMode || !cpuBlurFallback || existing.blurredBottom != null)
        ) {
            return@LaunchedEffect
        }

        val currentState = heroPainterState
        val resolvedBitmap: ImageBitmap? = when {
            cachedHeroBitmap != null -> cachedHeroBitmap
            currentState is AsyncImagePainter.State.Success && currentState.result.request.data == coverUrl -> {
                withContext(Dispatchers.Default) {
                    currentState.result.image.toReadableImageBitmap()
                }?.also { putCachedBitmap(coverUrl, it) }
            }
            currentState is AsyncImagePainter.State.Empty || currentState is AsyncImagePainter.State.Error -> {
                previousBackdrop = null
                currentBackdrop = null
                skipCrossfadeForUrl = null
                backdropCrossfade.snapTo(1f)
                return@LaunchedEffect
            }
            else -> return@LaunchedEffect
        }

        if (resolvedBitmap != null) {
            val wasCommittedSwipe = coverUrl == latestSwipeCommittedUrl
            val shouldComputeBlur = !latestLightMode && (latestBlurredBg || preferPreBlurredBackdrop)
            val processed = withContext(Dispatchers.Default) {
                val avgColor = extractBottomAverageColor(resolvedBitmap)
                val aura = extractCoverAuraColors(resolvedBitmap)
                val topLum = extractTopRegionLuminance(resolvedBitmap)
                val lyricsMetrics = extractV2LyricsZoneMetrics(resolvedBitmap)
                val blurred = if (shouldComputeBlur) {
                    createBlurredFullBitmap(resolvedBitmap)
                } else {
                    null
                }
                val blurredBottom = if (!latestLightMode && needsCpuBlurFallback()) {
                    createBlurredBottomBitmap(
                        source = resolvedBitmap,
                        startYFraction = 0.55f,
                    )
                } else {
                    null
                }
                V2ProcessedBackdrop(
                    coverUrl = coverUrl,
                    rawBitmap = resolvedBitmap,
                    blurredBackdrop = blurred,
                    blurredBottom = blurredBottom,
                    dominantColor = avgColor,
                    auraColors = aura,
                    topLuminance = topLum,
                    lyricsZoneMetrics = lyricsMetrics,
                )
            }

            val prev = currentBackdrop
            skipCrossfadeForUrl = if (wasCommittedSwipe) coverUrl else null
            if (wasCommittedSwipe) {
                latestOnConsumeSwipeUrl()
            }

            if (prev != null && prev.coverUrl != coverUrl && !latestLightMode && !wasCommittedSwipe) {
                val mix = latestActiveMixVisual
                val isDepthDissolve = latestStageStyle == FullscreenV2StageStyle.FluidGlass &&
                    latestCoverTransitionStyle == CoverTransitionStyle.DepthDissolve
                crossfadeDurationMs = if (mix != null && latestMixTransitionAnimation) {
                    if (isDepthDissolve) {
                        (mix.durationMs * 0.70).toInt().coerceIn(950, 1800)
                    } else {
                        (mix.durationMs * 0.65).toInt().coerceIn(850, 1800)
                    }
                } else if (isDepthDissolve) {
                    950
                } else {
                    720
                }
                val initialProgress = mixSyncProgressState.value?.coerceIn(0f, 1f) ?: 0f
                if (initialProgress >= 0.999f) {
                    previousBackdrop = null
                    currentBackdrop = processed
                    backdropCrossfade.snapTo(1f)
                } else {
                    previousBackdrop = prev
                    backdropCrossfade.snapTo(initialProgress)
                    currentBackdrop = processed
                }
            } else {
                previousBackdrop = null
                currentBackdrop = processed
                backdropCrossfade.snapTo(1f)
            }
        }
    }

    val mixSyncValue = mixSyncProgressState.value
    val isMixSyncActive = mixSyncValue != null
    val hasPendingCrossfade = currentBackdrop != null && previousBackdrop != null && !lightMode

    LaunchedEffect(mixSyncValue, hasPendingCrossfade) {
        if (!hasPendingCrossfade) return@LaunchedEffect
        val p = mixSyncValue ?: return@LaunchedEffect
        if (p >= 0.999f) {
            backdropCrossfade.snapTo(1f)
            previousBackdrop = null
        } else {
            backdropCrossfade.snapTo(p.coerceIn(0f, 1f))
        }
    }

    LaunchedEffect(currentBackdrop, lightMode, isMixSyncActive) {
        if (currentBackdrop != null && previousBackdrop != null && !latestLightMode) {
            if (!isMixSyncActive) {
                val remaining = (1f - backdropCrossfade.value).coerceIn(0f, 1f)
                if (remaining <= 0.001f) {
                    backdropCrossfade.snapTo(1f)
                } else {
                    val duration = (remaining.coerceIn(0.15f, 1f) * crossfadeDurationMs)
                        .toInt()
                        .coerceAtLeast(180)
                    backdropCrossfade.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = duration,
                            easing = if (
                                latestStageStyle == FullscreenV2StageStyle.FluidGlass &&
                                latestCoverTransitionStyle == CoverTransitionStyle.DepthDissolve
                            ) {
                                DepthDissolveBackdropEasing
                            } else {
                                FastOutSlowInEasing
                            },
                        ),
                    )
                }
                previousBackdrop = null
            }
        } else {
            if (backdropCrossfade.value != 1f) {
                backdropCrossfade.snapTo(1f)
            }
            previousBackdrop = null
        }
    }

    val isDarkStage = !lightMode || isDarkTheme || stageStyle == FullscreenV2StageStyle.Cinematic
    val fallbackTint = remember(trackRgbColor) {
        fullscreenTintColor(
            rgb = trackRgbColor?.let { ThemeRgbColor(it.r, it.g, it.b) },
            fallback = DefaultPlayerBackgroundColor,
        )
    }
    val dominantColor = currentBackdrop?.dominantColor ?: fallbackTint
    val auraColors = currentBackdrop?.auraColors
    val accentColor = auraColors?.primary ?: fallbackAccent
    val readableAccent = remember(accentColor, isDarkStage) {
        ensureV2ReadableAccent(accentColor, lightMode = !isDarkStage)
    }

    val heroBitmap = if (
        coverUrl != null &&
        (coverUrl == swipeCommittedCoverUrl || currentBackdrop?.coverUrl == coverUrl || currentBackdrop == null)
    ) {
        coverBitmapCache[coverUrl] ?: currentBackdrop?.rawBitmap
    } else {
        currentBackdrop?.rawBitmap
    }
    val prevBitmap = prevCoverUrl?.let { coverBitmapCache[it] }
    val nextBitmap = nextCoverUrl?.let { coverBitmapCache[it] }
    val backdropCrossfadeProgressProvider = remember(backdropCrossfade, mixSyncProgressState) {
        {
            if (previousBackdrop != null) {
                mixSyncProgressState.value ?: backdropCrossfade.value
            } else {
                backdropCrossfade.value
            }
        }
    }

    return V2ArtworkState(
        coverUrl = coverUrl,
        heroBitmap = heroBitmap,
        prevBitmap = prevBitmap,
        nextBitmap = nextBitmap,
        blurredBackdrop = currentBackdrop?.blurredBackdrop,
        previousBlurredBackdrop = previousBackdrop?.blurredBackdrop,
        blurredBottom = currentBackdrop?.blurredBottom,
        previousBlurredBottom = previousBackdrop?.blurredBottom,
        previousRawBitmap = previousBackdrop?.rawBitmap,
        backdropCrossfadeProgress = 1f,
        skipHeroCrossfade = coverUrl != null && (skipCrossfadeForUrl == coverUrl || swipeCommittedCoverUrl == coverUrl),
        auraColors = auraColors,
        dominantColor = dominantColor,
        accentColor = accentColor,
        readableAccent = readableAccent,
        isDarkBackdrop = isDarkStage,
        topLuminance = currentBackdrop?.topLuminance ?: 0f,
        lyricsZoneLuminance = currentBackdrop?.lyricsZoneMetrics?.luminance ?: dominantColor.luminance(),
        lyricsZonePeakLuminance = currentBackdrop?.lyricsZoneMetrics?.peakLuminance ?: dominantColor.luminance(),
        lyricsZoneContrast = currentBackdrop?.lyricsZoneMetrics?.contrast ?: 0f,
        coverBitmapCache = coverBitmapCache,
        backdropCrossfadeProgressProvider = backdropCrossfadeProgressProvider,
        blurredBgEnabled = blurredBg,
        settledCoverUrl = currentBackdrop?.coverUrl,
        previousDominantColor = previousBackdrop?.dominantColor,
    )
}

/**
 * Fullscreen Player V2 backdrop supporting smooth animated transitions between
 * [FullscreenV2StageStyle.FluidGlass] and [FullscreenV2StageStyle.Cinematic],
 * GPU [BeatAuraCanvas], optional live video clip surface in both stage styles
 * (Android native + Desktop frame stream), lyrics dim scrim, and [MixTransitionOverlay].
 */
@Composable
internal fun V2BackdropLayer(
    artworkState: V2ArtworkState,
    stageStyle: FullscreenV2StageStyle = FullscreenV2StageStyle.FluidGlass,
    isPlaying: Boolean,
    beatLevelProvider: () -> Float,
    auraClockProvider: () -> Float,
    trackRgbColor: RgbColor? = null,
    videoClipUrl: String? = null,
    isResolvingClip: Boolean = false,
    clipPlaying: Boolean = isPlaying,
    playerVideoClips: Boolean = false,
    offlineMode: Boolean = false,
    beatPulseEnabled: Boolean = true,
    lyricsDimProgress: Float = 0f,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    coverSwipeController: InteractiveTrackSwipeController? = null,
    currentTrackId: String? = null,
    prevTrackCoverUrl: String? = null,
    nextTrackCoverUrl: String? = null,
    swipePageWidthPx: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val isDarkTheme = YaWaveTheme.isDark
    val colors = YaWaveTheme.colors
    var backdropWidthPx by remember { mutableFloatStateOf(0f) }
    var backdropHeightPx by remember { mutableFloatStateOf(0f) }
    val effectiveSwipeWidthPx = (if (swipePageWidthPx > 1f) swipePageWidthPx else backdropWidthPx).coerceAtLeast(1f)

    val cinematicWeight by animateFloatAsState(
        targetValue = if (stageStyle == FullscreenV2StageStyle.Cinematic) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(durationMillis = 480, easing = FastOutSlowInEasing)
        },
        label = "v2StageStyleWeight",
    )

    val darkPlayerBase = if (isDarkTheme) colors.backgroundColorPrimaryEnabledPlayer else Color(0xFF141414)
    val baseWashTarget = remember(artworkState.dominantColor, lightMode, isDarkTheme, colors, darkPlayerBase) {
        when {
            lightMode && !isDarkTheme -> lerp(colors.backgroundColorPrimaryEnabledPopover, artworkState.accentColor, 0.10f)
            lightMode -> lerp(darkPlayerBase, artworkState.dominantColor, 0.32f)
            else -> artworkState.dominantColor
        }
    }
    val isDepthDissolve = stageStyle == FullscreenV2StageStyle.FluidGlass &&
        coverTransitionStyle == CoverTransitionStyle.DepthDissolve
    val animatedBaseWashColor by animateColorAsState(
        targetValue = baseWashTarget,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(
                durationMillis = if (isDepthDissolve) {
                    950
                } else if (activeMixVisual != null && mixTransitionAnimation) {
                    1100
                } else {
                    700
                },
                easing = if (isDepthDissolve) {
                    DepthDissolveBackdropEasing
                } else {
                    FastOutSlowInEasing
                },
            )
        },
        label = "v2BaseWashColor",
    )
    val baseWashColor = if (artworkState.previousDominantColor != null && !lightMode) {
        lerp(
            artworkState.previousDominantColor,
            artworkState.dominantColor,
            artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f),
        )
    } else {
        animatedBaseWashColor
    }

    val targetLyricsDimAlpha = computeV2AdaptiveLyricsDimAlpha(
        backdropLuminance = artworkState.lyricsZoneLuminance,
        dominantLuminance = baseWashColor.luminance(),
        cinematicWeight = cinematicWeight,
        isDarkStage = artworkState.isDarkBackdrop,
        lyricsDimProgress = lyricsDimProgress,
        backdropPeakLuminance = artworkState.lyricsZonePeakLuminance,
        backdropContrast = artworkState.lyricsZoneContrast,
    )
    val adaptiveLyricsDimAlpha by animateFloatAsState(
        targetValue = targetLyricsDimAlpha,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2AdaptiveLyricsDimAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseWashColor)
            .onSizeChanged {
                backdropWidthPx = it.width.toFloat().coerceAtLeast(1f)
                backdropHeightPx = it.height.toFloat().coerceAtLeast(1f)
            },
    ) {
        val fluidAlpha = (1f - cinematicWeight).coerceIn(0f, 1f)
        // 1. FluidGlass Layer — exact Player V1 blurred-bg drifting cover (sits behind video clip & V1 scrims/aura)
        if (fluidAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = fluidAlpha },
            ) {
                if (lightMode) {
                    V2LightModeFrostedBackdrop(
                        accentColor = artworkState.accentColor,
                        dominantColor = artworkState.dominantColor,
                        isDarkTheme = isDarkTheme,
                    )
                } else {
                    val usePreBlurred = remember { needsCpuBlurFallback() || getPlatform().isMobile }
                    val baseAlpha = if (usePreBlurred) 0.58f else 0.62f
                    val driftModifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val t = auraClockProvider()
                            val s = 1.17f + 0.05f * sin(t * 0.39f)
                            scaleX = s
                            scaleY = s
                            translationX = 20f * sin(t * 0.33f)
                            translationY = 14f * sin(t * 0.48f)
                        }
                    Box(modifier = driftModifier) {
                        val prevRaw = artworkState.previousRawBitmap
                        val prevCpu = artworkState.previousBlurredBackdrop
                        val curRaw = artworkState.heroBitmap
                        val curCpu = artworkState.blurredBackdrop

                        if (usePreBlurred) {
                            if (prevCpu != null) {
                                Image(
                                    bitmap = prevCpu,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.High,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val fade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                            alpha = baseAlpha * (1f - fade)
                                        },
                                )
                            }
                            if (curCpu != null) {
                                Image(
                                    bitmap = curCpu,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.High,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val fade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                            alpha = baseAlpha * fade
                                        },
                                )
                            }
                        } else {
                            if (prevRaw != null) {
                                Image(
                                    bitmap = prevRaw,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(72.dp)
                                        .graphicsLayer {
                                            val fade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                            alpha = baseAlpha * (1f - fade)
                                        },
                                )
                            }
                            if (curRaw != null) {
                                Image(
                                    bitmap = curRaw,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(72.dp)
                                        .graphicsLayer {
                                            val fade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                            alpha = baseAlpha * fade
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Cinematic Full-Bleed Cover Layer (no infinite Ken Burns; crisp cover crossfade + legibility scrims)
        if (cinematicWeight > 0.005f) {
            val cinematicLyricsBlurAlpha = if (!lightMode && adaptiveLyricsDimAlpha > 0.02f) {
                (adaptiveLyricsDimAlpha / 0.44f).coerceIn(0f, 1f)
            } else {
                0f
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = cinematicWeight },
            ) {
                val showCinematicPrev by remember(coverSwipeController, currentTrackId, prevTrackCoverUrl) {
                    derivedStateOf {
                        coverSwipeController != null &&
                            prevTrackCoverUrl != null &&
                            coverSwipeController.effectiveOffsetX(currentTrackId) > 0.5f
                    }
                }
                val showCinematicNext by remember(coverSwipeController, currentTrackId, nextTrackCoverUrl) {
                    derivedStateOf {
                        coverSwipeController != null &&
                            nextTrackCoverUrl != null &&
                            coverSwipeController.effectiveOffsetX(currentTrackId) < -0.5f
                    }
                }
                val isCinematicSwiping by remember(coverSwipeController, currentTrackId) {
                    derivedStateOf {
                        coverSwipeController != null &&
                            (
                                coverSwipeController.isDragging ||
                                    coverSwipeController.isCommitting ||
                                    abs(coverSwipeController.effectiveOffsetX(currentTrackId)) > 0.5f
                                )
                    }
                }
                val skipHeroCrossfade = artworkState.skipHeroCrossfade
                val prevRaw = artworkState.previousRawBitmap
                val heroRaw = artworkState.heroBitmap
                val prevRawSwipe = artworkState.prevBitmap ?: prevTrackCoverUrl?.let { artworkState.coverBitmapCache[it] }
                val nextRawSwipe = artworkState.nextBitmap ?: nextTrackCoverUrl?.let { artworkState.coverBitmapCache[it] }
                val cpuBlurFallback = remember { needsCpuBlurFallback() }
                val cinematicImageModifier = if (!lightMode) {
                    if (!cpuBlurFallback) {
                        Modifier
                            .fillMaxSize()
                            .progressiveEdgeBlur(
                                topHeightPx = backdropHeightPx * 0.12f,
                                bottomHeightPx = backdropHeightPx * 0.42f,
                                topMaxRadiusPx = 16f,
                                bottomMaxRadiusPx = 36f,
                            )
                    } else {
                        Modifier
                            .fillMaxSize()
                            .progressiveBottomBlur(startYFraction = 0.54f, maxRadiusPx = 36f)
                    }
                } else {
                    Modifier.fillMaxSize()
                }
                val cinematicFeatherModifier = if (!lightMode) {
                    Modifier
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.00f to Color.White,
                                    0.56f to Color.White,
                                    0.70f to Color.White.copy(alpha = 0.80f),
                                    0.82f to Color.White.copy(alpha = 0.36f),
                                    0.93f to Color.White.copy(alpha = 0.08f),
                                    1.00f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                } else {
                    Modifier
                }

                // Subtle cover-matched blurred ambient wash visible behind feathered bottom & swipe gaps
                if (!lightMode) {
                    val prevAmbientBlur = artworkState.previousBlurredBackdrop
                    val curAmbientBlur = artworkState.blurredBackdrop
                    if (prevAmbientBlur != null) {
                        Image(
                            bitmap = prevAmbientBlur,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.High,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                    alpha = (1f - crossfade) * 0.55f
                                    scaleX = 1.08f
                                    scaleY = 1.08f
                                },
                        )
                    }
                    if (curAmbientBlur != null) {
                        Image(
                            bitmap = curAmbientBlur,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.High,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                    alpha = crossfade * 0.55f
                                    scaleX = 1.08f
                                    scaleY = 1.08f
                                },
                        )
                    }
                }

                if (showCinematicPrev) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val swipeOffset = coverSwipeController?.effectiveOffsetX(currentTrackId) ?: 0f
                                if (coverSwipeController != null && abs(swipeOffset) > 0.5f) {
                                    val slot = evaluateMobileCoverCarouselSlot(
                                        slotDelta = -1,
                                        swipeOffsetPx = swipeOffset,
                                        pageWidthPx = effectiveSwipeWidthPx,
                                    )
                                    translationX = slot.translationXPx
                                    scaleX = slot.scale
                                    scaleY = slot.scale
                                    rotationY = slot.rotationYDeg
                                    cameraDistance = 12f * this.density
                                    alpha = if (slot.visible) slot.alpha else 0f
                                    val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, effectiveSwipeWidthPx)
                                    if (cornerDp > 0.1f) {
                                        shape = RoundedCornerShape(cornerDp.dp)
                                        clip = true
                                    } else {
                                        clip = false
                                    }
                                } else {
                                    translationX = 0f
                                    scaleX = 1f
                                    scaleY = 1f
                                    rotationY = 0f
                                    alpha = 0f
                                    clip = false
                                }
                            }
                            .then(cinematicFeatherModifier),
                    ) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                            if (prevRawSwipe != null) {
                                Image(
                                    bitmap = prevRawSwipe,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.High,
                                    modifier = cinematicImageModifier,
                                )
                            } else {
                                CoverImage(
                                    url = prevTrackCoverUrl,
                                    size = null,
                                    cornerRadius = 0.dp,
                                    requestPx = 1000,
                                    modifier = cinematicImageModifier,
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val swipeOffset = coverSwipeController?.effectiveOffsetX(currentTrackId) ?: 0f
                            if (coverSwipeController != null && abs(swipeOffset) > 0.5f) {
                                val slot = evaluateMobileCoverCarouselSlot(
                                    slotDelta = 0,
                                    swipeOffsetPx = swipeOffset,
                                    pageWidthPx = effectiveSwipeWidthPx,
                                )
                                translationX = slot.translationXPx
                                scaleX = slot.scale
                                scaleY = slot.scale
                                rotationY = slot.rotationYDeg
                                cameraDistance = 12f * this.density
                                alpha = if (slot.visible) slot.alpha else 0f
                                val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, effectiveSwipeWidthPx)
                                if (cornerDp > 0.1f) {
                                    shape = RoundedCornerShape(cornerDp.dp)
                                    clip = true
                                } else {
                                    clip = false
                                }
                            } else {
                                translationX = 0f
                                scaleX = 1f
                                scaleY = 1f
                                rotationY = 0f
                                alpha = 1f
                                clip = false
                            }
                        }
                        .then(cinematicFeatherModifier),
                ) {
                    if (prevRaw != null && !skipHeroCrossfade && !isCinematicSwiping) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides artworkState.previousBlurredBottom) {
                            Image(
                                bitmap = prevRaw,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.High,
                                modifier = cinematicImageModifier
                                    .graphicsLayer {
                                        val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                        alpha = 1f - crossfade
                                    },
                            )
                        }
                    }
                    if (heroRaw != null) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides artworkState.blurredBottom) {
                            Image(
                                bitmap = heroRaw,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.High,
                                modifier = cinematicImageModifier
                                    .graphicsLayer {
                                        val crossfade = if (skipHeroCrossfade || isCinematicSwiping) {
                                            1f
                                        } else {
                                            artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                        }
                                        alpha = crossfade
                                    },
                            )
                        }
                    }
                }

                if (showCinematicNext) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val swipeOffset = coverSwipeController?.effectiveOffsetX(currentTrackId) ?: 0f
                                if (coverSwipeController != null && abs(swipeOffset) > 0.5f) {
                                    val slot = evaluateMobileCoverCarouselSlot(
                                        slotDelta = +1,
                                        swipeOffsetPx = swipeOffset,
                                        pageWidthPx = effectiveSwipeWidthPx,
                                    )
                                    translationX = slot.translationXPx
                                    scaleX = slot.scale
                                    scaleY = slot.scale
                                    rotationY = slot.rotationYDeg
                                    cameraDistance = 12f * this.density
                                    alpha = if (slot.visible) slot.alpha else 0f
                                    val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, effectiveSwipeWidthPx)
                                    if (cornerDp > 0.1f) {
                                        shape = RoundedCornerShape(cornerDp.dp)
                                        clip = true
                                    } else {
                                        clip = false
                                    }
                                } else {
                                    translationX = 0f
                                    scaleX = 1f
                                    scaleY = 1f
                                    rotationY = 0f
                                    alpha = 0f
                                    clip = false
                                }
                            }
                            .then(cinematicFeatherModifier),
                    ) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                            if (nextRawSwipe != null) {
                                Image(
                                    bitmap = nextRawSwipe,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.High,
                                    modifier = cinematicImageModifier,
                                )
                            } else {
                                CoverImage(
                                    url = nextTrackCoverUrl,
                                    size = null,
                                    cornerRadius = 0.dp,
                                    requestPx = 1000,
                                    modifier = cinematicImageModifier,
                                )
                            }
                        }
                    }
                }
                val isMobilePlatform = remember { getPlatform().isMobile }
                val preBlurredHero = artworkState.blurredBackdrop
                val cinematicBlurHero = if (isMobilePlatform && preBlurredHero != null) {
                    preBlurredHero
                } else {
                    artworkState.heroBitmap
                }
                if (cinematicLyricsBlurAlpha > 0.01f && cinematicBlurHero != null) {
                    val usingPreBlurred = isMobilePlatform && preBlurredHero != null
                    Image(
                        bitmap = cinematicBlurHero,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (usingPreBlurred) Modifier else Modifier.blur(12.dp))
                            .graphicsLayer { alpha = cinematicLyricsBlurAlpha },
                    )
                }
            }
        }

        // 3. Live Video Clip Layer (isolated leaf so 24 FPS frames never recompose V2BackdropLayer / FullscreenPlayerV2)
        if (playerVideoClips && !offlineMode && !lightMode) {
            V2BackdropVideoClipLayer(
                videoClipUrl = videoClipUrl,
                isResolvingClip = isResolvingClip,
                clipPlaying = clipPlaying,
                isPlaying = isPlaying,
                fluidAlpha = fluidAlpha,
                cinematicWeight = cinematicWeight,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 3b. FluidGlass Overlay — exact Player V1 blurred-bg scrims + radial vignette + BeatAura
        if (fluidAlpha > 0.005f && !lightMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = fluidAlpha },
            ) {
                // Player V1 smooth ease-in-out vertical scrim
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = createEaseInOutScrimStops(
                                    backgroundColor = baseWashColor.copy(alpha = 0.92f),
                                    startYFraction = 0.20f,
                                ),
                            ),
                        ),
                )

                // Player V1 cover-tinted radial vignette
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val vignetteBrush = if (size.width > 1f && size.height > 1f) {
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        baseWashColor.copy(alpha = 0.55f),
                                    ),
                                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                                    radius = size.maxDimension * 0.65f,
                                )
                            } else {
                                null
                            }
                            onDrawBehind {
                                if (vignetteBrush != null) {
                                    drawRect(brush = vignetteBrush)
                                }
                            }
                        },
                )

                if (beatPulseEnabled) {
                    BeatAuraCanvas(
                        baseColor = trackRgbColor,
                        bassLevelProvider = beatLevelProvider,
                        timeSecProvider = auraClockProvider,
                        centerXFraction = 0.5f,
                        centerYFraction = 0.46f,
                        intensity = 0.58f,
                        fallbackColor = artworkState.dominantColor,
                        coverColors = artworkState.auraColors,
                        isPlaying = isPlaying,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // 3c. Cinematic top & bottom gradient scrims (on top of both cover and video clip)
        if (cinematicWeight > 0.005f) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = cinematicWeight },
            ) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.58f),
                        0.24f to Color.Black.copy(alpha = 0.18f),
                        0.52f to Color.Black.copy(alpha = 0.04f),
                        0.76f to Color.Black.copy(alpha = 0.40f),
                        1.00f to Color.Black.copy(alpha = 0.72f),
                    ),
                )
            }
        }

        // 4. Adaptive lyrics dim scrim — darkens bright covers AND high-contrast neon art behind lyrics
        if (adaptiveLyricsDimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = adaptiveLyricsDimAlpha)),
            )
        }

        // 5. Dual-color DJ / Crossfade MixTransitionOverlay
        if (activeMixVisual != null && mixTransitionAnimation && !lightMode) {
            MixTransitionOverlay(
                activeMix = activeMixVisual,
                enabled = true,
                isPlaying = isPlaying,
                surface = MixVisualSurface.Fullscreen,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun V2BackdropVideoClipLayer(
    videoClipUrl: String?,
    isResolvingClip: Boolean,
    clipPlaying: Boolean,
    isPlaying: Boolean,
    fluidAlpha: Float,
    cinematicWeight: Float,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    var nativeReadyClipUrl by remember { mutableStateOf<String?>(null) }
    var hadNativeClipVisual by remember { mutableStateOf(false) }
    val lastFrameHolder = remember { arrayOfNulls<ImageBitmap>(1) }

    val liveClipFrame = rememberWaveClipFrame(
        videoUrl = videoClipUrl,
        playing = clipPlaying,
    )
    if (liveClipFrame != null) {
        lastFrameHolder[0] = liveClipFrame
    }
    val effectiveClipFrame = liveClipFrame ?: lastFrameHolder[0]
    val nativeClipReady = videoClipUrl != null && nativeReadyClipUrl == videoClipUrl
    LaunchedEffect(nativeClipReady) {
        if (nativeClipReady && !hadNativeClipVisual) {
            hadNativeClipVisual = true
        }
    }
    val clipPendingOrActive = videoClipUrl != null || isResolvingClip
    val hasClipVisual = !lightMode && clipPendingOrActive && (
        effectiveClipFrame != null || nativeClipReady || hadNativeClipVisual
    )
    val clipVisibleAlphaState = animateFloatAsState(
        targetValue = if (hasClipVisual && isPlaying) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(
                durationMillis = if (isPlaying) 420 else 360,
                easing = FastOutSlowInEasing,
            )
        },
        label = "v2ClipVisibleAlpha",
    )
    val clipVisibleAlpha = clipVisibleAlphaState.value
    LaunchedEffect(videoClipUrl, isResolvingClip) {
        if (videoClipUrl == null && !isResolvingClip) {
            snapshotFlow { clipVisibleAlphaState.value }.first { it <= 0.005f }
            lastFrameHolder[0] = null
            nativeReadyClipUrl = null
            hadNativeClipVisual = false
        }
    }

    val videoClipActive = !videoClipUrl.isNullOrBlank() || (effectiveClipFrame != null && clipVisibleAlpha > 0.005f)
    if (!videoClipActive) return

    val clipScale = 1f + 0.08f * fluidAlpha
    val clipScaleModifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
            scaleX = clipScale
            scaleY = clipScale
        }
    Box(modifier = modifier) {
        if (effectiveClipFrame != null) {
            if (clipVisibleAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = clipVisibleAlpha },
                ) {
                    if (fluidAlpha < 0.995f) {
                        Image(
                            bitmap = effectiveClipFrame,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.High,
                            modifier = clipScaleModifier,
                        )
                    }
                    if (fluidAlpha > 0.005f) {
                        val clipBlurRadius = remember { if (getPlatform().isMobile) 14.dp else 28.dp }
                        Image(
                            bitmap = effectiveClipFrame,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Low,
                            modifier = clipScaleModifier
                                .blur(clipBlurRadius)
                                .graphicsLayer {
                                    alpha = if (fluidAlpha >= 0.995f) 1f else fluidAlpha
                                },
                        )
                    }
                }
            }
        } else if (!videoClipUrl.isNullOrBlank()) {
            WaveClipVideoSurface(
                videoUrl = videoClipUrl,
                playing = isPlaying && !lightMode,
                onReadyChanged = { ready ->
                    nativeReadyClipUrl = when {
                        ready -> videoClipUrl
                        nativeReadyClipUrl == videoClipUrl -> null
                        else -> nativeReadyClipUrl
                    }
                },
                blurProgress = if (fluidAlpha > 0.01f) fluidAlpha else 0f,
                alpha = clipVisibleAlpha,
                modifier = clipScaleModifier,
            )
        }
        if (clipVisibleAlpha > 0.005f && cinematicWeight > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.24f * clipVisibleAlpha * cinematicWeight)),
            )
        }
        if (clipVisibleAlpha > 0.005f && fluidAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f * clipVisibleAlpha * fluidAlpha)),
            )
        }
    }
}

@Composable
private fun V2LightModeFrostedBackdrop(
    accentColor: Color,
    dominantColor: Color,
    isDarkTheme: Boolean,
) {
    val colors = YaWaveTheme.colors
    val darkPopover = if (isDarkTheme) colors.backgroundColorPrimaryEnabledPopover else Color(0xFF1A1A1A)
    val darkPlayer = if (isDarkTheme) colors.backgroundColorPrimaryEnabledPlayer else Color(0xFF141414)
    val lightPopover = if (!isDarkTheme) colors.backgroundColorPrimaryEnabledPopover else Color(0xFFF5F5F5)
    val lightBasic = if (!isDarkTheme) colors.backgroundColorPrimaryEnabledBasic else Color(0xFFF5F5F5)

    Canvas(modifier = Modifier.fillMaxSize()) {
        val topColor = if (isDarkTheme) {
            lerp(darkPopover, dominantColor, 0.36f)
        } else {
            lerp(lightPopover, accentColor, 0.10f)
        }
        val bottomColor = if (isDarkTheme) {
            darkPlayer
        } else {
            lerp(lightBasic, accentColor, 0.05f)
        }
        drawRect(
            brush = Brush.verticalGradient(
                0f to topColor,
                1f to bottomColor,
            ),
        )
        val glowColor = if (isDarkTheme) {
            accentColor.copy(alpha = 0.14f)
        } else {
            accentColor.copy(alpha = 0.14f)
        }
        drawCircle(
            brush = Brush.radialGradient(
                0f to glowColor,
                1f to Color.Transparent,
                center = Offset(size.width * 0.5f, size.height * 0.42f),
                radius = maxOf(size.width, size.height) * 0.55f,
            ),
            radius = maxOf(size.width, size.height) * 0.55f,
            center = Offset(size.width * 0.5f, size.height * 0.42f),
        )
    }
}

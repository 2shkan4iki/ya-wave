package com.yawave.app.ui.shell.v2

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.components.BeatAuraCanvas
import com.yawave.app.ui.player.CoverAuraColors
import com.yawave.app.ui.player.DefaultPlayerBackgroundColor
import com.yawave.app.ui.player.createBlurredFullBitmap
import com.yawave.app.ui.player.disableHardwareBitmaps
import com.yawave.app.ui.player.extractBottomAverageColor
import com.yawave.app.ui.player.extractCoverAuraColors
import com.yawave.app.ui.player.extractTopRegionLuminance
import com.yawave.app.ui.player.toReadableImageBitmap
import com.yawave.app.ui.shell.MixTransitionOverlay
import com.yawave.app.ui.shell.MixVisualSurface
import com.yawave.app.ui.shell.fullscreenTintColor
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.RgbColor as ThemeRgbColor
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.WaveClipVideoSurface
import com.yawave.app.ui.wave.rememberWaveClipFrame
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val V2_COVER_CACHE_LIMIT = 12

private data class V2ProcessedBackdrop(
    val coverUrl: String,
    val rawBitmap: ImageBitmap,
    val blurredBackdrop: ImageBitmap?,
    val dominantColor: Color,
    val auraColors: CoverAuraColors?,
    val topLuminance: Float,
)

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
    val previousRawBitmap: ImageBitmap?,
    val backdropCrossfadeProgress: Float,
    val skipHeroCrossfade: Boolean,
    val auraColors: CoverAuraColors?,
    val dominantColor: Color,
    val accentColor: Color,
    val readableAccent: Color,
    val isDarkBackdrop: Boolean,
    val topLuminance: Float,
    val coverBitmapCache: Map<String, ImageBitmap>,
    val backdropCrossfadeProgressProvider: () -> Float = { backdropCrossfadeProgress },
    val blurredBgEnabled: Boolean = true,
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
): V2ArtworkState {
    val platformContext = LocalPlatformContext.current
    val isDarkTheme = YaWaveTheme.isDark
    val latestLightMode by rememberUpdatedState(lightMode)
    val latestBlurredBg by rememberUpdatedState(blurredBg)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)
    val latestSwipeCommittedUrl by rememberUpdatedState(swipeCommittedCoverUrl)
    val latestOnConsumeSwipeUrl by rememberUpdatedState(onConsumeSwipeCommittedCoverUrl)

    val heroRequest = remember(platformContext, coverUrl) {
        coverUrl?.let { url ->
            ImageRequest.Builder(platformContext)
                .data(url)
                .size(800, 800)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        }
    }
    val prevRequest = remember(platformContext, prevCoverUrl, preloadAdjacent) {
        if (preloadAdjacent && prevCoverUrl != null) {
            ImageRequest.Builder(platformContext)
                .data(prevCoverUrl)
                .size(800, 800)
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
                .size(800, 800)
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
        if (existing != null && existing.coverUrl == coverUrl && (!blurredBg || lightMode || existing.blurredBackdrop != null)) {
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
            val shouldComputeBlur = latestBlurredBg && !latestLightMode
            val processed = withContext(Dispatchers.Default) {
                val avgColor = extractBottomAverageColor(resolvedBitmap)
                val aura = extractCoverAuraColors(resolvedBitmap)
                val topLum = extractTopRegionLuminance(resolvedBitmap)
                val blurred = if (shouldComputeBlur) {
                    createBlurredFullBitmap(
                        source = resolvedBitmap,
                        blurRadius = 28,
                        maxWidth = 140,
                    )
                } else {
                    null
                }
                V2ProcessedBackdrop(
                    coverUrl = coverUrl,
                    rawBitmap = resolvedBitmap,
                    blurredBackdrop = blurred,
                    dominantColor = avgColor,
                    auraColors = aura,
                    topLuminance = topLum,
                )
            }

            val prev = currentBackdrop
            skipCrossfadeForUrl = if (wasCommittedSwipe) coverUrl else null
            if (wasCommittedSwipe) {
                latestOnConsumeSwipeUrl()
            }

            if (prev != null && prev.coverUrl != coverUrl && !latestLightMode && !wasCommittedSwipe) {
                val mix = latestActiveMixVisual
                crossfadeDurationMs = if (mix != null && latestMixTransitionAnimation) {
                    (mix.durationMs * 0.65).toInt().coerceIn(850, 1800)
                } else {
                    720
                }
                previousBackdrop = prev
                backdropCrossfade.snapTo(0f)
                currentBackdrop = processed
            } else {
                previousBackdrop = null
                currentBackdrop = processed
                backdropCrossfade.snapTo(1f)
            }
        }
    }

    LaunchedEffect(currentBackdrop) {
        if (currentBackdrop != null && previousBackdrop != null && !latestLightMode) {
            backdropCrossfade.snapTo(0f)
            backdropCrossfade.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = crossfadeDurationMs,
                    easing = FastOutSlowInEasing,
                ),
            )
            previousBackdrop = null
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

    val heroBitmap = coverUrl?.let { coverBitmapCache[it] } ?: currentBackdrop?.rawBitmap
    val prevBitmap = prevCoverUrl?.let { coverBitmapCache[it] }
    val nextBitmap = nextCoverUrl?.let { coverBitmapCache[it] }
    val backdropCrossfadeProgressProvider = remember(backdropCrossfade) {
        { backdropCrossfade.value }
    }

    return V2ArtworkState(
        coverUrl = coverUrl,
        heroBitmap = heroBitmap,
        prevBitmap = prevBitmap,
        nextBitmap = nextBitmap,
        blurredBackdrop = currentBackdrop?.blurredBackdrop,
        previousBlurredBackdrop = previousBackdrop?.blurredBackdrop,
        previousRawBitmap = previousBackdrop?.rawBitmap,
        backdropCrossfadeProgress = 1f,
        skipHeroCrossfade = coverUrl != null && skipCrossfadeForUrl == coverUrl,
        auraColors = auraColors,
        dominantColor = dominantColor,
        accentColor = accentColor,
        readableAccent = readableAccent,
        isDarkBackdrop = isDarkStage,
        topLuminance = currentBackdrop?.topLuminance ?: 0f,
        coverBitmapCache = coverBitmapCache,
        backdropCrossfadeProgressProvider = backdropCrossfadeProgressProvider,
        blurredBgEnabled = blurredBg,
    )
}

/**
 * Fullscreen Player V2 backdrop supporting smooth animated transitions between
 * [FullscreenV2StageStyle.FluidGlass] and [FullscreenV2StageStyle.Cinematic],
 * GPU [BeatAuraCanvas], optional live video clip surface, lyrics dim scrim,
 * and [MixTransitionOverlay].
 */
@Composable
fun V2BackdropLayer(
    artworkState: V2ArtworkState,
    stageStyle: FullscreenV2StageStyle,
    fxMode: FullscreenV2FxMode,
    isPlaying: Boolean,
    beatLevelProvider: () -> Float,
    auraClockProvider: () -> Float,
    trackRgbColor: RgbColor? = null,
    videoClipUrl: String? = null,
    playerVideoClips: Boolean = false,
    offlineMode: Boolean = false,
    lyricsDimProgress: Float = 0f,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val isDarkTheme = YaWaveTheme.isDark

    val cinematicWeight by animateFloatAsState(
        targetValue = if (stageStyle == FullscreenV2StageStyle.Cinematic) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(durationMillis = 480, easing = FastOutSlowInEasing)
        },
        label = "v2StageStyleWeight",
    )

    val baseWashTarget = remember(artworkState.dominantColor, lightMode, isDarkTheme) {
        when {
            lightMode && !isDarkTheme -> lerp(Color(0xFFF3F4F8), artworkState.accentColor, 0.14f)
            lightMode -> lerp(Color(0xFF101217), artworkState.dominantColor, 0.35f)
            else -> lerp(Color(0xFF0A0B0F), artworkState.dominantColor, 0.72f)
        }
    }
    val baseWashColor by animateColorAsState(
        targetValue = baseWashTarget,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 650),
        label = "v2BaseWashColor",
    )

    val effectiveClipUrl = if (
        stageStyle == FullscreenV2StageStyle.Cinematic &&
        playerVideoClips &&
        !offlineMode &&
        !lightMode
    ) {
        videoClipUrl
    } else {
        null
    }
    var nativeClipReady by remember(effectiveClipUrl) { mutableStateOf(false) }
    val clipFrame = rememberWaveClipFrame(
        videoUrl = effectiveClipUrl,
        playing = isPlaying && effectiveClipUrl != null,
    )
    val hasClipVisual = effectiveClipUrl != null && (clipFrame != null || nativeClipReady)
    val clipAlpha by animateFloatAsState(
        targetValue = if (hasClipVisual && isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "v2ClipAlpha",
    )

    Box(modifier = modifier.fillMaxSize().background(baseWashColor)) {
        // 1. FluidGlass Layer
        val fluidAlpha = (1f - cinematicWeight).coerceIn(0f, 1f)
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
                    if (artworkState.blurredBgEnabled) {
                        val prevBlur = artworkState.previousBlurredBackdrop
                        val curBlur = artworkState.blurredBackdrop

                        if (prevBlur != null) {
                            Image(
                                bitmap = prevBlur,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                        alpha = (1f - crossfade) * 0.42f
                                        scaleX = 1.08f
                                        scaleY = 1.08f
                                    },
                            )
                        }
                        if (curBlur != null) {
                            Image(
                                bitmap = curBlur,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                        alpha = crossfade * 0.42f
                                        scaleX = 1.08f
                                        scaleY = 1.08f
                                    },
                            )
                        } else if (artworkState.heroBitmap != null) {
                            Image(
                                bitmap = artworkState.heroBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Low,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(44.dp)
                                    .graphicsLayer {
                                        alpha = 0.34f
                                        scaleX = 1.12f
                                        scaleY = 1.12f
                                    },
                            )
                        }
                    }

                    val auraIntensity = when (fxMode) {
                        FullscreenV2FxMode.Calm -> 0.56f
                        FullscreenV2FxMode.Wave -> 0.88f
                        FullscreenV2FxMode.Stage -> 1.0f
                    }
                    BeatAuraCanvas(
                        baseColor = trackRgbColor,
                        bassLevelProvider = {
                            if (fxMode == FullscreenV2FxMode.Calm) 0f else beatLevelProvider()
                        },
                        timeSecProvider = auraClockProvider,
                        centerXFraction = 0.5f,
                        centerYFraction = 0.46f,
                        intensity = auraIntensity,
                        fallbackColor = artworkState.dominantColor,
                        coverColors = artworkState.auraColors,
                        isPlaying = isPlaying,
                        pausedOpacityFactor = if (fxMode == FullscreenV2FxMode.Calm) 0.48f else 0.26f,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Soft radial vignette for depth and guaranteed HUD legibility
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val radius = maxOf(size.width, size.height) * 0.82f
                        drawRect(
                            brush = Brush.radialGradient(
                                0.0f to Color.Transparent,
                                0.58f to Color.Black.copy(alpha = 0.14f),
                                1.0f to Color.Black.copy(alpha = 0.56f),
                                center = Offset(size.width * 0.5f, size.height * 0.46f),
                                radius = radius.coerceAtLeast(1f),
                            ),
                        )
                    }
                }
            }
        }

        // 2. Cinematic Layer (Full-bleed artwork or live video clip + subtle Ken Burns + scrims)
        if (cinematicWeight > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = cinematicWeight },
            ) {
                val scaleAnimState: State<Float>?
                val panAnimState: State<Float>?
                if (isPlaying && !lightMode && !hasClipVisual) {
                    val infiniteTransition = rememberInfiniteTransition(label = "v2KenBurns")
                    scaleAnimState = infiniteTransition.animateFloat(
                        initialValue = 1.02f,
                        targetValue = 1.10f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 18_000, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "v2KenBurnsScale",
                    )
                    panAnimState = infiniteTransition.animateFloat(
                        initialValue = -0.018f,
                        targetValue = 0.018f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 22_000, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "v2KenBurnsPan",
                    )
                } else {
                    scaleAnimState = null
                    panAnimState = null
                }

                val skipHeroCrossfade = artworkState.skipHeroCrossfade
                val prevRaw = artworkState.previousRawBitmap
                val heroRaw = artworkState.heroBitmap

                if (prevRaw != null && !skipHeroCrossfade) {
                    Image(
                        bitmap = prevRaw,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val crossfade = artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                val kenBurnsScale = scaleAnimState?.value ?: 1.02f
                                val kenBurnsPanX = panAnimState?.value ?: 0f
                                alpha = 1f - crossfade
                                scaleX = kenBurnsScale
                                scaleY = kenBurnsScale
                                translationX = size.width * kenBurnsPanX
                            },
                    )
                }
                if (heroRaw != null) {
                    Image(
                        bitmap = heroRaw,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val crossfade = if (skipHeroCrossfade) {
                                    1f
                                } else {
                                    artworkState.backdropCrossfadeProgressProvider().coerceIn(0f, 1f)
                                }
                                val kenBurnsScale = scaleAnimState?.value ?: 1.02f
                                val kenBurnsPanX = panAnimState?.value ?: 0f
                                alpha = crossfade
                                scaleX = kenBurnsScale
                                scaleY = kenBurnsScale
                                translationX = size.width * kenBurnsPanX
                            },
                    )
                }

                if (effectiveClipUrl != null) {
                    val handledNatively = WaveClipVideoSurface(
                        videoUrl = effectiveClipUrl,
                        playing = isPlaying,
                        onReadyChanged = { nativeClipReady = it },
                        alpha = clipAlpha,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!handledNatively && clipFrame != null && clipAlpha > 0.005f) {
                        Image(
                            bitmap = clipFrame,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = clipAlpha },
                        )
                    }
                }

                // Cinematic top & bottom gradient scrims for crisp HUD contrast
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.00f to Color.Black.copy(alpha = 0.62f),
                            0.24f to Color.Black.copy(alpha = 0.18f),
                            0.52f to Color.Black.copy(alpha = 0.08f),
                            0.76f to Color.Black.copy(alpha = 0.46f),
                            1.00f to Color.Black.copy(alpha = 0.84f),
                        ),
                    )
                }
            }
        }

        // 3. Ambient lyrics dim scrim
        val clampedLyricsDim = lyricsDimProgress.coerceIn(0f, 1f)
        if (clampedLyricsDim > 0.005f) {
            val effectiveDarkStage = artworkState.isDarkBackdrop || stageStyle == FullscreenV2StageStyle.Cinematic
            val dimColor = if (effectiveDarkStage) {
                Color.Black.copy(alpha = 0.38f * clampedLyricsDim)
            } else {
                Color.White.copy(alpha = 0.28f * clampedLyricsDim)
            }
            Box(modifier = Modifier.fillMaxSize().background(dimColor))
        }

        // 4. Dual-color DJ / Crossfade MixTransitionOverlay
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
private fun V2LightModeFrostedBackdrop(
    accentColor: Color,
    dominantColor: Color,
    isDarkTheme: Boolean,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val topColor = if (isDarkTheme) {
            lerp(Color(0xFF141720), dominantColor, 0.42f)
        } else {
            lerp(Color(0xFFF6F7FB), accentColor, 0.16f)
        }
        val bottomColor = if (isDarkTheme) {
            Color(0xFF0C0D12)
        } else {
            lerp(Color(0xFFECEEF4), accentColor, 0.08f)
        }
        drawRect(
            brush = Brush.verticalGradient(
                0f to topColor,
                1f to bottomColor,
            ),
        )
        val glowColor = if (isDarkTheme) {
            accentColor.copy(alpha = 0.16f)
        } else {
            accentColor.copy(alpha = 0.18f)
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

/**
 * Reactive multi-ring radial halo + crisp animated beat-phase shimmer arc drawn behind
 * the floating cover hero when [fxMode] is [FullscreenV2FxMode.Stage].
 * Reads [beatLevelProvider] and [DjTelemetryBus.beatPhase01] strictly in draw scope.
 */
@Composable
fun V2StageAudioHalo(
    fxMode: FullscreenV2FxMode,
    auraColors: CoverAuraColors?,
    fallbackAccent: Color,
    beatLevelProvider: () -> Float,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    if (lightMode || fxMode != FullscreenV2FxMode.Stage) return

    val primaryTarget = auraColors?.primary ?: fallbackAccent
    val secondaryTarget = auraColors?.secondary ?: lerp(primaryTarget, Color.White, 0.35f)
    val primaryColor by animateColorAsState(
        targetValue = primaryTarget,
        animationSpec = tween(durationMillis = 520),
        label = "v2HaloPrimary",
    )
    val secondaryColor by animateColorAsState(
        targetValue = secondaryTarget,
        animationSpec = tween(durationMillis = 520),
        label = "v2HaloSecondary",
    )
    val presence by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "v2HaloPresence",
    )

    Canvas(modifier = modifier) {
        if (presence <= 0.005f || size.width <= 1f || size.height <= 1f) return@Canvas
        val beat = beatLevelProvider().coerceIn(0f, 1f)
        val beatPhase = DjTelemetryBus.beatPhase01.coerceIn(0f, 1f)
        val (haloScale, haloAlpha) = computeV2StageHaloParams(
            fxMode = fxMode,
            beatLevel = beat,
            beatPhase01 = beatPhase,
            isPlaying = isPlaying,
            lightMode = lightMode,
        )
        val effectiveAlpha = (haloAlpha * presence).coerceIn(0f, 0.85f)
        if (effectiveAlpha <= 0.005f) return@Canvas

        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val baseRadius = min(size.width, size.height) * 0.5f
        val outerRadius = baseRadius * haloScale
        val innerRadius = baseRadius * (0.86f + beat * 0.06f)

        // Outer soft bloom halo
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to primaryColor.copy(alpha = 0f),
                0.62f to primaryColor.copy(alpha = effectiveAlpha * 0.32f),
                0.82f to secondaryColor.copy(alpha = effectiveAlpha * 0.24f),
                1.00f to Color.Transparent,
                center = center,
                radius = outerRadius.coerceAtLeast(1f),
            ),
            radius = outerRadius,
            center = center,
        )

        // Crisp concentric reactive rings
        val ringStrokePx = (1.5f + beat * 1.5f).dp.toPx()
        drawCircle(
            color = primaryColor.copy(alpha = (effectiveAlpha * 0.42f).coerceIn(0f, 1f)),
            radius = innerRadius,
            center = center,
            style = Stroke(width = ringStrokePx),
        )
        drawCircle(
            color = secondaryColor.copy(alpha = (effectiveAlpha * 0.22f).coerceIn(0f, 1f)),
            radius = innerRadius * 1.07f,
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )

        // Animated beat-phase shimmer arc
        val sweepDeg = 72f + beat * 56f
        val startAngleDeg = (beatPhase * 360f) - 90f
        val arcRadius = innerRadius * 1.025f
        val topLeft = Offset(center.x - arcRadius, center.y - arcRadius)
        val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
        drawArc(
            brush = Brush.sweepGradient(
                0.0f to primaryColor.copy(alpha = 0.05f),
                0.35f to lerp(primaryColor, Color.White, 0.45f).copy(alpha = (effectiveAlpha * 0.85f).coerceIn(0f, 1f)),
                0.70f to secondaryColor.copy(alpha = (effectiveAlpha * 0.55f).coerceIn(0f, 1f)),
                1.0f to primaryColor.copy(alpha = 0.05f),
                center = center,
            ),
            startAngle = startAngleDeg,
            sweepAngle = sweepDeg,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = (2.2f + beat * 1.4f).dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

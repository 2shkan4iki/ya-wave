package com.yawave.app.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.yawave.app.ui.shell.LocalSplashVisible
import com.yawave.app.ui.theme.LocalWinterMotion
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class ProcessedArtwork(
    val color: Color,
    val blurredBottom: ImageBitmap?,
    val blurredFull: ImageBitmap?,
)

@Composable
fun AppleMusicFullscreenPlayer(
    state: PlayerUiState,
    callbacks: PlayerCallbacks = PlayerCallbacks(),
    modifier: Modifier = Modifier,
    videoContent: (@Composable () -> Unit)? = null,
    blurStartYFraction: Float = 0.55f,
    blurMaxRadiusPx: Float = 80f,
    forceSquareLayout: Boolean? = null,
) {
    val platformContext = LocalPlatformContext.current
    val imageRequest = remember(state.artworkUrl, platformContext) {
        ImageRequest.Builder(platformContext)
            .data(state.artworkUrl)
            .disableHardwareBitmaps()
            .build()
    }
    val painter = rememberAsyncImagePainter(model = imageRequest)
    val painterState by painter.state.collectAsState()

    val isWinter = YaWaveTheme.isNewYearTheme
    val fallbackBgColor = if (isWinter) WinterPalette.PlayerFallbackBg else DefaultPlayerBackgroundColor

    var extractedColor by remember { mutableStateOf(fallbackBgColor) }
    var blurredBottomBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var blurredFullBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(painterState, state.artworkUrl, blurStartYFraction, fallbackBgColor) {
        if (state.artworkUrl == null) {
            extractedColor = fallbackBgColor
            blurredBottomBitmap = null
            blurredFullBitmap = null
            return@LaunchedEffect
        }
        when (val current = painterState) {
            is AsyncImagePainter.State.Success -> {
                val processed = withContext(Dispatchers.Default) {
                    val bitmap = current.result.image.toReadableImageBitmap() ?: return@withContext null
                    val avgColor = extractBottomAverageColor(bitmap)
                    val useCpuBlur = needsCpuBlurFallback()
                    ProcessedArtwork(
                        color = avgColor,
                        blurredBottom = if (useCpuBlur) {
                            createBlurredBottomBitmap(bitmap, startYFraction = blurStartYFraction)
                        } else {
                            null
                        },
                        blurredFull = if (useCpuBlur) {
                            createBlurredFullBitmap(bitmap)
                        } else {
                            null
                        },
                    )
                }
                if (processed != null) {
                    extractedColor = processed.color
                    blurredBottomBitmap = processed.blurredBottom
                    blurredFullBitmap = processed.blurredFull
                } else {
                    extractedColor = fallbackBgColor
                    blurredBottomBitmap = null
                    blurredFullBitmap = null
                }
            }
            is AsyncImagePainter.State.Empty,
            is AsyncImagePainter.State.Error -> {
                extractedColor = fallbackBgColor
                blurredBottomBitmap = null
                blurredFullBitmap = null
            }
            is AsyncImagePainter.State.Loading -> Unit
        }
    }

    val animatedBgColor by animateColorAsState(
        targetValue = extractedColor,
        animationSpec = tween(durationMillis = 750),
        label = "playerBgColor",
    )

    val isSquare = forceSquareLayout ?: isSquareArtwork(painter.intrinsicSize)
    val showVideo = videoContent != null && state.isVideoReady

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(animatedBgColor),
    ) {
        Crossfade(
            targetState = isSquare,
            animationSpec = tween(durationMillis = 450),
            label = "artworkAspectMode",
        ) { squareMode ->
            if (!squareMode) {
                VerticalArtworkBackdrop(
                    painter = painter,
                    title = state.title,
                    backgroundColor = animatedBgColor,
                    blurredBottomBitmap = blurredBottomBitmap,
                    blurStartYFraction = blurStartYFraction,
                    blurMaxRadiusPx = blurMaxRadiusPx,
                    showVideo = showVideo,
                    videoContent = videoContent,
                )
            } else {
                SquareArtworkBackdrop(
                    painter = painter,
                    hasArtwork = state.artworkUrl != null,
                    title = state.title,
                    isPlaying = state.isPlaying,
                    backgroundColor = animatedBgColor,
                    blurredFullBitmap = blurredFullBitmap,
                    showVideo = showVideo,
                    videoContent = videoContent,
                )
            }
        }

        if (isWinter) {
            val motion = LocalWinterMotion.current
            WinterSnowOverlay(
                animate = motion.animate,
                smoothMotion = motion.smoothMotion,
                active = !LocalSplashVisible.current,
                darkTheme = true,
                flakeCount = 26,
                alphaScale = 0.50f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Top bar matching YaWave mobile fullscreen player
        YaWavePlayerTopBar(
            sourceTitle = state.album,
            isQueueActive = state.isQueueActive,
            onDismiss = callbacks.onDismiss,
            onToggleQueue = callbacks.onToggleQueue,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.systemBars),
        )

        // Bottom YaWave controls overlay
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars),
        ) {
            YaWavePlayerControls(
                state = state,
                callbacks = callbacks,
            )
        }
    }
}

@Composable
private fun VerticalArtworkBackdrop(
    painter: AsyncImagePainter,
    title: String,
    backgroundColor: Color,
    blurredBottomBitmap: ImageBitmap?,
    blurStartYFraction: Float,
    blurMaxRadiusPx: Float,
    showVideo: Boolean,
    videoContent: (@Composable () -> Unit)?,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Top 3:4 full-bleed artwork or video with progressive bottom blur
        CompositionLocalProvider(
            LocalProgressiveBlurFallbackBitmap provides if (showVideo) null else blurredBottomBitmap,
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .progressiveBottomBlur(
                        startYFraction = blurStartYFraction,
                        maxRadiusPx = blurMaxRadiusPx,
                    ),
            ) {
                Crossfade(
                    targetState = showVideo,
                    animationSpec = tween(durationMillis = 500),
                    label = "verticalMediaCrossfade",
                ) { isVideo ->
                    if (isVideo && videoContent != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            videoContent()
                        }
                    } else {
                        Image(
                            painter = painter,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // Seamless ease-in-out scrim overlay dissolving bottom edge into backgroundColor
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .background(
                    Brush.verticalGradient(
                        colorStops = createEaseInOutScrimStops(
                            backgroundColor = backgroundColor,
                            startYFraction = 0.50f,
                        ),
                    ),
                ),
        )
    }
}

@Composable
private fun SquareArtworkBackdrop(
    painter: AsyncImagePainter,
    hasArtwork: Boolean,
    title: String,
    isPlaying: Boolean,
    backgroundColor: Color,
    blurredFullBitmap: ImageBitmap?,
    showVideo: Boolean,
    videoContent: (@Composable () -> Unit)?,
) {
    val isWinter = YaWaveTheme.isNewYearTheme
    val driftScaleState: State<Float>
    val driftXState: State<Float>
    val driftYState: State<Float>
    if (isPlaying) {
        val infiniteTransition = rememberInfiniteTransition(label = "squareBgDrift")
        driftScaleState = infiniteTransition.animateFloat(
            initialValue = 1.14f,
            targetValue = 1.24f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 14_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bgDriftScale",
        )
        driftXState = infiniteTransition.animateFloat(
            initialValue = -18f,
            targetValue = 18f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 17_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bgDriftX",
        )
        driftYState = infiniteTransition.animateFloat(
            initialValue = -14f,
            targetValue = 14f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 11_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bgDriftY",
        )
    } else {
        driftScaleState = remember { mutableFloatStateOf(1.14f) }
        driftXState = remember { mutableFloatStateOf(0f) }
        driftYState = remember { mutableFloatStateOf(0f) }
    }

    val artworkScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.90f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "squareArtworkScale",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Animated full-screen blurred artwork background
        val driftModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val s = driftScaleState.value
                scaleX = s
                scaleY = s
                translationX = driftXState.value
                translationY = driftYState.value
            }

        if (needsCpuBlurFallback()) {
            if (blurredFullBitmap != null) {
                Image(
                    bitmap = blurredFullBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = driftModifier,
                )
            }
        } else if (hasArtwork) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = driftModifier.blur(64.dp),
            )
        } else {
            Box(
                modifier = driftModifier
                    .background(
                        Brush.linearGradient(
                            colors = if (isWinter) {
                                listOf(
                                    Color(0xFF0E2E52),
                                    Color(0xFF1F639E),
                                    Color(0xFF071626),
                                )
                            } else {
                                listOf(
                                    Color(0xFF4C1D95),
                                    Color(0xFF9D174D),
                                    Color(0xFF1E1B4B),
                                )
                            },
                        ),
                    ),
            )
        }

        // Colored dark veil so controls stay legible over bright covers
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor.copy(alpha = 0.52f)),
        )

        // Centered square artwork in the upper section above controls
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 62.dp, bottom = 290.dp),
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(16.dp)
                val sizeModifier = if (maxWidth * 0.76f <= maxHeight) {
                    Modifier
                        .fillMaxWidth(0.76f)
                        .aspectRatio(1f)
                } else {
                    Modifier
                        .fillMaxHeight(0.92f)
                        .aspectRatio(1f)
                }

                Box(
                    modifier = sizeModifier
                        .graphicsLayer {
                            scaleX = artworkScale
                            scaleY = artworkScale
                        }
                        .shadow(
                            elevation = 28.dp,
                            shape = shape,
                            ambientColor = Color.Black,
                            spotColor = Color.Black,
                        )
                        .clip(shape),
                ) {
                    Crossfade(
                        targetState = showVideo,
                        animationSpec = tween(durationMillis = 500),
                        label = "squareMediaCrossfade",
                    ) { isVideo ->
                        if (isVideo && videoContent != null) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                videoContent()
                            }
                        } else if (hasArtwork) {
                            Image(
                                painter = painter,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            colors = if (isWinter) {
                                                listOf(
                                                    Color(0xFF0E2E52),
                                                    Color(0xFF1F639E),
                                                    Color(0xFF071626),
                                                )
                                            } else {
                                                listOf(
                                                    Color(0xFF6D28D9),
                                                    Color(0xFFEC4899),
                                                    Color(0xFF1E1B4B),
                                                )
                                            },
                                        ),
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Interactive Demo & Compose Previews
// ---------------------------------------------------------------------------

@Composable
fun AppleMusicPlayerDemo(
    initialSquareMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var useSquareSample by remember { mutableStateOf(initialSquareMode) }
    var isPlaying by remember { mutableStateOf(true) }
    var isVideoReady by remember { mutableStateOf(false) }
    var isFavorite by remember { mutableStateOf(true) }
    var isDisliked by remember { mutableStateOf(false) }
    var isShuffleActive by remember { mutableStateOf(false) }
    var repeatState by remember { mutableStateOf(PlayerRepeatState.Off) }
    var isLyricsActive by remember { mutableStateOf(false) }
    var isQueueActive by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(0.72f) }
    var positionMs by remember { mutableLongStateOf(84_000L) }

    val durationMs = if (useSquareSample) 218_000L else 245_000L

    LaunchedEffect(isPlaying, useSquareSample) {
        while (isPlaying) {
            delay(1000L)
            positionMs = if (positionMs + 1000L >= durationMs) 0L else positionMs + 1000L
        }
    }

    val state = if (useSquareSample) {
        PlayerUiState(
            trackId = "demo-square-1",
            title = "Midnight City (Remastered)",
            artist = "M83",
            album = "Hurry Up, We're Dreaming",
            artworkUrl = null,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            volume = volume,
            isFavorite = isFavorite,
            isDisliked = isDisliked,
            isShuffleActive = isShuffleActive,
            repeatState = repeatState,
            isVideoReady = isVideoReady,
            isLyricsActive = isLyricsActive,
            isQueueActive = isQueueActive,
        )
    } else {
        PlayerUiState(
            trackId = "demo-vertical-1",
            title = "Starlight Horizon",
            artist = "Aurora Waves",
            album = "Northern Echoes",
            artworkUrl = null,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            volume = volume,
            isFavorite = isFavorite,
            isDisliked = isDisliked,
            isShuffleActive = isShuffleActive,
            repeatState = repeatState,
            isVideoReady = isVideoReady,
            isLyricsActive = isLyricsActive,
            isQueueActive = isQueueActive,
        )
    }

    val callbacks = PlayerCallbacks(
        onPlayPause = { isPlaying = !isPlaying },
        onNext = {
            useSquareSample = !useSquareSample
            positionMs = 0L
        },
        onPrevious = {
            if (positionMs > 3_000L) {
                positionMs = 0L
            } else {
                useSquareSample = !useSquareSample
                positionMs = 0L
            }
        },
        onSeek = { positionMs = it.coerceIn(0L, durationMs) },
        onVolumeChange = { volume = it.coerceIn(0f, 1f) },
        onToggleFavorite = {
            isFavorite = !isFavorite
            if (isFavorite) isDisliked = false
        },
        onToggleDislike = {
            isDisliked = !isDisliked
            if (isDisliked) isFavorite = false
        },
        onCycleRepeat = {
            repeatState = when (repeatState) {
                PlayerRepeatState.Off -> PlayerRepeatState.All
                PlayerRepeatState.All -> PlayerRepeatState.One
                PlayerRepeatState.One -> PlayerRepeatState.Off
            }
        },
        onToggleShuffle = { isShuffleActive = !isShuffleActive },
        onToggleLyrics = {
            isLyricsActive = !isLyricsActive
            if (isLyricsActive) isQueueActive = false
        },
        onToggleQueue = {
            isQueueActive = !isQueueActive
            if (isQueueActive) isLyricsActive = false
        },
    )

    YaWaveTheme {
        Box(modifier = modifier.fillMaxSize()) {
            AppleMusicFullscreenPlayer(
                state = state,
                callbacks = callbacks,
                forceSquareLayout = useSquareSample,
                videoContent = {
                    DemoAnimatedMotionArtwork(
                        primaryColor = if (useSquareSample) Color(0xFF4C1D95) else Color(0xFF0F4C5C),
                        accentColor = if (useSquareSample) Color(0xFFEC4899) else Color(0xFFE36414),
                    )
                },
            )

            // Compact demo controls to toggle 3:4/1:1 sample state & simulated video crossfade
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(top = 54.dp, end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DemoChip(
                    label = if (useSquareSample) "1:1" else "3:4",
                    active = useSquareSample,
                    onClick = { useSquareSample = !useSquareSample },
                )
                DemoChip(
                    label = if (isVideoReady) "Video On" else "Video Off",
                    active = isVideoReady,
                    onClick = { isVideoReady = !isVideoReady },
                )
            }
        }
    }
}

@Composable
private fun DemoChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (active) 0.28f else 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DemoAnimatedMotionArtwork(
    primaryColor: Color,
    accentColor: Color,
) {
    val transition = rememberInfiniteTransition(label = "demoVideoMotion")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "demoPhase",
    )

    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(primaryColor, Color(0xFF0A0A12)),
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentColor.copy(alpha = 0.72f), Color.Transparent),
                center = Offset(
                    x = size.width * (0.28f + 0.44f * phase),
                    y = size.height * (0.25f + 0.30f * (1f - phase)),
                ),
                radius = size.minDimension * 0.68f,
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF38BDF8).copy(alpha = 0.48f), Color.Transparent),
                center = Offset(
                    x = size.width * (0.72f - 0.38f * phase),
                    y = size.height * (0.48f + 0.18f * phase),
                ),
                radius = size.minDimension * 0.55f,
            ),
        )
    }
}

@Preview
@Composable
private fun AppleMusicPlayerVerticalPreview() {
    AppleMusicPlayerDemo(initialSquareMode = false)
}

@Preview
@Composable
private fun AppleMusicPlayerSquarePreview() {
    AppleMusicPlayerDemo(initialSquareMode = true)
}

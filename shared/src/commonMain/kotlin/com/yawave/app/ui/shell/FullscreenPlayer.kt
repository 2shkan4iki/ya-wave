package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AiBadge
import com.yawave.app.ui.components.ArtistClickAction
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.components.BeatAuraCanvas
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.LocalSloplessTrackObserver
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.isTrackHiddenBySlopless
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.computeBeatCoverScale
import com.yawave.app.ui.components.rememberAuraClockState
import com.yawave.app.ui.components.rememberBeatLevelState
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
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
import com.yawave.app.ui.player.toReadableImageBitmap
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.DEFAULT_WAVE_FPS
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.LocalWinterMotion
import com.yawave.app.ui.theme.RgbColor
import com.yawave.app.ui.theme.WavePalette
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private data class ProcessedArtwork(
    val coverUrl: String,
    val rawBitmap: ImageBitmap?,
    val color: Color,
    val auraColors: CoverAuraColors?,
    val blurredBottom: ImageBitmap?,
    val blurredFull: ImageBitmap?,
    val topLuminance: Float = 0f,
)

internal const val MOBILE_TOP_BAR_LIGHT_LUMINANCE_THRESHOLD = 0.56f

internal fun resolveMobileTopBarDarkContent(
    narrow: Boolean,
    hasHeroCover: Boolean,
    mobileHeroAlpha: Float,
    sidePanel: PlayerSidePanel,
    lyricsFullscreen: Boolean,
    topLuminance: Float,
    scrollY: Float,
    heroHeightPx: Float,
): Boolean =
    narrow &&
        hasHeroCover &&
        mobileHeroAlpha > 0.5f &&
        sidePanel != PlayerSidePanel.Queue &&
        !lyricsFullscreen &&
        topLuminance >= MOBILE_TOP_BAR_LIGHT_LUMINANCE_THRESHOLD &&
        heroHeightPx > 0f &&
        scrollY < heroHeightPx * 0.45f

internal fun computeMobileAuraVerticalMaskPx(
    hasHeroCover: Boolean,
    mobileHeroAlpha: Float,
    scrollY: Float,
    heroHeightPx: Float,
): Pair<Float, Float> {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f) {
        return 0f to 0f
    }
    val visibleHeroRatio = ((heroHeightPx - scrollY) / heroHeightPx).coerceIn(0f, 1f)
    val heroPresence = mobileHeroAlpha * visibleHeroRatio
    if (heroPresence <= 0.005f) {
        return 0f to 0f
    }
    val rawStartY = (heroHeightPx * 0.46f - scrollY).coerceAtLeast(0f)
    val rawEndY = (heroHeightPx * 0.96f - scrollY).coerceAtLeast(rawStartY + 1f)
    val scaledStartY = rawStartY * mobileHeroAlpha
    val scaledEndY = (rawEndY * mobileHeroAlpha).coerceAtLeast(scaledStartY + 1f)
    return scaledStartY to scaledEndY
}

internal fun computeMobileAuraCenterYFraction(
    hasHeroCover: Boolean,
    mobileHeroAlpha: Float,
    scrollY: Float,
    heroHeightPx: Float,
    containerHeightPx: Float,
): Float {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f || containerHeightPx <= 0f) {
        return 0.50f
    }
    val heroBottomFrac = ((heroHeightPx - scrollY).coerceIn(0f, heroHeightPx) / containerHeightPx)
        .coerceIn(0f, 0.72f) * mobileHeroAlpha
    return 0.50f + heroBottomFrac * 0.42f
}

internal fun computeMobileAuraIntensity(
    hasHeroCover: Boolean,
    mobileHeroAlpha: Float,
    scrollY: Float = 0f,
    heroHeightPx: Float = 1f,
): Float {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f) return 0.86f
    val visibleHeroRatio = ((heroHeightPx - scrollY) / heroHeightPx).coerceIn(0f, 1f)
    val heroPresence = mobileHeroAlpha.coerceIn(0f, 1f) * visibleHeroRatio
    return (0.86f - 0.10f * heroPresence).coerceIn(0f, 1f)
}

enum class LyricsPhase {
    Waiting,
    Countdown,
    Active,
    Finished,
}

data class LyricsSyncState(
    val phase: LyricsPhase,
    val activeIndex: Int,
    val targetIndex: Int,
    val countdownSec: Int = 0,
)

fun hasSyncedLyrics(lyrics: Lyrics?): Boolean =
    lyrics?.synced.orEmpty().any { it.text.isNotBlank() }

/**
 * Compute the current synced-lyrics phase and active line:
 * - before the first line (> 3 s): waiting dots (`Waiting`);
 * - within 3 s of the first line: countdown (`Countdown`);
 * - during lyrics: active line and scroll target (`Active`);
 * - after the last line: finished (`Finished`).
 */
fun computeLyricsSyncState(lines: List<SyncLine>, positionSec: Float): LyricsSyncState {
    if (lines.isEmpty()) {
        return LyricsSyncState(phase = LyricsPhase.Active, activeIndex = -1, targetIndex = -1)
    }
    val start = lines.first().from
    val end = lines.last().to

    if (start >= 3f && start - positionSec > 0f && start - positionSec <= 3f) {
        return LyricsSyncState(
            phase = LyricsPhase.Countdown,
            activeIndex = -1,
            targetIndex = -1,
            countdownSec = ceil(start - positionSec).toInt().coerceIn(1, 3),
        )
    }
    if (start > 0f && positionSec < start) {
        return LyricsSyncState(
            phase = LyricsPhase.Waiting,
            activeIndex = -1,
            targetIndex = -1,
        )
    }
    if (end != null && positionSec > end) {
        return LyricsSyncState(
            phase = LyricsPhase.Finished,
            activeIndex = -1,
            targetIndex = lines.lastIndex,
        )
    }

    val activeIdx = lines.indexOfLast { line ->
        positionSec >= line.from && (line.to == null || positionSec < line.to)
    }
    val targetIdx = if (activeIdx >= 0) {
        activeIdx
    } else {
        lines.indexOfLast { it.from <= positionSec }.coerceAtLeast(0)
    }
    return LyricsSyncState(
        phase = LyricsPhase.Active,
        activeIndex = activeIdx,
        targetIndex = targetIdx,
    )
}

/**
 * Derive the fullscreen player background tint from the cover color with muted saturation for white text contrast.
 */
fun fullscreenTintColor(rgb: RgbColor?, fallback: Color): Color {
    if (rgb == null) return fallback
    val (h, s, _) = WavePalette.rgbToHsl(rgb)
    val clampedS = (s * 0.42f).coerceIn(0f, 36f) / 100f
    val l = 0.34f
    val a = clampedS * min(l, 1f - l)
    fun channel(n: Float): Float {
        val k = (n + h / 30f) % 12f
        return l - a * max(-1f, min(k - 3f, min(9f - k, 1f)))
    }
    return Color(
        red = channel(0f).coerceIn(0f, 1f),
        green = channel(8f).coerceIn(0f, 1f),
        blue = channel(4f).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

@Composable
fun FullscreenPlayer(
    player: PlayerUiState,
    narrow: Boolean,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String> = emptySet(),
    likedArtistIds: Set<String> = emptySet(),
    ownPlaylists: List<Playlist> = emptyList(),
    blurredBg: Boolean = true,
    beatPulse: Boolean = true,
    coverShake: Boolean = false,
    pulseSharpness: Int = 25,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekBy: (Float) -> Unit = {},
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit = {},
    onToggleLikeArtist: (String, String) -> Unit = { _, _ -> },
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onPlaySimilar: (List<Track>, Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit = { _, _ -> },
    onArtistClick: (String) -> Unit,
    onStartTrackWave: (Track) -> Unit = {},
    onAddToPlaylist: (Track, Playlist) -> Unit = { _, _ -> },
    onCreatePlaylist: () -> Unit = {},
    onOpenSoundSettings: () -> Unit = {},
    onOpenTrackAbout: (Track) -> Unit = {},
    onShareTrack: (Track) -> Unit = {},
    onStartSleepTimer: (Int, Boolean) -> Unit = { _, _ -> },
    onCancelSleepTimer: () -> Unit = {},
    onGetCachedArtistBrief: (String) -> ArtistFull? = { null },
    onFetchArtistBrief: suspend (String) -> ArtistFull? = { null },
    transitionStartFraction: Float? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    positionSecFlow: StateFlow<Float>? = null,
    waveFps: Int = DEFAULT_WAVE_FPS,
    modifier: Modifier = Modifier,
) {
    val track = player.currentTrack
    val heroCoverUrl = resolveCoverUrl(track?.cover, 800)
    val platformContext = LocalPlatformContext.current
    val heroRequest = remember(platformContext, heroCoverUrl) {
        ImageRequest.Builder(platformContext)
            .data(heroCoverUrl)
            .disableHardwareBitmaps()
            .precision(Precision.INEXACT)
            .build()
    }
    val heroPainter = rememberAsyncImagePainter(model = heroRequest)
    val painterState by heroPainter.state.collectAsState()

    val lightMode = LocalLightMode.current
    val latestLightMode by rememberUpdatedState(lightMode)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)

    var currentBackdrop by remember { mutableStateOf<ProcessedArtwork?>(null) }
    var previousBackdrop by remember { mutableStateOf<ProcessedArtwork?>(null) }
    var backdropCrossfadeDurationMs by remember { mutableIntStateOf(750) }
    val backdropCrossfade = remember { Animatable(1f) }

    LaunchedEffect(painterState, heroCoverUrl) {
        if (heroCoverUrl == null) {
            previousBackdrop = null
            currentBackdrop = null
            backdropCrossfade.snapTo(1f)
            return@LaunchedEffect
        }
        when (val current = painterState) {
            is AsyncImagePainter.State.Success -> {
                if (current.result.request.data != heroCoverUrl) return@LaunchedEffect
                if (currentBackdrop?.coverUrl == heroCoverUrl) return@LaunchedEffect
                val processed = withContext(Dispatchers.Default) {
                    val bitmap = current.result.image.toReadableImageBitmap() ?: return@withContext null
                    val avgColor = extractBottomAverageColor(bitmap)
                    val auraColors = extractCoverAuraColors(bitmap)
                    val topLuminance = extractTopRegionLuminance(bitmap)
                    val useCpuBlur = needsCpuBlurFallback()
                    ProcessedArtwork(
                        coverUrl = heroCoverUrl,
                        rawBitmap = bitmap,
                        color = avgColor,
                        auraColors = auraColors,
                        blurredBottom = if (useCpuBlur) {
                            createBlurredBottomBitmap(bitmap, startYFraction = 0.55f)
                        } else {
                            null
                        },
                        blurredFull = if (useCpuBlur) {
                            createBlurredFullBitmap(bitmap)
                        } else {
                            null
                        },
                        topLuminance = topLuminance,
                    )
                }
                if (processed != null) {
                    val prev = currentBackdrop
                    if (prev != null && !latestLightMode) {
                        val mix = latestActiveMixVisual
                        backdropCrossfadeDurationMs = if (mix != null && latestMixTransitionAnimation) {
                            (mix.durationMs * 0.65).toInt().coerceIn(850, 1800)
                        } else {
                            750
                        }
                        previousBackdrop = prev
                        backdropCrossfade.snapTo(0f)
                        currentBackdrop = processed
                    } else {
                        previousBackdrop = null
                        currentBackdrop = processed
                        backdropCrossfade.snapTo(1f)
                    }
                } else {
                    previousBackdrop = null
                    currentBackdrop = null
                    backdropCrossfade.snapTo(1f)
                }
            }

            is AsyncImagePainter.State.Empty,
            is AsyncImagePainter.State.Error -> {
                previousBackdrop = null
                currentBackdrop = null
                backdropCrossfade.snapTo(1f)
            }

            is AsyncImagePainter.State.Loading -> {
                // Keep previous track's artwork visible until the new cover finishes loading.
            }
        }
    }

    LaunchedEffect(currentBackdrop) {
        if (currentBackdrop != null && previousBackdrop != null && !latestLightMode) {
            backdropCrossfade.snapTo(0f)
            backdropCrossfade.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = backdropCrossfadeDurationMs,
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

    val extractedColor = currentBackdrop?.color
    val extractedAuraColors = currentBackdrop?.auraColors

    val isWinter = YaWaveTheme.isNewYearTheme
    val rgb = track?.color?.let { RgbColor(it.r, it.g, it.b) }
    val fallbackBase = if (isWinter) WinterPalette.PlayerFallbackBg else DefaultPlayerBackgroundColor
    val fallbackBg = remember(rgb, fallbackBase) { fullscreenTintColor(rgb, fallbackBase) }
    val targetBg = extractedColor ?: fallbackBg

    val bgColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(
            durationMillis = if (activeMixVisual != null && mixTransitionAnimation) 1100 else 700,
            easing = FastOutSlowInEasing,
        ),
        label = "fullscreenBgColor",
    )

    val beatLevelState = rememberBeatLevelState(
        active = beatPulse || (!narrow && coverShake),
        isPlaying = player.isPlaying,
        sharpnessPercent = pulseSharpness,
        targetFps = waveFps,
    )
    val auraTimeState = rememberAuraClockState(
        active = beatPulse && player.isPlaying,
        targetFps = waveFps,
    )
    val coverScaleProvider: () -> Float = {
        computeBeatCoverScale(
            enabled = !narrow && beatPulse && coverShake,
            isPlaying = player.isPlaying,
            bassLevel = beatLevelState.value,
            sharpnessPercent = pulseSharpness,
        )
    }

    var dragProgress by remember(track?.id) { mutableStateOf<Float?>(null) }
    val positionSecProvider = rememberPlaybackPositionProvider(player.positionSec, positionSecFlow)
    val smoothProgressState = rememberSmoothPlaybackProgressState(
        trackId = track?.id,
        positionSecProvider = positionSecProvider,
        durationSec = player.durationSec,
        isPlaying = player.isPlaying,
        isDragging = dragProgress != null,
    )
    val displayProgressProvider: () -> Float = { dragProgress ?: smoothProgressState.value }
    val displayPositionSecProvider: () -> Float = {
        val drag = dragProgress
        if (drag != null) {
            drag * player.durationSec
        } else if (player.durationSec > 0f) {
            smoothProgressState.value * player.durationSec
        } else {
            positionSecProvider()
        }
    }

    var lyricsUpperVisible by remember { mutableStateOf(false) }
    var mouseMoveEpoch by remember { mutableIntStateOf(0) }
    LaunchedEffect(mouseMoveEpoch) {
        if (mouseMoveEpoch > 0) {
            lyricsUpperVisible = true
            delay(3000)
            lyricsUpperVisible = false
        }
    }

    val mobileDismissOffsetY = remember { Animatable(0f) }
    val mobileScrollState = rememberScrollState()
    var mobileLyricsFullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(player.sidePanel) {
        if (player.sidePanel != PlayerSidePanel.Lyrics) {
            mobileLyricsFullscreen = false
        }
    }
    LaunchedEffect(player.fullscreenOpen) {
        if (player.fullscreenOpen && mobileDismissOffsetY.value != 0f) {
            mobileDismissOffsetY.snapTo(0f)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = if (narrow) mobileDismissOffsetY.value.coerceAtLeast(0f) else 0f
            }
            .background(bgColor)
            .clipToBounds()
            .pointerInput(player.sidePanel) {
                if (player.sidePanel == PlayerSidePanel.Lyrics) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Move) {
                                mouseMoveEpoch++
                            }
                        }
                    }
                }
            },
    ) {
        val mobileHeroAlphaState = animateFloatAsState(
            targetValue = if (
                narrow &&
                heroCoverUrl != null &&
                player.sidePanel != PlayerSidePanel.Queue &&
                !mobileLyricsFullscreen
            ) 1f else 0f,
            animationSpec = tween(durationMillis = 280),
            label = "mobileHeroBackdropAlpha",
        )
        val mobileHeroAlpha = mobileHeroAlphaState.value
        val heroHeightPx = constraints.maxWidth * (4f / 3f)
        val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val topLuminance = currentBackdrop?.topLuminance ?: 0f
        val topIsLight = topLuminance >= MOBILE_TOP_BAR_LIGHT_LUMINANCE_THRESHOLD
        val topBarDarkContent by remember(
            narrow,
            heroCoverUrl,
            player.sidePanel,
            mobileLyricsFullscreen,
            topLuminance,
            heroHeightPx,
        ) {
            derivedStateOf {
                resolveMobileTopBarDarkContent(
                    narrow = narrow,
                    hasHeroCover = heroCoverUrl != null,
                    mobileHeroAlpha = mobileHeroAlphaState.value,
                    sidePanel = player.sidePanel,
                    lyricsFullscreen = mobileLyricsFullscreen,
                    topLuminance = topLuminance,
                    scrollY = mobileScrollState.value.toFloat(),
                    heroHeightPx = heroHeightPx,
                )
            }
        }
        val topScrimColor by animateColorAsState(
            targetValue = if (topIsLight) {
                Color.White.copy(alpha = 0.18f)
            } else {
                Color.Black.copy(alpha = 0.28f)
            },
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            label = "mobileTopScrimColor",
        )

        if (narrow) {
            if (heroCoverUrl != null && mobileHeroAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .graphicsLayer {
                            val scrollY = mobileScrollState.value.toFloat()
                            translationY = -scrollY
                            alpha = if (scrollY >= heroHeightPx) 0f else mobileHeroAlphaState.value
                            clip = true
                        },
                ) {
                    val heroImageModifier = Modifier
                        .fillMaxSize()
                        .progressiveBottomBlur(startYFraction = 0.55f, maxRadiusPx = 80f)
                    val fade = backdropCrossfade.value.coerceIn(0f, 1f)
                    val prevSlot = previousBackdrop
                    val currSlot = currentBackdrop
                    if (prevSlot != null && prevSlot.rawBitmap != null && fade < 1f) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides prevSlot.blurredBottom) {
                            Image(
                                bitmap = prevSlot.rawBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = 1f - fade,
                                modifier = heroImageModifier,
                            )
                        }
                    }
                    val currRaw = currSlot?.rawBitmap
                    if (currRaw != null) {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides currSlot.blurredBottom) {
                            Image(
                                bitmap = currRaw,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = fade,
                                modifier = heroImageModifier,
                            )
                        }
                    } else {
                        CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                            Image(
                                painter = heroPainter,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = heroImageModifier,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = createEaseInOutScrimStops(
                                        backgroundColor = bgColor,
                                        startYFraction = 0.50f,
                                    ),
                                ),
                            ),
                    )
                }
            }
            if (beatPulse) {
                BeatAuraCanvas(
                    baseColor = track?.color,
                    bassLevelProvider = { beatLevelState.value },
                    timeSecProvider = { auraTimeState.value },
                    centerXFraction = 0.5f,
                    centerYFraction = 0.50f,
                    centerYFractionProvider = {
                        computeMobileAuraCenterYFraction(
                            hasHeroCover = heroCoverUrl != null,
                            mobileHeroAlpha = mobileHeroAlphaState.value,
                            scrollY = mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                            containerHeightPx = containerHeightPx,
                        )
                    },
                    intensityProvider = {
                        computeMobileAuraIntensity(
                            hasHeroCover = heroCoverUrl != null,
                            mobileHeroAlpha = mobileHeroAlphaState.value,
                            scrollY = mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                        )
                    },
                    verticalFadeMaskPxProvider = {
                        computeMobileAuraVerticalMaskPx(
                            hasHeroCover = heroCoverUrl != null,
                            mobileHeroAlpha = mobileHeroAlphaState.value,
                            scrollY = mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                        )
                    },
                    fallbackColor = extractedColor,
                    coverColors = extractedAuraColors,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (heroCoverUrl != null && mobileHeroAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(80.dp)
                        .graphicsLayer {
                            val fadeStartPx = heroHeightPx * 0.50f
                            val fadeRangePx = (heroHeightPx * 0.40f).coerceAtLeast(1f)
                            val scrollFactor = (1f - (mobileScrollState.value - fadeStartPx) / fadeRangePx).coerceIn(0f, 1f)
                            alpha = mobileHeroAlphaState.value * scrollFactor
                        }
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    topScrimColor,
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
            }
        } else {
            if (blurredBg && heroCoverUrl != null) {
                val driftScaleState: State<Float>
                val driftXState: State<Float>
                val driftYState: State<Float>
                if (player.isPlaying) {
                    val infiniteTransition = rememberInfiniteTransition(label = "desktopBackdropDrift")
                    driftScaleState = infiniteTransition.animateFloat(
                        initialValue = 1.12f,
                        targetValue = 1.22f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 16_000, easing = FastOutSlowInEasing),
                            repeatMode = AnimRepeatMode.Reverse,
                        ),
                        label = "desktopDriftScale",
                    )
                    driftXState = infiniteTransition.animateFloat(
                        initialValue = -20f,
                        targetValue = 20f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 19_000, easing = FastOutSlowInEasing),
                            repeatMode = AnimRepeatMode.Reverse,
                        ),
                        label = "desktopDriftX",
                    )
                    driftYState = infiniteTransition.animateFloat(
                        initialValue = -14f,
                        targetValue = 14f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 13_000, easing = FastOutSlowInEasing),
                            repeatMode = AnimRepeatMode.Reverse,
                        ),
                        label = "desktopDriftY",
                    )
                } else {
                    driftScaleState = remember { mutableFloatStateOf(1.12f) }
                    driftXState = remember { mutableFloatStateOf(0f) }
                    driftYState = remember { mutableFloatStateOf(0f) }
                }
                val driftModifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = driftScaleState.value
                        scaleX = s
                        scaleY = s
                        translationX = driftXState.value
                        translationY = driftYState.value
                    }
                val useCpuBlur = needsCpuBlurFallback()
                val baseAlpha = if (useCpuBlur) 0.58f else 0.62f
                val fade = backdropCrossfade.value.coerceIn(0f, 1f)
                val prevSlot = previousBackdrop
                val currSlot = currentBackdrop
                Box(modifier = driftModifier) {
                    if (prevSlot != null && fade < 1f) {
                        val prevAlpha = baseAlpha * (1f - fade)
                        if (useCpuBlur) {
                            val prevCpu = prevSlot.blurredFull
                            if (prevCpu != null) {
                                Image(
                                    bitmap = prevCpu,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alpha = prevAlpha,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else {
                            val prevRaw = prevSlot.rawBitmap
                            if (prevRaw != null) {
                                Image(
                                    bitmap = prevRaw,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alpha = prevAlpha,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(72.dp),
                                )
                            }
                        }
                    }
                    if (useCpuBlur) {
                        val currCpu = currSlot?.blurredFull
                        if (currCpu != null) {
                            Image(
                                bitmap = currCpu,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = baseAlpha * fade,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        val currRaw = currSlot?.rawBitmap
                        if (currRaw != null) {
                            Image(
                                bitmap = currRaw,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = baseAlpha * fade,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(72.dp),
                            )
                        } else {
                            Image(
                                painter = heroPainter,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = baseAlpha,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(72.dp),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = createEaseInOutScrimStops(
                                    backgroundColor = bgColor.copy(alpha = 0.92f),
                                    startYFraction = 0.20f,
                                ),
                            ),
                        ),
                )
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val vignetteBrush = if (size.width > 1f && size.height > 1f) {
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        bgColor.copy(alpha = 0.55f),
                                    ),
                                    center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.5f),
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
            }
            if (beatPulse) {
                BeatAuraCanvas(
                    baseColor = track?.color,
                    bassLevelProvider = { beatLevelState.value },
                    timeSecProvider = { auraTimeState.value },
                    centerXFraction = 0.5f,
                    centerYFraction = 0.46f,
                    intensity = if (blurredBg && heroCoverUrl != null) 0.58f else 0.86f,
                    fallbackColor = extractedColor,
                    coverColors = extractedAuraColors,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        MixTransitionOverlay(
            activeMix = activeMixVisual,
            enabled = mixTransitionAnimation,
            isPlaying = player.isPlaying,
            surface = MixVisualSurface.Fullscreen,
            modifier = Modifier.fillMaxSize(),
        )

        if (isWinter) {
            val motion = LocalWinterMotion.current
            WinterSnowOverlay(
                animate = motion.animate,
                smoothMotion = motion.smoothMotion,
                active = player.fullscreenOpen && !LocalSplashVisible.current,
                darkTheme = true,
                flakeCount = if (narrow) 26 else 34,
                alphaScale = 0.58f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val containerMaxWidth = maxWidth
        val windowTop = LocalWindowControlsHeight.current
        val containerMaxHeight = (maxHeight - windowTop).coerceAtLeast(0.dp)
        Box(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(top = windowTop)) {
            if (narrow) {
                MobileFullscreenPlayerView(
                    player = player,
                    bgColor = bgColor,
                    coverScaleProvider = coverScaleProvider,
                    displayProgressProvider = displayProgressProvider,
                    displayPositionSecProvider = displayPositionSecProvider,
                    positionSecProvider = positionSecProvider,
                    likedTrackIds = likedTrackIds,
                    dislikedTrackIds = dislikedTrackIds,
                    likedArtistIds = likedArtistIds,
                    ownPlaylists = ownPlaylists,
                    onDragProgress = { dragProgress = it },
                    onCommitSeek = {
                        dragProgress?.let(onSeek)
                        dragProgress = null
                    },
                    onClose = onClose,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrev,
                    onNext = onNext,
                    onSeek = onSeek,
                    onToggleLike = onToggleLike,
                    onToggleDislike = onToggleDislike,
                    onToggleLikeArtist = onToggleLikeArtist,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onSelectSidePanel = onSelectSidePanel,
                    onSelectQueueIndex = onSelectQueueIndex,
                    onOpenAlbum = onOpenAlbum,
                    onArtistClick = onArtistClick,
                    onStartTrackWave = onStartTrackWave,
                    onAddToPlaylist = onAddToPlaylist,
                    onCreatePlaylist = onCreatePlaylist,
                    onOpenSoundSettings = onOpenSoundSettings,
                    onOpenTrackAbout = onOpenTrackAbout,
                    onShareTrack = onShareTrack,
                    onStartSleepTimer = onStartSleepTimer,
                    onCancelSleepTimer = onCancelSleepTimer,
                    onGetCachedArtistBrief = onGetCachedArtistBrief,
                    onFetchArtistBrief = onFetchArtistBrief,
                    dismissOffsetY = mobileDismissOffsetY,
                    transitionStartFraction = transitionStartFraction,
                    activeMixVisual = activeMixVisual,
                    mixTransitionAnimation = mixTransitionAnimation,
                    hasHeroBackdrop = heroCoverUrl != null,
                    scrollState = mobileScrollState,
                    lyricsFullscreen = mobileLyricsFullscreen,
                    onLyricsFullscreenChange = { mobileLyricsFullscreen = it },
                    topBarDarkContent = topBarDarkContent,
                )
            } else {
                DesktopFullscreenContent(
                    maxWidth = containerMaxWidth,
                    maxHeight = containerMaxHeight,
                    player = player,
                    bgColor = if (blurredBg) Color.Transparent else bgColor,
                    coverScaleProvider = coverScaleProvider,
                    displayProgressProvider = displayProgressProvider,
                    displayPositionSecProvider = displayPositionSecProvider,
                    positionSecProvider = positionSecProvider,
                    likedTrackIds = likedTrackIds,
                    lyricsUpperVisible = lyricsUpperVisible,
                    transitionStartFraction = transitionStartFraction,
                    onDragProgress = { dragProgress = it },
                    onCommitSeek = {
                        dragProgress?.let(onSeek)
                        dragProgress = null
                    },
                    onClose = onClose,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrev,
                    onNext = onNext,
                    onSeek = onSeek,
                    onSeekBy = onSeekBy,
                    onToggleLike = onToggleLike,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onSelectSidePanel = onSelectSidePanel,
                    onSelectQueueIndex = onSelectQueueIndex,
                    onOpenAlbum = onOpenAlbum,
                    onArtistClick = onArtistClick,
                )
            }
        }
    }
}

@Composable
private fun DesktopFullscreenContent(
    maxWidth: Dp,
    maxHeight: Dp,
    player: PlayerUiState,
    bgColor: Color,
    coverScaleProvider: () -> Float = { 1f },
    displayProgressProvider: () -> Float,
    displayPositionSecProvider: () -> Float,
    positionSecProvider: () -> Float,
    likedTrackIds: Set<String>,
    lyricsUpperVisible: Boolean,
    transitionStartFraction: Float? = null,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekBy: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    val track = player.currentTrack
    val hasSide = player.sidePanel == PlayerSidePanel.Queue || player.sidePanel == PlayerSidePanel.Lyrics
    val posterSize = if (maxWidth < 960.dp) 340.dp else 400.dp
    val posterTotalHeight = posterSize + 108.dp
    val posterY = ((maxHeight - posterTotalHeight) / 2).coerceAtLeast(24.dp)
    val centeredX = ((maxWidth - posterSize) / 2).coerceAtLeast(24.dp)
    val sideX = ((maxWidth / 4) - (posterSize / 2)).coerceAtLeast(32.dp)

    val posterX by animateDpAsState(
        targetValue = if (hasSide) sideX else centeredX,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Poster (left when side panel open, centered otherwise)
        DesktopPoster(
            track = track,
            player = player,
            posterSize = posterSize,
            coverScaleProvider = coverScaleProvider,
            displayProgressProvider = displayProgressProvider,
            displayPositionSecProvider = displayPositionSecProvider,
            isLiked = track != null && track.id in likedTrackIds,
            transitionStartFraction = transitionStartFraction,
            onDragProgress = onDragProgress,
            onCommitSeek = onCommitSeek,
            onTogglePlay = onTogglePlay,
            onPrev = onPrev,
            onNext = onNext,
            onSeekBy = onSeekBy,
            onToggleLike = { track?.let(onToggleLike) },
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onToggleQueue = { onSelectSidePanel(PlayerSidePanel.Queue) },
            onToggleLyrics = { onSelectSidePanel(PlayerSidePanel.Lyrics) },
            onOpenAlbum = {
                val albumId = track?.albumId
                if (!albumId.isNullOrBlank()) {
                    onClose()
                    onOpenAlbum(ApiTarget.album(albumId), track.albumTitle)
                }
            },
            onArtistClick = { artistId ->
                onClose()
                onArtistClick(artistId)
            },
            modifier = Modifier.offset(x = posterX, y = posterY),
        )

        // Right panel: Queue or Synced Lyrics (animated entry/exit and tab switch)
        val panelX = (maxWidth / 2 - 24.dp).coerceAtLeast(posterX + posterSize + 28.dp)
        val panelWidth = (maxWidth - panelX - 48.dp).coerceAtLeast(240.dp)
        var lastSidePanel by remember { mutableStateOf(player.sidePanel) }
        if (hasSide) {
            lastSidePanel = player.sidePanel
        }
        AnimatedVisibility(
            visible = hasSide,
            enter = fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 10 },
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 12 },
            modifier = Modifier
                .offset(x = panelX, y = 0.dp)
                .width(panelWidth)
                .fillMaxHeight(),
        ) {
            val activeSide = if (hasSide) player.sidePanel else lastSidePanel
            AnimatedContent(
                targetState = activeSide,
                transitionSpec = {
                    fadeIn(tween(220, easing = FastOutSlowInEasing))
                        .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                },
                label = "fullscreenSidePanelSwitch",
            ) { side ->
                when (side) {
                    PlayerSidePanel.Queue -> {
                        FullscreenQueuePanel(
                            player = player,
                            likedTrackIds = likedTrackIds,
                            onTogglePlay = onTogglePlay,
                            onToggleLike = onToggleLike,
                            onSelectQueueIndex = onSelectQueueIndex,
                            modifier = Modifier
                                .offset(y = posterY)
                                .fillMaxWidth()
                                .height((maxHeight - posterY - 36.dp).coerceAtLeast(200.dp)),
                        )
                    }

                    PlayerSidePanel.Lyrics -> {
                        SyncedLyricsPanel(
                            lyrics = player.lyrics,
                            lyricsLoading = player.lyricsLoading,
                            trackId = track?.id,
                            positionSec = player.positionSec,
                            positionSecProvider = positionSecProvider,
                            durationSec = player.durationSec,
                            isPlaying = player.isPlaying,
                            bgColor = bgColor,
                            upperVisible = lyricsUpperVisible,
                            onSeekSec = { targetSec ->
                                if (player.durationSec > 0f) {
                                    onSeek((targetSec / player.durationSec).coerceIn(0f, 1f))
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    else -> Unit
                }
            }
        }

        // Top-right close button (chevron down)
        FullscreenCloseButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 32.dp, end = 36.dp),
        )
    }
}

@Composable
private fun DesktopPoster(
    track: Track?,
    player: PlayerUiState,
    posterSize: Dp,
    coverScaleProvider: () -> Float = { 1f },
    displayProgressProvider: () -> Float,
    displayPositionSecProvider: () -> Float,
    isLiked: Boolean,
    transitionStartFraction: Float? = null,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeekBy: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleQueue: () -> Unit,
    onToggleLyrics: () -> Unit,
    onOpenAlbum: () -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val coverInteraction = remember { MutableInteractionSource() }
    val coverHovered by coverInteraction.collectIsHoveredAsState()
    var trackMenuOpen by remember(track?.id) { mutableStateOf(false) }
    val showOverlay = coverHovered || trackMenuOpen

    val overlayAlpha by animateFloatAsState(
        targetValue = if (showOverlay) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
    )
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val roundBtnSize = if (posterSize < 380.dp) 54.dp else 64.dp
    val roundBtnIconSize = if (posterSize < 380.dp) 24.dp else 28.dp

    Column(
        modifier = modifier.width(posterSize),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Cover square with hover controls overlay
        Box(
            modifier = Modifier
                .size(posterSize)
                .graphicsLayer {
                    val s = coverScaleProvider()
                    scaleX = s
                    scaleY = s
                }
                .shadow(
                    elevation = 24.dp,
                    shape = RoundedCornerShape(12.dp),
                    ambientColor = Color.Black.copy(alpha = 0.4f),
                    spotColor = Color.Black.copy(alpha = 0.45f),
                )
                .clip(RoundedCornerShape(12.dp))
                .hoverable(coverInteraction),
        ) {
            CoverImage(
                url = track?.cover,
                size = posterSize,
                cornerRadius = 12.dp,
                requestPx = 600,
            )

            if (overlayAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(overlayAlpha)
                        .background(Color.Black.copy(alpha = 0.48f))
                        .padding(16.dp),
                ) {
                    // Top-right: Queue button
                    PosterRoundButton(
                        icon = YaIconId.Queue,
                        size = roundBtnSize,
                        iconSize = roundBtnIconSize,
                        tint = if (player.sidePanel == PlayerSidePanel.Queue) Color.White else Color.White.copy(alpha = 0.72f),
                        onClick = onToggleQueue,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )

                    // Center: Transport controls
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (player.queue.size > 1 && !player.isWaveQueue) {
                            PosterRoundButton(
                                icon = YaIconId.ShuffleSmall,
                                size = 40.dp,
                                iconSize = 20.dp,
                                tint = if (player.shuffle) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                onClick = onToggleShuffle,
                            )
                        } else {
                            Spacer(Modifier.size(40.dp))
                        }
                        PosterRoundButton(
                            icon = YaIconId.PrevSmall,
                            size = 44.dp,
                            iconSize = 20.dp,
                            tint = Color.White,
                            onClick = onPrev,
                        )
                        // Play/Pause primary circle
                        val playInteraction = remember { MutableInteractionSource() }
                        val playHovered by playInteraction.collectIsHoveredAsState()
                        val playPressed by playInteraction.collectIsPressedAsState()

                        val playBg by animateColorAsState(
                            targetValue = if (playHovered) {
                                colors.controlsColorPrimaryDefaultHovered
                            } else {
                                colors.controlsColorPrimaryDefaultEnabled
                            },
                            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                        )

                        val playScale by animateFloatAsState(
                            targetValue = when {
                                playPressed -> 0.92f
                                playHovered -> 1.05f
                                else -> 1f
                            },
                            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                        )
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .scale(playScale)
                                .clip(CircleShape)
                                .background(playBg)
                                .hoverable(playInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = playInteraction, indication = null, onClick = onTogglePlay),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(
                                targetState = player.isPlaying,
                                transitionSpec = {
                                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                                        .togetherWith(
                                            fadeOut(tween(140, easing = FastOutSlowInEasing)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                                        )
                                },
                                label = "fullscreenPlayPauseIcon",
                            ) { playing ->
                                YaIcon(
                                    icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                                    size = 32.dp,
                                    tint = colors.controlsColorPrimaryOnDefaultEnabled,
                                )
                            }
                        }
                        PosterRoundButton(
                            icon = YaIconId.NextSmall,
                            size = 44.dp,
                            iconSize = 20.dp,
                            tint = Color.White,
                            onClick = onNext,
                        )
                        PosterRoundButton(
                            icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
                            size = 40.dp,
                            iconSize = 20.dp,
                            tint = if (player.repeatMode != RepeatMode.Off) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                            onClick = onCycleRepeat,
                        )
                    }

                    // Bottom row: More (...) | Lyrics | Like
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart),
                    ) {
                        PosterRoundButton(
                            icon = YaIconId.More,
                            size = roundBtnSize,
                            iconSize = roundBtnIconSize,
                            tint = Color.White,
                            onClick = { if (track != null) trackMenuOpen = true },
                        )
                        if (track != null && trackMenuCallbacks != null) {
                            TrackDropdownMenu(
                                track = track,
                                expanded = trackMenuOpen,
                                onDismiss = { trackMenuOpen = false },
                                callbacks = trackMenuCallbacks,
                                preferAbove = false,
                                horizontalAlignment = Alignment.Start,
                            )
                        }
                    }

                    PosterRoundButton(
                        icon = YaIconId.Lyrics,
                        size = roundBtnSize,
                        iconSize = roundBtnIconSize,
                        tint = if (player.sidePanel == PlayerSidePanel.Lyrics) Color.White else Color.White.copy(alpha = 0.72f),
                        onClick = onToggleLyrics,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    PosterRoundButton(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = roundBtnSize,
                        iconSize = roundBtnIconSize,
                        tint = Color.White.copy(alpha = 0.72f),
                        onClick = onToggleLike,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // Track title + explicit badge
        val titleInteraction = remember { MutableInteractionSource() }
        val titleHovered by titleInteraction.collectIsHoveredAsState()
        val hasAlbum = !track?.albumId.isNullOrBlank()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.widthIn(max = posterSize),
        ) {
            Text(
                text = track?.title ?: "",
                color = Color.White,
                fontSize = typo.fontSizeLabelL,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (hasAlbum && titleHovered) TextDecoration.Underline else TextDecoration.None,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .hoverable(titleInteraction)
                    .then(
                        if (hasAlbum) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onOpenAlbum)
                        } else {
                            Modifier
                        },
                    ),
            )
            if (track?.version?.isNotBlank() == true) {
                Text(
                    text = track.version,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = typo.fontSizeLabelL,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (track?.explicit == true) {
                ExplicitMark(tint = Color.White.copy(alpha = 0.55f))
            }
            if (track != null && track.id in LocalSloplessAiTrackIds.current) {
                AiBadge()
            }
        }

        Spacer(Modifier.height(4.dp))

        // Artist links
        val artistAction = remember(track?.id, track?.artistList) { resolveTrackArtistClick(track) }
        var artistPickerOpen by remember(track?.id) { mutableStateOf(false) }
        val artistInteraction = remember { MutableInteractionSource() }
        val artistHovered by artistInteraction.collectIsHoveredAsState()
        Box {
            Text(
                text = track?.artists ?: "",
                color = if (artistAction != ArtistClickAction.None && artistHovered) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.62f),
                fontSize = typo.fontSizeLabelM,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(max = posterSize)
                    .hoverable(artistInteraction)
                    .then(
                        if (artistAction != ArtistClickAction.None) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    when (artistAction) {
                                        is ArtistClickAction.OpenDirect -> onArtistClick(artistAction.artistId)
                                        is ArtistClickAction.ShowPicker -> artistPickerOpen = true
                                        ArtistClickAction.None -> Unit
                                    }
                                }
                        } else {
                            Modifier
                        },
                    ),
            )
            if (artistAction is ArtistClickAction.ShowPicker) {
                ArtistPickerMenu(
                    artists = artistAction.artists,
                    expanded = artistPickerOpen,
                    onDismiss = { artistPickerOpen = false },
                    onSelectArtist = onArtistClick,
                    horizontalAlignment = Alignment.CenterHorizontally,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // Sleek progress bar with hover timestamps
        FullscreenSeekBar(
            progressProvider = displayProgressProvider,
            positionSecProvider = displayPositionSecProvider,
            durationSec = player.durationSec,
            accentColor = colors.controlsColorPrimaryDefaultEnabled,
            onDragProgress = onDragProgress,
            onCommitSeek = onCommitSeek,
            showTimesAlways = false,
            transitionStartFraction = transitionStartFraction,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun FullscreenSeekBar(
    progressProvider: () -> Float,
    positionSecProvider: () -> Float,
    durationSec: Float,
    accentColor: Color,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    showTimesAlways: Boolean,
    transitionStartFraction: Float? = null,
    modifier: Modifier = Modifier,
) {
    val typo = YaWaveTheme.typography
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    val currentOnDragProgress by rememberUpdatedState(onDragProgress)
    val currentOnCommitSeek by rememberUpdatedState(onCommitSeek)
    val active = hovered || dragging

    val fillColorState = animateColorAsState(
        targetValue = if (active) accentColor else Color.White.copy(alpha = 0.85f),
        animationSpec = tween(durationMillis = 140),
    )

    val timesAlpha by animateFloatAsState(
        targetValue = if (showTimesAlways || active) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
    )

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                        currentOnDragProgress(frac)
                        currentOnCommitSeek()
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            currentOnDragProgress((offset.x / barWidthPx).coerceIn(0f, 1f))
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            currentOnDragProgress((change.position.x / barWidthPx).coerceIn(0f, 1f))
                        },
                        onDragEnd = {
                            dragging = false
                            currentOnCommitSeek()
                        },
                        onDragCancel = {
                            dragging = false
                            currentOnCommitSeek()
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                if (transitionStartFraction != null) {
                    val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val startX = (size.width * clampedMarker).coerceIn(0f, size.width)
                        drawRect(
                            color = accentColor.copy(alpha = 0.28f),
                            topLeft = Offset(startX, 0f),
                            size = Size((size.width - startX).coerceAtLeast(0f), size.height),
                        )
                    }
                }
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val clamped = progressProvider().coerceIn(0f, 1f)
                            if (clamped > 0f) {
                                drawRect(
                                    color = fillColorState.value,
                                    size = Size(size.width * clamped, size.height),
                                )
                            }
                        },
                )
            }
            if (transitionStartFraction != null && barWidthPx > 1f) {
                val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val markerX = (size.width * clampedMarker)
                        .coerceIn(2.dp.toPx(), (size.width - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                    val cy = size.height * 0.5f
                    val halfTick = 5.dp.toPx()
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(markerX, cy - halfTick),
                        end = Offset(markerX, cy + halfTick),
                        strokeWidth = 3.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(markerX, cy - halfTick),
                        end = Offset(markerX, cy + halfTick),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    if (accentColor != Color.White) {
                        drawCircle(
                            color = accentColor,
                            radius = 2.6.dp.toPx(),
                            center = Offset(markerX, cy),
                        )
                    }
                    drawCircle(
                        color = Color.White,
                        radius = if (accentColor != Color.White) 1.3.dp.toPx() else 2.2.dp.toPx(),
                        center = Offset(markerX, cy),
                    )
                }
            }
            if (active && barWidthPx > 1f) {
                val thumbDp = 10.dp
                val thumbHalfPx = with(density) { (thumbDp / 2).toPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            val thumbX = (barWidthPx * progressProvider().coerceIn(0f, 1f) - thumbHalfPx)
                                .coerceIn(0f, (barWidthPx - thumbHalfPx * 2f).coerceAtLeast(0f))
                            IntOffset(thumbX.roundToInt(), 0)
                        }
                        .size(thumbDp)
                        .clip(CircleShape)
                        .background(fillColorState.value),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(timesAlpha),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SeekBarPositionText(
                positionSecProvider = positionSecProvider,
                color = Color.White.copy(alpha = 0.65f),
                fontSize = typo.fontSizeLabelXs,
            )
            Text(
                text = Fmt.mmss(durationSec),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = typo.fontSizeLabelXs,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun SeekBarPositionText(
    positionSecProvider: () -> Float,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
) {
    val currentPositionProvider by rememberUpdatedState(positionSecProvider)
    val displayedSec by remember {
        derivedStateOf { currentPositionProvider().toInt().coerceAtLeast(0) }
    }
    Text(
        text = Fmt.mmss(displayedSec.toFloat()),
        color = color,
        fontSize = fontSize,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
internal fun FullscreenQueuePanel(
    player: PlayerUiState,
    likedTrackIds: Set<String>,
    onTogglePlay: () -> Unit,
    onToggleLike: (Track) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val current = player.currentTrack
    val hideSlopless = LocalSloplessHideFromLists.current
    val sloplessTrackIds = LocalSloplessAiTrackIds.current
    val sloplessArtistIds = LocalSloplessAiArtistIds.current
    val upcoming = remember(player.queue, player.index, hideSlopless, sloplessTrackIds, sloplessArtistIds) {
        if (player.index >= 0 && player.index < player.queue.lastIndex) {
            player.queue.subList(player.index + 1, player.queue.size)
                .mapIndexedNotNull { offset, t ->
                    val origIdx = player.index + 1 + offset
                    if (isTrackHiddenBySlopless(t, hideSlopless, sloplessTrackIds, sloplessArtistIds)) {
                        null
                    } else {
                        origIdx to t
                    }
                }
        } else {
            emptyList()
        }
    }
    val headerPrefix = player.sourceHeader.takeIf { it.isNotBlank() }?.let { strings.nowPlayingSource(it) } ?: strings.nowPlaying
    val headline = player.sourceTitle.ifBlank { player.sourceHeader.ifBlank { strings.queue } }

    Column(modifier = modifier) {
        Text(
            text = headerPrefix,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = typo.fontSizeLabelM,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = headline,
            fontFamily = typo.headlineFontFamily,
            color = Color.White,
            fontSize = typo.fontSizeHeadlineM,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(16.dp))

        if (current != null) {
            FullscreenQueueRow(
                track = current,
                isCurrent = true,
                isPlaying = player.isPlaying,
                isLiked = current.id in likedTrackIds,
                onClick = onTogglePlay,
                onLike = { onToggleLike(current) },
            )
        }

        if (upcoming.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = strings.nextInQueue,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = typo.fontSizeLabelM,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(upcoming, key = { _, (idx, t) -> "$idx:${t.id}" }) { _, (queueIdx, t) ->
                    FullscreenQueueRow(
                        track = t,
                        isCurrent = false,
                        isPlaying = false,
                        isLiked = t.id in likedTrackIds,
                        onClick = { onSelectQueueIndex(queueIdx) },
                        onLike = { onToggleLike(t) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FullscreenQueueRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onLike: () -> Unit,
) {
    val typo = YaWaveTheme.typography
    val sloplessObserver = LocalSloplessTrackObserver.current
    LaunchedEffect(track.id, sloplessObserver) {
        sloplessObserver?.invoke(track)
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) Color.White.copy(alpha = 0.08f) else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(40.dp)) {
            CoverImage(
                url = track.cover,
                size = 40.dp,
                cornerRadius = 6.dp,
                requestPx = 100,
            )
            if (isCurrent || hovered) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isCurrent && isPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                        size = 18.dp,
                        tint = Color.White,
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = track.title,
                    color = Color.White,
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.explicit) {
                    ExplicitMark(tint = Color.White.copy(alpha = 0.55f))
                }
                if (track.id in LocalSloplessAiTrackIds.current) {
                    AiBadge()
                }
            }
            Text(
                text = track.artists,
                color = Color.White.copy(alpha = 0.58f),
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isCurrent || hovered || isLiked) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onLike),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                    size = 18.dp,
                    tint = Color.White.copy(alpha = 0.6f),
                )
            }
            Spacer(Modifier.width(12.dp))
        }

        Text(
            text = Fmt.mmss(track.durationMs / 1000f),
            color = Color.White.copy(alpha = 0.62f),
            fontSize = typo.fontSizeLabelS,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun SyncedLyricsPanel(
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    trackId: String?,
    positionSec: Float,
    durationSec: Float,
    isPlaying: Boolean,
    bgColor: Color,
    upperVisible: Boolean,
    onSeekSec: (Float) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    positionSecProvider: (() -> Float)? = null,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val synced = lyrics?.synced.orEmpty()
    val plain = lyrics?.text.orEmpty()
    val hasSynced = hasSyncedLyrics(lyrics)
    val listState = rememberLazyListState()
    LaunchedEffect(trackId, hasSynced) {
        if (!hasSynced) listState.scrollToItem(0)
    }

    var userScrolled by remember(trackId) { mutableStateOf(false) }
    var scrollResetEpoch by remember(trackId) { mutableIntStateOf(0) }
    LaunchedEffect(scrollResetEpoch, trackId) {
        if (scrollResetEpoch > 0 && hasSynced) {
            userScrolled = true
            delay(3000)
            userScrolled = false
        }
    }

    // Pause auto-scroll when user drags the list manually (touch/mobile)
    LaunchedEffect(listState.interactionSource, trackId, hasSynced) {
        if (!hasSynced) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start || interaction is DragInteraction.Stop) {
                scrollResetEpoch++
            }
        }
    }

    val currentPositionProvider by rememberUpdatedState(positionSecProvider ?: { positionSec })
    val syncState by remember(synced) {
        derivedStateOf {
            computeLyricsSyncState(synced, currentPositionProvider())
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .pointerInput(trackId, hasSynced) {
                if (hasSynced) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll) {
                                scrollResetEpoch++
                            }
                        }
                    }
                }
            },
    ) {
        val density = LocalDensity.current
        val topInset = if (compact) (maxHeight * 0.42f).coerceAtLeast(48.dp) else (maxHeight * 0.50f).coerceAtLeast(80.dp)
        val bottomInset = if (compact) (maxHeight * 0.42f).coerceAtLeast(48.dp) else (maxHeight * 0.50f).coerceAtLeast(80.dp)
        val lyricFontSize = if (compact) {
            (maxWidth.value * 0.058f).coerceIn(18f, 24f).sp
        } else {
            (maxWidth.value * 0.068f).coerceIn(28f, 44f).sp
        }
        val lyricLineHeight = (lyricFontSize.value * 1.24f).sp
        val fallbackLinePx = with(density) { lyricLineHeight.toPx() }.toInt().coerceAtLeast(24)

        // Scroll to active line's vertical center whenever sync target changes and user isn't manually browsing
        LaunchedEffect(syncState.phase, syncState.targetIndex, userScrolled, trackId, synced.size, fallbackLinePx) {
            if (!hasSynced || userScrolled) return@LaunchedEffect

            val itemIndex = when (syncState.phase) {
                LyricsPhase.Waiting, LyricsPhase.Countdown -> 0
                LyricsPhase.Active -> (syncState.targetIndex + 1).coerceIn(0, synced.size)
                LyricsPhase.Finished -> synced.size
            }
            val itemHeightPx = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == itemIndex }
                ?.size
                ?: fallbackLinePx
            runCatching {
                listState.animateScrollToItem(index = itemIndex, scrollOffset = itemHeightPx / 2)
            }
        }

        when {
            lyricsLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    LyricsDotsLoader(paused = !isPlaying)
                }
            }

            !hasSynced && plain.none { it.isNotBlank() } -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.noLyricsYet,
                        fontFamily = typo.headlineFontFamily,
                        fontSize = lyricFontSize,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE6E6E6).copy(alpha = 0.5f),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = topInset, bottom = bottomInset, start = 16.dp, end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Item 0: intro loader / countdown before first lyric line
                    item(key = "intro") {
                        when {
                            hasSynced && !userScrolled && syncState.phase == LyricsPhase.Waiting -> {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LyricsDotsLoader(paused = !isPlaying)
                                }
                            }

                            hasSynced && !userScrolled && syncState.phase == LyricsPhase.Countdown -> {
                                Text(
                                    text = syncState.countdownSec.toString(),
                                    fontFamily = typo.headlineFontFamily,
                                    fontSize = lyricFontSize,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE6E6E6).copy(alpha = 0.55f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                                )
                            }

                            else -> Spacer(Modifier.height(1.dp))
                        }
                    }

                    if (!hasSynced) {
                        itemsIndexed(plain, key = { i, _ -> "plain:$i" }) { _, line ->
                            if (line.isBlank()) {
                                Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
                            } else {
                                Text(
                                    text = line,
                                    fontFamily = typo.headlineFontFamily,
                                    fontSize = lyricFontSize,
                                    lineHeight = lyricLineHeight,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF2F2F2).copy(alpha = 0.88f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(0.90f).padding(vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // Items 1..N: synced lyric lines
                    itemsIndexed(synced, key = { i, line -> "$i:${line.from}" }) { i, line ->
                        if (line.text.isBlank()) {
                            Spacer(Modifier.height(0.dp))
                            return@itemsIndexed
                        }
                        val isActive = !userScrolled && i == syncState.activeIndex
                        val distance = if (syncState.activeIndex >= 0) abs(i - syncState.activeIndex) else Int.MAX_VALUE

                        val targetAlpha = when {
                            userScrolled -> 0.88f
                            isActive -> 1.0f
                            syncState.activeIndex >= 0 && i == syncState.activeIndex + 1 -> 0.34f
                            syncState.activeIndex >= 0 && i == syncState.activeIndex - 1 -> if (upperVisible) 0.24f else 0.16f
                            syncState.activeIndex >= 0 && distance == 2 -> 0.14f
                            syncState.activeIndex >= 0 && distance >= 3 -> 0.06f
                            (syncState.phase == LyricsPhase.Waiting || syncState.phase == LyricsPhase.Countdown) && i == 0 -> 0.34f
                            syncState.phase == LyricsPhase.Waiting || syncState.phase == LyricsPhase.Countdown -> 0.12f
                            syncState.phase == LyricsPhase.Finished && i == synced.lastIndex -> 0.18f
                            upperVisible -> 0.16f
                            else -> 0.06f
                        }

                        val animatedAlpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(durationMillis = 280),
                        )

                        val animatedScale by animateFloatAsState(
                            targetValue = if (isActive) 1.08f else 1.0f,
                            animationSpec = tween(durationMillis = 280),
                        )
                        val lineClickInteraction = remember { MutableInteractionSource() }

                        Text(
                            text = line.text,
                            fontFamily = typo.headlineFontFamily,
                            fontSize = lyricFontSize,
                            lineHeight = lyricLineHeight,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF2F2F2).copy(alpha = animatedAlpha),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth(0.90f)
                                .graphicsLayer {
                                    scaleX = animatedScale
                                    scaleY = animatedScale
                                }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = lineClickInteraction,
                                    indication = null,
                                ) {
                                    userScrolled = false
                                    onSeekSec(line.from + 0.01f)
                                }
                                .padding(vertical = 2.dp),
                        )
                    }

                    // Footer: writers & source
                    if (!lyrics?.writers.isNullOrBlank() || !lyrics?.source.isNullOrBlank()) {
                        item(key = "credits") {
                            LyricsCreditsFooter(
                                writers = lyrics.writers.orEmpty(),
                                source = lyrics.source.orEmpty(),
                                modifier = Modifier.padding(top = 36.dp),
                            )
                        }
                    }
                }
            }
        }

        // Top and bottom fade masks
        val fadeHeight = if (compact) (maxHeight * 0.18f).coerceIn(28.dp, 52.dp) else 140.dp
        val maskColor = if (compact) Color.Black.copy(alpha = 0.42f) else bgColor
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(fadeHeight)
                .background(Brush.verticalGradient(listOf(maskColor, maskColor.copy(alpha = 0f)))),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(fadeHeight)
                .background(Brush.verticalGradient(listOf(maskColor.copy(alpha = 0f), maskColor))),
        )
    }
}

@Composable
private fun LyricsCreditsFooter(
    writers: String,
    source: String,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (writers.isNotBlank()) {
            Text(
                text = strings.lyricsWriters(writers),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
        if (source.isNotBlank()) {
            Text(
                text = strings.sourceLabel(source),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LyricsDotsLoader(paused: Boolean) {
    val phaseState: State<Float> = if (paused) {
        remember { mutableFloatStateOf(0.5f) }
    } else {
        val infinite = rememberInfiniteTransition(label = "lyricsDotsLoader")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = AnimRepeatMode.Restart,
            ),
            label = "lyricsDotsPhase",
        )
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(4) { i ->
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        val t = if (paused) {
                            0.5f
                        } else {
                            val shifted = (phaseState.value - i * 0.25f + 2f) % 2f
                            if (shifted < 1f) shifted else 2f - shifted
                        }
                        val dotScale = 1f + 0.28f * (1f - abs(2f * t - 1f))
                        translationY = (0.5f - t) * 8.dp.toPx()
                        scaleX = dotScale
                        scaleY = dotScale
                        alpha = 0.15f + 0.45f * t
                    }
                    .clip(CircleShape)
                    .background(Color(0xFFE6E6E6)),
            )
        }
    }
}

@Composable
internal fun PosterRoundButton(
    icon: YaIconId,
    size: Dp,
    iconSize: Dp,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBackground: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = if (hovered) Color(0x99333333) else Color(0x991A1A1A),
        animationSpec = tween(durationMillis = 140),
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(if (showBackground) Modifier.background(bg) else Modifier)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = if (hovered) Color.White else tint,
        )
    }
}

@Composable
private fun FullscreenCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = if (hovered) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
        animationSpec = tween(durationMillis = 140),
    )

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = YaIconId.ArrowDown,
            size = 24.dp,
            tint = Color.White,
        )
    }
}

@Composable
private fun MobileFullscreenContent(
    player: PlayerUiState,
    bgColor: Color,
    displayProgress: Float,
    displayPositionSec: Float,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    transitionStartFraction: Float? = null,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val track = player.currentTrack
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    var trackMenuOpen by remember(track?.id) { mutableStateOf(false) }
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // Top bar: close | source title | queue
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.1f))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(icon = YaIconId.ArrowDown, size = 22.dp, tint = Color.White)
            }
            Text(
                text = player.sourceTitle.ifBlank { player.sourceHeader.ifBlank { strings.nowPlaying } },
                color = Color.White.copy(alpha = 0.85f),
                fontSize = typo.fontSizeLabelM,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                textAlign = TextAlign.Center,
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (player.sidePanel == PlayerSidePanel.Queue) Color.White.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.1f),
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onSelectSidePanel(PlayerSidePanel.Queue) },
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(icon = YaIconId.Queue, size = 20.dp, tint = Color.White)
            }
        }

        Spacer(Modifier.height(16.dp))

        // Stage area: Cover / Queue / Lyrics
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = player.sidePanel,
                transitionSpec = {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.96f))
                        .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                },
                label = "mobileFullscreenStageSwitch",
            ) { side ->
                when (side) {
                    PlayerSidePanel.Queue -> {
                        FullscreenQueuePanel(
                            player = player,
                            likedTrackIds = likedTrackIds,
                            onTogglePlay = onTogglePlay,
                            onToggleLike = onToggleLike,
                            onSelectQueueIndex = onSelectQueueIndex,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    PlayerSidePanel.Lyrics -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.08f)),
                        ) {
                            SyncedLyricsPanel(
                                lyrics = player.lyrics,
                                lyricsLoading = player.lyricsLoading,
                                trackId = track?.id,
                                positionSec = player.positionSec,
                                durationSec = player.durationSec,
                                isPlaying = player.isPlaying,
                                bgColor = bgColor,
                                upperVisible = true,
                                onSeekSec = { targetSec ->
                                    if (player.durationSec > 0f) {
                                        onSeek((targetSec / player.durationSec).coerceIn(0f, 1f))
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    else -> {
                        CoverImage(
                            url = track?.cover,
                            size = 280.dp,
                            cornerRadius = 16.dp,
                            requestPx = 600,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Track title + artists + more button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (player.sidePanel != PlayerSidePanel.None) {
                CoverImage(
                    url = track?.cover,
                    size = 44.dp,
                    cornerRadius = 8.dp,
                    requestPx = 100,
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "",
                    fontFamily = typo.headlineFontFamily,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .then(if (track != null) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                        .clickable(enabled = track != null) {
                            val albumId = track?.albumId
                            onClose()
                            onOpenAlbum(
                                if (!albumId.isNullOrBlank()) ApiTarget.album(albumId) else "",
                                track?.albumTitle.orEmpty(),
                            )
                        },
                )
                val compactArtistAction = remember(track?.id, track?.artistList) { resolveTrackArtistClick(track) }
                var compactArtistPickerOpen by remember(track?.id) { mutableStateOf(false) }
                Box {
                    Text(
                        text = track?.artists ?: "",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .then(if (compactArtistAction != ArtistClickAction.None) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                            .clickable(enabled = compactArtistAction != ArtistClickAction.None) {
                                when (compactArtistAction) {
                                    is ArtistClickAction.OpenDirect -> {
                                        onClose()
                                        onArtistClick(compactArtistAction.artistId)
                                    }
                                    is ArtistClickAction.ShowPicker -> compactArtistPickerOpen = true
                                    ArtistClickAction.None -> Unit
                                }
                            },
                    )
                    if (compactArtistAction is ArtistClickAction.ShowPicker) {
                        ArtistPickerMenu(
                            artists = compactArtistAction.artists,
                            expanded = compactArtistPickerOpen,
                            onDismiss = { compactArtistPickerOpen = false },
                            onSelectArtist = { artistId ->
                                onClose()
                                onArtistClick(artistId)
                            },
                        )
                    }
                }
            }
            Box {
                PosterRoundButton(
                    icon = YaIconId.More,
                    size = 40.dp,
                    iconSize = 22.dp,
                    tint = Color.White,
                    onClick = { if (track != null) trackMenuOpen = true },
                )
                if (track != null && trackMenuCallbacks != null) {
                    TrackDropdownMenu(
                        track = track,
                        expanded = trackMenuOpen,
                        onDismiss = { trackMenuOpen = false },
                        callbacks = trackMenuCallbacks,
                        preferAbove = true,
                        horizontalAlignment = Alignment.End,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        FullscreenSeekBar(
            progressProvider = { displayProgress },
            positionSecProvider = { displayPositionSec },
            durationSec = player.durationSec,
            accentColor = Color.White,
            onDragProgress = onDragProgress,
            onCommitSeek = onCommitSeek,
            showTimesAlways = true,
            transitionStartFraction = transitionStartFraction,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(12.dp))

        // Main transport row: Dislike | Prev | Play | Next | Like
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PosterRoundButton(
                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                size = 44.dp,
                iconSize = 22.dp,
                tint = if (isDisliked) Color.White else Color.White.copy(alpha = 0.72f),
                onClick = { track?.let(onToggleDislike) },
            )
            PosterRoundButton(
                icon = YaIconId.PrevSmall,
                size = 44.dp,
                iconSize = 22.dp,
                tint = Color.White,
                onClick = onPrev,
            )
            val mobilePlayInteraction = remember { MutableInteractionSource() }
            val mobilePlayPressed by mobilePlayInteraction.collectIsPressedAsState()

            val mobilePlayScale by animateFloatAsState(
                targetValue = if (mobilePlayPressed) 0.92f else 1f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            )
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .scale(mobilePlayScale)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = mobilePlayInteraction, indication = null, onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = player.isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                            )
                    },
                    label = "mobileFullscreenPlayPauseIcon",
                ) { playing ->
                    YaIcon(
                        icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                        size = 30.dp,
                        tint = colors.controlsColorPrimaryOnDefaultEnabled,
                    )
                }
            }
            PosterRoundButton(
                icon = YaIconId.NextSmall,
                size = 44.dp,
                iconSize = 22.dp,
                tint = Color.White,
                onClick = onNext,
            )
            PosterRoundButton(
                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                size = 44.dp,
                iconSize = 22.dp,
                tint = Color.White.copy(alpha = 0.72f),
                onClick = { track?.let(onToggleLike) },
            )
        }

        Spacer(Modifier.height(14.dp))

        // Bottom pill buttons: Repeat | Lyrics | Shuffle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = if (player.repeatMode != RepeatMode.Off) 0.16f else 0.08f))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onCycleRepeat),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
                    size = 20.dp,
                    tint = if (player.repeatMode != RepeatMode.Off) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                )
            }
            Box(
                modifier = Modifier
                    .width(76.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = if (player.sidePanel == PlayerSidePanel.Lyrics) 0.18f else 0.08f))
                    .then(
                        if (player.sidePanel == PlayerSidePanel.Lyrics) {
                            Modifier.border(1.5.dp, Color.White, RoundedCornerShape(20.dp))
                        } else {
                            Modifier
                        },
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onSelectSidePanel(PlayerSidePanel.Lyrics) },
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.Lyrics,
                    size = 22.dp,
                    tint = Color.White,
                )
            }
            if (!player.isWaveQueue) {
                Box(
                    modifier = Modifier
                        .width(72.dp)
                        .height(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = if (player.shuffle) 0.16f else 0.08f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onToggleShuffle),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.ShuffleSmall,
                        size = 20.dp,
                        tint = if (player.shuffle) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                    )
                }
            } else {
                Spacer(Modifier.width(72.dp))
            }
        }
    }
}

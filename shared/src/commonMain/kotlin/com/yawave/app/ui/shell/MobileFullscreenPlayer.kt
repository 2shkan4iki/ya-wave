package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AiBadge
import com.yawave.app.ui.components.ArtistClickAction
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.components.CenteredHeaderBar
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.ObserveSloplessArtist
import com.yawave.app.ui.components.rememberSloplessFilteredNamedArtists
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaMobileBottomSheetOverlay
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaSwitch
import com.yawave.app.ui.components.YnisonIcons
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class MobileLyricsDisplayMode {
    Hidden,
    InlineInCover,
    Fullscreen,
}

internal fun resolveMobileLyricsDisplayMode(
    sidePanel: PlayerSidePanel,
    lyricsFullscreen: Boolean,
    hasLyrics: Boolean = true,
): MobileLyricsDisplayMode = when {
    sidePanel != PlayerSidePanel.Lyrics || !hasLyrics -> MobileLyricsDisplayMode.Hidden
    lyricsFullscreen -> MobileLyricsDisplayMode.Fullscreen
    else -> MobileLyricsDisplayMode.InlineInCover
}

internal const val SLEEP_TIMER_MAX_MINUTES = 180

internal enum class SleepTimerSheetAction { Start, Stop }

internal fun resolveSleepTimerButtonAction(
    isActive: Boolean,
    edited: Boolean,
): SleepTimerSheetAction = if (isActive && !edited) SleepTimerSheetAction.Stop else SleepTimerSheetAction.Start

internal fun sleepTimerMinutesFromAngle(angleDegFromTop: Float): Int {
    val normalized = ((angleDegFromTop % 360f) + 360f) % 360f
    val rawMinutes = (normalized / 360f) * 60f
    val snapped = ((rawMinutes / 5f).roundToInt() * 5).coerceIn(5, 60)
    return if (snapped == 60) 60 else snapped
}

internal fun sleepTimerAdvanceMinutes(
    currentMinutesFloat: Float,
    prevAngleDeg: Float,
    newAngleDeg: Float,
    maxMinutes: Int = SLEEP_TIMER_MAX_MINUTES,
): Float {
    val normPrev = ((prevAngleDeg % 360f) + 360f) % 360f
    val normNew = ((newAngleDeg % 360f) + 360f) % 360f
    var deltaDeg = normNew - normPrev
    if (deltaDeg > 180f) deltaDeg -= 360f
    if (deltaDeg < -180f) deltaDeg += 360f
    return (currentMinutesFloat + deltaDeg / 6f).coerceIn(1f, maxMinutes.toFloat())
}

internal fun sleepTimerDragStartMinutes(
    currentMinutes: Int,
    startAngleDeg: Float,
    maxMinutes: Int = SLEEP_TIMER_MAX_MINUTES,
): Float {
    val clampedCurrent = currentMinutes.coerceIn(1, maxMinutes)
    val normStart = ((startAngleDeg % 360f) + 360f) % 360f
    val thumbAngle = ((clampedCurrent % 60) * 6f)
    var diff = normStart - thumbAngle
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    if (kotlin.math.abs(diff) <= 30f) return clampedCurrent.toFloat()
    val turnBase = ((clampedCurrent - 1) / 60).coerceIn(0, 2) * 60
    val touchedInTurn = (normStart / 6f).coerceIn(1f, 60f)
    return (turnBase + touchedInTurn).coerceIn(1f, maxMinutes.toFloat())
}

internal fun computeTrackRemainingSec(
    durationSec: Float,
    positionSec: Float,
    trackDurationMs: Long?,
): Int {
    val effectiveDurationSec = if (durationSec > 0f) durationSec else (trackDurationMs ?: 0L) / 1000f
    return (effectiveDurationSec - positionSec).coerceAtLeast(0f).roundToInt()
}

internal data class SleepTimerDialGeometry(
    val completedInnerRings: Int,
    val activeSweepDeg: Float,
)

internal fun computeSleepTimerDialGeometry(totalSec: Int): SleepTimerDialGeometry {
    val clamped = totalSec.coerceIn(0, SLEEP_TIMER_MAX_MINUTES * 60)
    if (clamped == 0) return SleepTimerDialGeometry(completedInnerRings = 0, activeSweepDeg = 0f)
    val completedRings = ((clamped - 1) / 3600).coerceIn(0, 2)
    val remInTurn = clamped - completedRings * 3600
    val sweepDeg = (remInTurn / 3600f) * 360f
    return SleepTimerDialGeometry(
        completedInnerRings = completedRings,
        activeSweepDeg = sweepDeg,
    )
}

internal fun formatSleepTimerCountdown(remainingSec: Int): String {
    val clamped = remainingSec.coerceAtLeast(0)
    val hours = clamped / 3600
    val mins = (clamped % 3600) / 60
    val secs = clamped % 60
    return if (hours > 0) {
        "$hours:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
    } else {
        "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
    }
}

internal fun formatSleepTimerEndOfTrack(remainingSec: Int): String {
    val clamped = remainingSec.coerceAtLeast(0)
    val hours = clamped / 3600
    val mins = (clamped % 3600) / 60
    val secs = clamped % 60
    return if (hours > 0) {
        "$hours:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
    } else {
        "$mins:${secs.toString().padStart(2, '0')}"
    }
}

internal fun formatSleepTimerDialText(
    minutes: Int,
    remainingSec: Int?,
    endOfTrack: Boolean,
    trackRemainingSec: Int,
): String = when {
    endOfTrack -> formatSleepTimerEndOfTrack(trackRemainingSec)
    remainingSec != null -> formatSleepTimerCountdown(remainingSec)
    minutes >= SLEEP_TIMER_MAX_MINUTES -> "2:59:59"
    minutes >= 60 -> "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:00"
    else -> "${minutes.toString().padStart(2, '0')}:00"
}

internal fun formatSpacedNumber(value: Long): String {
    val s = value.toString()
    if (s.length <= 3) return s
    val sb = StringBuilder(s.length + s.length / 3)
    val firstGroup = s.length % 3
    for (i in s.indices) {
        if (i > 0 && (i - firstGroup) % 3 == 0) sb.append(' ')
        sb.append(s[i])
    }
    return sb.toString()
}

internal fun shouldDismissFullscreenPlayerDrag(
    dragOffsetPx: Float,
    velocityYPxPerSec: Float,
    dismissThresholdPx: Float,
    velocityThresholdPxPerSec: Float = 900f,
): Boolean = dragOffsetPx >= dismissThresholdPx ||
    (dragOffsetPx > dismissThresholdPx * 0.35f && velocityYPxPerSec >= velocityThresholdPxPerSec)

@Composable
internal fun MobileFullscreenPlayerView(
    player: PlayerUiState,
    bgColor: Color,
    coverScaleProvider: () -> Float,
    displayProgressProvider: () -> Float,
    displayPositionSecProvider: () -> Float,
    positionSecProvider: () -> Float,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    likedArtistIds: Set<String>,
    ownPlaylists: List<Playlist>,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onToggleLikeArtist: (String, String) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onAddToPlaylist: (Track, Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenTrackAbout: (Track) -> Unit,
    onShareTrack: (Track) -> Unit,
    onStartSleepTimer: (Int, Boolean) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onGetCachedArtistBrief: (String) -> ArtistFull? = { null },
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
    dismissOffsetY: Animatable<Float, *> = remember { Animatable(0f) },
    transitionStartFraction: Float? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    hasHeroBackdrop: Boolean = false,
    heroSpacerDp: Dp = 320.dp,
    inlineLyricsHeightDp: Dp = 320.dp,
    scrollState: ScrollState = rememberScrollState(),
    lyricsFullscreen: Boolean = false,
    onLyricsFullscreenChange: (Boolean) -> Unit = {},
    topBarDarkContent: Boolean = false,
    windowTop: Dp = 0.dp,
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    coverSwipeController: InteractiveTrackSwipeController = rememberInteractiveTrackSwipeController(player.currentTrack?.id),
    prevTrack: Track? = null,
    nextTrack: Track? = null,
    pageWidthPxProvider: () -> Float = { 1080f },
    onPrevSwipe: () -> Unit = onPrev,
    showNewPlayerPromo: Boolean = false,
    onTryNewPlayer: (() -> Unit)? = null,
    onDismissNewPlayerPromo: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val track = player.currentTrack
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    var trackMenuOpen by remember(track?.id) { mutableStateOf(false) }
    var sleepTimerSheetOpen by remember { mutableStateOf(false) }
    var aiSheetOpen by remember { mutableStateOf(false) }
    var showDevicesSheet by remember { mutableStateOf(false) }
    var lyricsWasVisible by remember { mutableStateOf(false) }
    val rawLyricsHasContent = hasAvailableLyricsContent(player.lyrics)
    val effectiveHasLyrics = rawLyricsHasContent ||
        (lyricsWasVisible && player.lyricsLoading && player.sidePanel == PlayerSidePanel.Lyrics)
    SideEffect {
        lyricsWasVisible = player.sidePanel == PlayerSidePanel.Lyrics && effectiveHasLyrics
    }
    val lyricsMode = resolveMobileLyricsDisplayMode(player.sidePanel, lyricsFullscreen, hasLyrics = effectiveHasLyrics)
    val effectiveLyricsFullscreen = lyricsMode == MobileLyricsDisplayMode.Fullscreen
    val currentPositionProvider by rememberUpdatedState(positionSecProvider)
    val trackRemainingSec by remember(
        player.durationSec,
        track?.durationMs,
        player.sleepTimerEndOfTrack,
        sleepTimerSheetOpen,
    ) {
        derivedStateOf {
            if (player.sleepTimerEndOfTrack || sleepTimerSheetOpen) {
                computeTrackRemainingSec(
                    durationSec = player.durationSec,
                    positionSec = currentPositionProvider(),
                    trackDurationMs = track?.durationMs,
                )
            } else {
                0
            }
        }
    }
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val isTrackDownloading = track != null && track.id in (trackMenuCallbacks?.downloadingTrackIds ?: emptySet())
    val isTrackDownloaded = track != null && track.id in (trackMenuCallbacks?.downloadedTrackIds ?: emptySet())
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val miniPlayerThresholdPx = with(density) { 420.dp.roundToPx() }
    val showStickyMiniPlayer by remember(miniPlayerThresholdPx, player.sidePanel, effectiveLyricsFullscreen) {
        derivedStateOf {
            player.sidePanel != PlayerSidePanel.Queue && !effectiveLyricsFullscreen && scrollState.value > miniPlayerThresholdPx
        }
    }

    val trackArtists = remember(track?.id) {
        track?.allArtists()?.filter { it.id.isNotBlank() }.orEmpty()
    }
    val artistCache = remember(track?.id) {
        mutableStateMapOf<String, ArtistFull>().apply {
            trackArtists.take(4).forEach { artist ->
                onGetCachedArtistBrief(artist.id)?.let { put(artist.id, it) }
            }
        }
    }
    LaunchedEffect(track?.id, trackArtists) {
        trackArtists.take(4).forEach { artist ->
            if (artist.id !in artistCache) {
                val cached = onGetCachedArtistBrief(artist.id)
                if (cached != null) {
                    artistCache[artist.id] = cached
                } else {
                    val loaded = onFetchArtistBrief(artist.id)
                    if (loaded != null) {
                        artistCache[artist.id] = loaded
                    }
                }
            }
        }
    }

    val isSleepTimerActive = player.sleepTimerEndOfTrack || player.sleepTimerRemainingSec != null
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val currentOnClose by rememberUpdatedState(onClose)
    var isPointerDragActive by remember { mutableStateOf(false) }
    var dismissSettled by remember { mutableStateOf(true) }

    val settleDismissDrag: (Float) -> Unit = { velocityY ->
        dismissSettled = true
        if (shouldDismissFullscreenPlayerDrag(dismissOffsetY.value, velocityY, dismissThresholdPx)) {
            currentOnClose()
        } else {
            coroutineScope.launch {
                dismissOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                )
            }
        }
    }

    LaunchedEffect(isPointerDragActive) {
        if (!isPointerDragActive && !dismissSettled) {
            delay(64L)
            if (!isPointerDragActive && !dismissSettled && dismissOffsetY.value > 0f && !dismissOffsetY.isRunning) {
                settleDismissDrag(0f)
            }
        }
    }

    val dismissNestedScrollConnection = remember(dismissOffsetY, dismissThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!isPointerDragActive) return Offset.Zero
                val cur = dismissOffsetY.value
                if (source == NestedScrollSource.UserInput && cur > 0f && available.y < 0f) {
                    val next = (cur + available.y).coerceAtLeast(0f)
                    val consumedY = next - cur
                    dismissSettled = false
                    coroutineScope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!isPointerDragActive) return Offset.Zero
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val next = (dismissOffsetY.value + available.y).coerceAtLeast(0f)
                    dismissSettled = false
                    coroutineScope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissOffsetY.value > 0f) {
                    settleDismissDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!dismissSettled && dismissOffsetY.value > 0f) {
                    settleDismissDrag(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val layoutDirection = LocalLayoutDirection.current
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val topInset = safePadding.calculateTopPadding() + windowTop
    val bottomInset = safePadding.calculateBottomPadding()
    val startInset = safePadding.calculateStartPadding(layoutDirection)
    val endInset = safePadding.calculateEndPadding(layoutDirection)
    val remoteActiveDevice = cloudSync.activeDevice
    val showRemoteBanner = cloudSync.isRemoteControlling && remoteActiveDevice != null
    val headerReservedHeight = topInset + MOBILE_PLAYER_TOP_BAR_HEIGHT + if (showRemoteBanner) 48.dp else 0.dp
    val mainViewState = when {
        player.sidePanel == PlayerSidePanel.Queue -> 1
        lyricsMode == MobileLyricsDisplayMode.Fullscreen -> 2
        else -> 0
    }
    LaunchedEffect(mainViewState, lyricsMode) {
        if (!coverSwipeController.isCommitting) {
            coverSwipeController.isDragging = false
            if (coverSwipeController.offsetX.value != 0f) {
                coverSwipeController.offsetX.snapTo(0f)
            }
        }
    }
    val edgeBlurFadeRangePx = with(density) { 36.dp.toPx() }.coerceAtLeast(1f)
    val topScrollBlurFraction by remember(mainViewState, edgeBlurFadeRangePx) {
        derivedStateOf {
            when (mainViewState) {
                0 -> (scrollState.value / edgeBlurFadeRangePx).coerceIn(0f, 1f)
                1 -> 0f
                else -> 1f
            }
        }
    }
    val bottomScrollBlurFraction by remember(mainViewState, edgeBlurFadeRangePx) {
        derivedStateOf {
            when (mainViewState) {
                0 -> if (scrollState.maxValue > 0) {
                    ((scrollState.maxValue - scrollState.value) / edgeBlurFadeRangePx).coerceIn(0f, 1f)
                } else {
                    0f
                }
                1 -> 0f
                else -> 1f
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        isPointerDragActive = when {
                            event.type == PointerEventType.Scroll -> false
                            event.changes.any { it.pressed } -> true
                            else -> false
                        }
                    }
                }
            }
            .nestedScroll(dismissNestedScrollConnection),
    ) {
        // Layer 1: Edge-to-edge scrolling content with progressive edge blur at top and bottom
        AnimatedContent(
            targetState = mainViewState,
            transitionSpec = {
                (fadeIn(tween(220, easing = FastOutSlowInEasing)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.97f))
                    .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
            },
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeight = headerReservedHeight + 16.dp,
                    bottomHeight = bottomInset + 14.dp,
                    topMaxRadius = 22.dp * topScrollBlurFraction,
                    bottomMaxRadius = 14.dp * bottomScrollBlurFraction,
                    enabled = !LocalLightMode.current,
                ),
            label = "mobileFullscreenSidePanel",
        ) { viewMode ->
            when (viewMode) {
                1 -> {
                    FullscreenQueuePanel(
                        player = player,
                        likedTrackIds = likedTrackIds,
                        onTogglePlay = onTogglePlay,
                        onToggleLike = onToggleLike,
                        onSelectQueueIndex = onSelectQueueIndex,
                        edgeBlur = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = startInset + 16.dp,
                                end = endInset + 16.dp,
                                top = headerReservedHeight + 4.dp,
                                bottom = bottomInset + 8.dp,
                            ),
                    )
                }

                2 -> {
                    val showPrevLyricsPreview by remember(prevTrack?.id, track?.id) {
                        derivedStateOf {
                            prevTrack != null && coverSwipeController.effectiveOffsetX(track?.id) > 0.5f
                        }
                    }
                    val showNextLyricsPreview by remember(nextTrack?.id, track?.id) {
                        derivedStateOf {
                            nextTrack != null && coverSwipeController.effectiveOffsetX(track?.id) < -0.5f
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = startInset,
                                end = endInset,
                                top = headerReservedHeight,
                                bottom = bottomInset,
                            )
                            .clipToBounds()
                            .interactiveTrackSwipe(
                                enabled = track != null,
                                controller = coverSwipeController,
                                pageWidthPxProvider = pageWidthPxProvider,
                                canPrev = prevTrack != null,
                                canNext = nextTrack != null,
                                onPrev = onPrevSwipe,
                                onNext = onNext,
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val offset = coverSwipeController.effectiveOffsetX(track?.id)
                                    val w = pageWidthPxProvider().coerceAtLeast(1f)
                                    val slot = evaluateMobileCoverCarouselSlot(
                                        slotDelta = 0,
                                        swipeOffsetPx = offset,
                                        pageWidthPx = w,
                                    )
                                    val p = (abs(offset) / w).coerceIn(0f, 1f)
                                    translationX = slot.translationXPx
                                    scaleX = slot.scale
                                    scaleY = slot.scale
                                    alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                                },
                        ) {
                            SyncedLyricsPanel(
                                lyrics = player.lyrics,
                                lyricsLoading = player.lyricsLoading,
                                trackId = track?.id,
                                positionSec = player.positionSec,
                                positionSecProvider = positionSecProvider,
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
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 8.dp, end = 14.dp)
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.36f))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { onLyricsFullscreenChange(false) },
                                contentAlignment = Alignment.Center,
                            ) {
                                YaIcon(
                                    icon = YaIconId.Fullscreen,
                                    size = 18.dp,
                                    tint = Color.White.copy(alpha = 0.9f),
                                )
                            }
                        }
                        if (showPrevLyricsPreview && prevTrack != null) {
                            MobileLyricsAdjacentTrackPreview(
                                slotTrack = prevTrack,
                                slotDelta = -1,
                                swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                pageWidthPxProvider = pageWidthPxProvider,
                                coverSize = 144.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (showNextLyricsPreview && nextTrack != null) {
                            MobileLyricsAdjacentTrackPreview(
                                slotTrack = nextTrack,
                                slotDelta = +1,
                                swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                pageWidthPxProvider = pageWidthPxProvider,
                                coverSize = 144.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                else -> {
                    val inlineLyricsActive = lyricsMode == MobileLyricsDisplayMode.InlineInCover
                    val lightMode = LocalLightMode.current
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(
                                top = headerReservedHeight + 6.dp,
                                bottom = bottomInset + 96.dp,
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // 1 & 2. Swipeable Cover / Inline Lyrics + Title/Artist block
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .interactiveTrackSwipe(
                                    enabled = track != null,
                                    controller = coverSwipeController,
                                    pageWidthPxProvider = pageWidthPxProvider,
                                    canPrev = prevTrack != null,
                                    canNext = nextTrack != null,
                                    onPrev = onPrevSwipe,
                                    onNext = onNext,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                        // 1. Large square cover art (or transparent hero spacer when dissolving backdrop is shown, or inline synced lyrics)
                        AnimatedContent(
                            targetState = inlineLyricsActive,
                            transitionSpec = {
                                fadeIn(tween(220, easing = FastOutSlowInEasing))
                                    .togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = "mobileCoverOrInlineLyrics",
                        ) { showInlineLyrics ->
                            when {
                                hasHeroBackdrop && !showInlineLyrics -> {
                                    Spacer(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(heroSpacerDp),
                                    )
                                }

                                showInlineLyrics -> {
                                    val showPrevInlinePreview by remember(prevTrack?.id, track?.id) {
                                        derivedStateOf {
                                            prevTrack != null && coverSwipeController.effectiveOffsetX(track?.id) > 0.5f
                                        }
                                    }
                                    val showNextInlinePreview by remember(nextTrack?.id, track?.id) {
                                        derivedStateOf {
                                            nextTrack != null && coverSwipeController.effectiveOffsetX(track?.id) < -0.5f
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = startInset, end = endInset)
                                            .height(inlineLyricsHeightDp)
                                            .clipToBounds(),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .graphicsLayer {
                                                    val offset = coverSwipeController.effectiveOffsetX(track?.id)
                                                    val w = pageWidthPxProvider().coerceAtLeast(1f)
                                                    val slot = evaluateMobileCoverCarouselSlot(
                                                        slotDelta = 0,
                                                        swipeOffsetPx = offset,
                                                        pageWidthPx = w,
                                                    )
                                                    val p = (abs(offset) / w).coerceIn(0f, 1f)
                                                    translationX = slot.translationXPx
                                                    scaleX = slot.scale
                                                    scaleY = slot.scale
                                                    alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                                                },
                                        ) {
                                            SyncedLyricsPanel(
                                                lyrics = player.lyrics,
                                                lyricsLoading = player.lyricsLoading,
                                                trackId = track?.id,
                                                positionSec = player.positionSec,
                                                positionSecProvider = positionSecProvider,
                                                durationSec = player.durationSec,
                                                isPlaying = player.isPlaying,
                                                bgColor = bgColor,
                                                upperVisible = true,
                                                onSeekSec = { targetSec ->
                                                    if (player.durationSec > 0f) {
                                                        onSeek((targetSec / player.durationSec).coerceIn(0f, 1f))
                                                    }
                                                },
                                                compact = true,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(top = 4.dp, end = 14.dp)
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.36f))
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable { onLyricsFullscreenChange(true) },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                YaIcon(
                                                    icon = YaIconId.Fullscreen,
                                                    size = 17.dp,
                                                    tint = Color.White.copy(alpha = 0.92f),
                                                )
                                            }
                                        }
                                        if (showPrevInlinePreview && prevTrack != null) {
                                            MobileLyricsAdjacentTrackPreview(
                                                slotTrack = prevTrack,
                                                slotDelta = -1,
                                                swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                                pageWidthPxProvider = pageWidthPxProvider,
                                                coverSize = 108.dp,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        if (showNextInlinePreview && nextTrack != null) {
                                            MobileLyricsAdjacentTrackPreview(
                                                slotTrack = nextTrack,
                                                slotDelta = +1,
                                                swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                                pageWidthPxProvider = pageWidthPxProvider,
                                                coverSize = 108.dp,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }

                                else -> {
                                    val platformContext = LocalPlatformContext.current
                                    val coverDecodePx = (360f * density.density).roundToInt().coerceIn(200, 800)
                                    val currCoverUrl = resolveCoverUrl(track?.cover, 800)
                                    val prevCoverUrl = resolveCoverUrl(prevTrack?.cover, 800)
                                    val nextCoverUrl = resolveCoverUrl(nextTrack?.cover, 800)
                                    val currCoverRequest = remember(platformContext, currCoverUrl, coverDecodePx) {
                                        currCoverUrl?.let { targetUrl ->
                                            ImageRequest.Builder(platformContext)
                                                .data(targetUrl)
                                                .size(coverDecodePx, coverDecodePx)
                                                .precision(Precision.INEXACT)
                                                .build()
                                        }
                                    }
                                    val prevCoverRequest = remember(platformContext, prevCoverUrl, coverDecodePx) {
                                        prevCoverUrl?.let { targetUrl ->
                                            ImageRequest.Builder(platformContext)
                                                .data(targetUrl)
                                                .size(coverDecodePx, coverDecodePx)
                                                .precision(Precision.INEXACT)
                                                .build()
                                        }
                                    }
                                    val nextCoverRequest = remember(platformContext, nextCoverUrl, coverDecodePx) {
                                        nextCoverUrl?.let { targetUrl ->
                                            ImageRequest.Builder(platformContext)
                                                .data(targetUrl)
                                                .size(coverDecodePx, coverDecodePx)
                                                .precision(Precision.INEXACT)
                                                .build()
                                        }
                                    }
                                    LaunchedEffect(hasHeroBackdrop, player.fullscreenOpen, prevCoverRequest, nextCoverRequest, platformContext) {
                                        if (!hasHeroBackdrop && player.fullscreenOpen) {
                                            val imageLoader = SingletonImageLoader.get(platformContext)
                                            prevCoverRequest?.let { imageLoader.enqueue(it) }
                                            nextCoverRequest?.let { imageLoader.enqueue(it) }
                                        }
                                    }
                                    val showPrevSlot by remember(prevTrack?.id, track?.id) {
                                        derivedStateOf {
                                            prevTrack != null && coverSwipeController.effectiveOffsetX(track?.id) > 0.5f
                                        }
                                    }
                                    val showNextSlot by remember(nextTrack?.id, track?.id) {
                                        derivedStateOf {
                                            nextTrack != null && coverSwipeController.effectiveOffsetX(track?.id) < -0.5f
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = startInset + 20.dp, end = endInset + 20.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        @Composable
                                        fun FallbackCoverSlot(
                                            slotTrack: Track?,
                                            slotDelta: Int,
                                            applyBeatScale: Boolean,
                                            coverRequest: ImageRequest?,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .widthIn(max = 360.dp)
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f)
                                                    .graphicsLayer {
                                                        val slot = evaluateMobileCoverCarouselSlot(
                                                            slotDelta = slotDelta,
                                                            swipeOffsetPx = coverSwipeController.effectiveOffsetX(track?.id),
                                                            pageWidthPx = pageWidthPxProvider(),
                                                        )
                                                        val beatS = if (applyBeatScale) coverScaleProvider() else 1f
                                                        translationX = slot.translationXPx
                                                        scaleX = slot.scale * beatS
                                                        scaleY = slot.scale * beatS
                                                        rotationY = slot.rotationYDeg
                                                        cameraDistance = 12f * this.density
                                                        alpha = if (slot.visible) slot.alpha else 0f
                                                    }
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .background(Color.White.copy(alpha = 0.06f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (coverRequest != null) {
                                                    AsyncImage(
                                                        model = coverRequest,
                                                        contentDescription = slotTrack?.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else {
                                                    YaIcon(icon = YaIconId.Note, size = 64.dp, tint = Color.White.copy(alpha = 0.35f))
                                                }
                                            }
                                        }
                                        if (showPrevSlot) {
                                            FallbackCoverSlot(
                                                slotTrack = prevTrack,
                                                slotDelta = -1,
                                                applyBeatScale = false,
                                                coverRequest = prevCoverRequest,
                                            )
                                        }
                                        FallbackCoverSlot(
                                            slotTrack = track,
                                            slotDelta = 0,
                                            applyBeatScale = true,
                                            coverRequest = currCoverRequest,
                                        )
                                        if (showNextSlot) {
                                            FallbackCoverSlot(
                                                slotTrack = nextTrack,
                                                slotDelta = +1,
                                                applyBeatScale = false,
                                                coverRequest = nextCoverRequest,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = startInset + 20.dp, end = endInset + 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                        Spacer(Modifier.height(22.dp))

                        // 2. Overlapping artist avatars + Title/Artist (sliding) + Share + More (pinned)
                        val showPrevMetaSlot by remember(prevTrack?.id, track?.id) {
                            derivedStateOf {
                                prevTrack != null && coverSwipeController.effectiveOffsetX(track?.id) > 0.5f
                            }
                        }
                        val showNextMetaSlot by remember(nextTrack?.id, track?.id) {
                            derivedStateOf {
                                nextTrack != null && coverSwipeController.effectiveOffsetX(track?.id) < -0.5f
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clipToBounds(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val offset = coverSwipeController.effectiveOffsetX(track?.id)
                                            val w = pageWidthPxProvider().coerceAtLeast(1f)
                                            val p = (abs(offset) / w).coerceIn(0f, 1f)
                                            translationX = offset * 0.65f
                                            alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (trackArtists.isNotEmpty()) {
                                        OverlappingArtistAvatars(
                                            artists = trackArtists.take(2),
                                            artistCache = artistCache,
                                            onGetCachedArtistBrief = onGetCachedArtistBrief,
                                            onArtistClick = { artistId ->
                                                onClose()
                                                onArtistClick(artistId)
                                            },
                                        )
                                        Spacer(Modifier.width(12.dp))
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = track?.title ?: "",
                                                fontFamily = typo.headlineFontFamily,
                                                color = Color.White,
                                                fontSize = 19.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .weight(1f, fill = false)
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
                                            if (track?.explicit == true) {
                                                ExplicitMark(tint = Color.White.copy(alpha = 0.7f))
                                            }
                                            if (track != null && track.id in LocalSloplessAiTrackIds.current) {
                                                AiBadge()
                                            }
                                        }
                                        val artistAction = remember(track?.id, track?.artistList) { resolveTrackArtistClick(track) }
                                        var artistPickerOpen by remember(track?.id) { mutableStateOf(false) }
                                        Box {
                                            Text(
                                                text = track?.artists ?: "",
                                                color = Color.White.copy(alpha = 0.62f),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .then(if (artistAction != ArtistClickAction.None) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                                    .clickable(enabled = artistAction != ArtistClickAction.None) {
                                                        when (artistAction) {
                                                            is ArtistClickAction.OpenDirect -> {
                                                                onClose()
                                                                onArtistClick(artistAction.artistId)
                                                            }
                                                            is ArtistClickAction.ShowPicker -> artistPickerOpen = true
                                                            ArtistClickAction.None -> Unit
                                                        }
                                                    },
                                            )
                                            if (artistAction is ArtistClickAction.ShowPicker) {
                                                ArtistPickerMenu(
                                                    artists = artistAction.artists,
                                                    expanded = artistPickerOpen,
                                                    onDismiss = { artistPickerOpen = false },
                                                    onSelectArtist = { artistId ->
                                                        onClose()
                                                        onArtistClick(artistId)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }

                                if (showPrevMetaSlot && prevTrack != null) {
                                    AdjacentTrackMetadataRow(
                                        slotTrack = prevTrack,
                                        slotDelta = -1,
                                        swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                        pageWidthPxProvider = pageWidthPxProvider,
                                        artistCache = artistCache,
                                        onGetCachedArtistBrief = onGetCachedArtistBrief,
                                    )
                                }
                                if (showNextMetaSlot && nextTrack != null) {
                                    AdjacentTrackMetadataRow(
                                        slotTrack = nextTrack,
                                        slotDelta = +1,
                                        swipeOffsetPxProvider = { coverSwipeController.effectiveOffsetX(track?.id) },
                                        pageWidthPxProvider = pageWidthPxProvider,
                                        artistCache = artistCache,
                                        onGetCachedArtistBrief = onGetCachedArtistBrief,
                                    )
                                }
                            }

                            PosterRoundButton(
                                showBackground = false,
                                icon = YaIconId.Share,
                                size = 38.dp,
                                iconSize = 20.dp,
                                tint = Color.White.copy(alpha = 0.8f),
                                onClick = { track?.let(onShareTrack) },
                            )
                            Box {
                                PosterRoundButton(
                                    showBackground = false,
                                    icon = YaIconId.More,
                                    size = 38.dp,
                                    iconSize = 20.dp,
                                    tint = Color.White.copy(alpha = 0.8f),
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
                                        fullscreenPlayerSwitchLabel = if (onTryNewPlayer != null) strings.switchToNewFullscreenPlayer else null,
                                        onToggleFullscreenPlayerVersion = onTryNewPlayer,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // 3. Seek bar with timestamps
                        FullscreenSeekBar(
                            progressProvider = displayProgressProvider,
                            positionSecProvider = displayPositionSecProvider,
                            durationSec = player.durationSec,
                            accentColor = Color.White,
                            onDragProgress = onDragProgress,
                            onCommitSeek = onCommitSeek,
                            showTimesAlways = true,
                            transitionStartFraction = transitionStartFraction,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.height(14.dp))

                        // 4. Main transport row: Dislike | Prev | Play/Pause | Next | Like
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PosterRoundButton(
                                showBackground = false,
                                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                                size = 44.dp,
                                iconSize = 22.dp,
                                tint = if (isDisliked) Color.White else Color.White.copy(alpha = 0.72f),
                                onClick = { track?.let(onToggleDislike) },
                            )
                            PosterRoundButton(
                                showBackground = false,
                                icon = YaIconId.PrevSmall,
                                size = 46.dp,
                                iconSize = 24.dp,
                                tint = Color.White,
                                onClick = {
                                    if (coverSwipeController.isCommitting) {
                                        coverSwipeController.interruptCommit()
                                        coroutineScope.launch {
                                            if (!coverSwipeController.isCommitting && !coverSwipeController.isDragging) {
                                                coverSwipeController.offsetX.snapTo(0f)
                                            }
                                        }
                                        onPrev()
                                    } else if (
                                        !lightMode &&
                                        prevTrack != null &&
                                        prevTrack.id != track?.id &&
                                        displayPositionSecProvider() <= 3f
                                    ) {
                                        coroutineScope.launch {
                                            if (
                                                coverSwipeController.animateProgrammaticSwitch(
                                                    TrackSwipeDirection.Prev,
                                                    pageWidthPxProvider(),
                                                    currentTrackId = track?.id,
                                                )
                                            ) {
                                                onPrev()
                                            }
                                        }
                                    } else {
                                        onPrev()
                                    }
                                },
                            )
                            val mobilePlayInteraction = remember { MutableInteractionSource() }
                            val mobilePlayPressed by mobilePlayInteraction.collectIsPressedAsState()
                            val mobilePlayScale by animateFloatAsState(
                                targetValue = if (mobilePlayPressed) 0.92f else 1f,
                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                            )
                            Box(
                                modifier = Modifier
                                    .size(68.dp)
                                    .scale(mobilePlayScale)
                                    .clip(CircleShape)
                                    .background(colors.controlsColorPrimaryDefaultEnabled, CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(
                                        interactionSource = mobilePlayInteraction,
                                        indication = null,
                                        onClick = onTogglePlay,
                                    ),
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
                                showBackground = false,
                                icon = YaIconId.NextSmall,
                                size = 46.dp,
                                iconSize = 24.dp,
                                tint = Color.White,
                                onClick = {
                                    if (coverSwipeController.isCommitting) {
                                        coverSwipeController.interruptCommit()
                                        coroutineScope.launch {
                                            if (!coverSwipeController.isCommitting && !coverSwipeController.isDragging) {
                                                coverSwipeController.offsetX.snapTo(0f)
                                            }
                                        }
                                        onNext()
                                    } else if (
                                        !lightMode &&
                                        nextTrack != null &&
                                        nextTrack.id != track?.id
                                    ) {
                                        coroutineScope.launch {
                                            if (
                                                coverSwipeController.animateProgrammaticSwitch(
                                                    TrackSwipeDirection.Next,
                                                    pageWidthPxProvider(),
                                                    currentTrackId = track?.id,
                                                )
                                            ) {
                                                onNext()
                                            }
                                        }
                                    } else {
                                        onNext()
                                    }
                                },
                            )
                            PosterRoundButton(
                                showBackground = false,
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                size = 44.dp,
                                iconSize = 22.dp,
                                tint = if (isLiked) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f),
                                onClick = { track?.let(onToggleLike) },
                            )
                        }

                        Spacer(Modifier.height(22.dp))

                        // 5. Secondary pill buttons: Repeat | Lyrics | AI | Shuffle
                        val activePillTint = ensureReadableMobilePillActiveTint(colors.controlsColorPrimaryDefaultEnabled)
                        val showAiPill = isPlayerAiSupported()
                        val pillWidth = if (showAiPill) 68.dp else 76.dp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MobilePlayerPillButton(
                                active = player.repeatMode != RepeatMode.Off,
                                width = pillWidth,
                                onClick = onCycleRepeat,
                            ) {
                                YaIcon(
                                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
                                    size = 20.dp,
                                    tint = if (player.repeatMode != RepeatMode.Off) activePillTint else Color.White.copy(alpha = 0.75f),
                                )
                            }
                            val lyricsButtonEnabled = track != null &&
                                (hasAvailableLyricsContent(player.lyrics) || player.lyricsLoading)
                            MobilePlayerPillButton(
                                active = player.sidePanel == PlayerSidePanel.Lyrics && lyricsButtonEnabled,
                                enabled = lyricsButtonEnabled,
                                width = pillWidth,
                                onClick = { onSelectSidePanel(PlayerSidePanel.Lyrics) },
                            ) {
                                YaIcon(
                                    icon = YaIconId.Lyrics,
                                    size = 22.dp,
                                    tint = when {
                                        !lyricsButtonEnabled -> Color.White.copy(alpha = 0.30f)
                                        player.sidePanel == PlayerSidePanel.Lyrics -> activePillTint
                                        else -> Color.White.copy(alpha = 0.85f)
                                    },
                                )
                            }
                            if (showAiPill) {
                                val aiStatus = rememberPlayerAiStatus()
                                Box(
                                    modifier = Modifier
                                        .size(width = pillWidth, height = 42.dp)
                                        .clip(RoundedCornerShape(21.dp))
                                        .semantics { contentDescription = strings.playerAiMenuTitle }
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { aiSheetOpen = true },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    PlayerAiButtonGlyph(
                                        status = aiStatus,
                                        tint = Color.White.copy(alpha = 0.85f),
                                        accentColor = activePillTint,
                                        expanded = aiSheetOpen,
                                        iconSize = 20.dp,
                                        badgePadding = 6.dp,
                                    )
                                }
                            }
                            MobilePlayerPillButton(
                                active = player.shuffle && !player.isWaveQueue,
                                enabled = !player.isWaveQueue,
                                width = pillWidth,
                                onClick = onToggleShuffle,
                            ) {
                                YaIcon(
                                    icon = YaIconId.ShuffleSmall,
                                    size = 20.dp,
                                    tint = when {
                                        player.isWaveQueue -> Color.White.copy(alpha = 0.30f)
                                        player.shuffle -> activePillTint
                                        else -> Color.White.copy(alpha = 0.75f)
                                    },
                                )
                            }
                        }

                            // 6. "Моя волна по треку" Banner
                            if (track != null) {
                                Spacer(Modifier.height(26.dp))
                                TrackWaveBannerCard(
                                    trackTitle = track.title,
                                    accentColor = colors.controlsColorPrimaryDefaultEnabled,
                                    onClick = { onStartTrackWave(track) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            // 7. Artist Cards (full-width single card or full-width horizontal carousel)
                            if (trackArtists.isNotEmpty()) {
                                val filteredTrackArtists = rememberSloplessFilteredNamedArtists(trackArtists)
                                val displayTrackArtists = filteredTrackArtists.ifEmpty { trackArtists }
                                Spacer(Modifier.height(22.dp))
                                if (displayTrackArtists.size == 1) {
                                    val artist = displayTrackArtists.first()
                                    ObserveSloplessArtist(artist.id)
                                    val full = artistCache[artist.id] ?: onGetCachedArtistBrief(artist.id)
                                    MobilePlayerArtistCard(
                                        artist = artist,
                                        full = full,
                                        isLiked = artist.id in likedArtistIds,
                                        onToggleLike = { onToggleLikeArtist(artist.id, artist.name) },
                                        onOpenArtist = {
                                            onClose()
                                            onArtistClick(artist.id)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LazyRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        items(displayTrackArtists, key = { it.id }, contentType = { "artist_card" }) { artist ->
                                            ObserveSloplessArtist(artist.id)
                                            val full = artistCache[artist.id] ?: onGetCachedArtistBrief(artist.id)
                                            MobilePlayerArtistCard(
                                                artist = artist,
                                                full = full,
                                                isLiked = artist.id in likedArtistIds,
                                                onToggleLike = { onToggleLikeArtist(artist.id, artist.name) },
                                                onOpenArtist = {
                                                    onClose()
                                                    onArtistClick(artist.id)
                                                },
                                                modifier = Modifier.fillParentMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }

                            // 8. "Добавить в плейлист >" Section
                            if (track != null) {
                                Spacer(Modifier.height(26.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(onClick = onCreatePlaylist)
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = strings.addToPlaylist,
                                        fontFamily = typo.headlineFontFamily,
                                        color = Color.White,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    YaIcon(
                                        icon = YaIconId.ArrowRightSmall,
                                        size = 16.dp,
                                        tint = Color.White.copy(alpha = 0.75f),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                if (ownPlaylists.isEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(onClick = onCreatePlaylist)
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.White.copy(alpha = 0.10f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            YaIcon(icon = YaIconId.Add, size = 20.dp, tint = Color.White)
                                        }
                                        Text(
                                            text = strings.createPlaylist,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        ownPlaylists.take(5).forEach { playlist ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable { onAddToPlaylist(track, playlist) }
                                                    .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                CoverImage(
                                                    url = playlist.covers.firstOrNull(),
                                                    size = 48.dp,
                                                    cornerRadius = 10.dp,
                                                    requestPx = 150,
                                                )
                                                Spacer(Modifier.width(12.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = playlist.title,
                                                        color = Color.White,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (playlist.trackCount > 0L) {
                                                        Text(
                                                            text = Fmt.tracksWord(playlist.trackCount),
                                                            color = Color.White.copy(alpha = 0.55f),
                                                            fontSize = 13.sp,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .clip(CircleShape)
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { onAddToPlaylist(track, playlist) },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    YaIcon(
                                                        icon = YaIconId.Add,
                                                        size = 20.dp,
                                                        tint = Color.White.copy(alpha = 0.8f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 9. Bottom Utility Pills Row: Sleep Timer | Equalizer/Sound | Download
                            Spacer(Modifier.height(26.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val pillSleepRemSec = player.sleepTimerRemainingSec
                                    ?: if (player.sleepTimerEndOfTrack) trackRemainingSec else null
                                MobilePlayerPillButton(
                                    active = isSleepTimerActive,
                                    width = when {
                                        pillSleepRemSec != null && pillSleepRemSec >= 3600 -> 110.dp
                                        pillSleepRemSec != null -> 96.dp
                                        else -> 80.dp
                                    },
                                    height = 46.dp,
                                    onClick = { sleepTimerSheetOpen = true },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        StopwatchIcon(
                                            tint = if (isSleepTimerActive) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.8f),
                                            size = 20.dp,
                                        )
                                        if (pillSleepRemSec != null) {
                                            Text(
                                                text = if (player.sleepTimerEndOfTrack) {
                                                    formatSleepTimerEndOfTrack(pillSleepRemSec)
                                                } else {
                                                    formatSleepTimerCountdown(pillSleepRemSec)
                                                },
                                                color = colors.controlsColorPrimaryDefaultEnabled,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                                MobilePlayerPillButton(
                                    active = false,
                                    width = 80.dp,
                                    height = 46.dp,
                                    onClick = onOpenSoundSettings,
                                ) {
                                    EqualizerSlidersIcon(
                                        tint = Color.White.copy(alpha = 0.8f),
                                        size = 20.dp,
                                    )
                                }
                                MobilePlayerPillButton(
                                    active = isTrackDownloaded,
                                    width = 80.dp,
                                    height = 46.dp,
                                    onClick = {
                                        if (track != null) {
                                            when {
                                                isTrackDownloading -> Unit
                                                isTrackDownloaded -> trackMenuCallbacks?.onRemoveDownloadedTrack?.invoke(track)
                                                else -> trackMenuCallbacks?.onDownloadTrack?.invoke(track)
                                            }
                                        }
                                    },
                                ) {
                                    when {
                                        isTrackDownloading -> YaSpinner(
                                            size = 18.dp,
                                            strokeWidth = 2.dp,
                                            color = Color.White,
                                        )
                                        isTrackDownloaded -> YaIcon(
                                            icon = YaIconId.DownloadSmall,
                                            size = 20.dp,
                                            tint = colors.messageColorSuccessfulTextEnabled,
                                        )
                                        else -> YaIcon(
                                            icon = YaIconId.DownloadSmall,
                                            size = 20.dp,
                                            tint = Color.White.copy(alpha = 0.8f),
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }

        // Layer 2: Top & bottom atmospheric gradient veils + floating sticky Top Bar
        if (topScrollBlurFraction > 0.005f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(headerReservedHeight + 24.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to bgColor.copy(alpha = 0.62f * topScrollBlurFraction),
                            0.55f to bgColor.copy(alpha = 0.24f * topScrollBlurFraction),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )
        }

        val topBarBaseColor by animateColorAsState(
            targetValue = if (topBarDarkContent) Color(0xFF141414) else Color.White,
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            label = "mobileTopBarTint",
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(top = topInset, start = startInset, end = endInset),
        ) {
            // Sticky Top Bar: Chevron Down | Truly Centered Source Title | Devices + Queue (drag down to dismiss)
            CenteredHeaderBar(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dismissThresholdPx) {
                        val velocityTracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = { velocityTracker.resetTracking() },
                            onVerticalDrag = { change, dragAmount ->
                                val cur = dismissOffsetY.value
                                if (dragAmount > 0f || cur > 0f) {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                    val next = (cur + dragAmount).coerceAtLeast(0f)
                                    dismissSettled = false
                                    coroutineScope.launch { dismissOffsetY.snapTo(next) }
                                }
                            },
                            onDragEnd = { settleDismissDrag(velocityTracker.calculateVelocity().y) },
                            onDragCancel = { settleDismissDrag(0f) },
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                leading = {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                when {
                                    effectiveLyricsFullscreen -> onLyricsFullscreenChange(false)
                                    player.sidePanel == PlayerSidePanel.Queue -> onSelectSidePanel(PlayerSidePanel.Queue)
                                    else -> onClose()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(icon = YaIconId.ArrowDown, size = 22.dp, tint = topBarBaseColor.copy(alpha = 0.88f))
                    }
                },
                center = {
                    Text(
                        text = player.sourceTitle.ifBlank { player.sourceHeader.ifBlank { strings.nowPlaying } },
                        color = topBarBaseColor.copy(alpha = 0.92f),
                        fontSize = typo.fontSizeLabelM,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                },
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val devicesAccent = cloudSync.isRemoteControlling ||
                            cloudSync.v1IncompatibleActiveDevice ||
                            cloudSync.simultaneousPlaybackEnabled ||
                            cloudSync.connectionState == CloudSyncConnectionState.ProtocolV1Incompatible
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { showDevicesSheet = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = YnisonIcons.Devices,
                                contentDescription = strings.ynisonDevicesButtonDesc,
                                tint = if (devicesAccent) {
                                    colors.controlsColorPrimaryDefaultEnabled
                                } else {
                                    topBarBaseColor.copy(alpha = 0.88f)
                                },
                                modifier = Modifier.size(21.dp),
                            )
                            if (devicesAccent) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 7.dp, end = 7.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(colors.controlsColorPrimaryDefaultEnabled),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (player.sidePanel == PlayerSidePanel.Queue) {
                                        topBarBaseColor.copy(alpha = if (topBarDarkContent) 0.14f else 0.22f)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onSelectSidePanel(PlayerSidePanel.Queue) },
                            contentAlignment = Alignment.Center,
                        ) {
                            YaIcon(icon = YaIconId.Queue, size = 21.dp, tint = topBarBaseColor.copy(alpha = 0.88f))
                        }
                    }
                },
            )
            if (showNewPlayerPromo && onTryNewPlayer != null && !effectiveLyricsFullscreen && player.sidePanel != PlayerSidePanel.Queue) {
                val pillShape = RoundedCornerShape(999.dp)
                val promoBg = if (topBarDarkContent) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.16f)
                val promoBorder = topBarBaseColor.copy(alpha = 0.22f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(pillShape)
                            .background(promoBg, pillShape)
                            .border(1.dp, promoBorder, pillShape)
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(pillShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onTryNewPlayer)
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            YaIcon(
                                icon = YaIconId.Settings,
                                size = 14.dp,
                                tint = topBarBaseColor.copy(alpha = 0.94f),
                            )
                            Text(
                                text = strings.tryNewFullscreenPlayer,
                                color = topBarBaseColor.copy(alpha = 0.94f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(topBarBaseColor.copy(alpha = 0.12f))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onDismissNewPlayerPromo),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaIcon(
                                icon = YaIconId.CloseSmall,
                                size = 11.dp,
                                tint = topBarBaseColor.copy(alpha = 0.78f),
                                contentDescription = strings.close,
                            )
                        }
                    }
                }
            }
            if (cloudSync.isRemoteControlling && remoteActiveDevice != null) {
                RemoteDeviceBannerStrip(
                    activeDevice = remoteActiveDevice,
                    onOpenDevices = { showDevicesSheet = true },
                    onSwitchHere = onTakeOverHere,
                    onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        if (bottomScrollBlurFraction > 0.005f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(bottomInset + 14.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                bgColor.copy(alpha = 0.45f * bottomScrollBlurFraction),
                            ),
                        ),
                    ),
            )
        }

        // Sticky Bottom Mini-Player when scrolled down
        AnimatedVisibility(
            visible = showStickyMiniPlayer && track != null,
            enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = startInset + 12.dp,
                    end = endInset + 12.dp,
                    top = 10.dp,
                    bottom = bottomInset + 10.dp,
                ),
        ) {
            if (track != null) {
                val stickySwipeController = rememberTrackSwipeController()
                val stickyShape = RoundedCornerShape(16.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .clip(stickyShape)
                        .background(bgColor.copy(alpha = 0.88f), stickyShape)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), stickyShape)
                        .horizontalTrackSwipe(
                            enabled = true,
                            controller = stickySwipeController,
                            onPrev = onPrev,
                            onNext = onNext,
                            maxVisualOffsetDp = 52f,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            coroutineScope.launch { scrollState.animateScrollTo(0) }
                        },
                ) {
                MixTransitionOverlay(
                    activeMix = activeMixVisual,
                    enabled = mixTransitionAnimation,
                    isPlaying = player.isPlaying,
                    surface = MixVisualSurface.MiniBar,
                    modifier = Modifier.fillMaxSize(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer { translationX = stickySwipeController.offsetX.value },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CoverImage(
                            url = track.cover,
                            size = 42.dp,
                            cornerRadius = 8.dp,
                            requestPx = 120,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = track.title,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (track.explicit) {
                                    ExplicitMark(tint = Color.White.copy(alpha = 0.6f))
                                }
                                if (track.id in LocalSloplessAiTrackIds.current) {
                                    AiBadge()
                                }
                            }
                            Text(
                                text = track.artists,
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    PosterRoundButton(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = 36.dp,
                        iconSize = 19.dp,
                        tint = if (isLiked) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f),
                        onClick = { onToggleLike(track) },
                    )
                    PosterRoundButton(
                        icon = if (player.isPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                        size = 36.dp,
                        iconSize = 20.dp,
                        tint = Color.White,
                        onClick = onTogglePlay,
                    )
                }
                }
            }
        }

        YnisonDevicesBottomSheet(
            expanded = showDevicesSheet,
            cloudSync = cloudSync,
            onDismissRequest = { showDevicesSheet = false },
            onTakeOverHere = onTakeOverHere,
            onTransferTo = onTransferTo,
            onDeviceVolumeChange = onDeviceVolumeChange,
            onTogglePrivateGroup = onTogglePrivateGroup,
            onReconnect = onReconnectSync,
            onOpenSettings = onOpenSyncSettings,
            onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
        )

        // Sleep Timer Bottom Sheet Overlay
        YaMobileBottomSheetOverlay(
            expanded = sleepTimerSheetOpen,
            onDismissRequest = { sleepTimerSheetOpen = false },
            backgroundColor = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover,
        ) {
            SleepTimerBottomSheet(
                endOfTrackActive = player.sleepTimerEndOfTrack,
                remainingSec = player.sleepTimerRemainingSec,
                trackRemainingSec = trackRemainingSec,
                onStart = { minutes, endOfTrack ->
                    onStartSleepTimer(minutes, endOfTrack)
                    sleepTimerSheetOpen = false
                },
                onCancel = {
                    onCancelSleepTimer()
                    sleepTimerSheetOpen = false
                },
                onDismiss = { sleepTimerSheetOpen = false },
            )
        }

        // AI Features Bottom Sheet Overlay
        PlayerAiMobileSheet(
            visible = aiSheetOpen,
            onDismiss = { aiSheetOpen = false },
            isDarkSurface = true,
            accentColor = colors.controlsColorPrimaryDefaultEnabled,
        )
    }
}

@Composable
private fun OverlappingArtistAvatars(
    artists: List<Named>,
    artistCache: Map<String, ArtistFull>,
    onGetCachedArtistBrief: (String) -> ArtistFull? = { null },
    onArtistClick: (String) -> Unit,
) {
    val avatarSize = 42.dp
    val overlap = 12.dp
    val totalWidth = avatarSize + (avatarSize - overlap) * (artists.size - 1).coerceAtLeast(0)
    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(avatarSize),
    ) {
        artists.forEachIndexed { idx, artist ->
            val coverUrl = artist.cover?.takeIf { it.isNotBlank() }
                ?: artistCache[artist.id]?.cover
                ?: onGetCachedArtistBrief(artist.id)?.cover
            Box(
                modifier = Modifier
                    .offset(x = (avatarSize - overlap) * idx)
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(if (YaWaveTheme.isNewYearTheme) Color(0xFF162C44) else Color(0xFF2C2C2E))
                    .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onArtistClick(artist.id) },
                contentAlignment = Alignment.Center,
            ) {
                val resolved = resolveCoverUrl(coverUrl, 120)
                val platformContext = LocalPlatformContext.current
                val avatarDecodePx = (40f * LocalDensity.current.density).roundToInt().coerceIn(48, 200)
                val avatarRequest = remember(platformContext, resolved, avatarDecodePx) {
                    resolved?.let { targetUrl ->
                        ImageRequest.Builder(platformContext)
                            .data(targetUrl)
                            .size(avatarDecodePx, avatarDecodePx)
                            .precision(Precision.INEXACT)
                            .build()
                    }
                }
                Text(
                    text = artist.name.take(1).uppercase(),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (avatarRequest != null) {
                    AsyncImage(
                        model = avatarRequest,
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

internal fun ensureReadableMobilePillActiveTint(
    accentColor: Color,
    minLuminance: Float = 0.42f,
): Color {
    val lum = accentColor.luminance()
    if (lum >= minLuminance) return accentColor
    val deficit = ((minLuminance - lum) / minLuminance.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
    val liftFraction = (0.35f + 0.50f * deficit).coerceIn(0f, 0.85f)
    return lerp(accentColor, Color.White, liftFraction)
}

@Composable
private fun AdjacentTrackMetadataRow(
    slotTrack: Track,
    slotDelta: Int,
    swipeOffsetPxProvider: () -> Float,
    pageWidthPxProvider: () -> Float,
    artistCache: Map<String, ArtistFull>,
    onGetCachedArtistBrief: (String) -> ArtistFull?,
) {
    val typo = YaWaveTheme.typography
    val slotArtists = remember(slotTrack.id) {
        slotTrack.allArtists().filter { it.id.isNotBlank() }.take(2)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val offset = swipeOffsetPxProvider()
                val w = pageWidthPxProvider().coerceAtLeast(1f)
                val p = (abs(offset) / w).coerceIn(0f, 1f)
                translationX = if (slotDelta > 0) (w + offset) * 0.65f else (-w + offset) * 0.65f
                alpha = ((p - 0.15f) / 0.85f).coerceIn(0f, 1f)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (slotArtists.isNotEmpty()) {
            OverlappingArtistAvatars(
                artists = slotArtists,
                artistCache = artistCache,
                onGetCachedArtistBrief = onGetCachedArtistBrief,
                onArtistClick = {},
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = slotTrack.title,
                    fontFamily = typo.headlineFontFamily,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (slotTrack.explicit) {
                    ExplicitMark(tint = Color.White.copy(alpha = 0.7f))
                }
                if (slotTrack.id in LocalSloplessAiTrackIds.current) {
                    AiBadge()
                }
            }
            Text(
                text = slotTrack.artists,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MobileLyricsAdjacentTrackPreview(
    slotTrack: Track,
    slotDelta: Int,
    swipeOffsetPxProvider: () -> Float,
    pageWidthPxProvider: () -> Float,
    coverSize: Dp,
    modifier: Modifier = Modifier,
) {
    val typo = YaWaveTheme.typography
    Box(
        modifier = modifier
            .graphicsLayer {
                val slot = evaluateMobileCoverCarouselSlot(
                    slotDelta = slotDelta,
                    swipeOffsetPx = swipeOffsetPxProvider(),
                    pageWidthPx = pageWidthPxProvider(),
                )
                translationX = slot.translationXPx
                scaleX = slot.scale
                scaleY = slot.scale
                rotationY = slot.rotationYDeg
                cameraDistance = 12f * this.density
                alpha = if (slot.visible) slot.alpha else 0f
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CoverImage(
                url = slotTrack.cover,
                contentDescription = slotTrack.title,
                size = coverSize,
                cornerRadius = 18.dp,
                requestPx = 400,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = slotTrack.title,
                fontFamily = typo.headlineFontFamily,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (slotTrack.artists.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = slotTrack.artists,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MobilePlayerPillButton(
    active: Boolean,
    enabled: Boolean = true,
    width: Dp = 76.dp,
    height: Dp = 42.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(Color.White.copy(alpha = if (active) 0.18f else 0.08f), shape)
            .then(
                if (enabled) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun TrackWaveBannerCard(
    trackTitle: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val isWinter = YaWaveTheme.isNewYearTheme
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .height(72.dp)
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        if (isWinter) Color(0xFF122D48) else Color(0xFF232328),
                        accentColor.copy(alpha = 0.24f),
                        if (isWinter) Color(0xFF1E4F7A) else Color(0xFF28282E),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = strings.myWaveByTrack,
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                YaIcon(icon = YaIconId.PlaySmall, size = 14.dp, tint = Color.White)
                Text(
                    text = trackTitle,
                    fontFamily = typo.headlineFontFamily,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MobilePlayerArtistCard(
    artist: Named,
    full: ArtistFull?,
    isLiked: Boolean,
    onToggleLike: () -> Unit,
    onOpenArtist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(22.dp)
    val coverUrl = resolveCoverUrl(full?.cover ?: artist.cover, 600)
    val platformContext = LocalPlatformContext.current
    val cardDecodePx = (330f * LocalDensity.current.density).roundToInt().coerceIn(200, 600)
    val cardRequest = remember(platformContext, coverUrl, cardDecodePx) {
        coverUrl?.let { targetUrl ->
            ImageRequest.Builder(platformContext)
                .data(targetUrl)
                .size(cardDecodePx, cardDecodePx)
                .precision(Precision.INEXACT)
                .build()
        }
    }

    Box(
        modifier = modifier
            .height(330.dp)
            .clip(shape)
            .background(if (YaWaveTheme.isNewYearTheme) Color(0xFF0F2034) else Color(0xFF242428))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onOpenArtist),
    ) {
        if (cardRequest != null) {
            AsyncImage(
                model = cardRequest,
                contentDescription = artist.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.45f to Color.Black.copy(alpha = 0.18f),
                        1.0f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = full?.name?.ifBlank { artist.name } ?: artist.name,
                        fontFamily = typo.headlineFontFamily,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val listeners = full?.listeners
                    if (listeners != null && listeners > 0L) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = strings.monthlyListeners(formatSpacedNumber(listeners)),
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f), CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onToggleLike),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = 20.dp,
                        tint = if (isLiked) Color(0xFFFF3B30) else Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun SleepTimerBottomSheet(
    endOfTrackActive: Boolean,
    remainingSec: Int?,
    trackRemainingSec: Int,
    onStart: (minutes: Int, endOfTrack: Boolean) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isActive = endOfTrackActive || remainingSec != null
    var endOfTrack by remember { mutableStateOf(endOfTrackActive) }
    var selectedMinutes by remember {
        mutableIntStateOf(
            if (remainingSec != null) ((remainingSec + 59) / 60).coerceIn(1, SLEEP_TIMER_MAX_MINUTES) else 30,
        )
    }
    var edited by remember { mutableStateOf(false) }
    val buttonAction = resolveSleepTimerButtonAction(isActive = isActive, edited = edited)

    val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .padding(bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Close X row
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorSecondaryDefaultEnabled, CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(icon = YaIconId.CloseSmall, size = 16.dp, tint = primaryInk)
            }
        }

            Text(
                text = strings.sleepTimer,
                fontFamily = typo.headlineFontFamily,
                color = primaryInk,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )

            Spacer(Modifier.height(22.dp))

            // End of track toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        endOfTrack = !endOfTrack
                        edited = true
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = strings.sleepTimerEndOfTrack,
                    color = primaryInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                YaSwitch(
                    checked = endOfTrack,
                    onCheckedChange = {
                        endOfTrack = it
                        edited = true
                    },
                )
            }

            Spacer(Modifier.height(28.dp))

            // Circular Dial (up to 3 revolutions: 00..2:59:59, or live end-of-track countdown)
            SleepTimerDial(
                minutes = selectedMinutes,
                remainingSec = if (edited) null else remainingSec,
                endOfTrack = endOfTrack,
                trackRemainingSec = trackRemainingSec,
                onMinutesChange = {
                    selectedMinutes = it
                    edited = true
                },
                modifier = Modifier.size(276.dp),
            )

            Spacer(Modifier.height(28.dp))

            // Start / Stop button
            val buttonBg = colors.controlsColorPrimaryDefaultEnabled
            val buttonTextColor = colors.controlsColorPrimaryOnDefaultEnabled
            Box(
                modifier = Modifier
                    .widthIn(min = 200.dp, max = 260.dp)
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(buttonBg, CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        when (buttonAction) {
                            SleepTimerSheetAction.Stop -> onCancel()
                            SleepTimerSheetAction.Start -> onStart(selectedMinutes, endOfTrack)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (buttonAction == SleepTimerSheetAction.Stop) strings.sleepTimerStop else strings.sleepTimerStart,
                    color = buttonTextColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
    }
}

@Composable
private fun SleepTimerDial(
    minutes: Int,
    remainingSec: Int?,
    endOfTrack: Boolean,
    trackRemainingSec: Int,
    onMinutesChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val colors = YaWaveTheme.colors
    val dialInk = colors.controlsColorPrimaryTextEnabledVariant
    val dialTickInk = colors.controlsColorPrimaryTextEnabled
    val enabled = !endOfTrack
    val currentMinutes by rememberUpdatedState(minutes)
    val currentOnMinutesChange by rememberUpdatedState(onMinutesChange)

    val displayTotalSec = when {
        endOfTrack -> trackRemainingSec.coerceAtLeast(0)
        remainingSec != null -> remainingSec.coerceAtLeast(0)
        else -> minutes.coerceIn(1, SLEEP_TIMER_MAX_MINUTES) * 60
    }
    val geometry = computeSleepTimerDialGeometry(displayTotalSec)

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // Tick labels 00, 5, 10 .. 55 around the circle
        val labelRadiusPx = with(density) { 124.dp.toPx() }
        for (i in 0 until 12) {
            val labelMinutes = i * 5
            val angleRad = (i * 30.0 - 90.0) * PI / 180.0
            val xOff = (cos(angleRad) * labelRadiusPx).roundToInt()
            val yOff = (sin(angleRad) * labelRadiusPx).roundToInt()
            Text(
                text = if (labelMinutes == 0) "00" else labelMinutes.toString(),
                color = dialTickInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.offset { IntOffset(xOff, yOff) },
            )
        }

        // Interactive multi-turn circular track (up to 3 concentric rings) + arc + thumb
        Canvas(
            modifier = Modifier
                .size(214.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val rad = atan2((offset.y - cy).toDouble(), (offset.x - cx).toDouble())
                        val degFromTop = ((rad * 180.0 / PI) + 90.0).toFloat()
                        val turnBase = ((currentMinutes - 1) / 60).coerceIn(0, 2) * 60
                        val tappedInTurn = sleepTimerMinutesFromAngle(degFromTop)
                        currentOnMinutesChange((turnBase + tappedInTurn).coerceIn(1, SLEEP_TIMER_MAX_MINUTES))
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    var prevAngleDeg = 0f
                    var rawMinutesFloat = currentMinutes.toFloat()
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val rad = atan2((startOffset.y - cy).toDouble(), (startOffset.x - cx).toDouble())
                            prevAngleDeg = ((rad * 180.0 / PI) + 90.0).toFloat()
                            rawMinutesFloat = sleepTimerDragStartMinutes(
                                currentMinutes = currentMinutes,
                                startAngleDeg = prevAngleDeg,
                                maxMinutes = SLEEP_TIMER_MAX_MINUTES,
                            )
                            val snappedStart = rawMinutesFloat.roundToInt().coerceIn(1, SLEEP_TIMER_MAX_MINUTES)
                            if (snappedStart != currentMinutes) {
                                currentOnMinutesChange(snappedStart)
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val pos = change.position
                            val rad = atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble())
                            val newAngleDeg = ((rad * 180.0 / PI) + 90.0).toFloat()
                            val nextMinutes = sleepTimerAdvanceMinutes(
                                currentMinutesFloat = rawMinutesFloat,
                                prevAngleDeg = prevAngleDeg,
                                newAngleDeg = newAngleDeg,
                                maxMinutes = SLEEP_TIMER_MAX_MINUTES,
                            )
                            val hitClamp = (nextMinutes >= SLEEP_TIMER_MAX_MINUTES.toFloat() && rawMinutesFloat >= SLEEP_TIMER_MAX_MINUTES.toFloat()) ||
                                (nextMinutes <= 1f && rawMinutesFloat <= 1f)
                            rawMinutesFloat = nextMinutes
                            if (!hitClamp) {
                                prevAngleDeg = newAngleDeg
                            }
                            currentOnMinutesChange(rawMinutesFloat.roundToInt().coerceIn(1, SLEEP_TIMER_MAX_MINUTES))
                        },
                    )
                },
        ) {
            val strokePx = 4.dp.toPx()
            val radius = (size.minDimension - 22.dp.toPx()) / 2f
            val ringGapPx = 11.dp.toPx()
            val topLeft = Offset((size.width - radius * 2f) / 2f, (size.height - radius * 2f) / 2f)
            val arcSize = Size(radius * 2f, radius * 2f)

            // Inner concentric rings for completed full hours (up to 2 inner rings for 3 total revolutions)
            if (geometry.completedInnerRings >= 2) {
                drawCircle(
                    color = dialInk.copy(alpha = 0.22f),
                    radius = (radius - ringGapPx * 2f).coerceAtLeast(12f),
                    center = center,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            if (geometry.completedInnerRings >= 1) {
                drawCircle(
                    color = dialInk.copy(alpha = 0.40f),
                    radius = (radius - ringGapPx).coerceAtLeast(16f),
                    center = center,
                    style = Stroke(width = 2.5.dp.toPx()),
                )
            }

            // Outer track ring
            drawCircle(
                color = dialInk.copy(alpha = 0.16f),
                radius = radius,
                center = center,
                style = Stroke(width = strokePx),
            )
            // Active sweep arc
            if (geometry.activeSweepDeg > 0f) {
                drawArc(
                    color = dialInk,
                    startAngle = -90f,
                    sweepAngle = geometry.activeSweepDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
            val thumbAngleRad = ((geometry.activeSweepDeg - 90f) * PI / 180.0)
            val thumbCenter = Offset(
                x = center.x + (cos(thumbAngleRad) * radius).toFloat(),
                y = center.y + (sin(thumbAngleRad) * radius).toFloat(),
            )
            drawCircle(
                color = dialInk,
                radius = 9.dp.toPx(),
                center = thumbCenter,
            )
        }

        // Center big time text
        val centerText = formatSleepTimerDialText(
            minutes = minutes,
            remainingSec = remainingSec,
            endOfTrack = endOfTrack,
            trackRemainingSec = trackRemainingSec,
        )
        Text(
            text = centerText,
            fontFamily = YaWaveTheme.typography.headlineFontFamily,
            color = dialInk,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun StopwatchIcon(
    tint: Color,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = (w * 0.09f).coerceAtLeast(1.5f), cap = StrokeCap.Round)
        val cx = w * 0.5f
        val cy = h * 0.56f
        val r = w * 0.34f
        drawCircle(color = tint, radius = r, center = Offset(cx, cy), style = stroke)
        // Top button
        drawLine(tint, Offset(cx - w * 0.14f, h * 0.14f), Offset(cx + w * 0.14f, h * 0.14f), stroke.width, StrokeCap.Round)
        drawLine(tint, Offset(cx, h * 0.14f), Offset(cx, cy - r), stroke.width, StrokeCap.Round)
        // Hand
        drawLine(tint, Offset(cx, cy), Offset(cx + r * 0.45f, cy - r * 0.35f), stroke.width, StrokeCap.Round)
    }
}

@Composable
private fun EqualizerSlidersIcon(
    tint: Color,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.09f).coerceAtLeast(1.5f)
        val r = w * 0.12f
        val y1 = h * 0.30f
        val y2 = h * 0.70f
        // Top track + knob
        drawLine(tint, Offset(w * 0.14f, y1), Offset(w * 0.86f, y1), sw, StrokeCap.Round)
        drawCircle(Color(0xFF1A1A1C), r, Offset(w * 0.64f, y1))
        drawCircle(tint, r, Offset(w * 0.64f, y1), style = Stroke(sw))
        // Bottom track + knob
        drawLine(tint, Offset(w * 0.14f, y2), Offset(w * 0.86f, y2), sw, StrokeCap.Round)
        drawCircle(Color(0xFF1A1A1C), r, Offset(w * 0.36f, y2))
        drawCircle(tint, r, Offset(w * 0.36f, y2), style = Stroke(sw))
    }
}

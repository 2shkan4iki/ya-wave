package com.yawave.app.ui.shell.v2

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.TrackMenuCallbacks
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YnisonIcons
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.AnimatedCoverStage
import com.yawave.app.ui.shell.AutoAnimatedTrackText
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.InteractiveTrackSwipeController
import com.yawave.app.ui.shell.MiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.MultiTrackCoverFlowStage
import com.yawave.app.ui.shell.PlayerAiButtonGlyph
import com.yawave.app.ui.shell.PlayerAiMobileSheet
import com.yawave.app.ui.shell.RemoteDeviceBannerStrip
import com.yawave.app.ui.shell.TrackSwipeDirection
import com.yawave.app.ui.shell.YnisonDevicesPopup
import com.yawave.app.ui.shell.coverTransitionAutoAnimationSpec
import com.yawave.app.ui.shell.formatSleepTimerCountdown
import com.yawave.app.ui.shell.formatSleepTimerEndOfTrack
import com.yawave.app.ui.shell.hasAvailableLyricsContent
import com.yawave.app.ui.shell.interactiveCoverSpin
import com.yawave.app.ui.shell.interactiveTrackSwipe
import com.yawave.app.ui.shell.isPlayerAiSupported
import com.yawave.app.ui.shell.rememberInteractiveCoverSpinController
import com.yawave.app.ui.shell.rememberMixSyncedTransitionProgress
import com.yawave.app.ui.shell.rememberPlayerAiStatus
import com.yawave.app.ui.shell.resolveMiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.shouldDismissFullscreenPlayerDrag
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
internal fun FullscreenV2MobileView(
    player: PlayerUiState,
    settings: FullscreenV2Settings,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    beatPulseEnabled: Boolean = true,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    beatLevelProvider: () -> Float,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    likedArtistIds: Set<String>,
    ownPlaylists: List<Playlist>,
    prevTrack: Track?,
    nextTrack: Track?,
    coverSwipeController: InteractiveTrackSwipeController,
    dismissOffsetY: Animatable<Float, *> = remember { Animatable(0f) },
    onSwipeCommitCoverUrl: (String?) -> Unit,
    transitionStartFraction: Float?,
    positionSecFlow: StateFlow<Float>,
    cloudSync: CloudSyncUiState,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onPrevForce: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onToggleLikeArtist: (String) -> Unit,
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
    onOpenTrackAbout: (Track) -> Unit,
    onShareTrack: (Track) -> Unit,
    onStartSleepTimer: (Int, Boolean) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onGetCachedArtistBrief: (String) -> ArtistFull?,
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
    onTakeOverHere: () -> Unit,
    onTransferTo: (String) -> Unit,
    onDeviceVolumeChange: (String, Float) -> Unit,
    onTogglePrivateGroup: (Boolean) -> Unit,
    onReconnectSync: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onToggleSimultaneousPlayback: (Boolean) -> Unit,
    onSwitchToClassicPlayer: (() -> Unit)? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val lightMode = LocalLightMode.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    val track = player.currentTrack
    val mixSyncProgressState = rememberMixSyncedTransitionProgress(
        activeMix = activeMixVisual,
        currentTrackId = track?.id,
        isPlaying = player.isPlaying,
        enabled = mixTransitionAnimation && !lightMode,
    )
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    val isDarkStage = artworkState.isDarkBackdrop || settings.stageStyle == FullscreenV2StageStyle.Cinematic
    val uiScale = (settings.playerScalePercent / 100f).coerceIn(0.75f, 1.30f)
    val accentColor = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val inkMuted = if (isDarkStage) Color.White.copy(alpha = 0.68f) else YaWaveTheme.colors.controlsColorPrimaryTextEnabled
    val effectiveBeatLevelProvider: () -> Float = {
        if (beatPulseEnabled && !lightMode) beatLevelProvider() else 0f
    }
    val onSeekSec: (Float) -> Unit = { targetSec ->
        if (player.durationSec > 0f) {
            onSeek(v2SecondsToSeekFraction(targetSec, player.durationSec))
        }
    }

    // Overlay & sheet states
    var showDevicesPopup by remember { mutableStateOf(false) }
    var showTrackMenu by remember(track?.id) { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showAiSheet by remember { mutableStateOf(false) }
    var showGlassSheet by remember { mutableStateOf(false) }
    var activeSheetTab by remember { mutableStateOf(FullscreenV2SheetTab.Queue) }
    var coverFlowPreviewTrack by remember(track?.id, coverTransitionStyle) { mutableStateOf<Track?>(null) }

    val sheetAvailableTabs = remember {
        listOf(FullscreenV2SheetTab.Queue, FullscreenV2SheetTab.Info)
    }

    // Sync external sidePanel state with V2 sheet & lyrics overlay
    LaunchedEffect(player.sidePanel) {
        if (player.sidePanel == PlayerSidePanel.Queue) {
            activeSheetTab = FullscreenV2SheetTab.Queue
            showGlassSheet = true
        }
    }

    var lyricsWasVisible by remember { mutableStateOf(false) }
    val hasLyrics = hasAvailableLyricsContent(player.lyrics)
    val lyricsOverlayActive = resolveV2LyricsVisible(
        sidePanel = player.sidePanel,
        hasLyrics = hasLyrics,
        lyricsLoading = player.lyricsLoading,
        wasPreviouslyVisible = lyricsWasVisible,
    )
    SideEffect {
        lyricsWasVisible = lyricsOverlayActive
    }
    val lyricsButtonEnabled = track != null && (hasLyrics || (player.lyricsLoading && lyricsOverlayActive))

    fun selectSidePanelIdempotent(target: PlayerSidePanel) {
        if (player.sidePanel != target) {
            onSelectSidePanel(target)
        }
    }

    val openSheetOnTab: (FullscreenV2SheetTab) -> Unit = { tab ->
        showDevicesPopup = false
        showSleepTimerSheet = false
        activeSheetTab = if (tab in sheetAvailableTabs) tab else sheetAvailableTabs.first()
        showGlassSheet = true
    }

    val closeGlassSheet: () -> Unit = {
        showGlassSheet = false
        if (player.sidePanel == PlayerSidePanel.Queue) {
            selectSidePanelIdempotent(PlayerSidePanel.None)
        }
    }

    val toggleLyrics: () -> Unit = {
        showGlassSheet = false
        if (lyricsOverlayActive) {
            selectSidePanelIdempotent(PlayerSidePanel.None)
        } else if (lyricsButtonEnabled) {
            selectSidePanelIdempotent(PlayerSidePanel.Lyrics)
        }
    }

    // Reset horizontal swipe cleanly if lyrics/sheet mode toggles mid-gesture
    LaunchedEffect(lyricsOverlayActive, showGlassSheet) {
        if (coverSwipeController.isDragging || coverSwipeController.isCommitting) {
            coverSwipeController.resetImmediate()
            coverSwipeController.offsetX.snapTo(0f)
        }
    }

    // Cover URLs for seamless 0-frame swipe handoff
    val prevCoverUrl = remember(prevTrack?.cover) { resolveCoverUrl(prevTrack?.cover, 1000) }
    val nextCoverUrl = remember(nextTrack?.cover) { resolveCoverUrl(nextTrack?.cover, 1000) }

    LaunchedEffect(
        coverSwipeController.isCommitting,
        coverSwipeController.pendingDirection,
        prevCoverUrl,
        nextCoverUrl,
    ) {
        if (coverSwipeController.isCommitting) {
            when (coverSwipeController.pendingDirection) {
                TrackSwipeDirection.Next -> onSwipeCommitCoverUrl(nextCoverUrl)
                TrackSwipeDirection.Prev -> onSwipeCommitCoverUrl(prevCoverUrl)
                TrackSwipeDirection.None -> Unit
            }
        }
    }

    // Stage width measurement for 1:1 swipe carousel
    var stageWidthPx by remember { mutableFloatStateOf(0f) }

    // Programmatic cover transition direction hint for FluidGlass V2 stage
    var pendingMobileTransitionDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
    LaunchedEffect(pendingMobileTransitionDir) {
        if (pendingMobileTransitionDir != null) {
            delay(1200L)
            pendingMobileTransitionDir = null
        }
    }

    val hasAnyModalOpen = showGlassSheet || showDevicesPopup || showSleepTimerSheet || showTrackMenu
    val sharedInteractiveSwipeModifier = Modifier.interactiveTrackSwipe(
        enabled = !hasAnyModalOpen && track != null,
        controller = coverSwipeController,
        pageWidthPxProvider = { stageWidthPx },
        canPrev = prevTrack != null,
        canNext = nextTrack != null,
        onPrev = {
            pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Right
            onSwipeCommitCoverUrl(prevCoverUrl)
            onPrevForce()
        },
        onNext = {
            pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Left
            onSwipeCommitCoverUrl(nextCoverUrl)
            onNext()
        },
    )

    // Programmatic Prev / Next with rapid-tap safety & cover commit handoff
    val handleProgrammaticPrev: () -> Unit = {
        val canSwitchToPrevTrack = prevTrack != null &&
            prevTrack.id != track?.id &&
            positionSecFlow.value <= 3f
        if (settings.stageStyle == FullscreenV2StageStyle.FluidGlass && !lyricsOverlayActive) {
            if (canSwitchToPrevTrack) {
                pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Right
            }
            onPrev()
        } else {
            if (coverSwipeController.isCommitting) {
                coverSwipeController.interruptCommit()
                coroutineScope.launch {
                    if (!coverSwipeController.isCommitting && !coverSwipeController.isDragging) {
                        coverSwipeController.offsetX.snapTo(0f)
                    }
                }
                if (canSwitchToPrevTrack) {
                    onSwipeCommitCoverUrl(prevCoverUrl)
                } else {
                    onSwipeCommitCoverUrl(null)
                }
                onPrev()
            } else if (!lightMode && canSwitchToPrevTrack && stageWidthPx > 1f) {
                coroutineScope.launch {
                    onSwipeCommitCoverUrl(prevCoverUrl)
                    val committed = coverSwipeController.animateProgrammaticSwitch(
                        direction = TrackSwipeDirection.Prev,
                        pageWidthPx = stageWidthPx,
                        currentTrackId = track?.id,
                    )
                    if (committed) {
                        onPrev()
                    } else if (!coverSwipeController.isCommitting) {
                        onSwipeCommitCoverUrl(null)
                    }
                }
            } else {
                onPrev()
            }
        }
    }

    val handleProgrammaticNext: () -> Unit = {
        if (settings.stageStyle == FullscreenV2StageStyle.FluidGlass && !lyricsOverlayActive) {
            pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Left
            onNext()
        } else if (coverSwipeController.isCommitting) {
            coverSwipeController.interruptCommit()
            coroutineScope.launch {
                if (!coverSwipeController.isCommitting && !coverSwipeController.isDragging) {
                    coverSwipeController.offsetX.snapTo(0f)
                }
            }
            onSwipeCommitCoverUrl(nextCoverUrl)
            onNext()
        } else if (
            !lightMode &&
            nextTrack != null &&
            nextTrack.id != track?.id &&
            stageWidthPx > 1f
        ) {
            coroutineScope.launch {
                onSwipeCommitCoverUrl(nextCoverUrl)
                val committed = coverSwipeController.animateProgrammaticSwitch(
                    direction = TrackSwipeDirection.Next,
                    pageWidthPx = stageWidthPx,
                    currentTrackId = track?.id,
                )
                if (committed) {
                    onNext()
                } else if (!coverSwipeController.isCommitting) {
                    onSwipeCommitCoverUrl(null)
                }
            }
        } else {
            onNext()
        }
    }

    // Vertical drag-to-dismiss state
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val maxDismissDragPx = with(density) { 360.dp.toPx() }
    val currentOnClose by rememberUpdatedState(onClose)
    val canDragDismiss by rememberUpdatedState(!hasAnyModalOpen && !lyricsOverlayActive)

    val verticalDismissModifier = Modifier.pointerInput(dismissOffsetY, dismissThresholdPx, maxDismissDragPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!canDragDismiss) return@awaitEachGesture

            val touchSlop = viewConfiguration.touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            var draggingDown = false
            var rawDy = 0f

            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (draggingDown && !change.isConsumed) {
                        change.consume()
                    }
                    break
                }
                if (change.isConsumed) {
                    if (draggingDown) {
                        coroutineScope.launch {
                            dismissOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            )
                        }
                    }
                    return@awaitEachGesture
                }

                val totalDx = change.position.x - down.position.x
                val totalDy = change.position.y - down.position.y

                if (!draggingDown) {
                    if (abs(totalDy) > touchSlop || abs(totalDx) > touchSlop) {
                        if (totalDy > touchSlop && abs(totalDy) > abs(totalDx) * 1.25f) {
                            draggingDown = true
                            change.consume()
                            rawDy = totalDy.coerceAtLeast(0f)
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val damped = (rawDy * 0.88f).coerceIn(0f, maxDismissDragPx)
                            coroutineScope.launch { dismissOffsetY.snapTo(damped) }
                        } else {
                            return@awaitEachGesture
                        }
                    }
                } else {
                    val dy = change.positionChange().y
                    change.consume()
                    rawDy = (rawDy + dy).coerceAtLeast(0f)
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val damped = (rawDy * 0.88f).coerceIn(0f, maxDismissDragPx)
                    coroutineScope.launch { dismissOffsetY.snapTo(damped) }
                }
            }

            if (draggingDown) {
                val velocityY = velocityTracker.calculateVelocity().y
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
        }
    }

    // Build TrackMenuCallbacks reusing LocalTrackMenuCallbacks where available
    val inheritedMenuCallbacks = LocalTrackMenuCallbacks.current
    val resolvedTrackMenuCallbacks = remember(
        inheritedMenuCallbacks,
        likedTrackIds,
        dislikedTrackIds,
        ownPlaylists,
        track?.id,
    ) {
        val base = inheritedMenuCallbacks
        TrackMenuCallbacks(
            likedTrackIds = likedTrackIds,
            dislikedTrackIds = dislikedTrackIds,
            downloadedTrackIds = base?.downloadedTrackIds ?: emptySet(),
            downloadingTrackIds = base?.downloadingTrackIds ?: emptySet(),
            currentTrackId = track?.id,
            ownPlaylists = ownPlaylists,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onStartTrackWave = onStartTrackWave,
            onPlayNext = base?.onPlayNext ?: {},
            onAppendToQueue = base?.onAppendToQueue ?: {},
            onOpenQueue = { openSheetOnTab(FullscreenV2SheetTab.Queue) },
            onOpenLyrics = toggleLyrics,
            onAddToPlaylist = onAddToPlaylist,
            onCreatePlaylist = onCreatePlaylist,
            onCopyLink = base?.onCopyLink ?: {},
            onCopyHtml = base?.onCopyHtml ?: {},
            onShareTrack = onShareTrack,
            onOpenAlbum = onOpenAlbum,
            onOpenArtist = onArtistClick,
            onOpenTrackAbout = onOpenTrackAbout,
            onDownloadTrack = base?.onDownloadTrack ?: {},
            onRemoveDownloadedTrack = base?.onRemoveDownloadedTrack ?: {},
            onReplaceTrackAudio = base?.onReplaceTrackAudio ?: {},
            onRemoveLocalAudio = base?.onRemoveLocalAudio ?: {},
            onTrackTitleClick = base?.onTrackTitleClick ?: {},
        )
    }

    val hasYnisonButton = cloudSync.devices.isNotEmpty() || cloudSync.isRemoteControlling
    val remoteActiveDevice = cloudSync.activeDevice

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { stageWidthPx = it.width.toFloat().coerceAtLeast(1f) },
    ) {
        // Protective darkening gradient veils (keeps text & controls crisp over bright covers)
        if (isDarkStage) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.46f),
                                Color.Black.copy(alpha = 0.16f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height((270.dp * uiScale).coerceIn(230.dp, 340.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.42f),
                                Color.Black.copy(alpha = 0.72f),
                            ),
                        ),
                    ),
            )
        }

        // Main foreground layout
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Top Compact Glass Bar (supports drag-to-dismiss)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(verticalDismissModifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                V2GlassIconButton(
                    onClick = onClose,
                    icon = YaIconId.ArrowDown,
                    contentDescription = strings.close,
                    size = 38.dp,
                    iconSize = 18.dp,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                )

                Spacer(Modifier.weight(1f))

                if (hasYnisonButton) {
                    Box {
                        V2GlassIconButton(
                            onClick = { showDevicesPopup = !showDevicesPopup },
                            size = 38.dp,
                            active = cloudSync.isRemoteControlling || showDevicesPopup,
                            isDarkStage = isDarkStage,
                            accentColor = accentColor,
                        ) {
                            Icon(
                                imageVector = YnisonIcons.Devices,
                                contentDescription = null,
                                tint = if (cloudSync.isRemoteControlling) accentColor else inkPrimary.copy(alpha = 0.90f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        YnisonDevicesPopup(
                            expanded = showDevicesPopup,
                            cloudSync = cloudSync,
                            onDismissRequest = { showDevicesPopup = false },
                            onTakeOverHere = onTakeOverHere,
                            onTransferTo = onTransferTo,
                            onDeviceVolumeChange = onDeviceVolumeChange,
                            onTogglePrivateGroup = onTogglePrivateGroup,
                            onReconnect = onReconnectSync,
                            onOpenSettings = onOpenSyncSettings,
                            onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                            preferAbove = false,
                        )
                    }
                }

                Box {
                    V2GlassIconButton(
                        onClick = { if (track != null) showTrackMenu = true },
                        icon = YaIconId.More,
                        contentDescription = strings.more,
                        size = 38.dp,
                        iconSize = 18.dp,
                        enabled = track != null,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                    )
                    if (track != null) {
                        TrackDropdownMenu(
                            track = track,
                            expanded = showTrackMenu,
                            onDismiss = { showTrackMenu = false },
                            callbacks = resolvedTrackMenuCallbacks,
                            preferAbove = false,
                            horizontalAlignment = Alignment.End,
                            fullscreenPlayerSwitchLabel = if (onSwitchToClassicPlayer != null) strings.switchToClassicFullscreenPlayer else null,
                            onToggleFullscreenPlayerVersion = onSwitchToClassicPlayer,
                        )
                    }
                }
            }

            // Optional Remote Device Banner Strip
            if (cloudSync.isRemoteControlling && remoteActiveDevice != null) {
                RemoteDeviceBannerStrip(
                    activeDevice = remoteActiveDevice,
                    onOpenDevices = { showDevicesPopup = true },
                    onSwitchHere = onTakeOverHere,
                    simultaneousPlaybackEnabled = cloudSync.simultaneousPlaybackEnabled,
                    onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 2. Interactive 1:1 Hero Stage (FluidGlass / Cinematic) OR Lyrics Overlay
            val fluidStageWeight by animateFloatAsState(
                targetValue = if (settings.stageStyle == FullscreenV2StageStyle.FluidGlass) 1f else 0f,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "v2MobileFluidStageWeight",
            )
            val cinematicStageWeight = (1f - fluidStageWeight).coerceIn(0f, 1f)
            val heroAlphaTarget = when {
                lyricsOverlayActive && settings.lyricsFullscreen -> 0f
                lyricsOverlayActive -> 0.16f
                else -> 1f
            }
            val heroScaleTarget = when {
                lyricsOverlayActive && settings.lyricsFullscreen -> 0.90f
                lyricsOverlayActive -> 0.94f
                else -> 1f
            }
            val heroDimAlpha by animateFloatAsState(
                targetValue = heroAlphaTarget,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 300, easing = FastOutSlowInEasing),
                label = "v2MobileHeroDimAlpha",
            )
            val heroScale by animateFloatAsState(
                targetValue = heroScaleTarget,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 320, easing = FastOutSlowInEasing),
                label = "v2MobileHeroScale",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(verticalDismissModifier),
                contentAlignment = Alignment.Center,
            ) {
                if (fluidStageWeight > 0.005f && heroDimAlpha > 0.005f) {
                    val heroInteractive = !lyricsOverlayActive &&
                        !hasAnyModalOpen &&
                        settings.stageStyle == FullscreenV2StageStyle.FluidGlass
                    V2MobileHeroStage(
                        player = player,
                        track = track,
                        prevTrack = prevTrack,
                        nextTrack = nextTrack,
                        artworkState = artworkState,
                        pendingTransitionDir = pendingMobileTransitionDir,
                        onConsumePendingDir = { pendingMobileTransitionDir = null },
                        activeMixVisual = activeMixVisual,
                        mixTransitionAnimation = mixTransitionAnimation,
                        uiScale = 1f,
                        mixSyncProgressState = mixSyncProgressState,
                        coverTransitionStyle = coverTransitionStyle,
                        transitionsEnabled = settings.stageStyle == FullscreenV2StageStyle.FluidGlass,
                        interactive = heroInteractive,
                        lightModeSwipeModifier = if (lightMode && heroInteractive) {
                            sharedInteractiveSwipeModifier
                        } else {
                            Modifier
                        },
                        onPrevSwipe = {
                            pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Right
                            onPrevForce()
                        },
                        onNextSwipe = {
                            pendingMobileTransitionDir = MiniPlayerCoverSpinDirection.Left
                            onNext()
                        },
                        onSelectQueueIndex = onSelectQueueIndex,
                        onCoverFlowPreviewTrackChanged = { coverFlowPreviewTrack = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = (fluidStageWeight * heroDimAlpha).coerceIn(0f, 1f)
                                val sc = heroScale * (0.94f + 0.06f * fluidStageWeight)
                                scaleX = sc
                                scaleY = sc
                            },
                    )
                }

                if (cinematicStageWeight > 0.005f && !lyricsOverlayActive) {
                    V2MobileCinematicSwipeZone(
                        swipeModifier = if (
                            !lyricsOverlayActive &&
                            settings.stageStyle == FullscreenV2StageStyle.Cinematic
                        ) {
                            sharedInteractiveSwipeModifier
                        } else {
                            Modifier
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = cinematicStageWeight },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = lyricsOverlayActive,
                    enter = if (lightMode) {
                        EnterTransition.None
                    } else {
                        fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                            scaleIn(tween(300, easing = FastOutSlowInEasing), initialScale = 0.96f) +
                            slideInVertically(tween(300, easing = FastOutSlowInEasing)) { (it * 0.05f).toInt() }
                    },
                    exit = if (lightMode) {
                        ExitTransition.None
                    } else {
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 0.97f) +
                            slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { (it * 0.04f).toInt() }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    V2MobileLyricsOverlaySlot(
                        player = player,
                        centered = settings.lyricsFullscreen,
                        accentColor = accentColor,
                        beatLevelProvider = effectiveBeatLevelProvider,
                        isDarkStage = isDarkStage,
                        textScale = 1f,
                        positionSecFlow = positionSecFlow,
                        onSeekSec = onSeekSec,
                        swipeModifier = sharedInteractiveSwipeModifier,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // 3. Synchronized Track Metadata Row (Left translates & clips, Right stays pinned!)
            V2MobileTrackMetadataRow(
                track = track,
                previewTrack = coverFlowPreviewTrack,
                prevTrack = prevTrack,
                nextTrack = nextTrack,
                coverSwipeController = coverSwipeController,
                stageWidthPx = stageWidthPx,
                coverTransitionStyle = coverTransitionStyle,
                skipHeroCrossfade = artworkState.skipHeroCrossfade,
                isLiked = isLiked,
                isDisliked = isDisliked,
                accentColor = accentColor,
                isDarkStage = isDarkStage,
                inkPrimary = inkPrimary,
                inkMuted = inkMuted,
                uiScale = 1f,
                onArtistClick = onArtistClick,
                onOpenAlbum = onOpenAlbum,
                onToggleLike = onToggleLike,
                onToggleDislike = onToggleDislike,
                onShareTrack = onShareTrack,
                swipeModifier = if (lyricsOverlayActive) sharedInteractiveSwipeModifier else Modifier,
            )

            // 4. Bottom Frosted Floating Dock
            V2MobileFloatingDock(
                player = player,
                track = track,
                dominantColor = artworkState.dominantColor,
                audioProfile = audioProfile,
                beatLevelProvider = effectiveBeatLevelProvider,
                transitionStartFraction = transitionStartFraction,
                positionSecFlow = positionSecFlow,
                accentColor = accentColor,
                isDarkStage = isDarkStage,
                inkPrimary = inkPrimary,
                inkMuted = inkMuted,
                uiScale = uiScale,
                isLyricsActive = lyricsOverlayActive,
                lyricsEnabled = lyricsButtonEnabled,
                isQueueSheetOpen = showGlassSheet && activeSheetTab == FullscreenV2SheetTab.Queue,
                isInfoSheetOpen = showGlassSheet && activeSheetTab == FullscreenV2SheetTab.Info,
                isAiSheetOpen = showAiSheet,
                onSeek = onSeek,
                onTogglePlay = onTogglePlay,
                onPrev = handleProgrammaticPrev,
                onNext = handleProgrammaticNext,
                onToggleShuffle = onToggleShuffle,
                onCycleRepeat = onCycleRepeat,
                onToggleLyrics = toggleLyrics,
                onOpenQueueSheet = { openSheetOnTab(FullscreenV2SheetTab.Queue) },
                onOpenInfoSheet = { openSheetOnTab(FullscreenV2SheetTab.Info) },
                onOpenAiSheet = { showAiSheet = true },
                onOpenEqualizer = onOpenSoundSettings,
                onStartTrackWave = { track?.let(onStartTrackWave) },
            )
        }

        // 6. Frosted-Glass Bottom Sheet (Queue / Lyrics / Track Info)
        CompositionLocalProvider(LocalV2HideControlsBackdrop provides false) {
            V2MobileGlassSheet(
                visible = showGlassSheet,
                isDarkStage = isDarkStage,
                accentColor = accentColor,
                onDismiss = closeGlassSheet,
            ) {
                V2MobileUnifiedSheetBody(
                    player = player,
                    activeTab = activeSheetTab,
                    availableTabs = sheetAvailableTabs,
                    onSelectTab = { tab ->
                        activeSheetTab = tab
                    },
                    likedTrackIds = likedTrackIds,
                    likedArtistIds = likedArtistIds,
                    audioProfile = audioProfile,
                    accentColor = accentColor,
                    beatLevelProvider = effectiveBeatLevelProvider,
                    isDarkStage = isDarkStage,
                    positionSecFlow = positionSecFlow,
                    onTogglePlay = onTogglePlay,
                    onToggleLikeTrack = onToggleLike,
                    onToggleLikeArtist = onToggleLikeArtist,
                    onSelectQueueIndex = { idx ->
                        onSelectQueueIndex(idx)
                        closeGlassSheet()
                    },
                    onSeekSec = onSeekSec,
                    onStartTrackWave = { t ->
                        onStartTrackWave(t)
                        closeGlassSheet()
                    },
                    onOpenArtist = { id ->
                        closeGlassSheet()
                        onArtistClick(id)
                    },
                    onGetCachedArtistBrief = onGetCachedArtistBrief,
                    onFetchArtistBrief = onFetchArtistBrief,
                    onOpenEqualizer = {
                        closeGlassSheet()
                        onOpenSoundSettings()
                    },
                    onOpenSleepTimer = {
                        closeGlassSheet()
                        showSleepTimerSheet = true
                    },
                    onShareTrack = onShareTrack,
                    onAddToPlaylist = {
                        closeGlassSheet()
                        showTrackMenu = true
                    },
                )
            }
        }

        // 7. In-Player Glass Sleep Timer Sheet
        CompositionLocalProvider(LocalV2HideControlsBackdrop provides false) {
            V2MobileSleepTimerSheet(
                visible = showSleepTimerSheet,
                endOfTrackActive = player.sleepTimerEndOfTrack,
                remainingSec = player.sleepTimerRemainingSec,
                isDarkStage = isDarkStage,
                accentColor = accentColor,
                onStartMinutes = { minutes ->
                    onStartSleepTimer(minutes, false)
                    showSleepTimerSheet = false
                },
                onCancelTimer = {
                    onCancelSleepTimer()
                    showSleepTimerSheet = false
                },
                onDismiss = { showSleepTimerSheet = false },
            )
        }

        // 8. In-Player AI Features Sheet
        PlayerAiMobileSheet(
            visible = showAiSheet,
            onDismiss = { showAiSheet = false },
            isDarkSurface = isDarkStage,
            accentColor = accentColor,
        )
    }
}

// ---------------------------------------------------------------------------
// Interactive 1:1 Hero Stage (FluidGlass Carousel + Cinematic Swipe Preview)
// ---------------------------------------------------------------------------

@Composable
private fun V2MobileHeroStage(
    player: PlayerUiState,
    track: Track?,
    prevTrack: Track?,
    nextTrack: Track?,
    artworkState: V2ArtworkState,
    pendingTransitionDir: MiniPlayerCoverSpinDirection?,
    onConsumePendingDir: () -> Unit = {},
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    uiScale: Float = 1f,
    mixSyncProgressState: State<Float?> = remember { mutableStateOf(null) },
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    transitionsEnabled: Boolean = true,
    interactive: Boolean = true,
    lightModeSwipeModifier: Modifier = Modifier,
    onPrevSwipe: () -> Unit,
    onNextSwipe: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onCoverFlowPreviewTrackChanged: (Track?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val density = LocalDensity.current
    val accentColor = artworkState.readableAccent
    val useMultiTrackCoverFlow = transitionsEnabled &&
        coverTransitionStyle == CoverTransitionStyle.CoverFlow &&
        player.queue.size > 1 &&
        !player.trailerMode

    val mobileSpinController = rememberInteractiveCoverSpinController()
    val transitionAnim = remember { Animatable(1f) }
    var lastTrackId by remember { mutableStateOf(track?.id) }
    var lastTrackIndex by remember { mutableIntStateOf(player.index) }
    var outgoingCover by remember { mutableStateOf(track?.cover) }
    var incomingCover by remember { mutableStateOf(track?.cover) }
    var activeDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    var isMixDriven by remember { mutableStateOf(false) }
    val latestPendingDir by rememberUpdatedState(pendingTransitionDir)
    val latestOnConsumePendingDir by rememberUpdatedState(onConsumePendingDir)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)
    val latestCoverTransitionStyle by rememberUpdatedState(coverTransitionStyle)

    LaunchedEffect(interactive, lightMode, transitionsEnabled) {
        if (!interactive || !transitionsEnabled || lightMode) {
            mobileSpinController.resetImmediate()
        }
    }

    LaunchedEffect(track?.id, lightMode, useMultiTrackCoverFlow, transitionsEnabled) {
        val newId = track?.id
        val newCover = track?.cover
        val newIndex = player.index
        val prevId = lastTrackId
        val pendingDir = latestPendingDir
        if (pendingDir != null) {
            latestOnConsumePendingDir()
        }
        if (useMultiTrackCoverFlow || !transitionsEnabled) {
            lastTrackId = newId
            lastTrackIndex = newIndex
            outgoingCover = newCover
            incomingCover = newCover
            isMixDriven = false
            transitionAnim.snapTo(1f)
            return@LaunchedEffect
        }
        val committedFromInteractive = prevId != newId && mobileSpinController.consumeCommittedFromTrackId(prevId)
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = prevId,
            nextTrackId = newId,
            prevIndex = lastTrackIndex,
            nextIndex = newIndex,
            queueIds = player.queue.map { it.id },
            explicitSwipeDir = pendingDir,
        )
        val prevCover = if (transitionAnim.value >= 0.5f) incomingCover else outgoingCover
        val mix = latestActiveMixVisual
        val mixActiveForSwitch = latestMixTransitionAnimation &&
            !lightMode &&
            mix != null &&
            !mix.isLeadIn &&
            (mix.incomingTrackId.isEmpty() || mix.incomingTrackId == newId)
        val initialMixP = if (mixActiveForSwitch) mixSyncProgressState.value else null
        lastTrackId = newId
        lastTrackIndex = newIndex
        if (committedFromInteractive) {
            isMixDriven = false
            outgoingCover = newCover
            incomingCover = newCover
            transitionAnim.snapTo(1f)
        } else if (prevId != newId && initialMixP != null && prevCover != null && prevCover != newCover) {
            isMixDriven = true
            outgoingCover = prevCover
            incomingCover = newCover
            activeDir = dir ?: MiniPlayerCoverSpinDirection.Left
            transitionAnim.snapTo(initialMixP.coerceIn(0f, 1f))
        } else if (dir != null && !lightMode) {
            isMixDriven = false
            outgoingCover = prevCover
            incomingCover = newCover
            activeDir = dir
            transitionAnim.snapTo(0f)
            transitionAnim.animateTo(
                targetValue = 1f,
                animationSpec = coverTransitionAutoAnimationSpec(latestCoverTransitionStyle),
            )
            outgoingCover = newCover
        } else {
            isMixDriven = false
            outgoingCover = newCover
            incomingCover = newCover
            transitionAnim.snapTo(1f)
        }
    }

    val mixSyncValue = mixSyncProgressState.value
    LaunchedEffect(mixSyncValue, lightMode, useMultiTrackCoverFlow, transitionsEnabled) {
        if (lightMode || useMultiTrackCoverFlow || !transitionsEnabled) {
            transitionAnim.snapTo(1f)
            outgoingCover = incomingCover
            isMixDriven = false
            return@LaunchedEffect
        }
        if (mobileSpinController.isInteracting) return@LaunchedEffect
        if (mixSyncValue != null) {
            if (outgoingCover != incomingCover) {
                isMixDriven = true
                if (mixSyncValue >= 0.999f) {
                    transitionAnim.snapTo(1f)
                    outgoingCover = incomingCover
                    isMixDriven = false
                } else {
                    transitionAnim.snapTo(mixSyncValue.coerceIn(0f, 1f))
                }
            }
        } else if (isMixDriven) {
            isMixDriven = false
            if (transitionAnim.value < 0.999f) {
                transitionAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = coverTransitionAutoAnimationSpec(latestCoverTransitionStyle),
                )
            } else {
                transitionAnim.snapTo(1f)
            }
            outgoingCover = incomingCover
        } else if (transitionAnim.value < 0.999f && !transitionAnim.isRunning) {
            transitionAnim.animateTo(
                targetValue = 1f,
                animationSpec = coverTransitionAutoAnimationSpec(latestCoverTransitionStyle),
            )
            outgoingCover = incomingCover
        }
    }

    LaunchedEffect(track?.id, track?.cover) {
        if (track?.id == lastTrackId) {
            val latestCover = track?.cover
            if (incomingCover != latestCover) {
                incomingCover = latestCover
                if (transitionAnim.value >= 1f && !isMixDriven) {
                    outgoingCover = latestCover
                }
            }
        }
    }

    val heroBitmap = artworkState.heroBitmap ?: artworkState.coverUrl?.let { artworkState.coverBitmapCache[it] }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val maxCardSize = minOf(maxWidth - 4.dp, maxHeight - 4.dp).coerceAtLeast(110.dp)
        val cardSize = (minOf(maxWidth - 8.dp, maxHeight - 8.dp) * uiScale).coerceIn(110.dp, maxCardSize)

        if (useMultiTrackCoverFlow) {
            MultiTrackCoverFlowStage(
                queue = player.queue,
                currentIndex = player.index,
                repeatAll = player.repeatMode == RepeatMode.All,
                isWaveQueue = player.isWaveQueue,
                trailerMode = player.trailerMode,
                coverSize = cardSize,
                cornerRadius = 16.dp,
                requestPx = 1000,
                shadowElevation = 18.dp,
                compact = false,
                interactive = interactive,
                onSelectQueueIndex = onSelectQueueIndex,
                onFocusedTrackChanged = onCoverFlowPreviewTrackChanged,
                modifier = Modifier.fillMaxWidth(),
            )
            return@BoxWithConstraints
        }

        val dragSpanPx = with(density) { (cardSize * 0.68f).coerceAtLeast(140.dp).toPx() }
        Box(
            modifier = Modifier
                .size(cardSize)
                .interactiveCoverSpin(
                    enabled = interactive && transitionsEnabled && !lightMode && track != null,
                    controller = mobileSpinController,
                    currentTrackId = track?.id,
                    currentCoverUrl = track?.cover,
                    prevCoverUrl = prevTrack?.cover,
                    nextCoverUrl = nextTrack?.cover,
                    canPrev = prevTrack != null,
                    canNext = nextTrack != null,
                    dragSpanPx = dragSpanPx,
                    onPrev = onPrevSwipe,
                    onNext = onNextSwipe,
                    allowMultiTurn = false,
                ),
        ) {
            if (!lightMode && transitionsEnabled) {
                AnimatedCoverStage(
                    style = coverTransitionStyle,
                    progressProvider = {
                        if (mobileSpinController.isInteracting) {
                            mobileSpinController.dragProgress
                        } else {
                            transitionAnim.value
                        }
                    },
                    directionProvider = {
                        if (mobileSpinController.isInteracting) {
                            mobileSpinController.dragDirection
                        } else {
                            activeDir
                        }
                    },
                    isInteractive = mobileSpinController.isInteracting,
                    outgoingCoverUrl = if (mobileSpinController.isInteracting) {
                        mobileSpinController.lockedOutgoingCoverUrl ?: incomingCover
                    } else {
                        outgoingCover
                    },
                    incomingCoverUrl = if (mobileSpinController.isInteracting) {
                        mobileSpinController.previewCoverUrl
                    } else {
                        incomingCover
                    },
                    prevNeighborCoverUrl = prevTrack?.cover,
                    nextNeighborCoverUrl = nextTrack?.cover,
                    size = cardSize,
                    cornerRadius = 16.dp,
                    requestPx = 1000,
                    accentColor = accentColor,
                    shadowElevation = 18.dp,
                    compact = false,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                V2HeroCoverCard(
                    bitmap = heroBitmap,
                    fallbackUrl = track?.cover,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .then(lightModeSwipeModifier),
                )
            }
        }
    }
}

@Composable
private fun V2MobileCinematicSwipeZone(
    swipeModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.then(swipeModifier))
}

@Composable
private fun V2HeroCoverCard(
    bitmap: ImageBitmap?,
    fallbackUrl: String?,
    modifier: Modifier = Modifier,
) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            modifier = modifier.aspectRatio(1f),
        )
    } else {
        CoverImage(
            url = fallbackUrl,
            modifier = modifier.aspectRatio(1f),
            cornerRadius = 0.dp,
            requestPx = 1000,
        )
    }
}

// ---------------------------------------------------------------------------
// Isolated Position-Flow Consumers (Lyrics Overlay & Waveform Seekbar)
// ---------------------------------------------------------------------------

@Composable
private fun V2MobileLyricsOverlaySlot(
    player: PlayerUiState,
    centered: Boolean,
    accentColor: Color,
    beatLevelProvider: () -> Float,
    isDarkStage: Boolean,
    textScale: Float = 1f,
    positionSecFlow: StateFlow<Float>,
    onSeekSec: (Float) -> Unit,
    swipeModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    val positionSecState = positionSecFlow.collectAsState()
    V2LyricsCanvas(
        lyrics = player.lyrics,
        lyricsLoading = player.lyricsLoading,
        trackId = player.currentTrack?.id,
        positionSec = 0f,
        isPlaying = player.isPlaying,
        accentColor = accentColor,
        beatLevelProvider = beatLevelProvider,
        centered = centered,
        isDarkStage = isDarkStage,
        textScale = textScale,
        onSeekSec = onSeekSec,
        positionSecProvider = { positionSecState.value },
        swipeModifier = swipeModifier,
        modifier = modifier,
    )
}

@Composable
private fun V2MobileSeekBarSlot(
    positionSecFlow: StateFlow<Float>,
    durationSec: Float,
    audioProfile: TrackAudioProfile?,
    trackId: String,
    accentColor: Color,
    transitionStartFraction: Float?,
    isPlaying: Boolean,
    beatLevelProvider: () -> Float,
    isDarkStage: Boolean,
    onSeek: (Float) -> Unit,
) {
    val positionSecState = positionSecFlow.collectAsState()
    V2WaveformSeekBar(
        positionSec = 0f,
        durationSec = durationSec,
        audioProfile = audioProfile,
        trackId = trackId,
        accentColor = accentColor,
        transitionStartFraction = transitionStartFraction,
        isPlaying = isPlaying,
        beatLevelProvider = beatLevelProvider,
        onSeek = onSeek,
        barCount = 56,
        isDarkStage = isDarkStage,
        showRemainingTime = true,
        positionSecProvider = { positionSecState.value },
    )
}

// ---------------------------------------------------------------------------
// Synchronized Track Metadata Row (Zero Clipping / Pinned Action Buttons)
// ---------------------------------------------------------------------------

@Composable
private fun V2MobileTrackMetadataRow(
    track: Track?,
    previewTrack: Track? = null,
    prevTrack: Track?,
    nextTrack: Track?,
    coverSwipeController: InteractiveTrackSwipeController,
    stageWidthPx: Float,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    skipHeroCrossfade: Boolean = false,
    isLiked: Boolean,
    isDisliked: Boolean,
    accentColor: Color,
    isDarkStage: Boolean,
    inkPrimary: Color,
    inkMuted: Color,
    uiScale: Float = 1f,
    onArtistClick: (String) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onShareTrack: (Track) -> Unit,
    swipeModifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val effectivePageWidth = stageWidthPx.coerceAtLeast(1f)
    var metaTextWidthPx by remember { mutableFloatStateOf(0f) }

    val showPrevText by remember(prevTrack?.id, track?.id) {
        derivedStateOf {
            prevTrack != null && coverSwipeController.effectiveOffsetX(track?.id) > 0.5f
        }
    }
    val showNextText by remember(nextTrack?.id, track?.id) {
        derivedStateOf {
            nextTrack != null && coverSwipeController.effectiveOffsetX(track?.id) < -0.5f
        }
    }
    val isSwipingText by remember(track?.id) {
        derivedStateOf {
            coverSwipeController.isDragging ||
                coverSwipeController.isCommitting ||
                abs(coverSwipeController.effectiveOffsetX(track?.id)) > 0.5f
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(swipeModifier)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Left translating & clipped track text container
        Box(
            modifier = Modifier
                .weight(1f)
                .clipToBounds()
                .onSizeChanged { metaTextWidthPx = it.width.toFloat() },
            contentAlignment = Alignment.CenterStart,
        ) {
            if (showPrevText && prevTrack != null) {
                V2TrackMetaTextBlock(
                    track = prevTrack,
                    inkPrimary = inkPrimary,
                    inkMuted = inkMuted,
                    interactive = false,
                    uiScale = uiScale,
                    isDarkStage = isDarkStage,
                    onArtistClick = onArtistClick,
                    onOpenAlbum = onOpenAlbum,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val offset = coverSwipeController.effectiveOffsetX(track?.id)
                            val slideSpan = metaTextWidthPx.takeIf { it > 1f } ?: effectivePageWidth
                            val mappedOffset = (offset / effectivePageWidth) * slideSpan
                            val p = (abs(offset) / effectivePageWidth).coerceIn(0f, 1f)
                            translationX = -slideSpan + mappedOffset
                            alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                        },
                )
            }

            if (track != null) {
                AutoAnimatedTrackText(
                    track = previewTrack ?: track,
                    style = coverTransitionStyle,
                    skipAnimation = isSwipingText || skipHeroCrossfade,
                    compact = false,
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val offset = coverSwipeController.effectiveOffsetX(track.id)
                            val slideSpan = metaTextWidthPx.takeIf { it > 1f } ?: effectivePageWidth
                            val mappedOffset = (offset / effectivePageWidth) * slideSpan
                            val p = (abs(offset) / effectivePageWidth).coerceIn(0f, 1f)
                            translationX = mappedOffset
                            alpha = (1f - 0.65f * p).coerceIn(0f, 1f)
                        },
                ) { displayTrack, layerInteractive ->
                    if (displayTrack != null) {
                        V2TrackMetaTextBlock(
                            track = displayTrack,
                            inkPrimary = inkPrimary,
                            inkMuted = inkMuted,
                            interactive = layerInteractive,
                            uiScale = uiScale,
                            isDarkStage = isDarkStage,
                            onArtistClick = onArtistClick,
                            onOpenAlbum = onOpenAlbum,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (showNextText && nextTrack != null) {
                V2TrackMetaTextBlock(
                    track = nextTrack,
                    inkPrimary = inkPrimary,
                    inkMuted = inkMuted,
                    interactive = false,
                    uiScale = uiScale,
                    isDarkStage = isDarkStage,
                    onArtistClick = onArtistClick,
                    onOpenAlbum = onOpenAlbum,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val offset = coverSwipeController.effectiveOffsetX(track?.id)
                            val slideSpan = metaTextWidthPx.takeIf { it > 1f } ?: effectivePageWidth
                            val mappedOffset = (offset / effectivePageWidth) * slideSpan
                            val p = (abs(offset) / effectivePageWidth).coerceIn(0f, 1f)
                            translationX = slideSpan + mappedOffset
                            alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                        },
                )
            }
        }

        // Right pinned action buttons (OUTSIDE translating container)
        val metaActionBtnSize = (36.dp * uiScale).coerceIn(30.dp, 46.dp)
        val metaActionIconSize = (18.dp * uiScale).coerceIn(15.dp, 23.dp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            V2GlassIconButton(
                onClick = { track?.let(onToggleLike) },
                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                contentDescription = if (isLiked) strings.unlike else strings.like,
                size = metaActionBtnSize,
                iconSize = metaActionIconSize,
                enabled = track != null,
                active = isLiked,
                isDarkStage = isDarkStage,
                accentColor = accentColor,
                tint = if (isLiked) Color(0xFFFF3B30) else inkPrimary.copy(alpha = 0.90f),
                showBackground = false,
            )
            V2GlassIconButton(
                onClick = { track?.let(onToggleDislike) },
                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                contentDescription = strings.dislike,
                size = metaActionBtnSize,
                iconSize = metaActionIconSize,
                enabled = track != null,
                active = isDisliked,
                isDarkStage = isDarkStage,
                accentColor = accentColor,
                showBackground = false,
            )
            V2GlassIconButton(
                onClick = { track?.let(onShareTrack) },
                icon = YaIconId.Share,
                contentDescription = strings.share,
                size = metaActionBtnSize,
                iconSize = metaActionIconSize,
                enabled = track != null,
                isDarkStage = isDarkStage,
                accentColor = accentColor,
                showBackground = false,
            )
        }
    }
}

@Composable
private fun V2TrackMetaTextBlock(
    track: Track,
    inkPrimary: Color,
    inkMuted: Color,
    interactive: Boolean,
    uiScale: Float = 1f,
    isDarkStage: Boolean = true,
    onArtistClick: (String) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val typo = YaWaveTheme.typography
    val lightMode = LocalLightMode.current
    val textShadowStyle = if (isDarkStage && !lightMode) {
        TextStyle(
            shadow = Shadow(
                color = Color.Black.copy(alpha = 0.55f),
                offset = Offset(0f, 1.5f),
                blurRadius = 10f,
            ),
        )
    } else {
        TextStyle.Default
    }
    val firstArtistId = remember(track.id, track.artistList) {
        track.allArtists().firstOrNull { it.id.isNotBlank() }?.id
    }
    val albumId = track.albumId?.takeIf { it.isNotBlank() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = track.title,
                fontFamily = typo.headlineFontFamily,
                color = inkPrimary,
                fontSize = (24f * uiScale).coerceIn(18f, 32f).sp,
                fontWeight = FontWeight.Bold,
                style = textShadowStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (interactive && albumId != null) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onOpenAlbum(ApiTarget.album(albumId), track.albumTitle) }
                        } else {
                            Modifier
                        },
                    ),
            )
            if (track.explicit) {
                ExplicitMark(tint = inkMuted)
            }
        }
        if (track.artists.isNotBlank()) {
            Text(
                text = track.artists,
                color = inkMuted,
                fontSize = (16f * uiScale).coerceIn(13f, 21f).sp,
                fontWeight = FontWeight.Medium,
                style = textShadowStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (interactive && firstArtistId != null) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onArtistClick(firstArtistId) }
                } else {
                    Modifier
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Bottom Frosted Floating Dock
// ---------------------------------------------------------------------------

@Composable
private fun V2MobileFloatingDock(
    player: PlayerUiState,
    track: Track?,
    dominantColor: Color,
    audioProfile: TrackAudioProfile?,
    beatLevelProvider: () -> Float,
    transitionStartFraction: Float?,
    positionSecFlow: StateFlow<Float>,
    accentColor: Color,
    isDarkStage: Boolean,
    inkPrimary: Color,
    inkMuted: Color,
    uiScale: Float = 1f,
    isLyricsActive: Boolean,
    lyricsEnabled: Boolean,
    isQueueSheetOpen: Boolean,
    isInfoSheetOpen: Boolean,
    isAiSheetOpen: Boolean = false,
    onSeek: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLyrics: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenInfoSheet: () -> Unit,
    onOpenAiSheet: () -> Unit = {},
    onOpenEqualizer: () -> Unit,
    onStartTrackWave: () -> Unit,
) {
    val strings = LocalStrings.current
    val lightMode = LocalLightMode.current
    val colors = YaWaveTheme.colors
    val hideBackdrop = LocalV2HideControlsBackdrop.current
    val dockShape = RoundedCornerShape(20.dp)
    val harmonizedDockColor by animateColorAsState(
        targetValue = if (hideBackdrop) {
            Color.Transparent
        } else {
            computeV2HarmonizedDockColor(
                dominantColor = dominantColor,
                trackRgbColor = track?.color,
                isDarkStage = isDarkStage,
                fallbackBg = colors.backgroundColorPrimaryEnabledPlayer,
            )
        },
        animationSpec = if (lightMode) snap() else tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "v2MobileHarmonizedDockColor",
    )

    V2GlassSurface(
        shape = dockShape,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        tintColor = harmonizedDockColor,
        showBorder = !hideBackdrop,
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = if (lightMode) {
                    snap()
                } else {
                    spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                },
            ),
    ) {
        val dockPadH = (16.dp * uiScale).coerceIn(12.dp, 20.dp)
        val dockPadV = (10.dp * uiScale).coerceIn(6.dp, 14.dp)
        val playBtnSize = (56.dp * uiScale).coerceIn(44.dp, 72.dp)
        val playIconSize = (28.dp * uiScale).coerceIn(22.dp, 36.dp)
        val navBtnSize = (40.dp * uiScale).coerceIn(32.dp, 50.dp)
        val navIconSize = (22.dp * uiScale).coerceIn(18.dp, 28.dp)
        val modeBtnSize = (36.dp * uiScale).coerceIn(30.dp, 46.dp)
        val modeIconSize = (19.dp * uiScale).coerceIn(15.dp, 24.dp)
        val actionBtnSize = (38.dp * uiScale).coerceIn(32.dp, 48.dp)
        val actionIconSize = (18.dp * uiScale).coerceIn(15.dp, 23.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = dockPadH, vertical = dockPadV),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Seekbar (isolated position collector)
            V2MobileSeekBarSlot(
                positionSecFlow = positionSecFlow,
                durationSec = player.durationSec,
                audioProfile = audioProfile,
                trackId = track?.id ?: "",
                accentColor = accentColor,
                transitionStartFraction = transitionStartFraction,
                isPlaying = player.isPlaying,
                beatLevelProvider = beatLevelProvider,
                isDarkStage = isDarkStage,
                onSeek = onSeek,
            )

            // Main Transport Row: strictly symmetric 2 + 1 + 2 across all dock densities
            val canShuffle = player.queue.size > 1 && !player.isWaveQueue
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canShuffle) {
                    V2GlassIconButton(
                        onClick = onToggleShuffle,
                        icon = YaIconId.Shuffle,
                        contentDescription = strings.shuffle,
                        size = modeBtnSize,
                        iconSize = modeIconSize,
                        active = player.shuffle,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                        showBackground = false,
                    )
                } else {
                    Spacer(Modifier.size(modeBtnSize))
                }

                V2GlassIconButton(
                    onClick = onPrev,
                    icon = YaIconId.PrevSmall,
                    contentDescription = null,
                    size = navBtnSize,
                    iconSize = navIconSize,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    tint = inkPrimary,
                    showBackground = false,
                )

                // Prominent Play / Pause button
                val playInteraction = remember { MutableInteractionSource() }
                val playPressed by playInteraction.collectIsPressedAsState()
                val playScale by animateFloatAsState(
                    targetValue = if (playPressed) 0.92f else 1f,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                    label = "v2MobilePlayScale",
                )
                val playBg = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled
                val onPlayTint = YaWaveTheme.colors.controlsColorPrimaryOnDefaultEnabled
                Box(
                    modifier = Modifier
                        .size(playBtnSize)
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .clip(CircleShape)
                        .background(playBg, CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = playInteraction,
                            indication = null,
                            onClick = onTogglePlay,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = player.isPlaying,
                        transitionSpec = {
                            (fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.72f))
                                .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.72f))
                        },
                        label = "v2MobilePlayPauseIcon",
                    ) { playing ->
                        YaIcon(
                            icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                            size = playIconSize,
                            tint = onPlayTint,
                        )
                    }
                }

                V2GlassIconButton(
                    onClick = onNext,
                    icon = YaIconId.NextSmall,
                    contentDescription = null,
                    size = navBtnSize,
                    iconSize = navIconSize,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    tint = inkPrimary,
                    showBackground = false,
                )

                V2GlassIconButton(
                    onClick = onCycleRepeat,
                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                    contentDescription = strings.repeat,
                    size = modeBtnSize,
                    iconSize = modeIconSize,
                    active = player.repeatMode != RepeatMode.Off,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    showBackground = false,
                )
            }

            // Bottom Compact Action Row: Equalizer | Queue | Lyrics | Track Wave | Info
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                V2GlassIconButton(
                    onClick = onOpenEqualizer,
                    size = actionBtnSize,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    showBackground = false,
                ) {
                    V2EqualizerIcon(tint = inkPrimary.copy(alpha = 0.88f), size = actionIconSize)
                }

                V2GlassIconButton(
                    onClick = onOpenQueueSheet,
                    icon = YaIconId.Queue,
                    contentDescription = strings.queue,
                    size = actionBtnSize,
                    iconSize = actionIconSize,
                    active = isQueueSheetOpen,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    showBackground = false,
                )

                V2GlassIconButton(
                    onClick = onToggleLyrics,
                    icon = YaIconId.Lyrics,
                    contentDescription = strings.lyrics,
                    size = actionBtnSize,
                    iconSize = actionIconSize,
                    enabled = lyricsEnabled,
                    active = isLyricsActive,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    tint = when {
                        !lyricsEnabled -> inkMuted.copy(alpha = 0.72f)
                        isLyricsActive -> accentColor
                        isDarkStage -> Color.White.copy(alpha = 0.92f)
                        else -> inkPrimary
                    },
                    showBackground = false,
                )

                if (isPlayerAiSupported()) {
                    val aiStatus = rememberPlayerAiStatus()
                    V2GlassIconButton(
                        onClick = onOpenAiSheet,
                        size = actionBtnSize,
                        active = false,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                        showBackground = false,
                    ) {
                        PlayerAiButtonGlyph(
                            status = aiStatus,
                            tint = inkPrimary.copy(alpha = 0.88f),
                            accentColor = accentColor,
                            expanded = isAiSheetOpen,
                            iconSize = actionIconSize,
                            badgePadding = 6.dp,
                        )
                    }
                }

                V2GlassIconButton(
                    onClick = onStartTrackWave,
                    icon = YaIconId.Vibe,
                    contentDescription = strings.fsV2TrackWave,
                    size = actionBtnSize,
                    iconSize = actionIconSize,
                    enabled = track != null,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    showBackground = false,
                )

                V2GlassIconButton(
                    onClick = onOpenInfoSheet,
                    icon = YaIconId.Info,
                    contentDescription = strings.fsV2TabInfo,
                    size = actionBtnSize,
                    iconSize = actionIconSize,
                    active = isInfoSheetOpen,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    showBackground = false,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Frosted-Glass Bottom Sheet (V2MobileGlassSheet)
// ---------------------------------------------------------------------------

@Composable
private fun V2MobileGlassSheet(
    visible: Boolean,
    isDarkStage: Boolean,
    accentColor: Color,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragOffsetY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 100.dp.toPx() }
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(visible) {
        if (visible) {
            dragOffsetY.snapTo(0f)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Translucent dim scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.52f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            // Sliding frosted sheet
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.76f)
                    .animateEnterExit(
                        enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
                        exit = slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it },
                    )
                    .graphicsLayer {
                        translationY = dragOffsetY.value.coerceAtLeast(0f)
                    },
            ) {
                val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                val sheetBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover.copy(
                    alpha = if (isDarkStage) 0.92f else 0.90f,
                )
                val borderBrush = Brush.verticalGradient(
                    listOf(
                        if (isDarkStage) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(sheetShape)
                        .background(sheetBg, sheetShape)
                        .border(1.dp, borderBrush, sheetShape)
                        .navigationBarsPadding()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    // Drag handle area
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(dragOffsetY, dismissThresholdPx) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val next = (dragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                        coroutineScope.launch { dragOffsetY.snapTo(next) }
                                    },
                                    onDragEnd = {
                                        if (dragOffsetY.value >= dismissThresholdPx) {
                                            currentOnDismiss()
                                        } else {
                                            coroutineScope.launch {
                                                dragOffsetY.animateTo(
                                                    targetValue = 0f,
                                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                                )
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        coroutineScope.launch {
                                            dragOffsetY.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                            )
                                        }
                                    },
                                )
                            }
                            .padding(top = 12.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isDarkStage) Color.White.copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.22f),
                                ),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun V2MobileUnifiedSheetBody(
    player: PlayerUiState,
    activeTab: FullscreenV2SheetTab,
    availableTabs: List<FullscreenV2SheetTab>,
    onSelectTab: (FullscreenV2SheetTab) -> Unit,
    likedTrackIds: Set<String>,
    likedArtistIds: Set<String>,
    audioProfile: TrackAudioProfile?,
    accentColor: Color,
    beatLevelProvider: () -> Float,
    isDarkStage: Boolean,
    positionSecFlow: StateFlow<Float>,
    onTogglePlay: () -> Unit,
    onToggleLikeTrack: (Track) -> Unit,
    onToggleLikeArtist: (String) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onSeekSec: (Float) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onOpenArtist: (String) -> Unit,
    onGetCachedArtistBrief: (String) -> ArtistFull?,
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
    onOpenEqualizer: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    val positionSecState = positionSecFlow.collectAsState()

    V2UnifiedPanelContent(
        player = player,
        activeTab = activeTab,
        availableTabs = availableTabs,
        onSelectTab = onSelectTab,
        likedTrackIds = likedTrackIds,
        likedArtistIds = likedArtistIds,
        audioProfile = audioProfile,
        accentColor = accentColor,
        beatLevelProvider = beatLevelProvider,
        isDarkStage = isDarkStage,
        positionSecProvider = { positionSecState.value },
        onTogglePlay = onTogglePlay,
        onToggleLikeTrack = onToggleLikeTrack,
        onToggleLikeArtist = onToggleLikeArtist,
        onSelectQueueIndex = onSelectQueueIndex,
        onSeekSec = onSeekSec,
        onStartTrackWave = onStartTrackWave,
        onOpenArtist = onOpenArtist,
        onGetCachedArtistBrief = onGetCachedArtistBrief,
        onFetchArtistBrief = onFetchArtistBrief,
        onOpenEqualizer = onOpenEqualizer,
        onOpenSleepTimer = onOpenSleepTimer,
        onShareTrack = onShareTrack,
        onAddToPlaylist = onAddToPlaylist,
        modifier = Modifier.fillMaxSize(),
    )
}

// ---------------------------------------------------------------------------
// In-Player Frosted-Glass Sleep Timer Sheet
// ---------------------------------------------------------------------------

private val V2_SLEEP_TIMER_PRESET_MINUTES = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)

@Composable
private fun V2MobileSleepTimerSheet(
    visible: Boolean,
    endOfTrackActive: Boolean,
    remainingSec: Int?,
    isDarkStage: Boolean,
    accentColor: Color,
    onStartMinutes: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val inkMuted = if (isDarkStage) Color.White.copy(alpha = 0.66f) else YaWaveTheme.colors.controlsColorPrimaryTextEnabled
    val isActive = endOfTrackActive || remainingSec != null

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.50f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .animateEnterExit(
                        enter = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it },
                        exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it },
                    ),
            ) {
                val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                val sheetBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover.copy(
                    alpha = if (isDarkStage) 0.92f else 0.90f,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(sheetBg, shape)
                        .border(
                            1.dp,
                            if (isDarkStage) Color.White.copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.10f),
                            shape,
                        )
                        .navigationBarsPadding()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            V2StopwatchIcon(tint = accentColor, size = 20.dp)
                            Text(
                                text = strings.sleepTimer,
                                fontFamily = YaWaveTheme.typography.headlineFontFamily,
                                color = inkPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        V2GlassIconButton(
                            onClick = onDismiss,
                            icon = YaIconId.CloseSmall,
                            contentDescription = strings.close,
                            size = 32.dp,
                            iconSize = 14.dp,
                            isDarkStage = isDarkStage,
                            accentColor = accentColor,
                        )
                    }

                    if (isActive) {
                        val activeText = when {
                            endOfTrackActive -> {
                                if (remainingSec != null) {
                                    formatSleepTimerEndOfTrack(remainingSec)
                                } else {
                                    strings.sleepTimerActiveEndOfTrack
                                }
                            }
                            remainingSec != null -> formatSleepTimerCountdown(remainingSec)
                            else -> ""
                        }
                        V2GlassSurface(
                            shape = RoundedCornerShape(14.dp),
                            isDarkStage = isDarkStage,
                            highlighted = true,
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = activeText,
                                    fontFamily = YaWaveTheme.typography.headlineFontFamily,
                                    color = accentColor,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                                V2GlassPillButton(
                                    onClick = onCancelTimer,
                                    isDarkStage = isDarkStage,
                                    accentColor = accentColor,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = strings.sleepTimerStop,
                                        color = inkPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    // 3x3 preset grid
                    V2_SLEEP_TIMER_PRESET_MINUTES.chunked(3).forEach { rowPresets ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowPresets.forEach { minutes ->
                                V2GlassPillButton(
                                    onClick = { onStartMinutes(minutes) },
                                    isDarkStage = isDarkStage,
                                    accentColor = accentColor,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = strings.sleepTimerSetMinutes(minutes),
                                        color = inkPrimary.copy(alpha = 0.92f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = strings.cancel,
                        color = inkMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(999.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

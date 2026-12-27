package com.yawave.app.ui.shell.v2

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AiBadge
import com.yawave.app.ui.components.ArtistClickAction
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.TrackMenuCallbacks
import com.yawave.app.ui.components.TrackTitleVersionRow
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YnisonIcons
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.RemoteDeviceBannerStrip
import com.yawave.app.ui.shell.YnisonDevicesPopup
import com.yawave.app.ui.shell.shouldShowDesktopFullscreenSyncButton
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.WaveClipVideoSurface
import com.yawave.app.ui.wave.rememberWaveClipFrame
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Desktop Fullscreen Player V2 view.
 * Renders the top frosted HUD bar, adaptive main stage across all 3 [FullscreenV2PanelLayout]
 * modes (`CenterStage`, `Split`, `Sheet`), sliding frosted glass drawer, and floating glass
 * bottom dock (`Minimal`, `Balanced`, `Rich`) with `Cinematic` idle HUD auto-hide.
 */
@Composable
internal fun FullscreenV2DesktopView(
    player: PlayerUiState,
    settings: FullscreenV2Settings,
    onSettingsChange: (FullscreenV2Settings) -> Unit,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    beatLevelProvider: () -> Float,
    videoClipUrl: String?,
    playerVideoClips: Boolean,
    offlineMode: Boolean,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    likedArtistIds: Set<String>,
    ownPlaylists: List<Playlist>,
    nextTrack: Track?,
    transitionStartFraction: Float?,
    positionSecFlow: StateFlow<Float>,
    cloudSync: CloudSyncUiState,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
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
    onOpenSleepTimer: () -> Unit,
    onGetCachedArtistBrief: (String) -> ArtistFull?,
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
    onTakeOverHere: () -> Unit,
    onTransferTo: (String) -> Unit,
    onDeviceVolumeChange: (String, Float) -> Unit,
    onTogglePrivateGroup: (Boolean) -> Unit,
    onReconnectSync: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onToggleSimultaneousPlayback: (Boolean) -> Unit,
    externalOverlayOpen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val track = player.currentTrack
    val isDarkStage = artworkState.isDarkBackdrop || settings.stageStyle == FullscreenV2StageStyle.Cinematic
    val accent = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val surfaceBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover.copy(
        alpha = if (isDarkStage) 0.82f else 0.90f,
    )
    val onSeekSec: (Float) -> Unit = { targetSec ->
        if (player.durationSec > 0f) {
            onSeek(v2SecondsToSeekFraction(targetSec, player.durationSec))
        }
    }

    // Overlay & panel states
    var showStudioPopover by remember { mutableStateOf(false) }
    var showTrackMenu by remember { mutableStateOf(false) }
    var showDevicesPopup by remember { mutableStateOf(false) }
    var activeSheetTab by remember { mutableStateOf(FullscreenV2SheetTab.Queue) }
    var drawerOpen by remember { mutableStateOf(false) }

    // Synchronize local drawer/tab state with PlayerSidePanel & PanelLayout
    LaunchedEffect(player.sidePanel, settings.panelLayout) {
        when (player.sidePanel) {
            PlayerSidePanel.Lyrics -> {
                if (settings.panelLayout == FullscreenV2PanelLayout.Sheet) {
                    activeSheetTab = FullscreenV2SheetTab.Lyrics
                    drawerOpen = true
                } else {
                    drawerOpen = false
                }
            }
            PlayerSidePanel.Queue -> {
                activeSheetTab = FullscreenV2SheetTab.Queue
                drawerOpen = settings.panelLayout != FullscreenV2PanelLayout.Split
            }
            PlayerSidePanel.None, PlayerSidePanel.Similar -> {
                if (activeSheetTab != FullscreenV2SheetTab.Info) {
                    drawerOpen = false
                }
            }
        }
    }

    val isLyricsCentered = settings.panelLayout == FullscreenV2PanelLayout.CenterStage &&
        player.sidePanel == PlayerSidePanel.Lyrics
    val isSplitOpen = settings.panelLayout == FullscreenV2PanelLayout.Split &&
        (player.sidePanel == PlayerSidePanel.Lyrics || player.sidePanel == PlayerSidePanel.Queue)
    val isRightDrawerOpen = when (settings.panelLayout) {
        FullscreenV2PanelLayout.CenterStage ->
            player.sidePanel == PlayerSidePanel.Queue || (drawerOpen && activeSheetTab == FullscreenV2SheetTab.Info)
        FullscreenV2PanelLayout.Split ->
            drawerOpen && activeSheetTab == FullscreenV2SheetTab.Info
        FullscreenV2PanelLayout.Sheet ->
            drawerOpen || player.sidePanel == PlayerSidePanel.Queue || player.sidePanel == PlayerSidePanel.Lyrics
    }

    val isLyricsVisible = when (settings.panelLayout) {
        FullscreenV2PanelLayout.CenterStage -> player.sidePanel == PlayerSidePanel.Lyrics
        FullscreenV2PanelLayout.Split -> player.sidePanel == PlayerSidePanel.Lyrics
        FullscreenV2PanelLayout.Sheet -> isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Lyrics
    }
    val isQueueVisible = when (settings.panelLayout) {
        FullscreenV2PanelLayout.CenterStage -> isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Queue
        FullscreenV2PanelLayout.Split -> player.sidePanel == PlayerSidePanel.Queue
        FullscreenV2PanelLayout.Sheet -> isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Queue
    }
    val isInfoVisible = isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Info

    fun selectSidePanelIdempotent(target: PlayerSidePanel) {
        if (player.sidePanel != target) {
            onSelectSidePanel(target)
        }
    }

    fun toggleLyrics() {
        when (settings.panelLayout) {
            FullscreenV2PanelLayout.Sheet -> {
                if (isLyricsVisible) {
                    drawerOpen = false
                    selectSidePanelIdempotent(PlayerSidePanel.None)
                } else {
                    activeSheetTab = FullscreenV2SheetTab.Lyrics
                    drawerOpen = true
                    selectSidePanelIdempotent(PlayerSidePanel.Lyrics)
                }
            }
            FullscreenV2PanelLayout.CenterStage, FullscreenV2PanelLayout.Split -> {
                drawerOpen = false
                val next = if (player.sidePanel == PlayerSidePanel.Lyrics) {
                    PlayerSidePanel.None
                } else {
                    PlayerSidePanel.Lyrics
                }
                selectSidePanelIdempotent(next)
            }
        }
    }

    fun toggleQueue() {
        when (settings.panelLayout) {
            FullscreenV2PanelLayout.Sheet, FullscreenV2PanelLayout.CenterStage -> {
                if (isQueueVisible) {
                    drawerOpen = false
                    selectSidePanelIdempotent(PlayerSidePanel.None)
                } else {
                    activeSheetTab = FullscreenV2SheetTab.Queue
                    drawerOpen = true
                    selectSidePanelIdempotent(PlayerSidePanel.Queue)
                }
            }
            FullscreenV2PanelLayout.Split -> {
                drawerOpen = false
                val next = if (player.sidePanel == PlayerSidePanel.Queue) {
                    PlayerSidePanel.None
                } else {
                    PlayerSidePanel.Queue
                }
                selectSidePanelIdempotent(next)
            }
        }
    }

    fun toggleInfo() {
        if (isInfoVisible) {
            drawerOpen = false
            selectSidePanelIdempotent(PlayerSidePanel.None)
        } else {
            activeSheetTab = FullscreenV2SheetTab.Info
            drawerOpen = true
            if (
                player.sidePanel == PlayerSidePanel.Queue ||
                (settings.panelLayout == FullscreenV2PanelLayout.Sheet && player.sidePanel == PlayerSidePanel.Lyrics)
            ) {
                selectSidePanelIdempotent(PlayerSidePanel.None)
            }
        }
    }

    fun closeDrawer() {
        drawerOpen = false
        if (
            player.sidePanel == PlayerSidePanel.Queue ||
            (settings.panelLayout == FullscreenV2PanelLayout.Sheet && player.sidePanel == PlayerSidePanel.Lyrics)
        ) {
            selectSidePanelIdempotent(PlayerSidePanel.None)
        }
    }

    // Track menu callbacks (prefer CompositionLocal, fall back to direct callbacks)
    val localTrackMenuCallbacks = LocalTrackMenuCallbacks.current
    val resolvedTrackMenuCallbacks = remember(
        localTrackMenuCallbacks,
        likedTrackIds,
        dislikedTrackIds,
        ownPlaylists,
        track?.id,
    ) {
        localTrackMenuCallbacks ?: TrackMenuCallbacks(
            likedTrackIds = likedTrackIds,
            dislikedTrackIds = dislikedTrackIds,
            currentTrackId = track?.id,
            ownPlaylists = ownPlaylists,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onStartTrackWave = onStartTrackWave,
            onPlayNext = {},
            onAppendToQueue = {},
            onOpenQueue = { toggleQueue() },
            onOpenLyrics = { toggleLyrics() },
            onAddToPlaylist = onAddToPlaylist,
            onCreatePlaylist = onCreatePlaylist,
            onShareTrack = onShareTrack,
            onOpenAlbum = onOpenAlbum,
            onOpenArtist = onArtistClick,
            onOpenTrackAbout = onOpenTrackAbout,
        )
    }

    // HUD Auto-Hide in Cinematic mode
    var isIdle by remember { mutableStateOf(false) }
    var lastInteractionEpoch by remember { mutableLongStateOf(0L) }
    var lastBumpMark by remember { mutableStateOf(TimeSource.Monotonic.markNow()) }

    val topHudInteraction = remember { MutableInteractionSource() }
    val bottomHudInteraction = remember { MutableInteractionSource() }
    val isPointerOverTopHud by topHudInteraction.collectIsHoveredAsState()
    val isPointerOverBottomHud by bottomHudInteraction.collectIsHoveredAsState()
    val isPointerOverHud = isPointerOverTopHud || isPointerOverBottomHud

    val hasOpenOverlay = showStudioPopover || showTrackMenu || showDevicesPopup || isRightDrawerOpen || isSplitOpen || externalOverlayOpen

    LaunchedEffect(
        lastInteractionEpoch,
        settings.stageStyle,
        player.isPlaying,
        hasOpenOverlay,
        isPointerOverHud,
        isLyricsCentered,
    ) {
        isIdle = false
        if (
            settings.stageStyle == FullscreenV2StageStyle.Cinematic &&
            player.isPlaying &&
            !hasOpenOverlay &&
            !isPointerOverHud &&
            !isLyricsCentered
        ) {
            delay(4000L)
            isIdle = true
        }
    }

    val shouldHideHud = shouldAutoHideV2DesktopHud(
        stageStyle = settings.stageStyle,
        isPlaying = player.isPlaying,
        isIdle = isIdle,
        hasOpenOverlay = hasOpenOverlay,
        isPointerOverHud = isPointerOverHud,
        isLyricsCentered = isLyricsCentered,
    )

    val hudAlpha by animateFloatAsState(
        targetValue = if (shouldHideHud) 0f else 1f,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2DesktopHudAlpha",
    )
    val topHudOffsetY by animateDpAsState(
        targetValue = if (shouldHideHud) (-16).dp else 0.dp,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2TopHudOffset",
    )
    val bottomHudOffsetY by animateDpAsState(
        targetValue = if (shouldHideHud) 24.dp else 0.dp,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2BottomHudOffset",
    )

    val dockReservedBottom = when (settings.dockDensity) {
        FullscreenV2DockDensity.Minimal -> 144.dp
        FullscreenV2DockDensity.Balanced -> 156.dp
        FullscreenV2DockDensity.Rich -> 196.dp
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (
                            event.type == PointerEventType.Move ||
                            event.type == PointerEventType.Press ||
                            event.type == PointerEventType.Scroll
                        ) {
                            if (isIdle || lastBumpMark.elapsedNow().inWholeMilliseconds >= 250L) {
                                isIdle = false
                                lastBumpMark = TimeSource.Monotonic.markNow()
                                lastInteractionEpoch++
                            }
                        }
                    }
                }
            },
    ) {
        // -----------------------------------------------------------------
        // 1. Main Stage Area (CenterStage / Split / Sheet)
        // -----------------------------------------------------------------
        val stageEndPadding by animateDpAsState(
            targetValue = if (isRightDrawerOpen) {
                if (settings.panelLayout == FullscreenV2PanelLayout.Sheet) 420.dp else 400.dp
            } else {
                0.dp
            },
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            label = "v2StageEndPadding",
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = 74.dp,
                    bottom = dockReservedBottom,
                    end = stageEndPadding,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (settings.panelLayout) {
                FullscreenV2PanelLayout.CenterStage -> {
                    AnimatedContent(
                        targetState = isLyricsCentered,
                        transitionSpec = {
                            (fadeIn(tween(280)) + scaleIn(initialScale = 0.98f, animationSpec = tween(280)))
                                .togetherWith(fadeOut(tween(220)))
                        },
                        label = "v2CenterStageContent",
                        modifier = Modifier.fillMaxSize(),
                    ) { lyricsMode ->
                        if (lyricsMode) {
                            V2DesktopLyricsSlot(
                                player = player,
                                positionSecFlow = positionSecFlow,
                                fxMode = settings.fxMode,
                                accentColor = accent,
                                beatLevelProvider = beatLevelProvider,
                                centered = true,
                                isDarkStage = isDarkStage,
                                onSeekSec = onSeekSec,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 900.dp),
                            )
                        } else {
                            V2DesktopStageHero(
                                player = player,
                                track = track,
                                stageStyle = settings.stageStyle,
                                fxMode = settings.fxMode,
                                artworkState = artworkState,
                                audioProfile = audioProfile,
                                beatLevelProvider = beatLevelProvider,
                                videoClipUrl = videoClipUrl,
                                playerVideoClips = playerVideoClips,
                                offlineMode = offlineMode,
                                isDarkStage = isDarkStage,
                                compact = false,
                                onOpenAlbum = onOpenAlbum,
                                onArtistClick = onArtistClick,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                FullscreenV2PanelLayout.Split -> {
                    AnimatedContent(
                        targetState = isSplitOpen,
                        transitionSpec = {
                            fadeIn(tween(280)).togetherWith(fadeOut(tween(220)))
                        },
                        label = "v2SplitModeContent",
                        modifier = Modifier.fillMaxSize(),
                    ) { splitActive ->
                        if (splitActive) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 32.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(28.dp),
                            ) {
                                // Left ~42%: floating cover (or compact cinematic poster card) + metadata
                                Box(
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .fillMaxHeight(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    V2DesktopCoverHero(
                                        player = player,
                                        track = track,
                                        fxMode = settings.fxMode,
                                        artworkState = artworkState,
                                        audioProfile = audioProfile,
                                        beatLevelProvider = beatLevelProvider,
                                        videoClipUrl = videoClipUrl,
                                        playerVideoClips = playerVideoClips,
                                        offlineMode = offlineMode,
                                        allowVideoClip = settings.stageStyle != FullscreenV2StageStyle.Cinematic,
                                        isDarkStage = isDarkStage,
                                        maxCoverSize = 350.dp,
                                        minCoverSize = 220.dp,
                                        coverCornerRadius = 12.dp,
                                        onOpenAlbum = onOpenAlbum,
                                        onArtistClick = onArtistClick,
                                    )
                                }

                                // Right ~58%: Lyrics or Queue+Info panel
                                Box(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxHeight()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (player.sidePanel == PlayerSidePanel.Lyrics) {
                                        V2DesktopLyricsSlot(
                                            player = player,
                                            positionSecFlow = positionSecFlow,
                                            fxMode = settings.fxMode,
                                            accentColor = accent,
                                            beatLevelProvider = beatLevelProvider,
                                            centered = false,
                                            isDarkStage = isDarkStage,
                                            onSeekSec = onSeekSec,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        var splitPanelTab by remember { mutableStateOf(FullscreenV2SheetTab.Queue) }
                                        val splitPositionSecState = positionSecFlow.collectAsState()
                                        val splitPanelShape = RoundedCornerShape(YaWaveTheme.sizes.radiusSizeXl)
                                        V2GlassSurface(
                                            shape = splitPanelShape,
                                            isDarkStage = isDarkStage,
                                            accentColor = accent,
                                            contentAlignment = Alignment.TopStart,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    color = surfaceBg,
                                                    shape = splitPanelShape,
                                                ),
                                        ) {
                                            V2UnifiedPanelContent(
                                                player = player,
                                                activeTab = splitPanelTab,
                                                availableTabs = listOf(
                                                    FullscreenV2SheetTab.Queue,
                                                    FullscreenV2SheetTab.Info,
                                                ),
                                                onSelectTab = { splitPanelTab = it },
                                                likedTrackIds = likedTrackIds,
                                                likedArtistIds = likedArtistIds,
                                                audioProfile = audioProfile,
                                                fxMode = settings.fxMode,
                                                accentColor = accent,
                                                beatLevelProvider = beatLevelProvider,
                                                isDarkStage = isDarkStage,
                                                positionSecProvider = { splitPositionSecState.value },
                                                onTogglePlay = onTogglePlay,
                                                onToggleLikeTrack = onToggleLike,
                                                onToggleLikeArtist = onToggleLikeArtist,
                                                onSelectQueueIndex = onSelectQueueIndex,
                                                onSeekSec = onSeekSec,
                                                onStartTrackWave = onStartTrackWave,
                                                onOpenArtist = onArtistClick,
                                                onGetCachedArtistBrief = onGetCachedArtistBrief,
                                                onFetchArtistBrief = onFetchArtistBrief,
                                                onOpenEqualizer = onOpenSoundSettings,
                                                onOpenSleepTimer = onOpenSleepTimer,
                                                onShareTrack = onShareTrack,
                                                onAddToPlaylist = { showTrackMenu = true },
                                                modifier = Modifier.padding(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            V2DesktopStageHero(
                                player = player,
                                track = track,
                                stageStyle = settings.stageStyle,
                                fxMode = settings.fxMode,
                                artworkState = artworkState,
                                audioProfile = audioProfile,
                                beatLevelProvider = beatLevelProvider,
                                videoClipUrl = videoClipUrl,
                                playerVideoClips = playerVideoClips,
                                offlineMode = offlineMode,
                                isDarkStage = isDarkStage,
                                compact = false,
                                onOpenAlbum = onOpenAlbum,
                                onArtistClick = onArtistClick,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                FullscreenV2PanelLayout.Sheet -> {
                    // Cover/clip ALWAYS stays on the main stage
                    V2DesktopStageHero(
                        player = player,
                        track = track,
                        stageStyle = settings.stageStyle,
                        fxMode = settings.fxMode,
                        artworkState = artworkState,
                        audioProfile = audioProfile,
                        beatLevelProvider = beatLevelProvider,
                        videoClipUrl = videoClipUrl,
                        playerVideoClips = playerVideoClips,
                        offlineMode = offlineMode,
                        isDarkStage = isDarkStage,
                        compact = isRightDrawerOpen,
                        onOpenAlbum = onOpenAlbum,
                        onArtistClick = onArtistClick,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // -----------------------------------------------------------------
        // 2. Sliding Right Frosted-Glass Drawer
        // -----------------------------------------------------------------
        val drawerWidth = if (settings.panelLayout == FullscreenV2PanelLayout.Sheet) 400.dp else 380.dp
        val drawerTabs = when (settings.panelLayout) {
            FullscreenV2PanelLayout.Sheet -> listOf(
                FullscreenV2SheetTab.Queue,
                FullscreenV2SheetTab.Lyrics,
                FullscreenV2SheetTab.Info,
            )
            else -> listOf(
                FullscreenV2SheetTab.Queue,
                FullscreenV2SheetTab.Info,
            )
        }
        val effectiveDrawerTab = if (activeSheetTab in drawerTabs) activeSheetTab else drawerTabs.first()

        AnimatedVisibility(
            visible = isRightDrawerOpen,
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                initialOffsetX = { it + 40 },
            ) + fadeIn(tween(240)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                targetOffsetX = { it + 40 },
            ) + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 74.dp, bottom = dockReservedBottom + 6.dp, end = 20.dp),
        ) {
            val drawerShape = RoundedCornerShape(YaWaveTheme.sizes.radiusSizeXl)
            V2GlassSurface(
                shape = drawerShape,
                isDarkStage = isDarkStage,
                accentColor = accent,
                contentAlignment = Alignment.TopStart,
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .background(
                        color = surfaceBg,
                        shape = drawerShape,
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val drawerTitle = when (effectiveDrawerTab) {
                            FullscreenV2SheetTab.Queue -> strings.fsV2TabQueue
                            FullscreenV2SheetTab.Lyrics -> strings.fsV2TabLyrics
                            FullscreenV2SheetTab.Info -> strings.fsV2TabInfo
                        }
                        Text(
                            text = drawerTitle,
                            fontFamily = YaWaveTheme.typography.headlineFontFamily,
                            color = inkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        V2GlassIconButton(
                            onClick = { closeDrawer() },
                            icon = YaIconId.CloseSmall,
                            contentDescription = strings.close,
                            size = 30.dp,
                            iconSize = 14.dp,
                            isDarkStage = isDarkStage,
                            accentColor = accent,
                        )
                    }

                    val drawerPositionSecState = positionSecFlow.collectAsState()
                    V2UnifiedPanelContent(
                        player = player,
                        activeTab = effectiveDrawerTab,
                        availableTabs = drawerTabs,
                        onSelectTab = { selected ->
                            activeSheetTab = selected
                            when (selected) {
                                FullscreenV2SheetTab.Queue -> {
                                    if (
                                        settings.panelLayout == FullscreenV2PanelLayout.Sheet ||
                                        settings.panelLayout == FullscreenV2PanelLayout.CenterStage
                                    ) {
                                        selectSidePanelIdempotent(PlayerSidePanel.Queue)
                                    }
                                }
                                FullscreenV2SheetTab.Lyrics -> {
                                    if (settings.panelLayout == FullscreenV2PanelLayout.Sheet) {
                                        selectSidePanelIdempotent(PlayerSidePanel.Lyrics)
                                    }
                                }
                                FullscreenV2SheetTab.Info -> {
                                    if (
                                        settings.panelLayout == FullscreenV2PanelLayout.Sheet ||
                                        player.sidePanel == PlayerSidePanel.Queue
                                    ) {
                                        selectSidePanelIdempotent(PlayerSidePanel.None)
                                    }
                                }
                            }
                        },
                        likedTrackIds = likedTrackIds,
                        likedArtistIds = likedArtistIds,
                        audioProfile = audioProfile,
                        fxMode = settings.fxMode,
                        accentColor = accent,
                        beatLevelProvider = beatLevelProvider,
                        isDarkStage = isDarkStage,
                        positionSecProvider = { drawerPositionSecState.value },
                        onTogglePlay = onTogglePlay,
                        onToggleLikeTrack = onToggleLike,
                        onToggleLikeArtist = onToggleLikeArtist,
                        onSelectQueueIndex = onSelectQueueIndex,
                        onSeekSec = onSeekSec,
                        onStartTrackWave = onStartTrackWave,
                        onOpenArtist = onArtistClick,
                        onGetCachedArtistBrief = onGetCachedArtistBrief,
                        onFetchArtistBrief = onFetchArtistBrief,
                        onOpenEqualizer = onOpenSoundSettings,
                        onOpenSleepTimer = onOpenSleepTimer,
                        onShareTrack = onShareTrack,
                        onAddToPlaylist = { showTrackMenu = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // -----------------------------------------------------------------
        // 3. Top Frosted HUD Bar
        // -----------------------------------------------------------------
        val showDesktopSyncButton = shouldShowDesktopFullscreenSyncButton(
            cloudSync = cloudSync,
            showDevicesPopup = showDevicesPopup,
        )
        val remoteActiveDevice = cloudSync.activeDevice

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .hoverable(topHudInteraction)
                .graphicsLayer {
                    alpha = hudAlpha
                    translationY = topHudOffsetY.toPx()
                }
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Left: Close button + RemoteDeviceBannerStrip OR V2UpNextPill
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                V2GlassIconButton(
                    onClick = onClose,
                    icon = YaIconId.ArrowDown,
                    contentDescription = strings.close,
                    size = 40.dp,
                    iconSize = 20.dp,
                    isDarkStage = isDarkStage,
                    accentColor = accent,
                )

                if (cloudSync.isRemoteControlling && remoteActiveDevice != null) {
                    RemoteDeviceBannerStrip(
                        activeDevice = remoteActiveDevice,
                        onOpenDevices = { showDevicesPopup = true },
                        onSwitchHere = onTakeOverHere,
                        simultaneousPlaybackEnabled = cloudSync.simultaneousPlaybackEnabled,
                        onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                    )
                } else if (nextTrack != null && !isQueueVisible) {
                    V2UpNextPill(
                        nextTrack = nextTrack,
                        onClick = { toggleQueue() },
                        isDarkStage = isDarkStage,
                        accentColor = accent,
                    )
                }
            }

            // Right: Mode switcher + Lyrics + Queue + Info + Ynison Devices + More
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (settings.switcherStyle) {
                    FullscreenV2SwitcherStyle.Popover -> {
                        V2GlassPillButton(
                            onClick = { showStudioPopover = !showStudioPopover },
                            active = showStudioPopover,
                            isDarkStage = isDarkStage,
                            accentColor = accent,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            YaIcon(
                                icon = YaIconId.Settings,
                                size = 15.dp,
                                tint = if (showStudioPopover) accent else inkPrimary.copy(alpha = 0.92f),
                            )
                            Text(
                                text = strings.fsV2StudioTitle,
                                color = inkPrimary.copy(alpha = 0.94f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }

                    FullscreenV2SwitcherStyle.TopChips -> {
                        V2TopModeChipsRow(
                            settings = settings,
                            onSettingsChange = onSettingsChange,
                            accentColor = accent,
                            isDarkStage = isDarkStage,
                            modifier = Modifier.widthIn(max = 360.dp),
                        )
                    }
                }

                V2GlassIconButton(
                    onClick = { toggleLyrics() },
                    icon = YaIconId.Lyrics,
                    contentDescription = strings.lyrics,
                    size = 40.dp,
                    iconSize = 18.dp,
                    active = isLyricsVisible,
                    isDarkStage = isDarkStage,
                    accentColor = accent,
                )

                V2GlassIconButton(
                    onClick = { toggleQueue() },
                    icon = YaIconId.Queue,
                    contentDescription = strings.queue,
                    size = 40.dp,
                    iconSize = 18.dp,
                    active = isQueueVisible,
                    isDarkStage = isDarkStage,
                    accentColor = accent,
                )

                if (
                    settings.panelLayout == FullscreenV2PanelLayout.Sheet ||
                    settings.dockDensity == FullscreenV2DockDensity.Rich
                ) {
                    V2GlassIconButton(
                        onClick = { toggleInfo() },
                        icon = YaIconId.Info,
                        contentDescription = strings.fsV2TabInfo,
                        size = 40.dp,
                        iconSize = 18.dp,
                        active = isInfoVisible,
                        isDarkStage = isDarkStage,
                        accentColor = accent,
                    )
                }

                if (showDesktopSyncButton) {
                    val devicesAccent = cloudSync.isRemoteControlling ||
                        cloudSync.v1IncompatibleActiveDevice ||
                        cloudSync.connectionState == CloudSyncConnectionState.ProtocolV1Incompatible
                    Box {
                        V2GlassIconButton(
                            onClick = { showDevicesPopup = !showDevicesPopup },
                            size = 40.dp,
                            active = showDevicesPopup || devicesAccent,
                            isDarkStage = isDarkStage,
                            accentColor = accent,
                        ) {
                            Icon(
                                imageVector = YnisonIcons.Devices,
                                contentDescription = strings.ynisonDevicesButtonDesc,
                                tint = if (devicesAccent) accent else inkPrimary.copy(alpha = 0.92f),
                                modifier = Modifier.size(20.dp),
                            )
                            if (devicesAccent) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 7.dp, end = 7.dp)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(accent),
                                )
                            }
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
                        onClick = { if (track != null) showTrackMenu = !showTrackMenu },
                        icon = YaIconId.More,
                        contentDescription = strings.more,
                        size = 40.dp,
                        iconSize = 18.dp,
                        enabled = track != null,
                        active = showTrackMenu,
                        isDarkStage = isDarkStage,
                        accentColor = accent,
                    )
                    if (track != null) {
                        TrackDropdownMenu(
                            track = track,
                            expanded = showTrackMenu,
                            onDismiss = { showTrackMenu = false },
                            callbacks = resolvedTrackMenuCallbacks,
                            preferAbove = false,
                            horizontalAlignment = Alignment.End,
                        )
                    }
                }
            }
        }

        // -----------------------------------------------------------------
        // 4. Bottom Floating Glass Dock (Minimal / Balanced / Rich)
        // -----------------------------------------------------------------
        V2DesktopBottomDock(
            player = player,
            track = track,
            settings = settings,
            artworkState = artworkState,
            audioProfile = audioProfile,
            beatLevelProvider = beatLevelProvider,
            transitionStartFraction = transitionStartFraction,
            positionSecFlow = positionSecFlow,
            likedTrackIds = likedTrackIds,
            dislikedTrackIds = dislikedTrackIds,
            isLyricsCentered = isLyricsCentered,
            isDarkStage = isDarkStage,
            onTogglePlay = onTogglePlay,
            onPrev = onPrev,
            onNext = onNext,
            onSeek = onSeek,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onStartTrackWave = onStartTrackWave,
            onOpenSoundSettings = onOpenSoundSettings,
            onOpenSleepTimer = onOpenSleepTimer,
            onShareTrack = onShareTrack,
            onOpenAlbum = onOpenAlbum,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .hoverable(bottomHudInteraction)
                .graphicsLayer {
                    alpha = hudAlpha
                    translationY = bottomHudOffsetY.toPx()
                }
                .padding(horizontal = 24.dp, vertical = 20.dp),
        )

        // -----------------------------------------------------------------
        // 5. Studio Customization Popover (Click-Outside Dismiss)
        // -----------------------------------------------------------------
        if (showStudioPopover) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showStudioPopover = false },
                    ),
            ) {
                V2StudioCustomizationPopover(
                    settings = settings,
                    onSettingsChange = onSettingsChange,
                    onDismiss = { showStudioPopover = false },
                    accentColor = accent,
                    isDarkStage = isDarkStage,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 68.dp, end = 24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Stage Hero (FluidGlass Cover Hero vs. Cinematic Editorial Overlay)
// ---------------------------------------------------------------------------

@Composable
private fun V2DesktopStageHero(
    player: PlayerUiState,
    track: Track?,
    stageStyle: FullscreenV2StageStyle,
    fxMode: FullscreenV2FxMode,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    beatLevelProvider: () -> Float,
    videoClipUrl: String?,
    playerVideoClips: Boolean,
    offlineMode: Boolean,
    isDarkStage: Boolean,
    compact: Boolean,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = stageStyle,
        transitionSpec = {
            fadeIn(tween(340, easing = FastOutSlowInEasing))
                .togetherWith(fadeOut(tween(240)))
        },
        label = "v2StageHeroStyle",
        modifier = modifier,
    ) { style ->
        when (style) {
            FullscreenV2StageStyle.FluidGlass -> {
                V2DesktopCoverHero(
                    player = player,
                    track = track,
                    fxMode = fxMode,
                    artworkState = artworkState,
                    audioProfile = audioProfile,
                    beatLevelProvider = beatLevelProvider,
                    videoClipUrl = videoClipUrl,
                    playerVideoClips = playerVideoClips,
                    offlineMode = offlineMode,
                    isDarkStage = isDarkStage,
                    maxCoverSize = if (compact) 360.dp else 440.dp,
                    minCoverSize = if (compact) 220.dp else 300.dp,
                    coverCornerRadius = if (compact) 12.dp else 16.dp,
                    onOpenAlbum = onOpenAlbum,
                    onArtistClick = onArtistClick,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            FullscreenV2StageStyle.Cinematic -> {
                // Full-bleed cover/clip is already in V2BackdropLayer; center stays open and dramatic.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 40.dp, vertical = 16.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    V2CinematicEditorialInfo(
                        player = player,
                        track = track,
                        fxMode = fxMode,
                        accentColor = artworkState.readableAccent,
                        audioProfile = audioProfile,
                        onOpenAlbum = onOpenAlbum,
                        onArtistClick = onArtistClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun V2DesktopCoverHero(
    player: PlayerUiState,
    track: Track?,
    fxMode: FullscreenV2FxMode,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    beatLevelProvider: () -> Float,
    videoClipUrl: String?,
    playerVideoClips: Boolean,
    offlineMode: Boolean,
    allowVideoClip: Boolean = true,
    isDarkStage: Boolean,
    maxCoverSize: Dp,
    minCoverSize: Dp,
    coverCornerRadius: Dp = 16.dp,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val accent = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val reservedMetaHeight = 148.dp
        val availableWidth = (maxWidth - 48.dp).coerceAtLeast(96.dp)
        val availableHeight = (maxHeight - reservedMetaHeight).coerceAtLeast(96.dp)
        val coverSize = minOf(availableWidth, availableHeight)
            .coerceIn(96.dp, maxCoverSize.coerceAtLeast(minCoverSize.coerceAtMost(96.dp)))

        val effectiveClipUrl = if (
            allowVideoClip && videoClipUrl != null && playerVideoClips && !offlineMode && !lightMode
        ) {
            videoClipUrl
        } else {
            null
        }
        var nativeClipReady by remember(effectiveClipUrl) { mutableStateOf(false) }
        val clipFrame = rememberWaveClipFrame(
            videoUrl = effectiveClipUrl,
            playing = player.isPlaying && effectiveClipUrl != null,
        )
        val hasClipVisual = effectiveClipUrl != null && (clipFrame != null || nativeClipReady)
        val clipAlpha by animateFloatAsState(
            targetValue = if (hasClipVisual && player.isPlaying) 1f else 0f,
            animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
            label = "v2CoverClipAlpha",
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(coverSize),
            ) {
                if (fxMode == FullscreenV2FxMode.Stage && !lightMode) {
                    V2StageAudioHalo(
                        fxMode = fxMode,
                        auraColors = artworkState.auraColors,
                        fallbackAccent = accent,
                        beatLevelProvider = beatLevelProvider,
                        isPlaying = player.isPlaying,
                        modifier = Modifier.size(coverSize * 1.38f),
                    )
                }

                AnimatedContent(
                    targetState = track?.id,
                    transitionSpec = {
                        (fadeIn(tween(340)) + scaleIn(
                            initialScale = 0.92f,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
                        )).togetherWith(
                            fadeOut(tween(220)) + scaleOut(targetScale = 0.95f, animationSpec = tween(220)),
                        )
                    },
                    label = "v2DesktopCoverTransition",
                ) { _ ->
                    val coverShape = RoundedCornerShape(coverCornerRadius)
                    val pausedScale by animateFloatAsState(
                        targetValue = if (player.isPlaying) 1f else 0.95f,
                        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
                        label = "v2CoverPausedScale",
                    )

                    Box(
                        modifier = Modifier
                            .size(coverSize)
                            .graphicsLayer {
                                val beatBoost = if (
                                    !lightMode &&
                                    player.isPlaying &&
                                    fxMode != FullscreenV2FxMode.Calm
                                ) {
                                    beatLevelProvider().coerceIn(0f, 1f) * 0.022f
                                } else {
                                    0f
                                }
                                val s = pausedScale + beatBoost
                                scaleX = s
                                scaleY = s
                            }
                            .shadow(
                                elevation = 20.dp,
                                shape = coverShape,
                                ambientColor = Color.Black.copy(alpha = 0.45f),
                                spotColor = Color.Black.copy(alpha = 0.55f),
                            )
                            .clip(coverShape)
                            .background(YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover),
                    ) {
                        val heroBitmap = artworkState.heroBitmap
                        if (heroBitmap != null) {
                            Image(
                                bitmap = heroBitmap,
                                contentDescription = track?.title,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CoverImage(
                                url = track?.cover,
                                size = coverSize,
                                cornerRadius = coverCornerRadius,
                                requestPx = 800,
                            )
                        }

                        if (effectiveClipUrl != null) {
                            val handledNatively = WaveClipVideoSurface(
                                videoUrl = effectiveClipUrl,
                                playing = player.isPlaying,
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
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Track title + version + badges
            V2DesktopTrackTitleAndArtists(
                track = track,
                maxWidth = (coverSize + 80.dp).coerceAtMost(560.dp),
                centered = true,
                titleSizeSp = 24f,
                artistSizeSp = 15f,
                inkPrimary = inkPrimary,
                useDropShadow = false,
                onOpenAlbum = onOpenAlbum,
                onArtistClick = onArtistClick,
            )

            // Optional quality / BPM telemetry pill
            val formatBadge = visibleV2FormatLabel(player.formatLabel)
            val showFormat = formatBadge != null
            val showBpm = fxMode == FullscreenV2FxMode.Stage
            if (showFormat || showBpm) {
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (formatBadge != null) {
                        V2FormatBadgePill(
                            label = formatBadge,
                            accentColor = accent,
                            isDarkStage = isDarkStage,
                        )
                    }
                    if (showBpm) {
                        V2BpmTelemetryBadge(
                            visible = true,
                            isPlaying = player.isPlaying,
                            accentColor = accent,
                            fallbackBpm = audioProfile?.bpm,
                            isDarkStage = isDarkStage,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun V2CinematicEditorialInfo(
    player: PlayerUiState,
    track: Track?,
    fxMode: FullscreenV2FxMode,
    accentColor: Color,
    audioProfile: TrackAudioProfile?,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier.widthIn(max = 680.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val formatBadge = visibleV2FormatLabel(player.formatLabel)
        if (formatBadge != null || fxMode == FullscreenV2FxMode.Stage) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (formatBadge != null) {
                    V2FormatBadgePill(
                        label = formatBadge,
                        accentColor = accentColor,
                        isDarkStage = true,
                    )
                }
                if (fxMode == FullscreenV2FxMode.Stage) {
                    V2BpmTelemetryBadge(
                        visible = true,
                        isPlaying = player.isPlaying,
                        accentColor = accentColor,
                        fallbackBpm = audioProfile?.bpm,
                        isDarkStage = true,
                    )
                }
            }
        }

        V2DesktopTrackTitleAndArtists(
            track = track,
            maxWidth = 680.dp,
            centered = false,
            titleSizeSp = 36f,
            artistSizeSp = 18f,
            inkPrimary = Color.White,
            useDropShadow = true,
            onOpenAlbum = onOpenAlbum,
            onArtistClick = onArtistClick,
        )
    }
}

@Composable
private fun V2DesktopTrackTitleAndArtists(
    track: Track?,
    maxWidth: Dp,
    centered: Boolean,
    titleSizeSp: Float,
    artistSizeSp: Float,
    inkPrimary: Color,
    useDropShadow: Boolean,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    val typo = YaWaveTheme.typography
    val titleInteraction = remember { MutableInteractionSource() }
    val titleHovered by titleInteraction.collectIsHoveredAsState()
    val albumId = track?.albumId?.takeIf { it.isNotBlank() }
    val hasAlbum = albumId != null
    val hasBadges = track?.explicit == true || (track != null && track.id in LocalSloplessAiTrackIds.current)
    val shadowStyle = if (useDropShadow) {
        TextStyle(
            shadow = Shadow(
                color = Color.Black.copy(alpha = 0.55f),
                offset = Offset(0f, 2f),
                blurRadius = 14f,
            ),
        )
    } else {
        TextStyle.Default
    }

    Column(
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TrackTitleVersionRow(
            modifier = Modifier.widthIn(max = maxWidth),
            spacing = 6.dp,
            title = {
                Text(
                    text = track?.title ?: "",
                    color = inkPrimary,
                    fontFamily = typo.headlineFontFamily,
                    fontSize = titleSizeSp.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (hasAlbum && titleHovered) TextDecoration.Underline else TextDecoration.None,
                    style = shadowStyle,
                    modifier = Modifier
                        .hoverable(titleInteraction)
                        .then(
                            if (albumId != null && track != null) {
                                Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { onOpenAlbum(albumId, track.albumTitle) }
                            } else {
                                Modifier
                            },
                        ),
                )
            },
            version = if (track?.version?.isNotBlank() == true) {
                {
                    Text(
                        text = track.version,
                        color = inkPrimary.copy(alpha = 0.58f),
                        fontFamily = typo.headlineFontFamily,
                        fontSize = (titleSizeSp * 0.85f).sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = shadowStyle,
                    )
                }
            } else {
                null
            },
            trailing = if (hasBadges && track != null) {
                {
                    if (track.explicit) {
                        ExplicitMark(tint = inkPrimary.copy(alpha = 0.62f))
                    }
                    if (track.id in LocalSloplessAiTrackIds.current) {
                        AiBadge()
                    }
                }
            } else {
                null
            },
        )

        val artistAction = remember(track?.id, track?.artistList) { resolveTrackArtistClick(track) }
        var artistPickerOpen by remember(track?.id) { mutableStateOf(false) }
        val artistInteraction = remember { MutableInteractionSource() }
        val artistHovered by artistInteraction.collectIsHoveredAsState()

        Box {
            Text(
                text = track?.artists ?: "",
                color = if (artistAction != ArtistClickAction.None && artistHovered) {
                    inkPrimary.copy(alpha = 0.96f)
                } else {
                    inkPrimary.copy(alpha = 0.72f)
                },
                fontSize = artistSizeSp.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                textDecoration = if (artistAction != ArtistClickAction.None && artistHovered) {
                    TextDecoration.Underline
                } else {
                    TextDecoration.None
                },
                style = shadowStyle,
                modifier = Modifier
                    .widthIn(max = maxWidth)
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
                    horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Isolated Position-Collecting Slots (Prevents 16ms Full-Screen Recompositions)
// ---------------------------------------------------------------------------

@Composable
private fun V2DesktopSeekBarSlot(
    positionSecFlow: StateFlow<Float>,
    durationSec: Float,
    audioProfile: TrackAudioProfile?,
    trackId: String,
    fxMode: FullscreenV2FxMode,
    accentColor: Color,
    transitionStartFraction: Float?,
    isPlaying: Boolean,
    beatLevelProvider: () -> Float,
    isDarkStage: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val positionSec by positionSecFlow.collectAsState()
    V2WaveformSeekBar(
        positionSec = positionSec,
        durationSec = durationSec,
        audioProfile = audioProfile,
        trackId = trackId,
        fxMode = fxMode,
        accentColor = accentColor,
        transitionStartFraction = transitionStartFraction,
        isPlaying = isPlaying,
        beatLevelProvider = beatLevelProvider,
        onSeek = onSeek,
        barCount = 72,
        isDarkStage = isDarkStage,
        modifier = modifier,
    )
}

@Composable
private fun V2DesktopLyricsSlot(
    player: PlayerUiState,
    positionSecFlow: StateFlow<Float>,
    fxMode: FullscreenV2FxMode,
    accentColor: Color,
    beatLevelProvider: () -> Float,
    centered: Boolean,
    isDarkStage: Boolean,
    onSeekSec: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val positionSecState = positionSecFlow.collectAsState()
    V2LyricsCanvas(
        lyrics = player.lyrics,
        lyricsLoading = player.lyricsLoading,
        trackId = player.currentTrack?.id,
        positionSec = 0f,
        isPlaying = player.isPlaying,
        fxMode = fxMode,
        accentColor = accentColor,
        beatLevelProvider = beatLevelProvider,
        centered = centered,
        isDarkStage = isDarkStage,
        onSeekSec = onSeekSec,
        positionSecProvider = { positionSecState.value },
        modifier = modifier,
    )
}

// ---------------------------------------------------------------------------
// Bottom Floating Glass Dock (Minimal / Balanced / Rich)
// ---------------------------------------------------------------------------

@Composable
private fun V2DesktopBottomDock(
    player: PlayerUiState,
    track: Track?,
    settings: FullscreenV2Settings,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    beatLevelProvider: () -> Float,
    transitionStartFraction: Float?,
    positionSecFlow: StateFlow<Float>,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    isLyricsCentered: Boolean,
    isDarkStage: Boolean,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onOpenSoundSettings: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val accent = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val inkMuted = if (isDarkStage) Color.White.copy(alpha = 0.66f) else YaWaveTheme.colors.controlsColorPrimaryTextEnabled
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    val formatBadge = visibleV2FormatLabel(player.formatLabel)
    val canShuffle = player.queue.size > 1 && !player.isWaveQueue

    val dockMaxWidth = if (settings.dockDensity == FullscreenV2DockDensity.Minimal) 560.dp else 880.dp
    val dockShape = RoundedCornerShape(20.dp)
    val dockSurfaceBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover.copy(
        alpha = if (isDarkStage) 0.82f else 0.90f,
    )
    val showMiniTrackIdentity = track != null && (
        isLyricsCentered ||
            (settings.stageStyle == FullscreenV2StageStyle.Cinematic && settings.dockDensity != FullscreenV2DockDensity.Minimal)
    )

    V2GlassSurface(
        shape = dockShape,
        isDarkStage = isDarkStage,
        accentColor = accent,
        modifier = modifier
            .widthIn(max = dockMaxWidth)
            .fillMaxWidth()
            .background(
                color = dockSurfaceBg,
                shape = dockShape,
            )
            .animateContentSize(animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val showFormatPillInDock = maxWidth >= 760.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            // In Minimal + centered lyrics: compact header line so track remains identifiable
            if (settings.dockDensity == FullscreenV2DockDensity.Minimal && isLyricsCentered && track != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CoverImage(
                        url = track.cover,
                        size = 24.dp,
                        cornerRadius = 6.dp,
                        requestPx = 96,
                    )
                    Text(
                        text = if (track.artists.isNotBlank()) "${track.title} — ${track.artists}" else track.title,
                        fontFamily = YaWaveTheme.typography.headlineFontFamily,
                        color = inkPrimary.copy(alpha = 0.90f),
                        fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Isolated 72-bar waveform / capsule seekbar
            V2DesktopSeekBarSlot(
                positionSecFlow = positionSecFlow,
                durationSec = player.durationSec,
                audioProfile = audioProfile,
                trackId = track?.id ?: "",
                fxMode = settings.fxMode,
                accentColor = accent,
                transitionStartFraction = transitionStartFraction,
                isPlaying = player.isPlaying,
                beatLevelProvider = beatLevelProvider,
                isDarkStage = isDarkStage,
                onSeek = onSeek,
            )

            // Primary Transport Row
            when (settings.dockDensity) {
                FullscreenV2DockDensity.Minimal -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Spacer(Modifier.weight(1f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (canShuffle) {
                                V2GlassIconButton(
                                    onClick = onToggleShuffle,
                                    icon = YaIconId.Shuffle,
                                    contentDescription = strings.shuffle,
                                    size = 36.dp,
                                    iconSize = 16.dp,
                                    active = player.shuffle,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    showBackground = false,
                                )
                            } else {
                                Spacer(Modifier.size(36.dp))
                            }
                            V2GlassIconButton(
                                onClick = onPrev,
                                icon = YaIconId.Prev,
                                contentDescription = strings.back,
                                size = 40.dp,
                                iconSize = 18.dp,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                            V2DockPlayPauseButton(
                                isPlaying = player.isPlaying,
                                onClick = onTogglePlay,
                            )
                            V2GlassIconButton(
                                onClick = onNext,
                                icon = YaIconId.Next,
                                contentDescription = strings.next,
                                size = 40.dp,
                                iconSize = 18.dp,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                            V2GlassIconButton(
                                onClick = onCycleRepeat,
                                icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                                contentDescription = strings.repeat,
                                size = 36.dp,
                                iconSize = 16.dp,
                                active = player.repeatMode != RepeatMode.Off,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                        }
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            V2GlassIconButton(
                                onClick = { if (track != null) onToggleLike(track) },
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                contentDescription = if (isLiked) strings.unlike else strings.like,
                                size = 38.dp,
                                iconSize = 18.dp,
                                enabled = track != null,
                                active = isLiked,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                        }
                    }
                }

                FullscreenV2DockDensity.Balanced, FullscreenV2DockDensity.Rich -> {
                    val isRich = settings.dockDensity == FullscreenV2DockDensity.Rich
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Left zone: mini cover + title/artist (when lyrics centered or Cinematic) or format badge
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (showMiniTrackIdentity && track != null) {
                                val albumId = track.albumId?.takeIf { it.isNotBlank() }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .then(
                                            if (albumId != null) {
                                                Modifier
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable { onOpenAlbum(albumId, track.albumTitle) }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(end = 4.dp),
                                ) {
                                    CoverImage(
                                        url = track.cover,
                                        size = 38.dp,
                                        cornerRadius = 8.dp,
                                        requestPx = 120,
                                    )
                                    Column(
                                        modifier = Modifier.widthIn(max = 176.dp),
                                        verticalArrangement = Arrangement.spacedBy(1.dp),
                                    ) {
                                        Text(
                                            text = track.title,
                                            fontFamily = YaWaveTheme.typography.headlineFontFamily,
                                            color = inkPrimary,
                                            fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (track.artists.isNotBlank()) {
                                            Text(
                                                text = track.artists,
                                                color = inkMuted,
                                                fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            } else if (showFormatPillInDock && formatBadge != null) {
                                V2FormatBadgePill(
                                    label = formatBadge,
                                    accentColor = accent,
                                    isDarkStage = isDarkStage,
                                )
                            }
                        }

                        // Center zone: strictly symmetric 2 + 1 + 2 (Shuffle/Spacer + Prev + Play/Pause + Next + Repeat)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (canShuffle) {
                                V2GlassIconButton(
                                    onClick = onToggleShuffle,
                                    icon = YaIconId.Shuffle,
                                    contentDescription = strings.shuffle,
                                    size = 36.dp,
                                    iconSize = 16.dp,
                                    active = player.shuffle,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    showBackground = false,
                                )
                            } else {
                                Spacer(Modifier.size(36.dp))
                            }
                            V2GlassIconButton(
                                onClick = onPrev,
                                icon = YaIconId.Prev,
                                contentDescription = strings.back,
                                size = 40.dp,
                                iconSize = 18.dp,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                            V2DockPlayPauseButton(
                                isPlaying = player.isPlaying,
                                onClick = onTogglePlay,
                            )
                            V2GlassIconButton(
                                onClick = onNext,
                                icon = YaIconId.Next,
                                contentDescription = strings.next,
                                size = 40.dp,
                                iconSize = 18.dp,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                            V2GlassIconButton(
                                onClick = onCycleRepeat,
                                icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                                contentDescription = strings.repeat,
                                size = 36.dp,
                                iconSize = 16.dp,
                                active = player.repeatMode != RepeatMode.Off,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                        }

                        // Right zone: optional format pill (if left shows mini cover) + Dislike/Like + compact inline Volume
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        ) {
                            if (showFormatPillInDock && showMiniTrackIdentity && !isRich && formatBadge != null) {
                                V2FormatBadgePill(
                                    label = formatBadge,
                                    accentColor = accent,
                                    isDarkStage = isDarkStage,
                                )
                            }
                            if (isRich) {
                                V2GlassIconButton(
                                    onClick = { if (track != null) onToggleDislike(track) },
                                    icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                                    contentDescription = strings.dislike,
                                    size = 36.dp,
                                    iconSize = 16.dp,
                                    enabled = track != null,
                                    active = isDisliked,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    showBackground = false,
                                )
                            }
                            V2GlassIconButton(
                                onClick = { if (track != null) onToggleLike(track) },
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                contentDescription = if (isLiked) strings.unlike else strings.like,
                                size = 36.dp,
                                iconSize = 16.dp,
                                enabled = track != null,
                                active = isLiked,
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                                showBackground = false,
                            )
                            V2DesktopVolumeControl(
                                volume = player.volume,
                                muted = player.muted,
                                accentColor = accent,
                                isDarkStage = isDarkStage,
                                onVolumeChange = onVolumeChange,
                                onToggleMute = onToggleMute,
                            )
                        }
                    }

                    // Rich Density Secondary Media Deck Row
                    if (isRich) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                                ),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                V2BpmTelemetryBadge(
                                    visible = true,
                                    isPlaying = player.isPlaying,
                                    accentColor = accent,
                                    fallbackBpm = audioProfile?.bpm,
                                    isDarkStage = isDarkStage,
                                )
                                if (showMiniTrackIdentity && formatBadge != null) {
                                    V2FormatBadgePill(
                                        label = formatBadge,
                                        accentColor = accent,
                                        isDarkStage = isDarkStage,
                                    )
                                }
                                if (track != null) {
                                    V2GlassPillButton(
                                        onClick = { onStartTrackWave(track) },
                                        active = true,
                                        isDarkStage = isDarkStage,
                                        accentColor = accent,
                                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                    ) {
                                        YaIcon(
                                            icon = YaIconId.Vibe,
                                            size = 14.dp,
                                            tint = inkPrimary,
                                        )
                                        Text(
                                            text = strings.fsV2TrackWave,
                                            color = inkPrimary,
                                            fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                V2GlassPillButton(
                                    onClick = onOpenSoundSettings,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    V2EqualizerIcon(tint = inkPrimary.copy(alpha = 0.90f), size = 14.dp)
                                    Text(
                                        text = strings.equalizer,
                                        color = inkPrimary.copy(alpha = 0.90f),
                                        fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }

                                val sleepActive = player.sleepTimerEndOfTrack || player.sleepTimerRemainingSec != null
                                val sleepLabel = when {
                                    player.sleepTimerRemainingSec != null -> Fmt.mmss(player.sleepTimerRemainingSec.toFloat())
                                    player.sleepTimerEndOfTrack -> strings.sleepTimerEndOfTrack
                                    else -> strings.sleepTimer
                                }
                                V2GlassPillButton(
                                    onClick = onOpenSleepTimer,
                                    active = sleepActive,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    V2StopwatchIcon(
                                        tint = if (sleepActive) accent else inkPrimary.copy(alpha = 0.90f),
                                        size = 14.dp,
                                    )
                                    Text(
                                        text = sleepLabel,
                                        color = if (sleepActive) accent else inkPrimary.copy(alpha = 0.90f),
                                        fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                        fontWeight = if (sleepActive) FontWeight.SemiBold else FontWeight.Medium,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                        maxLines = 1,
                                    )
                                }

                                V2GlassPillButton(
                                    onClick = { if (track != null) onShareTrack(track) },
                                    enabled = track != null,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    YaIcon(
                                        icon = YaIconId.Share,
                                        size = 14.dp,
                                        tint = inkPrimary.copy(alpha = 0.90f),
                                    )
                                    Text(
                                        text = strings.share,
                                        color = inkPrimary.copy(alpha = 0.90f),
                                        fontSize = YaWaveTheme.typography.fontSizeLabelXs,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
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
}

@Composable
private fun V2DockPlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.92f
            isHovered -> 1.05f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "v2PlayBtnScale",
    )
    val bgColor = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled
    val iconTint = YaWaveTheme.colors.controlsColorPrimaryOnDefaultEnabled

    Box(
        modifier = Modifier
            .size(50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bgColor)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = {
                (fadeIn(tween(140)) + scaleIn(initialScale = 0.78f, animationSpec = tween(140)))
                    .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.78f, animationSpec = tween(120)))
            },
            label = "v2PlayPauseIcon",
        ) { playing ->
            YaIcon(
                icon = if (playing) YaIconId.Pause else YaIconId.Play,
                size = 22.dp,
                tint = iconTint,
            )
        }
    }
}

@Composable
private fun V2DesktopVolumeControl(
    volume: Float,
    muted: Boolean,
    accentColor: Color,
    isDarkStage: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val effectiveVol = if (muted) 0f else volume.coerceIn(0f, 1f)
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val trackUnfilled = if (isDarkStage) Color.White.copy(alpha = 0.22f) else inkPrimary.copy(alpha = 0.18f)
    val sliderInteraction = remember { MutableInteractionSource() }
    val isHovered by sliderInteraction.collectIsHoveredAsState()
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val fillColor = if (isHovered) {
        accentColor
    } else if (isDarkStage) {
        Color.White.copy(alpha = 0.85f)
    } else {
        inkPrimary.copy(alpha = 0.85f)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        V2GlassIconButton(
            onClick = onToggleMute,
            icon = if (muted || effectiveVol <= 0.001f) YaIconId.VolumeOff else YaIconId.Volume,
            contentDescription = strings.volume,
            size = 34.dp,
            iconSize = 16.dp,
            active = muted,
            isDarkStage = isDarkStage,
            accentColor = accentColor,
            showBackground = false,
        )

        Box(
            modifier = Modifier
                .width(88.dp)
                .height(24.dp)
                .hoverable(sliderInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        currentOnVolumeChange((down.position.x / w).coerceIn(0f, 1f))
                        down.consume()

                        val pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            currentOnVolumeChange((change.position.x / w).coerceIn(0f, 1f))
                            change.consume()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val cy = size.height * 0.5f
                val h = 4.dp.toPx()
                val halfH = h * 0.5f
                val corner = CornerRadius(halfH, halfH)

                drawRoundRect(
                    color = trackUnfilled,
                    topLeft = Offset(0f, cy - halfH),
                    size = Size(w, h),
                    cornerRadius = corner,
                )

                val activeW = (w * effectiveVol).coerceIn(0f, w)
                if (activeW > 0.5f) {
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(0f, cy - halfH),
                        size = Size(activeW, h),
                        cornerRadius = corner,
                    )
                }

                if (isHovered) {
                    drawCircle(
                        color = inkPrimary,
                        radius = 5.dp.toPx(),
                        center = Offset(
                            activeW.coerceIn(5.dp.toPx(), (w - 5.dp.toPx()).coerceAtLeast(5.dp.toPx())),
                            cy,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun V2FormatBadgePill(
    label: String,
    accentColor: Color,
    isDarkStage: Boolean,
    modifier: Modifier = Modifier,
) {
    V2GlassSurface(
        shape = RoundedCornerShape(999.dp),
        isDarkStage = isDarkStage,
        highlighted = true,
        accentColor = accentColor,
        modifier = modifier,
    ) {
        Text(
            text = label,
            color = accentColor,
            fontSize = YaWaveTheme.typography.fontSizeLabelXs,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

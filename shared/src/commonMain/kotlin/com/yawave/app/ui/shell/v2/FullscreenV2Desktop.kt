package com.yawave.app.ui.shell.v2

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import com.yawave.app.ui.components.computeBeatCoverScale
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.MiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.RemoteDeviceBannerStrip
import com.yawave.app.ui.shell.YnisonDevicesPopup
import com.yawave.app.ui.shell.evaluateMiniPlayerCoverSpin
import com.yawave.app.ui.shell.hasAvailableLyricsContent
import com.yawave.app.ui.shell.resolveMiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.shouldShowDesktopFullscreenSyncButton
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Desktop Fullscreen Player V2 view.
 * Renders the top frosted HUD bar, unified animated stage (supporting FluidGlass / Cinematic
 * stage styles, split & fullscreen lyrics), sliding right frosted-glass Queue/Info drawer,
 * and floating cover-harmonized glass bottom dock (`Minimal`, `Balanced`, `Rich`) with
 * idle HUD auto-hide across all modes.
 */
@Composable
internal fun FullscreenV2DesktopView(
    player: PlayerUiState,
    settings: FullscreenV2Settings,
    onSettingsChange: (FullscreenV2Settings) -> Unit,
    artworkState: V2ArtworkState,
    audioProfile: TrackAudioProfile?,
    coverShake: Boolean = false,
    beatPulseEnabled: Boolean = true,
    fullscreenCoverSpinEnabled: Boolean = false,
    pulseSharpness: Int = 55,
    beatLevelProvider: () -> Float,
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
    val lightMode = LocalLightMode.current
    val track = player.currentTrack
    val isCinematic = settings.stageStyle == FullscreenV2StageStyle.Cinematic
    val isDarkStage = artworkState.isDarkBackdrop || isCinematic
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

    // 3D cover spin direction hint triggered by dock Prev/Next buttons
    var pendingPosterSpinDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
    LaunchedEffect(pendingPosterSpinDir) {
        if (pendingPosterSpinDir != null) {
            delay(1200L)
            pendingPosterSpinDir = null
        }
    }

    // Overlay & panel states
    var showStudioPopover by remember { mutableStateOf(false) }
    var showTrackMenu by remember { mutableStateOf(false) }
    var showDevicesPopup by remember { mutableStateOf(false) }
    var activeSheetTab by remember { mutableStateOf(FullscreenV2SheetTab.Queue) }
    var drawerOpen by remember { mutableStateOf(false) }

    // Synchronize local drawer/tab state with PlayerSidePanel
    LaunchedEffect(player.sidePanel) {
        when (player.sidePanel) {
            PlayerSidePanel.Queue -> {
                activeSheetTab = FullscreenV2SheetTab.Queue
                drawerOpen = true
            }
            PlayerSidePanel.Lyrics -> {
                drawerOpen = false
            }
            PlayerSidePanel.None, PlayerSidePanel.Similar -> {
                if (activeSheetTab != FullscreenV2SheetTab.Info) {
                    drawerOpen = false
                }
            }
        }
    }

    val isLyricsVisible = player.sidePanel == PlayerSidePanel.Lyrics
    val isSplitLyrics = isLyricsVisible && !settings.lyricsFullscreen
    val isFullscreenLyrics = isLyricsVisible && settings.lyricsFullscreen
    val isRightDrawerOpen = drawerOpen || player.sidePanel == PlayerSidePanel.Queue
    val isQueueVisible = isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Queue
    val isInfoVisible = isRightDrawerOpen && activeSheetTab == FullscreenV2SheetTab.Info

    val hasLyrics = hasAvailableLyricsContent(player.lyrics)
    val lyricsButtonEnabled = track != null && (hasLyrics || player.lyricsLoading || isLyricsVisible)

    fun selectSidePanelIdempotent(target: PlayerSidePanel) {
        if (player.sidePanel != target) {
            onSelectSidePanel(target)
        }
    }

    fun toggleLyrics() {
        if (!lyricsButtonEnabled && !isLyricsVisible) return
        drawerOpen = false
        val next = if (player.sidePanel == PlayerSidePanel.Lyrics) {
            PlayerSidePanel.None
        } else {
            PlayerSidePanel.Lyrics
        }
        selectSidePanelIdempotent(next)
    }

    fun toggleQueue() {
        if (isQueueVisible) {
            drawerOpen = false
            selectSidePanelIdempotent(PlayerSidePanel.None)
        } else {
            activeSheetTab = FullscreenV2SheetTab.Queue
            drawerOpen = true
            selectSidePanelIdempotent(PlayerSidePanel.Queue)
        }
    }

    fun toggleInfo() {
        if (isInfoVisible) {
            drawerOpen = false
            selectSidePanelIdempotent(PlayerSidePanel.None)
        } else {
            activeSheetTab = FullscreenV2SheetTab.Info
            drawerOpen = true
            if (player.sidePanel == PlayerSidePanel.Queue) {
                selectSidePanelIdempotent(PlayerSidePanel.None)
            }
        }
    }

    fun closeDrawer() {
        drawerOpen = false
        if (player.sidePanel == PlayerSidePanel.Queue) {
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

    // HUD Auto-Hide across ALL modes (including while lyrics are open)
    var isIdle by remember { mutableStateOf(false) }
    var lastInteractionEpoch by remember { mutableLongStateOf(0L) }
    var lastBumpMark by remember { mutableStateOf(TimeSource.Monotonic.markNow()) }

    val topHudInteraction = remember { MutableInteractionSource() }
    val bottomHudInteraction = remember { MutableInteractionSource() }
    val isPointerOverTopHud by topHudInteraction.collectIsHoveredAsState()
    val isPointerOverBottomHud by bottomHudInteraction.collectIsHoveredAsState()
    val isPointerOverHud = isPointerOverTopHud || isPointerOverBottomHud

    val hasOpenOverlay = showStudioPopover || showTrackMenu || showDevicesPopup || isRightDrawerOpen || externalOverlayOpen

    LaunchedEffect(
        lastInteractionEpoch,
        player.isPlaying,
        hasOpenOverlay,
        isPointerOverHud,
    ) {
        isIdle = false
        if (player.isPlaying && !hasOpenOverlay && !isPointerOverHud) {
            delay(4000L)
            isIdle = true
        }
    }

    val shouldHideHud = shouldAutoHideV2DesktopHud(
        isPlaying = player.isPlaying,
        isIdle = isIdle,
        hasOpenOverlay = hasOpenOverlay,
        isPointerOverHud = isPointerOverHud,
    )

    val hudAlpha by animateFloatAsState(
        targetValue = if (shouldHideHud) 0f else 1f,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2DesktopHudAlpha",
    )
    val topHudOffsetY by animateDpAsState(
        targetValue = if (shouldHideHud) (-16).dp else 0.dp,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2TopHudOffset",
    )
    val bottomHudOffsetY by animateDpAsState(
        targetValue = if (shouldHideHud) 24.dp else 0.dp,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2BottomHudOffset",
    )

    val dockReservedBottom = when (settings.dockDensity) {
        FullscreenV2DockDensity.Minimal -> 98.dp
        FullscreenV2DockDensity.Balanced -> 104.dp
        FullscreenV2DockDensity.Rich -> 140.dp
    }
    val stageTopPad by animateDpAsState(
        targetValue = if (shouldHideHud) 18.dp else 64.dp,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2StageTopPad",
    )
    val stageBottomPad by animateDpAsState(
        targetValue = if (shouldHideHud) 20.dp else dockReservedBottom,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "v2StageBottomPad",
    )
    val drawerWidth = 380.dp
    val drawerEndPadding by animateDpAsState(
        targetValue = if (isRightDrawerOpen) drawerWidth + 24.dp else 0.dp,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "v2DrawerEndPadding",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                var lastPointerPos: Offset? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val shouldWake = when (event.type) {
                            PointerEventType.Move -> {
                                val pos = event.changes.firstOrNull()?.position
                                if (pos != null && (lastPointerPos == null || (pos - lastPointerPos!!).getDistance() > 3f)) {
                                    lastPointerPos = pos
                                    true
                                } else {
                                    false
                                }
                            }
                            PointerEventType.Press, PointerEventType.Scroll -> true
                            else -> false
                        }
                        if (shouldWake && (isIdle || lastBumpMark.elapsedNow().inWholeMilliseconds >= 250L)) {
                            isIdle = false
                            lastBumpMark = TimeSource.Monotonic.markNow()
                            lastInteractionEpoch++
                        }
                    }
                }
            },
    ) {
        // -----------------------------------------------------------------
        // 1. Unified Animated Main Stage
        // -----------------------------------------------------------------
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = stageTopPad,
                    bottom = stageBottomPad,
                    end = drawerEndPadding,
                ),
        ) {
            val stageW = maxWidth
            val stageH = maxHeight
            val splitHorizontalPad = 32.dp
            val splitGap = 28.dp
            val splitInnerW = (stageW - splitHorizontalPad * 2 - splitGap).coerceAtLeast(0.dp)
            val splitLeftW = splitInnerW * 0.42f
            val splitRightW = splitInnerW * 0.58f

            val reservedMetaHeight = 112.dp
            val maxCoverH = (stageH - reservedMetaHeight).coerceAtLeast(96.dp)
            val centeredMaxCover = if (isRightDrawerOpen) 420.dp else 520.dp
            val centeredTargetCover = minOf((stageW - 96.dp).coerceAtLeast(96.dp), maxCoverH)
                .coerceIn(96.dp, centeredMaxCover)
            val splitTargetCover = minOf((splitLeftW - 36.dp).coerceAtLeast(96.dp), maxCoverH)
                .coerceIn(96.dp, 420.dp)

            val heroCoverSize by animateDpAsState(
                targetValue = if (isSplitLyrics) splitTargetCover else centeredTargetCover,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 420, easing = FastOutSlowInEasing),
                label = "v2HeroCoverSize",
            )
            val heroCoverCorner by animateDpAsState(
                targetValue = when {
                    isSplitLyrics -> 12.dp
                    isRightDrawerOpen -> 12.dp
                    else -> 16.dp
                },
                animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "v2HeroCoverCorner",
            )
            val heroTargetOffsetX = if (isSplitLyrics) {
                (splitHorizontalPad + splitLeftW / 2f) - (stageW / 2f)
            } else {
                0.dp
            }
            val heroOffsetX by animateDpAsState(
                targetValue = heroTargetOffsetX,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 420, easing = FastOutSlowInEasing),
                label = "v2HeroOffsetX",
            )
            val heroMaxWidth by animateDpAsState(
                targetValue = if (isSplitLyrics) {
                    splitLeftW.coerceAtLeast(160.dp)
                } else {
                    (stageW - 48.dp).coerceIn(220.dp, 620.dp)
                },
                animationSpec = if (lightMode) snap() else tween(durationMillis = 420, easing = FastOutSlowInEasing),
                label = "v2HeroMaxWidth",
            )

            val showCoverHero = !isFullscreenLyrics && (!isCinematic || isSplitLyrics)
            val heroAlpha by animateFloatAsState(
                targetValue = if (showCoverHero) 1f else 0f,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 320, easing = FastOutSlowInEasing),
                label = "v2HeroAlpha",
            )
            val heroScale by animateFloatAsState(
                targetValue = if (showCoverHero) 1f else 0.94f,
                animationSpec = if (lightMode) snap() else tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "v2HeroScale",
            )

            // Floating Cover Hero (glides smoothly between Center and Split Left)
            V2DesktopCoverHero(
                player = player,
                track = track,
                artworkState = artworkState,
                coverShake = coverShake,
                beatPulseEnabled = beatPulseEnabled,
                fullscreenCoverSpinEnabled = fullscreenCoverSpinEnabled,
                pulseSharpness = pulseSharpness,
                beatLevelProvider = beatLevelProvider,
                pendingSpinDir = pendingPosterSpinDir,
                onConsumePendingSpinDir = { pendingPosterSpinDir = null },
                isDarkStage = isDarkStage,
                coverSize = heroCoverSize,
                coverCornerRadius = heroCoverCorner,
                maxMetaWidth = heroMaxWidth,
                isSplit = isSplitLyrics,
                interactive = showCoverHero,
                onOpenAlbum = onOpenAlbum,
                onArtistClick = onArtistClick,
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = heroMaxWidth)
                    .offset { IntOffset(heroOffsetX.roundToPx(), 0) }
                    .graphicsLayer {
                        alpha = heroAlpha
                        scaleX = heroScale
                        scaleY = heroScale
                    },
            )

            // Cinematic Editorial Info (bottom-left when Cinematic and lyrics are closed)
            AnimatedVisibility(
                visible = isCinematic && !isLyricsVisible,
                enter = if (lightMode) EnterTransition.None else fadeIn(tween(340, easing = FastOutSlowInEasing)) + slideInHorizontally(tween(380, easing = FastOutSlowInEasing)) { -it / 12 },
                exit = if (lightMode) ExitTransition.None else fadeOut(tween(220)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 40.dp, vertical = 12.dp),
            ) {
                V2CinematicEditorialInfo(
                    player = player,
                    track = track,
                    accentColor = accent,
                    onOpenAlbum = onOpenAlbum,
                    onArtistClick = onArtistClick,
                )
            }

            // Split Lyrics Panel (right ~58%)
            AnimatedVisibility(
                visible = isSplitLyrics,
                enter = if (lightMode) EnterTransition.None else fadeIn(tween(320)) + slideInHorizontally(tween(400, easing = FastOutSlowInEasing)) { it / 5 },
                exit = if (lightMode) ExitTransition.None else fadeOut(tween(200)) + slideOutHorizontally(tween(260)) { it / 5 },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = splitHorizontalPad, top = 8.dp, bottom = 8.dp)
                    .width(splitRightW)
                    .fillMaxHeight(),
            ) {
                V2DesktopLyricsSlot(
                    player = player,
                    positionSecFlow = positionSecFlow,
                    accentColor = accent,
                    beatLevelProvider = beatLevelProvider,
                    centered = false,
                    isDarkStage = isDarkStage,
                    onSeekSec = onSeekSec,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Fullscreen Centered Lyrics
            AnimatedVisibility(
                visible = isFullscreenLyrics,
                enter = if (lightMode) EnterTransition.None else fadeIn(tween(320)) + scaleIn(tween(360, easing = FastOutSlowInEasing), initialScale = 0.96f),
                exit = if (lightMode) ExitTransition.None else fadeOut(tween(180)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    V2DesktopLyricsSlot(
                        player = player,
                        positionSecFlow = positionSecFlow,
                        accentColor = accent,
                        beatLevelProvider = beatLevelProvider,
                        centered = true,
                        isDarkStage = isDarkStage,
                        onSeekSec = onSeekSec,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 900.dp),
                    )
                }
            }
        }

        // -----------------------------------------------------------------
        // 2. Sliding Right Frosted-Glass Drawer (Queue & Info)
        // -----------------------------------------------------------------
        val drawerTabs = listOf(
            FullscreenV2SheetTab.Queue,
            FullscreenV2SheetTab.Info,
        )
        val effectiveDrawerTab = if (activeSheetTab in drawerTabs) activeSheetTab else drawerTabs.first()

        AnimatedVisibility(
            visible = isRightDrawerOpen,
            enter = if (lightMode) EnterTransition.None else slideInHorizontally(
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                initialOffsetX = { it + 40 },
            ) + fadeIn(tween(240)),
            exit = if (lightMode) ExitTransition.None else slideOutHorizontally(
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
                tintColor = surfaceBg,
                contentAlignment = Alignment.TopStart,
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight(),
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
                                    selectSidePanelIdempotent(PlayerSidePanel.Queue)
                                }
                                FullscreenV2SheetTab.Info -> {
                                    if (player.sidePanel == PlayerSidePanel.Queue) {
                                        selectSidePanelIdempotent(PlayerSidePanel.None)
                                    }
                                }
                            }
                        },
                        likedTrackIds = likedTrackIds,
                        likedArtistIds = likedArtistIds,
                        audioProfile = audioProfile,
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
                .hoverable(topHudInteraction, enabled = !shouldHideHud)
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
                } else {
                    AnimatedVisibility(
                        visible = nextTrack != null && !isRightDrawerOpen,
                        enter = if (lightMode) EnterTransition.None else fadeIn(tween(200)),
                        exit = if (lightMode) ExitTransition.None else fadeOut(tween(160)),
                    ) {
                        if (nextTrack != null) {
                            V2UpNextPill(
                                nextTrack = nextTrack,
                                onClick = { toggleQueue() },
                                isDarkStage = isDarkStage,
                                accentColor = accent,
                            )
                        }
                    }
                }
            }

            // Right: Studio popover trigger + Lyrics + Queue + Info + Ynison Devices + More
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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

                V2GlassIconButton(
                    onClick = { toggleLyrics() },
                    icon = YaIconId.Lyrics,
                    contentDescription = strings.lyrics,
                    size = 40.dp,
                    iconSize = 18.dp,
                    enabled = lyricsButtonEnabled,
                    active = isLyricsVisible,
                    isDarkStage = isDarkStage,
                    accentColor = accent,
                    tint = when {
                        !lyricsButtonEnabled -> inkPrimary.copy(alpha = 0.38f)
                        isLyricsVisible -> accent
                        else -> inkPrimary.copy(alpha = 0.92f)
                    },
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
        // 4. Bottom Gradient Scrim + Harmonized Floating Glass Dock
        // -----------------------------------------------------------------
        if (isDarkStage) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(160.dp)
                    .graphicsLayer { alpha = hudAlpha }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.34f),
                            ),
                        ),
                    ),
            )
        }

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
            isFullscreenLyrics = isFullscreenLyrics,
            isDarkStage = isDarkStage,
            onTogglePlay = onTogglePlay,
            onPrev = {
                pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Right
                onPrev()
            },
            onNext = {
                pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Left
                onNext()
            },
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
                .hoverable(bottomHudInteraction, enabled = !shouldHideHud)
                .graphicsLayer {
                    alpha = hudAlpha
                    translationY = bottomHudOffsetY.toPx()
                }
                .padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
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
// Cover Hero (3D Spin + Beat Shake + Zero Prev-Cover Flash) & Editorial Info
// ---------------------------------------------------------------------------

@Composable
private fun V2DesktopCoverHero(
    player: PlayerUiState,
    track: Track?,
    artworkState: V2ArtworkState,
    coverShake: Boolean,
    beatPulseEnabled: Boolean,
    fullscreenCoverSpinEnabled: Boolean,
    pulseSharpness: Int,
    beatLevelProvider: () -> Float,
    pendingSpinDir: MiniPlayerCoverSpinDirection?,
    onConsumePendingSpinDir: () -> Unit,
    isDarkStage: Boolean,
    coverSize: Dp,
    coverCornerRadius: Dp,
    maxMetaWidth: Dp,
    isSplit: Boolean,
    interactive: Boolean,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val accent = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val spinActive = fullscreenCoverSpinEnabled && !lightMode

    var lastTrackId by remember { mutableStateOf(track?.id) }
    var lastTrackIndex by remember { mutableIntStateOf(player.index) }
    var outgoingCover by remember { mutableStateOf(track?.cover) }
    var incomingCover by remember { mutableStateOf(track?.cover) }
    var activeSpinDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    val posterSpinAnim = remember { Animatable(1f) }
    val latestPendingSpinDir by rememberUpdatedState(pendingSpinDir)
    val latestOnConsumePendingSpinDir by rememberUpdatedState(onConsumePendingSpinDir)

    LaunchedEffect(track?.id, fullscreenCoverSpinEnabled, lightMode) {
        val newId = track?.id
        val newCover = track?.cover
        val newIndex = player.index
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = lastTrackId,
            nextTrackId = newId,
            prevIndex = lastTrackIndex,
            nextIndex = newIndex,
            queueIds = player.queue.map { it.id },
            explicitSwipeDir = latestPendingSpinDir,
        )
        if (latestPendingSpinDir != null) {
            latestOnConsumePendingSpinDir()
        }
        val prevCover = if (posterSpinAnim.value >= 0.5f) incomingCover else outgoingCover
        lastTrackId = newId
        lastTrackIndex = newIndex
        if (dir != null && fullscreenCoverSpinEnabled && !lightMode) {
            outgoingCover = prevCover
            incomingCover = newCover
            activeSpinDir = dir
            posterSpinAnim.snapTo(0f)
            posterSpinAnim.animateTo(
                targetValue = 0.5f,
                animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
            )
            posterSpinAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
            )
        } else {
            outgoingCover = newCover
            incomingCover = newCover
            posterSpinAnim.snapTo(1f)
        }
    }

    LaunchedEffect(track?.id, track?.cover) {
        if (track?.id == lastTrackId) {
            val latestCover = track?.cover
            if (incomingCover != latestCover) {
                incomingCover = latestCover
                if (posterSpinAnim.value >= 1f) {
                    outgoingCover = latestCover
                }
            }
        }
    }

    val coverShape = RoundedCornerShape(coverCornerRadius)
    val pausedScale by animateFloatAsState(
        targetValue = if (player.isPlaying) 1f else 0.95f,
        animationSpec = if (lightMode) snap() else spring(dampingRatio = 0.75f, stiffness = 120f),
        label = "v2CoverPausedScale",
    )
    val showPosterOutgoing by remember { derivedStateOf { posterSpinAnim.value < 0.5f } }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Box(
            modifier = Modifier
                .size(coverSize)
                .graphicsLayer {
                    val beatScale = computeBeatCoverScale(
                        enabled = beatPulseEnabled && coverShake,
                        isPlaying = player.isPlaying,
                        bassLevel = beatLevelProvider(),
                        sharpnessPercent = pulseSharpness,
                    )
                    val spinFrame = if (spinActive) {
                        evaluateMiniPlayerCoverSpin(posterSpinAnim.value, activeSpinDir)
                    } else {
                        null
                    }
                    rotationY = spinFrame?.rotationYDeg ?: 0f
                    val s = pausedScale * beatScale * (spinFrame?.scale ?: 1f)
                    scaleX = s
                    scaleY = s
                    if (spinActive) {
                        cameraDistance = 8.5f * this.density
                    }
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
            if (spinActive) {
                CoverImage(
                    url = incomingCover,
                    size = null,
                    cornerRadius = coverCornerRadius,
                    requestPx = 800,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = if (posterSpinAnim.value >= 0.5f || outgoingCover == incomingCover) 1f else 0f
                        },
                )
                if (showPosterOutgoing && outgoingCover != incomingCover) {
                    CoverImage(
                        url = outgoingCover,
                        size = null,
                        cornerRadius = coverCornerRadius,
                        requestPx = 800,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Crossfade(
                    targetState = track?.cover,
                    animationSpec = if (lightMode) snap() else tween(360, easing = FastOutSlowInEasing),
                    label = "v2DesktopCoverCrossfade",
                ) { targetCover ->
                    CoverImage(
                        url = targetCover,
                        size = null,
                        cornerRadius = coverCornerRadius,
                        requestPx = 800,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // Track title + version + badges
        V2DesktopTrackTitleAndArtists(
            track = track,
            maxWidth = maxMetaWidth,
            centered = true,
            titleSizeSp = if (isSplit) 24f else 30f,
            artistSizeSp = if (isSplit) 16f else 18f,
            inkPrimary = inkPrimary,
            useDropShadow = false,
            interactive = interactive,
            onOpenAlbum = onOpenAlbum,
            onArtistClick = onArtistClick,
        )

        // Optional audio quality pill
        val formatBadge = visibleV2FormatLabel(player.formatLabel)
        if (formatBadge != null) {
            Spacer(Modifier.height(10.dp))
            V2FormatBadgePill(
                label = formatBadge,
                accentColor = accent,
                isDarkStage = isDarkStage,
            )
        }
    }
}

@Composable
private fun V2CinematicEditorialInfo(
    player: PlayerUiState,
    track: Track?,
    accentColor: Color,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier.widthIn(max = 680.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val formatBadge = visibleV2FormatLabel(player.formatLabel)
        if (formatBadge != null) {
            V2FormatBadgePill(
                label = formatBadge,
                accentColor = accentColor,
                isDarkStage = true,
            )
        }

        V2DesktopTrackTitleAndArtists(
            track = track,
            maxWidth = 680.dp,
            centered = false,
            titleSizeSp = 42f,
            artistSizeSp = 20f,
            inkPrimary = Color.White,
            useDropShadow = true,
            interactive = true,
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
    interactive: Boolean,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    val typo = YaWaveTheme.typography
    val titleInteraction = remember { MutableInteractionSource() }
    val titleHovered by titleInteraction.collectIsHoveredAsState()
    val albumId = track?.albumId?.takeIf { it.isNotBlank() }
    val hasAlbum = albumId != null && interactive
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
                            if (interactive && albumId != null && track != null) {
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
        val artistClickable = interactive && artistAction != ArtistClickAction.None

        Box {
            Text(
                text = track?.artists ?: "",
                color = if (artistClickable && artistHovered) {
                    inkPrimary.copy(alpha = 0.96f)
                } else {
                    inkPrimary.copy(alpha = 0.72f)
                },
                fontSize = artistSizeSp.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                textDecoration = if (artistClickable && artistHovered) {
                    TextDecoration.Underline
                } else {
                    TextDecoration.None
                },
                style = shadowStyle,
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .hoverable(artistInteraction)
                    .then(
                        if (artistClickable) {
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
            if (interactive && artistAction is ArtistClickAction.ShowPicker) {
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
    isFullscreenLyrics: Boolean,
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
    val lightMode = LocalLightMode.current
    val accent = artworkState.readableAccent
    val inkPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val inkMuted = if (isDarkStage) Color.White.copy(alpha = 0.66f) else YaWaveTheme.colors.controlsColorPrimaryTextEnabled
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    val formatBadge = visibleV2FormatLabel(player.formatLabel)
    val canShuffle = player.queue.size > 1 && !player.isWaveQueue

    val dockMaxWidth by animateDpAsState(
        targetValue = if (settings.dockDensity == FullscreenV2DockDensity.Minimal) 560.dp else 880.dp,
        animationSpec = if (lightMode) snap() else tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "v2DockMaxWidth",
    )
    val dockShape = RoundedCornerShape(20.dp)
    val harmonizedDockColor by animateColorAsState(
        targetValue = computeV2HarmonizedDockColor(
            dominantColor = artworkState.dominantColor,
            trackRgbColor = track?.color,
            isDarkStage = isDarkStage,
            fallbackBg = YaWaveTheme.colors.backgroundColorPrimaryEnabledPlayer,
        ),
        animationSpec = if (lightMode) snap() else tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "v2HarmonizedDockColor",
    )
    val showMiniTrackIdentity = track != null && (
        isFullscreenLyrics ||
            (settings.stageStyle == FullscreenV2StageStyle.Cinematic && settings.dockDensity != FullscreenV2DockDensity.Minimal)
    )

    V2GlassSurface(
        shape = dockShape,
        isDarkStage = isDarkStage,
        accentColor = accent,
        tintColor = harmonizedDockColor,
        modifier = modifier
            .widthIn(max = dockMaxWidth)
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = if (lightMode) snap() else tween(durationMillis = 240, easing = FastOutSlowInEasing),
            ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val showFormatPillInDock = maxWidth >= 760.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // In Minimal + fullscreen lyrics: compact header line so track remains identifiable
                if (settings.dockDensity == FullscreenV2DockDensity.Minimal && isFullscreenLyrics && track != null) {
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
                                        size = 32.dp,
                                        iconSize = 16.dp,
                                        active = player.shuffle,
                                        isDarkStage = isDarkStage,
                                        accentColor = accent,
                                        showBackground = false,
                                    )
                                } else {
                                    Spacer(Modifier.size(32.dp))
                                }
                                V2GlassIconButton(
                                    onClick = onPrev,
                                    icon = YaIconId.Prev,
                                    contentDescription = strings.back,
                                    size = 34.dp,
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
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    showBackground = false,
                                )
                                V2GlassIconButton(
                                    onClick = onCycleRepeat,
                                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                                    contentDescription = strings.repeat,
                                    size = 32.dp,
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
                                    size = 32.dp,
                                    iconSize = 16.dp,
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
                            // Left zone: mini cover + title/artist (when fullscreen lyrics or Cinematic) or format badge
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
                                        size = 32.dp,
                                        iconSize = 16.dp,
                                        active = player.shuffle,
                                        isDarkStage = isDarkStage,
                                        accentColor = accent,
                                        showBackground = false,
                                    )
                                } else {
                                    Spacer(Modifier.size(32.dp))
                                }
                                V2GlassIconButton(
                                    onClick = onPrev,
                                    icon = YaIconId.Prev,
                                    contentDescription = strings.back,
                                    size = 34.dp,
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
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    isDarkStage = isDarkStage,
                                    accentColor = accent,
                                    showBackground = false,
                                )
                                V2GlassIconButton(
                                    onClick = onCycleRepeat,
                                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                                    contentDescription = strings.repeat,
                                    size = 32.dp,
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
                                        size = 32.dp,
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
                                    size = 32.dp,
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
                                    .height(30.dp)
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
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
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
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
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
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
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
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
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
            .size(42.dp)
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
                size = 20.dp,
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

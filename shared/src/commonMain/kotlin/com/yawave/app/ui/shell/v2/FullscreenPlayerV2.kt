package com.yawave.app.ui.shell.v2

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.ClipsApi
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.ui.components.rememberAuraClockState
import com.yawave.app.ui.components.rememberBeatLevelState
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.shell.CoverTransitionStyle
import com.yawave.app.ui.shell.formatSleepTimerCountdown
import com.yawave.app.ui.shell.hasAvailableLyricsContent
import com.yawave.app.ui.shell.rememberInteractiveTrackSwipeController
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.rememberWaveClipFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Top-level Fullscreen Player V2 ("YaWave Studio") entry point.
 * Completely isolated from the legacy [com.yawave.app.ui.shell.FullscreenPlayer] and toggled via DevTools.
 */
@Composable
fun FullscreenPlayerV2(
    player: PlayerUiState,
    narrow: Boolean,
    settings: FullscreenV2Settings,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String> = emptySet(),
    likedArtistIds: Set<String> = emptySet(),
    ownPlaylists: List<Playlist> = emptyList(),
    blurredBg: Boolean = true,
    beatPulse: Boolean = true,
    coverShake: Boolean = false,
    pulseSharpness: Int = 55,
    waveFps: Int = 60,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    playerVideoClips: Boolean = false,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    fullscreenCoverSpinEnabled: Boolean = false,
    api: YaMusicApi? = null,
    offlineMode: Boolean = false,
    trackProfilesFlow: StateFlow<Map<String, TrackAudioProfile>> = remember { MutableStateFlow(emptyMap()) },
    transitionStartFraction: Float? = null,
    positionSecFlow: StateFlow<Float> = remember { MutableStateFlow(player.positionSec) },
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onPrevForce: () -> Unit = onPrev,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit = {},
    onToggleMute: () -> Unit = {},
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit = {},
    onToggleLikeArtist: (String) -> Unit = {},
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit = { _, _ -> },
    onArtistClick: (String) -> Unit = {},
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
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    onSwitchToClassicPlayer: (() -> Unit)? = null,
    externalOverlayOpen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lightMode = LocalLightMode.current
    val track = player.currentTrack
    val prevTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode) {
        resolveV2AdjacentTrack(player, -1)
    }
    val nextTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode) {
        resolveV2AdjacentTrack(player, +1)
    }
    val heroCoverUrl = resolveCoverUrl(track?.cover, 1000)
    val prevCoverUrl = resolveCoverUrl(prevTrack?.cover, 1000)
    val nextCoverUrl = resolveCoverUrl(nextTrack?.cover, 1000)

    @Suppress("UNUSED_EXPRESSION")
    trackProfilesFlow

    val coverSwipeController = rememberInteractiveTrackSwipeController(track?.id)
    var swipeCommittedCoverUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(coverSwipeController.isCommitting, heroCoverUrl) {
        if (!coverSwipeController.isCommitting && heroCoverUrl != swipeCommittedCoverUrl) {
            swipeCommittedCoverUrl = null
        }
    }

    val artworkState = rememberV2ArtworkState(
        coverUrl = heroCoverUrl,
        prevCoverUrl = prevCoverUrl,
        nextCoverUrl = nextCoverUrl,
        fallbackAccent = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
        trackRgbColor = track?.color,
        blurredBg = !lightMode,
        lightMode = lightMode,
        preloadAdjacent = narrow,
        swipeCommittedCoverUrl = swipeCommittedCoverUrl,
        onConsumeSwipeCommittedCoverUrl = { swipeCommittedCoverUrl = null },
        activeMixVisual = activeMixVisual,
        mixTransitionAnimation = mixTransitionAnimation && !lightMode,
        coverTransitionStyle = coverTransitionStyle,
        stageStyle = settings.stageStyle,
        trackId = track?.id,
        isPlaying = player.isPlaying,
    )

    val clipsApi = remember(api) { api?.let { ClipsApi(it.client) } }
    var resolvedClipUrl by remember(playerVideoClips, offlineMode, lightMode) {
        mutableStateOf<String?>(null)
    }
    var isResolvingClip by remember(playerVideoClips, offlineMode, lightMode) {
        mutableStateOf(false)
    }
    var nativeReadyClipUrl by remember(playerVideoClips, offlineMode, lightMode) {
        mutableStateOf<String?>(null)
    }
    var hadNativeClipVisual by remember(playerVideoClips, offlineMode, lightMode) {
        mutableStateOf(false)
    }
    var displayedClipFrame by remember(playerVideoClips, offlineMode, lightMode) {
        mutableStateOf<ImageBitmap?>(null)
    }

    // Warm ClipsApi URL cache for adjacent tracks so clip transitions resolve in 0ms
    LaunchedEffect(prevTrack?.id, nextTrack?.id, playerVideoClips, offlineMode, lightMode, clipsApi, api) {
        if (!playerVideoClips || offlineMode || lightMode || clipsApi == null || api == null) return@LaunchedEffect
        for (adj in listOfNotNull(nextTrack, prevTrack)) {
            try {
                clipsApi.resolveVideoUrl(api, adj)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // best-effort preload
            }
        }
    }

    LaunchedEffect(
        track?.id,
        track?.backgroundVideoUri,
        track?.clipIds,
        playerVideoClips,
        offlineMode,
        lightMode,
        clipsApi,
        api,
    ) {
        if (!playerVideoClips || offlineMode || lightMode || track == null || clipsApi == null || api == null) {
            resolvedClipUrl = null
            isResolvingClip = false
            return@LaunchedEffect
        }
        isResolvingClip = true
        val nextUrl = try {
            clipsApi.resolveVideoUrl(api, track)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        resolvedClipUrl = nextUrl
        isResolvingClip = false
    }

    val activeClipUrl = if (playerVideoClips && !offlineMode && !lightMode) resolvedClipUrl else null
    val liveClipFrame = rememberWaveClipFrame(
        videoUrl = activeClipUrl,
        playing = player.isPlaying && player.fullscreenOpen && !lightMode,
    )
    LaunchedEffect(liveClipFrame) {
        if (liveClipFrame != null && displayedClipFrame !== liveClipFrame) {
            displayedClipFrame = liveClipFrame
        }
    }
    val effectiveClipFrame = liveClipFrame ?: displayedClipFrame
    val nativeClipReady = activeClipUrl != null && nativeReadyClipUrl == activeClipUrl
    LaunchedEffect(nativeClipReady) {
        if (nativeClipReady && !hadNativeClipVisual) {
            hadNativeClipVisual = true
        }
    }
    val clipPendingOrActive = activeClipUrl != null || isResolvingClip
    val hasClipVisual = !lightMode && playerVideoClips && clipPendingOrActive && (
        effectiveClipFrame != null || nativeClipReady || hadNativeClipVisual
    )
    val clipVisibleAlphaState = animateFloatAsState(
        targetValue = if (hasClipVisual && player.isPlaying) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(
                durationMillis = if (player.isPlaying) 420 else 360,
                easing = FastOutSlowInEasing,
            )
        },
        label = "v2ClipVisibleAlpha",
    )
    val clipVisibleAlpha = clipVisibleAlphaState.value
    LaunchedEffect(activeClipUrl, isResolvingClip) {
        if (activeClipUrl == null && !isResolvingClip) {
            snapshotFlow { clipVisibleAlphaState.value }.first { it <= 0.005f }
            displayedClipFrame = null
            nativeReadyClipUrl = null
            hadNativeClipVisual = false
        }
    }

    val beatActive = beatPulse && !lightMode
    val beatLevelState = rememberBeatLevelState(
        active = beatActive,
        isPlaying = player.isPlaying,
        sharpnessPercent = pulseSharpness,
        targetFps = waveFps,
    )
    val auraClockActive = !lightMode && (settings.stageStyle == FullscreenV2StageStyle.FluidGlass || beatActive)
    val auraTimeState = rememberAuraClockState(
        active = auraClockActive,
        targetFps = waveFps,
        isPlaying = player.isPlaying,
    )

    var lyricsWasVisible by remember { mutableStateOf(false) }
    val hasLyricsNow = hasAvailableLyricsContent(player.lyrics)
    val isLyricsEffectivelyVisible = resolveV2LyricsVisible(
        sidePanel = player.sidePanel,
        hasLyrics = hasLyricsNow,
        lyricsLoading = player.lyricsLoading,
        wasPreviouslyVisible = lyricsWasVisible,
    )
    SideEffect {
        lyricsWasVisible = isLyricsEffectivelyVisible
    }
    val lyricsDimTarget = if (isLyricsEffectivelyVisible) 1f else 0f
    val lyricsDimProgress by animateFloatAsState(
        targetValue = lyricsDimTarget,
        animationSpec = if (lightMode) snap() else tween(320, easing = FastOutSlowInEasing),
        label = "v2LyricsDimProgress",
    )

    var showDesktopSleepTimerDialog by remember { mutableStateOf(false) }
    var rootWidthPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val mobileDismissOffsetY = remember { Animatable(0f) }
    val maxMobileDismissDragPx = with(density) { 360.dp.toPx() }
    LaunchedEffect(player.fullscreenOpen) {
        if (player.fullscreenOpen && mobileDismissOffsetY.value != 0f) {
            mobileDismissOffsetY.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                if (narrow) {
                    val dy = mobileDismissOffsetY.value.coerceAtLeast(0f)
                    val progress = (dy / maxMobileDismissDragPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    translationY = dy
                    val sc = 1f - 0.06f * progress
                    scaleX = sc
                    scaleY = sc
                    if (dy > 0.5f) {
                        shape = RoundedCornerShape((24f * progress).dp)
                        clip = true
                    } else {
                        clip = false
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .onSizeChanged { rootWidthPx = it.width.toFloat().coerceAtLeast(1f) },
    ) {
        V2BackdropLayer(
            artworkState = artworkState,
            stageStyle = settings.stageStyle,
            isPlaying = player.isPlaying,
            beatPulseEnabled = beatActive,
            beatLevelProvider = { if (beatActive) beatLevelState.value else 0f },
            auraClockProvider = { auraTimeState.value },
            trackRgbColor = track?.color,
            videoClipUrl = activeClipUrl,
            clipFrame = effectiveClipFrame,
            clipVisibleAlpha = clipVisibleAlpha,
            onNativeClipReadyChanged = { ready ->
                nativeReadyClipUrl = when {
                    ready -> activeClipUrl
                    nativeReadyClipUrl == activeClipUrl -> null
                    else -> nativeReadyClipUrl
                }
            },
            playerVideoClips = playerVideoClips,
            offlineMode = offlineMode,
            lyricsDimProgress = lyricsDimProgress,
            activeMixVisual = activeMixVisual,
            mixTransitionAnimation = mixTransitionAnimation && !lightMode,
            coverTransitionStyle = coverTransitionStyle,
            coverSwipeController = if (narrow) coverSwipeController else null,
            currentTrackId = track?.id,
            prevTrackCoverUrl = prevCoverUrl,
            nextTrackCoverUrl = nextCoverUrl,
            swipePageWidthPx = rootWidthPx,
            modifier = Modifier.fillMaxSize(),
        )

        CompositionLocalProvider(LocalV2HideControlsBackdrop provides true) {
            if (narrow) {
            FullscreenV2MobileView(
                player = player,
                settings = settings,
                artworkState = artworkState,
                audioProfile = null,
                activeMixVisual = activeMixVisual,
                mixTransitionAnimation = mixTransitionAnimation && !lightMode,
                beatPulseEnabled = beatActive,
                coverTransitionStyle = coverTransitionStyle,
                beatLevelProvider = { if (beatActive) beatLevelState.value else 0f },
                likedTrackIds = likedTrackIds,
                dislikedTrackIds = dislikedTrackIds,
                likedArtistIds = likedArtistIds,
                ownPlaylists = ownPlaylists,
                prevTrack = prevTrack,
                nextTrack = nextTrack,
                coverSwipeController = coverSwipeController,
                dismissOffsetY = mobileDismissOffsetY,
                onSwipeCommitCoverUrl = { swipeCommittedCoverUrl = it },
                transitionStartFraction = transitionStartFraction,
                positionSecFlow = positionSecFlow,
                cloudSync = cloudSync,
                onClose = onClose,
                onTogglePlay = onTogglePlay,
                onPrev = onPrev,
                onPrevForce = onPrevForce,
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
                onTakeOverHere = onTakeOverHere,
                onTransferTo = onTransferTo,
                onDeviceVolumeChange = onDeviceVolumeChange,
                onTogglePrivateGroup = onTogglePrivateGroup,
                onReconnectSync = onReconnectSync,
                onOpenSyncSettings = onOpenSyncSettings,
                onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                onSwitchToClassicPlayer = onSwitchToClassicPlayer,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            FullscreenV2DesktopView(
                player = player,
                settings = settings,
                artworkState = artworkState,
                audioProfile = null,
                activeMixVisual = activeMixVisual,
                mixTransitionAnimation = mixTransitionAnimation && !lightMode,
                coverShake = coverShake,
                beatPulseEnabled = beatActive,
                coverTransitionStyle = coverTransitionStyle,
                fullscreenCoverSpinEnabled = fullscreenCoverSpinEnabled,
                pulseSharpness = pulseSharpness,
                beatLevelProvider = { if (beatActive) beatLevelState.value else 0f },
                likedTrackIds = likedTrackIds,
                dislikedTrackIds = dislikedTrackIds,
                likedArtistIds = likedArtistIds,
                ownPlaylists = ownPlaylists,
                prevTrack = prevTrack,
                nextTrack = nextTrack,
                transitionStartFraction = transitionStartFraction,
                positionSecFlow = positionSecFlow,
                cloudSync = cloudSync,
                onClose = onClose,
                onTogglePlay = onTogglePlay,
                onPrev = onPrev,
                onPrevForce = onPrevForce,
                onNext = onNext,
                onSeek = onSeek,
                onVolumeChange = onVolumeChange,
                onToggleMute = onToggleMute,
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
                onOpenSleepTimer = { showDesktopSleepTimerDialog = true },
                onGetCachedArtistBrief = onGetCachedArtistBrief,
                onFetchArtistBrief = onFetchArtistBrief,
                onTakeOverHere = onTakeOverHere,
                onTransferTo = onTransferTo,
                onDeviceVolumeChange = onDeviceVolumeChange,
                onTogglePrivateGroup = onTogglePrivateGroup,
                onReconnectSync = onReconnectSync,
                onOpenSyncSettings = onOpenSyncSettings,
                onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                onSwitchToClassicPlayer = onSwitchToClassicPlayer,
                externalOverlayOpen = showDesktopSleepTimerDialog || externalOverlayOpen,
                modifier = Modifier.fillMaxSize(),
            )
            }
        }

        // Frosted-glass Sleep Timer dialog for Desktop V2
        AnimatedVisibility(
            visible = !narrow && showDesktopSleepTimerDialog,
            enter = if (lightMode) EnterTransition.None else fadeIn(tween(180)) + scaleIn(tween(200), initialScale = 0.94f),
            exit = if (lightMode) ExitTransition.None else fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.96f),
            modifier = Modifier.fillMaxSize(),
        ) {
            CompositionLocalProvider(LocalV2HideControlsBackdrop provides false) {
                V2DesktopSleepTimerOverlay(
                    remainingSec = player.sleepTimerRemainingSec,
                    endOfTrackActive = player.sleepTimerEndOfTrack,
                    accentColor = artworkState.readableAccent,
                    isDarkStage = artworkState.isDarkBackdrop,
                    onSelectMinutes = { mins ->
                        onStartSleepTimer(mins, false)
                        showDesktopSleepTimerDialog = false
                    },
                    onSelectEndOfTrack = {
                        onStartSleepTimer(0, true)
                        showDesktopSleepTimerDialog = false
                    },
                    onCancelTimer = {
                        onCancelSleepTimer()
                        showDesktopSleepTimerDialog = false
                    },
                    onDismiss = { showDesktopSleepTimerDialog = false },
                )
            }
        }
    }
}

private fun resolveV2AdjacentTrack(player: PlayerUiState, delta: Int): Track? {
    if (player.trailerMode) return null
    val queue = player.queue
    if (queue.size <= 1 || player.index !in queue.indices) return null
    val candidate = player.index + delta
    return when {
        candidate in queue.indices -> queue[candidate]
        player.repeatMode == RepeatMode.All -> queue[candidate.mod(queue.size)]
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun V2DesktopSleepTimerOverlay(
    remainingSec: Int?,
    endOfTrackActive: Boolean,
    accentColor: Color,
    isDarkStage: Boolean,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val textPrimary = if (isDarkStage) Color.White else YaWaveTheme.colors.controlsColorPrimaryTextEnabledVariant
    val presets = remember { listOf(5, 10, 15, 30, 45, 60, 90) }
    val hasActiveTimer = (remainingSec != null && remainingSec > 0) || endOfTrackActive

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        V2GlassSurface(
            modifier = Modifier
                .widthIn(min = 320.dp, max = 400.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(16.dp),
            isDarkStage = isDarkStage,
            highlighted = true,
            accentColor = accentColor,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        V2StopwatchIcon(tint = accentColor, size = 20.dp)
                        Text(
                            text = strings.sleepTimer,
                            fontFamily = YaWaveTheme.typography.headlineFontFamily,
                            color = textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    V2GlassIconButton(
                        onClick = onDismiss,
                        icon = YaIconId.CloseSmall,
                        contentDescription = strings.close,
                        size = 32.dp,
                        iconSize = 16.dp,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                    )
                }

                if (remainingSec != null && remainingSec > 0) {
                    Text(
                        text = formatSleepTimerCountdown(remainingSec),
                        fontFamily = YaWaveTheme.typography.headlineFontFamily,
                        color = accentColor,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                } else if (endOfTrackActive) {
                    Text(
                        text = strings.sleepTimerEndOfTrack,
                        fontFamily = YaWaveTheme.typography.headlineFontFamily,
                        color = accentColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { mins ->
                        V2GlassPillButton(
                            onClick = { onSelectMinutes(mins) },
                            isDarkStage = isDarkStage,
                            accentColor = accentColor,
                        ) {
                            Text(
                                text = strings.sleepTimerSetMinutes(mins),
                                color = textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    V2GlassPillButton(
                        onClick = onSelectEndOfTrack,
                        active = endOfTrackActive,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                    ) {
                        Text(
                            text = strings.sleepTimerEndOfTrack,
                            color = if (endOfTrackActive) accentColor else textPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (endOfTrackActive) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }

                if (hasActiveTimer) {
                    Spacer(Modifier.height(2.dp))
                    V2GlassPillButton(
                        onClick = onCancelTimer,
                        active = true,
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = strings.sleepTimerStop,
                            color = textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

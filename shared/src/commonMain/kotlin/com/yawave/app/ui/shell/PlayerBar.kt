package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.RgbColor as ApiRgbColor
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
import com.yawave.app.ui.components.TrackTitleVersionRow
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaVerticalVolumeSlider
import com.yawave.app.ui.components.YnisonIcons
import com.yawave.app.ui.components.nextHoverState
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.ColorExtractor
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.RgbColor
import com.yawave.app.ui.theme.WavePalette
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal const val SMOOTH_PROGRESS_SEEK_SNAP_THRESHOLD_SEC = 0.5f
internal const val SMOOTH_PROGRESS_MAX_EXTRAPOLATION_SEC = 0.40f

private class SmoothPlaybackProgressTracker(
    var trackId: String?,
    var wasDragging: Boolean,
    var lastFrameNanos: Long,
)

internal fun computeTargetPlaybackProgress(
    positionSec: Float,
    durationSec: Float,
): Float = if (durationSec.isFinite() && durationSec > 0f && positionSec.isFinite()) {
    (positionSec / durationSec).coerceIn(0f, 1f)
} else {
    0f
}

internal fun shouldSnapSmoothPlaybackProgress(
    trackChanged: Boolean,
    isPlaying: Boolean,
    isDragging: Boolean,
    justFinishedDragging: Boolean,
    positionSec: Float,
    displayedProgress: Float,
    durationSec: Float,
): Boolean {
    if (trackChanged || !isPlaying || isDragging || justFinishedDragging || !durationSec.isFinite() || durationSec <= 0f || !positionSec.isFinite()) {
        return true
    }
    val displayedPosSec = displayedProgress.coerceIn(0f, 1f) * durationSec
    return abs(positionSec - displayedPosSec) > SMOOTH_PROGRESS_SEEK_SNAP_THRESHOLD_SEC
}

internal fun advanceSmoothPlaybackProgress(
    displayedProgress: Float,
    positionSec: Float,
    durationSec: Float,
    dtSec: Float,
): Float {
    if (!durationSec.isFinite() || durationSec <= 0f || !positionSec.isFinite()) return 0f
    if (dtSec <= 0f || !dtSec.isFinite()) return displayedProgress.coerceIn(0f, 1f)
    val clampedDt = dtSec.coerceIn(0f, 0.1f)
    val currentPosSec = displayedProgress.coerceIn(0f, 1f) * durationSec
    val maxPosSec = min(
        durationSec,
        positionSec.coerceAtLeast(0f) + SMOOTH_PROGRESS_MAX_EXTRAPOLATION_SEC,
    )
    // Hold steady instead of stepping backward when a throttled tick arrives slightly behind the extrapolated clock.
    val nextPosSec = if (currentPosSec >= maxPosSec) {
        currentPosSec
    } else {
        min(currentPosSec + clampedDt, maxPosSec)
    }
    return (nextPosSec / durationSec).coerceIn(0f, 1f)
}

/**
 * Collects [positionSecFlow] into a [MutableFloatState] inside a [LaunchedEffect] without
 * reading it in the caller's composition scope, preventing high-frequency root recompositions.
 */
@Composable
internal fun rememberPlaybackPositionProvider(
    fallbackPositionSec: Float,
    positionSecFlow: StateFlow<Float>?,
): () -> Float {
    val latestFallback = rememberUpdatedState(fallbackPositionSec)
    val flowPositionState = remember(positionSecFlow) {
        mutableFloatStateOf(positionSecFlow?.value ?: fallbackPositionSec)
    }
    LaunchedEffect(positionSecFlow) {
        if (positionSecFlow != null) {
            positionSecFlow.collect { pos ->
                flowPositionState.floatValue = pos
            }
        }
    }
    return remember(positionSecFlow) {
        if (positionSecFlow != null) {
            { flowPositionState.floatValue }
        } else {
            { latestFallback.value }
        }
    }
}

/**
 * Interpolates playback progress smoothly at display frame rate between throttled state ticks.
 * Returns a [State] so callers can defer reads to draw/offset/derivedStateOf scopes without
 * recomposing parent composables at 60-120 Hz.
 */
@Composable
internal fun rememberSmoothPlaybackProgressState(
    trackId: String?,
    positionSecProvider: () -> Float,
    durationSec: Float,
    isPlaying: Boolean,
    isDragging: Boolean,
): State<Float> {
    val currentPositionProvider by rememberUpdatedState(positionSecProvider)
    val progressState = remember {
        mutableFloatStateOf(computeTargetPlaybackProgress(positionSecProvider(), durationSec))
    }
    val tracker = remember {
        SmoothPlaybackProgressTracker(
            trackId = trackId,
            wasDragging = isDragging,
            lastFrameNanos = 0L,
        )
    }

    LaunchedEffect(trackId, durationSec, isPlaying, isDragging) {
        val effectTrackChanged = tracker.trackId != trackId
        val effectJustFinishedDragging = tracker.wasDragging && !isDragging
        tracker.trackId = trackId
        tracker.wasDragging = isDragging

        val initialPos = currentPositionProvider()
        val initialTarget = computeTargetPlaybackProgress(initialPos, durationSec)
        val shouldSnap = shouldSnapSmoothPlaybackProgress(
            trackChanged = effectTrackChanged,
            isPlaying = isPlaying,
            isDragging = isDragging,
            justFinishedDragging = effectJustFinishedDragging,
            positionSec = initialPos,
            displayedProgress = progressState.floatValue,
            durationSec = durationSec,
        )
        if (shouldSnap) {
            progressState.floatValue = initialTarget
            tracker.lastFrameNanos = 0L
        }

        if (!isPlaying || isDragging || !durationSec.isFinite() || durationSec <= 0f) {
            progressState.floatValue = initialTarget
            tracker.lastFrameNanos = 0L
            snapshotFlow { currentPositionProvider() }.collect { pos ->
                progressState.floatValue = computeTargetPlaybackProgress(pos, durationSec)
            }
            return@LaunchedEffect
        }

        while (true) {
            withFrameNanos { frameNanos ->
                val latestPos = currentPositionProvider()
                val prevNanos = tracker.lastFrameNanos
                tracker.lastFrameNanos = frameNanos
                if (
                    shouldSnapSmoothPlaybackProgress(
                        trackChanged = false,
                        isPlaying = true,
                        isDragging = false,
                        justFinishedDragging = false,
                        positionSec = latestPos,
                        displayedProgress = progressState.floatValue,
                        durationSec = durationSec,
                    )
                ) {
                    progressState.floatValue = computeTargetPlaybackProgress(latestPos, durationSec)
                } else if (prevNanos != 0L) {
                    val dtSec = ((frameNanos - prevNanos) / 1_000_000_000.0).toFloat()
                    progressState.floatValue = advanceSmoothPlaybackProgress(
                        displayedProgress = progressState.floatValue,
                        positionSec = latestPos,
                        durationSec = durationSec,
                        dtSec = dtSec,
                    )
                }
            }
        }
    }

    return progressState
}

@Composable
private fun PlaybackTimeLabel(
    progressProvider: () -> Float,
    durationSec: Float,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val currentProgressProvider by rememberUpdatedState(progressProvider)
    val displayedSec by remember(durationSec) {
        derivedStateOf {
            if (durationSec.isFinite() && durationSec > 0f) {
                (currentProgressProvider().coerceIn(0f, 1f) * durationSec).toInt().coerceAtLeast(0)
            } else {
                0
            }
        }
    }
    Text(
        text = "${Fmt.mmss(displayedSec.toFloat())} / ${Fmt.mmss(durationSec)}",
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = overflow,
    )
}

@Composable
fun DesktopPlayerBar(
    player: PlayerUiState,
    audioQuality: Int,
    isLiked: Boolean,
    isDisliked: Boolean,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onPrevForce: () -> Unit = onPrev,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekBy: (Float) -> Unit = {},
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onSelectQuality: (Int) -> Unit = {},
    onOpenSoundSettings: () -> Unit = {},
    soundSettingsOpen: Boolean = false,
    onOpenFullscreen: () -> Unit,
    onOpenTrackMenu: (Track) -> Unit,
    onArtistClick: (String) -> Unit,
    onTrackTitleClick: (Track) -> Unit = {},
    transitionStartFraction: Float? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    positionSecFlow: StateFlow<Float>? = null,
    isAnimationActive: Boolean = true,
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val sizes = YaWaveTheme.sizes
    val typo = YaWaveTheme.typography
    val lightMode = LocalLightMode.current
    val track = player.currentTrack
    val prevTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentQueueTrack(player, -1)
    }
    val nextTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentQueueTrack(player, +1)
    }
    val coverSpinController = rememberInteractiveCoverSpinController()
    var pendingDesktopBarSpinDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
    LaunchedEffect(pendingDesktopBarSpinDir) {
        if (pendingDesktopBarSpinDir != null) {
            delay(1200L)
            pendingDesktopBarSpinDir = null
        }
    }
    var desktopBarLastTrackId by remember { mutableStateOf(track?.id) }
    var desktopBarLastTrackIndex by remember { mutableIntStateOf(player.index) }
    var desktopBarOutgoingCover by remember { mutableStateOf(track?.cover) }
    var desktopBarIncomingCover by remember { mutableStateOf(track?.cover) }
    var desktopBarSpinDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    val desktopBarCoverSpinAnim = remember { Animatable(1f) }
    val mixSyncProgressState = rememberMixSyncedTransitionProgress(
        activeMix = activeMixVisual,
        currentTrackId = track?.id,
        isPlaying = player.isPlaying && isAnimationActive,
        enabled = mixTransitionAnimation && !lightMode,
    )
    var isDesktopBarMixDrivenSpin by remember { mutableStateOf(false) }
    LaunchedEffect(track?.id, lightMode) {
        val prevTrackId = desktopBarLastTrackId
        val newCover = track?.cover
        if (lightMode && coverSpinController.isInteracting) {
            coverSpinController.resetImmediate()
        }
        if (coverSpinController.consumeCommittedFromTrackId(prevTrackId)) {
            pendingDesktopBarSpinDir = null
            desktopBarLastTrackId = track?.id
            desktopBarLastTrackIndex = player.index
            desktopBarOutgoingCover = newCover
            desktopBarIncomingCover = newCover
            isDesktopBarMixDrivenSpin = false
            desktopBarCoverSpinAnim.snapTo(1f)
            return@LaunchedEffect
        }
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = prevTrackId,
            nextTrackId = track?.id,
            prevIndex = desktopBarLastTrackIndex,
            nextIndex = player.index,
            queueIds = player.queue.map { it.id },
            explicitSwipeDir = pendingDesktopBarSpinDir,
        )
        pendingDesktopBarSpinDir = null
        desktopBarLastTrackId = track?.id
        desktopBarLastTrackIndex = player.index
        if (dir != null && !lightMode && isAnimationActive) {
            val currentShown = if (desktopBarCoverSpinAnim.value >= 0.5f) desktopBarIncomingCover else desktopBarOutgoingCover
            desktopBarOutgoingCover = currentShown
            desktopBarIncomingCover = newCover
            desktopBarSpinDir = dir
            val mixMatches = mixTransitionAnimation &&
                activeMixVisual != null &&
                !activeMixVisual.isLeadIn &&
                (activeMixVisual.incomingTrackId.isEmpty() || activeMixVisual.incomingTrackId == track?.id)
            if (mixMatches) {
                isDesktopBarMixDrivenSpin = true
                desktopBarCoverSpinAnim.snapTo(mixSyncProgressState.value ?: 0f)
            } else {
                isDesktopBarMixDrivenSpin = false
                desktopBarCoverSpinAnim.snapTo(0f)
                desktopBarCoverSpinAnim.animateTo(
                    targetValue = 0.5f,
                    animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
                )
                desktopBarCoverSpinAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
                )
            }
        } else {
            isDesktopBarMixDrivenSpin = false
            desktopBarOutgoingCover = newCover
            desktopBarIncomingCover = newCover
            desktopBarCoverSpinAnim.snapTo(1f)
        }
    }
    LaunchedEffect(mixSyncProgressState.value) {
        val syncP = mixSyncProgressState.value
        if (syncP != null) {
            if (isDesktopBarMixDrivenSpin && !coverSpinController.isInteracting) {
                desktopBarCoverSpinAnim.snapTo(syncP)
                if (syncP >= 1f) {
                    isDesktopBarMixDrivenSpin = false
                }
            }
        } else if (isDesktopBarMixDrivenSpin) {
            isDesktopBarMixDrivenSpin = false
            if (desktopBarCoverSpinAnim.value < 0.999f) {
                desktopBarCoverSpinAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
                )
            } else {
                desktopBarCoverSpinAnim.snapTo(1f)
            }
        }
    }
    LaunchedEffect(track?.id, track?.cover) {
        if (track?.id == desktopBarLastTrackId) {
            desktopBarIncomingCover = track?.cover
            if (desktopBarCoverSpinAnim.value >= 1f) {
                desktopBarOutgoingCover = track?.cover
            }
        }
    }
    var showVolumePopup by remember { mutableStateOf(false) }
    var showDevicesPopup by remember { mutableStateOf(false) }
    var volumeIconHovered by remember { mutableStateOf(false) }
    var volumePopupHovered by remember { mutableStateOf(false) }
    var volumeDragging by remember { mutableStateOf(false) }
    var showTrackMenu by remember { mutableStateOf(false) }
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val isRemoteVolume = cloudSync.isRemoteControlling && cloudSync.activeDevice != null
    val effectiveVolume = if (isRemoteVolume) cloudSync.activeDevice!!.volume else player.volume
    val effectiveMuted = if (isRemoteVolume) cloudSync.activeDevice!!.volume <= 0f else player.muted
    val currentVolume by rememberUpdatedState(effectiveVolume)
    val currentMuted by rememberUpdatedState(effectiveMuted)
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    LaunchedEffect(volumeIconHovered, volumePopupHovered, volumeDragging) {
        if (volumeIconHovered || volumePopupHovered || volumeDragging) {
            showVolumePopup = true
        } else {
            delay(200)
            showVolumePopup = false
        }
    }
    val barInteraction = remember { MutableInteractionSource() }
    val barHovered by barInteraction.collectIsHoveredAsState()
    val barClickInteraction = remember { MutableInteractionSource() }
    val seekInteraction = remember { MutableInteractionSource() }
    val seekHovered by seekInteraction.collectIsHoveredAsState()
    val playInteraction = remember { MutableInteractionSource() }
    val playHovered by playInteraction.collectIsHoveredAsState()
    val playPressed by playInteraction.collectIsPressedAsState()

    val playScale by animateFloatAsState(
        targetValue = when {
            playPressed -> 0.92f
            playHovered -> 1.05f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
    )
    var dragProgress by remember(track?.id) { mutableStateOf<Float?>(null) }
    var hoverProgress by remember(track?.id) { mutableStateOf<Float?>(null) }
    var seekTooltipWidthPx by remember { mutableStateOf(0) }
    val positionSecProvider = rememberPlaybackPositionProvider(player.positionSec, positionSecFlow)
    val smoothProgressState = rememberSmoothPlaybackProgressState(
        trackId = track?.id,
        positionSecProvider = positionSecProvider,
        durationSec = player.durationSec,
        isPlaying = player.isPlaying && isAnimationActive,
        isDragging = dragProgress != null,
    )
    val displayProgressProvider: () -> Float = { dragProgress ?: smoothProgressState.value }
    val tooltipProgressProvider: () -> Float = { dragProgress ?: hoverProgress ?: smoothProgressState.value }
    val density = LocalDensity.current

    val isDark = YaWaveTheme.isDark
    val isNewYearTheme = YaWaveTheme.isNewYearTheme
    val barShape = RoundedCornerShape(sizes.radiusSizeL)
    val targetBarBg = remember(track?.color, colors.backgroundColorPrimaryEnabledPlayer, isDark, isNewYearTheme) {
        val rgb = track?.color
        if (rgb != null) {
            // Subtle cover-tinted ambient bar (matching official Yandex Music ~18% brightness)
            val baseBarColor = Color(
                red = (rgb.r * 0.24f + 16f).toInt().coerceIn(16, 72),
                green = (rgb.g * 0.24f + 16f).toInt().coerceIn(16, 72),
                blue = (rgb.b * 0.24f + 16f).toInt().coerceIn(16, 72),
            )
            if (isNewYearTheme) {
                lerp(baseBarColor, WinterPalette.DarkPlayerBarBg, 0.18f)
            } else {
                baseBarColor
            }
        } else if (isNewYearTheme) {
            WinterPalette.DarkPlayerBarBg
        } else if (isDark) {
            colors.backgroundColorPrimaryEnabledPlayer
        } else {
            Color(0xFF222222)
        }
    }

    val barBg by animateColorAsState(
        targetValue = targetBarBg,
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
    )
    val barIconTint = Color.White.copy(alpha = 0.6f)
    val barIconHoverTint = Color.White.copy(alpha = 0.9f)
    val barIconHoverBg = Color.White.copy(alpha = 0.12f)
    val barIconDisabledTint = Color.White.copy(alpha = 0.25f)

    val thumbColor = remember(track?.color, colors.controlsColorPrimaryDefaultEnabled) {
        val rgb = track?.color
        if (rgb != null) {
            Color(
                red = (rgb.r * 0.55f + 110f).toInt().coerceIn(110, 245),
                green = (rgb.g * 0.55f + 110f).toInt().coerceIn(110, 245),
                blue = (rgb.b * 0.55f + 110f).toInt().coerceIn(110, 245),
            )
        } else {
            colors.controlsColorPrimaryDefaultEnabled
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val remoteActiveDevice = cloudSync.activeDevice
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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(80.dp)
            .hoverable(barInteraction),
    ) {
        val barWidthPx = with(density) { maxWidth.toPx() }
        val compactBar = maxWidth < 720.dp
        val tightBar = maxWidth < 560.dp

        val centerGap = when {
            tightBar -> 1.dp
            compactBar -> 4.dp
            else -> 16.dp
        }
        val prevNextGap = if (tightBar) 1.dp else 4.dp
        val rightGap = when {
            tightBar -> 1.dp
            compactBar -> 2.dp
            else -> 8.dp
        }
        val actionBtnSize = when {
            tightBar -> 26.dp
            compactBar -> 32.dp
            else -> 40.dp
        }
        val playBtnSize = if (tightBar) 34.dp else 40.dp
        val rightBtnSize = when {
            tightBar -> 26.dp
            compactBar -> 32.dp
            else -> 36.dp
        }
        val playerIconSize = when {
            tightBar -> 16.dp
            compactBar -> 20.dp
            else -> 24.dp
        }
        val prevNextIconSize = when {
            tightBar -> 16.dp
            compactBar -> 20.dp
            else -> 22.dp
        }
        val coverSize = when {
            tightBar -> 38.dp
            compactBar -> 44.dp
            else -> 52.dp
        }
        val railActive = seekHovered || hoverProgress != null || dragProgress != null

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .clip(barShape)
                .background(barBg)
                .border(1.dp, colors.outlineColorPrimaryDisabled, barShape),
        ) {
        // Subtle full-height progress wash across bar (official Yandex Music PlayerBar)
        if (track != null) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val progress = displayProgressProvider().coerceIn(0f, 1f)
                        if (progress > 0f) {
                            drawRect(
                                color = Color.White.copy(alpha = 0.05f),
                                size = Size(size.width * progress, size.height),
                            )
                        }
                    },
            )
        }

        MixTransitionOverlay(
            activeMix = activeMixVisual,
            enabled = mixTransitionAnimation,
            isPlaying = player.isPlaying && isAnimationActive,
            surface = MixVisualSurface.Bar,
            modifier = Modifier.fillMaxSize(),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .clickable(interactionSource = barClickInteraction, indication = null, enabled = track != null, onClick = onOpenFullscreen)
                .padding(horizontal = if (tightBar) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: cover + title + version + explicit + ... + artists
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val showDesktopBarOutgoing by remember {
                    derivedStateOf {
                        val mixP = mixSyncProgressState.value
                        val p = if (isDesktopBarMixDrivenSpin && mixP != null) mixP else desktopBarCoverSpinAnim.value
                        p < 0.5f
                    }
                }
                val isInteractiveSpin = coverSpinController.isInteracting
                Box(
                    modifier = Modifier
                        .size(coverSize)
                        .then(if (track != null) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                        .clickable(enabled = track != null, onClick = onOpenFullscreen)
                        .interactiveCoverSpin(
                            enabled = !lightMode && track != null,
                            controller = coverSpinController,
                            currentTrackId = track?.id,
                            currentCoverUrl = track?.cover,
                            prevCoverUrl = prevTrack?.cover,
                            nextCoverUrl = nextTrack?.cover,
                            canPrev = prevTrack != null,
                            canNext = nextTrack != null,
                            dragSpanPx = with(density) { 96.dp.toPx() },
                            onPrev = onPrevForce,
                            onNext = onNext,
                        )
                        .graphicsLayer {
                            val spinFrame = if (coverSpinController.isInteracting) {
                                evaluateInteractiveCoverSpin(
                                    coverSpinController.dragProgress,
                                    coverSpinController.dragDirection,
                                )
                            } else {
                                val mixP = mixSyncProgressState.value
                                val progress = if (isDesktopBarMixDrivenSpin && mixP != null) {
                                    mixP
                                } else {
                                    desktopBarCoverSpinAnim.value
                                }
                                evaluateMiniPlayerCoverSpin(progress, desktopBarSpinDir)
                            }
                            rotationY = spinFrame.rotationYDeg
                            scaleX = spinFrame.scale
                            scaleY = spinFrame.scale
                            cameraDistance = 8.5f * this.density
                        },
                ) {
                    if (isInteractiveSpin) {
                        val frontUrl = coverSpinController.lockedOutgoingCoverUrl ?: track?.cover ?: desktopBarIncomingCover
                        CoverImage(
                            url = coverSpinController.previewCoverUrl,
                            size = coverSize,
                            cornerRadius = sizes.radiusSizeS,
                            requestPx = 200,
                            modifier = Modifier.graphicsLayer {
                                val showIncoming = evaluateInteractiveCoverSpin(
                                    coverSpinController.dragProgress,
                                    coverSpinController.dragDirection,
                                ).showIncoming
                                alpha = if (showIncoming) 1f else 0f
                            },
                        )
                        CoverImage(
                            url = frontUrl,
                            size = coverSize,
                            cornerRadius = sizes.radiusSizeS,
                            requestPx = 200,
                            modifier = Modifier.graphicsLayer {
                                val showIncoming = evaluateInteractiveCoverSpin(
                                    coverSpinController.dragProgress,
                                    coverSpinController.dragDirection,
                                ).showIncoming
                                alpha = if (showIncoming) 0f else 1f
                            },
                        )
                    } else {
                        CoverImage(
                            url = desktopBarIncomingCover,
                            size = coverSize,
                            cornerRadius = sizes.radiusSizeS,
                            requestPx = 200,
                            modifier = Modifier.graphicsLayer {
                                val mixP = mixSyncProgressState.value
                                val p = if (isDesktopBarMixDrivenSpin && mixP != null) mixP else desktopBarCoverSpinAnim.value
                                alpha = if (p >= 0.5f || desktopBarOutgoingCover == desktopBarIncomingCover) 1f else 0f
                            },
                        )
                        if (showDesktopBarOutgoing && desktopBarOutgoingCover != desktopBarIncomingCover) {
                            CoverImage(
                                url = desktopBarOutgoingCover,
                                size = coverSize,
                                cornerRadius = sizes.radiusSizeS,
                                requestPx = 200,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(if (tightBar) 6.dp else if (compactBar) 8.dp else 12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val versionText = track?.version?.takeIf { it.isNotEmpty() }
                    TrackTitleVersionRow(
                        spacing = if (tightBar) 4.dp else 6.dp,
                        title = {
                            val titleInteraction = remember { MutableInteractionSource() }
                            val titleHovered by titleInteraction.collectIsHoveredAsState()
                            Text(
                                text = track?.title ?: strings.nothingPlaying,
                                color = Color.White,
                                fontSize = typo.fontSizeLabelM,
                                lineHeight = typo.fontLineHeightLabelM,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textDecoration = if (track != null && titleHovered) TextDecoration.Underline else TextDecoration.None,
                                modifier = if (track != null) {
                                    Modifier
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = titleInteraction, indication = null) {
                                            onTrackTitleClick(track)
                                        }
                                } else {
                                    Modifier
                                },
                            )
                        },
                        version = versionText?.let { text ->
                            {
                                Text(
                                    text = text,
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = typo.fontSizeLabelM,
                                    lineHeight = typo.fontLineHeightLabelM,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        trailing = track?.let { currentTrack ->
                            {
                                if (currentTrack.explicit) {
                                    ExplicitMark(tint = Color.White.copy(alpha = 0.55f))
                                }
                                if (currentTrack.id in LocalSloplessAiTrackIds.current) {
                                    AiBadge()
                                }
                                Box {
                                    YaIconButton(
                                        icon = YaIconId.MoreSmall,
                                        onClick = {
                                            if (trackMenuCallbacks != null) {
                                                showTrackMenu = !showTrackMenu
                                            } else {
                                                onOpenTrackMenu(currentTrack)
                                            }
                                        },
                                        size = if (tightBar) 24.dp else 28.dp,
                                        iconSize = if (tightBar) 16.dp else 20.dp,
                                        tint = barIconTint,
                                        hoverTint = barIconHoverTint,
                                        hoverBackground = barIconHoverBg,
                                        contentDescription = strings.trackMenu,
                                    )
                                    if (trackMenuCallbacks != null) {
                                        TrackDropdownMenu(
                                            track = currentTrack,
                                            expanded = showTrackMenu,
                                            onDismiss = { showTrackMenu = false },
                                            callbacks = trackMenuCallbacks,
                                            preferAbove = true,
                                            horizontalAlignment = Alignment.Start,
                                        )
                                    }
                                }
                            }
                        },
                    )
                    if (!track?.artists.isNullOrEmpty()) {
                        val artistAction = remember(track.id, track.artistList) { resolveTrackArtistClick(track) }
                        var artistPickerOpen by remember(track.id) { mutableStateOf(false) }
                        Box {
                            Text(
                                text = track.artists,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = typo.fontSizeLabelM,
                                lineHeight = typo.fontLineHeightLabelM,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (artistAction != ArtistClickAction.None) {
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
                            )
                            if (artistAction is ArtistClickAction.ShowPicker) {
                                ArtistPickerMenu(
                                    artists = artistAction.artists,
                                    expanded = artistPickerOpen,
                                    onDismiss = { artistPickerOpen = false },
                                    onSelectArtist = onArtistClick,
                                    preferAbove = true,
                                    horizontalAlignment = Alignment.Start,
                                )
                            }
                        }
                    }
                }
            }

            // Center: official Yandex Music cluster: Dislike, Shuffle, [Prev, Play, Next], Repeat, Like
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(centerGap),
                modifier = Modifier.padding(horizontal = if (tightBar) 2.dp else if (compactBar) 4.dp else 12.dp),
            ) {
                YaIconButton(
                    icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                    onClick = onToggleDislike,
                    enabled = track != null,
                    size = actionBtnSize,
                    iconSize = playerIconSize,
                    tint = when {
                        track == null -> barIconDisabledTint
                        isDisliked -> colors.messageColorErrorTextEnabled
                        else -> barIconTint
                    },
                    hoverTint = if (isDisliked) colors.messageColorErrorTextEnabled else barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.dislike,
                )
                val shuffleEnabled = track != null && !player.isWaveQueue
                YaIconButton(
                    icon = YaIconId.Shuffle,
                    onClick = onToggleShuffle,
                    enabled = shuffleEnabled,
                    active = player.shuffle && shuffleEnabled,
                    size = actionBtnSize,
                    iconSize = playerIconSize,
                    tint = when {
                        !shuffleEnabled -> barIconDisabledTint
                        player.shuffle -> Color.White
                        else -> barIconTint
                    },
                    hoverTint = barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.shuffle,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(prevNextGap),
                ) {
                    YaIconButton(
                        icon = YaIconId.Prev,
                        onClick = {
                            pendingDesktopBarSpinDir = MiniPlayerCoverSpinDirection.Right
                            onPrev()
                        },
                        enabled = track != null,
                        onHoldRepeat = { onSeekBy(-0.5f) },
                        size = actionBtnSize,
                        iconSize = prevNextIconSize,
                        tint = if (track == null) barIconDisabledTint else barIconTint,
                        hoverTint = barIconHoverTint,
                        hoverBackground = barIconHoverBg,
                        contentDescription = strings.previous,
                    )
                    Box(
                        modifier = Modifier
                            .size(playBtnSize)
                            .scale(playScale)
                            .clip(CircleShape)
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
                                (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                                    .togetherWith(
                                        fadeOut(tween(140, easing = FastOutSlowInEasing)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                                    )
                            },
                            label = "playerBarPlayPauseIcon",
                        ) { playing ->
                            YaIcon(
                                icon = if (playing) YaIconId.PauseFilled else YaIconId.PlayFilled,
                                size = playBtnSize,
                                tint = colors.logoColorPrimaryPlayer,
                                contentDescription = if (playing) strings.pause else strings.play,
                            )
                        }
                    }
                    YaIconButton(
                        icon = YaIconId.Next,
                        onClick = {
                            pendingDesktopBarSpinDir = MiniPlayerCoverSpinDirection.Left
                            onNext()
                        },
                        enabled = track != null,
                        onHoldRepeat = { onSeekBy(0.5f) },
                        size = actionBtnSize,
                        iconSize = prevNextIconSize,
                        tint = if (track == null) barIconDisabledTint else barIconTint,
                        hoverTint = barIconHoverTint,
                        hoverBackground = barIconHoverBg,
                        contentDescription = strings.next,
                    )
                }
                YaIconButton(
                    icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOne else YaIconId.Repeat,
                    onClick = onCycleRepeat,
                    enabled = track != null,
                    active = player.repeatMode != RepeatMode.Off,
                    size = actionBtnSize,
                    iconSize = playerIconSize,
                    tint = when {
                        track == null -> barIconDisabledTint
                        player.repeatMode != RepeatMode.Off -> Color.White
                        else -> barIconTint
                    },
                    hoverTint = barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.repeat,
                )
                YaIconButton(
                    icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                    onClick = onToggleLike,
                    enabled = track != null,
                    size = actionBtnSize,
                    iconSize = playerIconSize,
                    tint = if (track == null) barIconDisabledTint else barIconTint,
                    hoverTint = barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.like,
                )
            }

            // Right: lyrics, queue, sound settings, volume popup
            Row(
                modifier = (if (compactBar) Modifier else Modifier.weight(1f))
                    .padding(end = if (tightBar) 0.dp else if (compactBar) 2.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(rightGap, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val lyricsButtonEnabled = track != null &&
                    (hasAvailableLyricsContent(player.lyrics) || player.lyricsLoading || player.sidePanel == PlayerSidePanel.Lyrics)
                YaIconButton(
                    icon = YaIconId.Lyrics,
                    onClick = onOpenLyrics,
                    enabled = lyricsButtonEnabled,
                    active = player.sidePanel == PlayerSidePanel.Lyrics,
                    size = rightBtnSize,
                    iconSize = playerIconSize,
                    tint = when {
                        !lyricsButtonEnabled -> barIconDisabledTint
                        player.sidePanel == PlayerSidePanel.Lyrics -> Color.White
                        else -> barIconTint
                    },
                    hoverTint = barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.lyrics,
                )
                YaIconButton(
                    icon = YaIconId.Queue,
                    onClick = onOpenQueue,
                    enabled = track != null,
                    active = player.sidePanel == PlayerSidePanel.Queue,
                    size = rightBtnSize,
                    iconSize = playerIconSize,
                    tint = when {
                        track == null -> barIconDisabledTint
                        player.sidePanel == PlayerSidePanel.Queue -> Color.White
                        else -> barIconTint
                    },
                    hoverTint = barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.queue,
                )
                YaIconButton(
                    icon = YaIconId.Settings,
                    onClick = onOpenSoundSettings,
                    active = soundSettingsOpen,
                    size = rightBtnSize,
                    iconSize = playerIconSize,
                    tint = if (soundSettingsOpen) colors.controlsColorPrimaryDefaultEnabled else barIconTint,
                    hoverTint = if (soundSettingsOpen) colors.controlsColorPrimaryDefaultEnabled else barIconHoverTint,
                    hoverBackground = barIconHoverBg,
                    contentDescription = strings.soundSettings,
                )
                Box {
                    val devicesAccent = cloudSync.isRemoteControlling ||
                        cloudSync.v1IncompatibleActiveDevice ||
                        cloudSync.connectionState == CloudSyncConnectionState.ProtocolV1Incompatible
                    val devicesInteraction = remember { MutableInteractionSource() }
                    val devicesHovered by devicesInteraction.collectIsHoveredAsState()
                    val devicesTint = when {
                        devicesAccent || showDevicesPopup -> colors.controlsColorPrimaryDefaultEnabled
                        devicesHovered -> barIconHoverTint
                        else -> barIconTint
                    }
                    Box(
                        modifier = Modifier
                            .size(rightBtnSize)
                            .clip(CircleShape)
                            .background(
                                if (devicesHovered || showDevicesPopup) barIconHoverBg else Color.Transparent,
                                CircleShape,
                            )
                            .hoverable(devicesInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = devicesInteraction,
                                indication = null,
                                onClick = { showDevicesPopup = !showDevicesPopup },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = YnisonIcons.Devices,
                            contentDescription = strings.ynisonDevicesButtonDesc,
                            tint = devicesTint,
                            modifier = Modifier.size(playerIconSize),
                        )
                        if (devicesAccent) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 5.dp, end = 5.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.controlsColorPrimaryDefaultEnabled),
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
                        preferAbove = true,
                    )
                }
                Box(
                    modifier = Modifier
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    when (event.type) {
                                        PointerEventType.Enter, PointerEventType.Move, PointerEventType.Exit -> {
                                            volumeIconHovered = event.nextHoverState(volumeIconHovered)
                                        }
                                        PointerEventType.Scroll -> {
                                            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                            if (dy != 0f) {
                                                event.changes.forEach { it.consume() }
                                                val base = if (currentMuted) 0f else currentVolume
                                                val delta = if (dy < 0f) 0.05f else -0.05f
                                                currentOnVolumeChange((base + delta).coerceIn(0f, 1f))
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        },
                ) {
                    YaIconButton(
                        icon = if (effectiveMuted || effectiveVolume == 0f) YaIconId.VolumeOff else YaIconId.Volume,
                        onClick = onToggleMute,
                        size = rightBtnSize,
                        iconSize = playerIconSize,
                        tint = if (showVolumePopup) Color.White else barIconTint,
                        hoverTint = barIconHoverTint,
                        hoverBackground = barIconHoverBg,
                        contentDescription = strings.volume,
                    )
                    YaAnchoredPopup(
                        expanded = showVolumePopup,
                        onDismissRequest = {
                            volumeIconHovered = false
                            volumePopupHovered = false
                            volumeDragging = false
                            showVolumePopup = false
                        },
                        preferAbove = true,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        gap = 0.dp,
                        focusable = false,
                    ) {
                        DisposableEffect(Unit) {
                            onDispose {
                                volumePopupHovered = false
                                volumeDragging = false
                            }
                        }
                        Box(
                            modifier = Modifier
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            when (event.type) {
                                                PointerEventType.Enter, PointerEventType.Move -> {
                                                    val pos = event.changes.firstOrNull()?.position
                                                    volumePopupHovered = pos != null &&
                                                        pos.x in 0f..size.width.toFloat() &&
                                                        pos.y in 0f..size.height.toFloat()
                                                }
                                                PointerEventType.Exit -> volumePopupHovered = false
                                                PointerEventType.Release -> {
                                                    val pos = event.changes.firstOrNull()?.position
                                                    if (pos == null ||
                                                        pos.x !in 0f..size.width.toFloat() ||
                                                        pos.y !in 0f..size.height.toFloat()
                                                    ) {
                                                        volumePopupHovered = false
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        }
                                    }
                                }
                                .padding(bottom = 8.dp),
                        ) {
                            YaVerticalVolumeSlider(
                                volume = effectiveVolume,
                                muted = effectiveMuted,
                                onVolumeChange = onVolumeChange,
                                onToggleMute = onToggleMute,
                                onDraggingChange = { volumeDragging = it },
                            )
                        }
                    }
                }
            }
        }

        // Top progress bar track inside the clipped bar container so its corners follow barShape exactly
        if (track != null && (barHovered || railActive || transitionStartFraction != null)) {
            val railVisible = barHovered || railActive
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .height(if (railVisible) 4.dp else 2.dp)
                    .background(if (railVisible) Color.White.copy(alpha = 0.14f) else Color.Transparent),
            ) {
                if (railVisible) {
                    val railFillColor = if (railActive) thumbColor else Color.White.copy(alpha = 0.24f)
                    Spacer(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val progress = displayProgressProvider().coerceIn(0f, 1f)
                                if (progress > 0f) {
                                    drawRect(
                                        color = railFillColor,
                                        size = Size(size.width * progress, size.height),
                                    )
                                }
                            },
                    )
                }
                if (transitionStartFraction != null) {
                    val tailFrac = transitionStartFraction.coerceIn(0.01f, 0.99f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val startX = (size.width * tailFrac).coerceIn(0f, size.width)
                        drawRect(
                            color = thumbColor.copy(alpha = if (railVisible) 0.30f else 0.18f),
                            topLeft = Offset(startX, 0f),
                            size = Size((size.width - startX).coerceAtLeast(0f), size.height),
                        )
                    }
                }
            }
        }
        }

        // Top interactive progress bar overlay (unclipped so thumb circle shows cleanly on hover)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .zIndex(2f)
                .fillMaxWidth()
                .height(14.dp)
                .offset(y = (-3).dp)
                .hoverable(seekInteraction)
                .then(if (track != null && player.durationSec > 0f) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .pointerInput(track?.id, player.durationSec) {
                    if (track == null || player.durationSec <= 0f) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move -> {
                                    val x = event.changes.firstOrNull()?.position?.x
                                    if (x != null && size.width > 0) {
                                        hoverProgress = (x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                }
                                PointerEventType.Exit -> hoverProgress = null
                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(track?.id, player.durationSec) {
                    if (track == null || player.durationSec <= 0f) return@pointerInput
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            onSeek((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
                .pointerInput(track?.id, player.durationSec) {
                    if (track == null || player.durationSec <= 0f) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width > 0) {
                                dragProgress = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                        onDragCancel = { dragProgress = null },
                        onDragEnd = {
                            dragProgress?.let(onSeek)
                            dragProgress = null
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            if (size.width > 0) {
                                dragProgress = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                    )
                },
        ) {
            if (track != null && transitionStartFraction != null && barWidthPx > 0f) {
                val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val markerX = (size.width * clampedMarker)
                        .coerceIn(2.dp.toPx(), (size.width - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                    val railCenterY = 4.5.dp.toPx()
                    val halfTick = if (railActive) 4.5.dp.toPx() else 3.2.dp.toPx()
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(markerX, railCenterY - halfTick),
                        end = Offset(markerX, railCenterY + halfTick),
                        strokeWidth = 3.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color.White.copy(alpha = if (railActive) 0.95f else 0.80f),
                        start = Offset(markerX, railCenterY - halfTick),
                        end = Offset(markerX, railCenterY + halfTick),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = thumbColor,
                        radius = if (railActive) 3.dp.toPx() else 2.3.dp.toPx(),
                        center = Offset(markerX, railCenterY),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = if (railActive) 1.3.dp.toPx() else 1.0.dp.toPx(),
                        center = Offset(markerX, railCenterY),
                    )
                }
            }
            if (track != null && railActive && barWidthPx > 0f) {
                val thumbSizeDp = 12.dp
                val thumbHalfPx = with(density) { (thumbSizeDp / 2).toPx() }
                val thumbOffsetY = with(density) { (-1).dp.roundToPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            val thumbX = (barWidthPx * displayProgressProvider().coerceIn(0f, 1f) - thumbHalfPx)
                                .coerceIn(0f, (barWidthPx - thumbHalfPx * 2f).coerceAtLeast(0f))
                            IntOffset(thumbX.roundToInt(), thumbOffsetY)
                        }
                        .size(thumbSizeDp)
                        .clip(CircleShape)
                        .background(thumbColor),
                )
            }
        }

        // Unconstrained time tooltip pill above the progress bar so text is never clipped to the 14dp seek strip
        if (track != null && railActive && barWidthPx > 0f) {
            val pillWidthPx = if (seekTooltipWidthPx > 0) seekTooltipWidthPx.toFloat() else with(density) { 96.dp.toPx() }
            val tooltipOffsetY = with(density) { (-34).dp.roundToPx() }
            val tooltipShape = RoundedCornerShape(10.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .zIndex(3f)
                    .wrapContentSize(unbounded = true)
                    .offset {
                        val tooltipX = (barWidthPx * tooltipProgressProvider().coerceIn(0f, 1f) - pillWidthPx / 2f)
                            .coerceIn(8f, (barWidthPx - pillWidthPx - 8f).coerceAtLeast(8f))
                        IntOffset(tooltipX.roundToInt(), tooltipOffsetY)
                    }
                    .onSizeChanged { seekTooltipWidthPx = it.width }
                    .clip(tooltipShape)
                    .background(if (isNewYearTheme) Color(0xF0091829) else Color(0xEB0A0A0A))
                    .then(
                        if (isNewYearTheme) {
                            Modifier.border(1.dp, Color(0x338CD8FF), tooltipShape)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                PlaybackTimeLabel(
                    progressProvider = tooltipProgressProvider,
                    durationSec = player.durationSec,
                    color = Color.White,
                    fontSize = typo.fontSizeLabelXs,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    }
}

internal fun miniPlayerTintColor(
    rgb: RgbColor?,
    fallback: Color,
    isDark: Boolean,
): Color {
    val alpha = 0.86f
    if (rgb == null) return fallback.copy(alpha = alpha)
    val (h, s, _) = WavePalette.rgbToHsl(rgb)
    val clampedS = if (s < 8f) {
        (s * 0.5f).coerceIn(0f, 8f) / 100f
    } else if (isDark) {
        (s * 0.55f).coerceIn(12f, 52f) / 100f
    } else {
        (s * 0.45f).coerceIn(12f, 45f) / 100f
    }
    val l = if (isDark) 0.24f else 0.88f
    val a = clampedS * min(l, 1f - l)
    fun channel(n: Float): Float {
        val k = (n + h / 30f) % 12f
        return l - a * max(-1f, min(k - 3f, min(9f - k, 1f)))
    }
    return Color(
        red = channel(0f).coerceIn(0f, 1f),
        green = channel(8f).coerceIn(0f, 1f),
        blue = channel(4f).coerceIn(0f, 1f),
        alpha = alpha,
    )
}

internal fun miniPlayerProgressAccentColor(
    rgb: RgbColor?,
    fallbackAccent: Color,
    isDark: Boolean,
): Color {
    if (rgb == null) return fallbackAccent
    val raw = ColorExtractor.accentFromRgb(ApiRgbColor(rgb.r, rgb.g, rgb.b)).primary
    val lum = raw.luminance()
    return when {
        isDark && lum < 0.25f -> {
            val blend = (((0.25f - lum) / 0.25f) * 0.48f).coerceIn(0.18f, 0.48f)
            lerp(raw, Color.White, blend)
        }
        !isDark && lum > 0.72f -> {
            val blend = (((lum - 0.72f) / 0.28f) * 0.36f + 0.14f).coerceIn(0.14f, 0.48f)
            lerp(raw, Color.Black, blend)
        }
        else -> raw
    }
}

internal fun miniPlayerSwipeHintAlpha(
    offsetXPx: Float,
    thresholdPx: Float,
): Float {
    if (thresholdPx <= 0f) return 0f
    return ((abs(offsetXPx) - thresholdPx * 0.25f) / (thresholdPx * 0.75f)).coerceIn(0f, 0.85f)
}

internal enum class MiniPlayerCoverSpinDirection { Left, Right }

internal fun resolveMiniPlayerCoverSpinDirection(
    prevTrackId: String?,
    nextTrackId: String?,
    prevIndex: Int,
    nextIndex: Int,
    queueIds: List<String>,
    explicitSwipeDir: MiniPlayerCoverSpinDirection? = null,
): MiniPlayerCoverSpinDirection? {
    if (prevTrackId == null || nextTrackId == null || prevTrackId == nextTrackId) return null
    if (explicitSwipeDir != null) return explicitSwipeDir
    val prevIdxInQueue = queueIds.indexOf(prevTrackId)
    val nextIdxInQueue = queueIds.indexOf(nextTrackId)
    val (effPrev, effNext) = if (prevIdxInQueue >= 0 && nextIdxInQueue >= 0) {
        prevIdxInQueue to nextIdxInQueue
    } else if (prevIndex >= 0 && nextIndex >= 0 && prevIndex != nextIndex) {
        prevIndex to nextIndex
    } else {
        return MiniPlayerCoverSpinDirection.Left
    }
    if (queueIds.size > 2 && effPrev == queueIds.lastIndex && effNext == 0) {
        return MiniPlayerCoverSpinDirection.Left
    }
    if (queueIds.size > 2 && effPrev == 0 && effNext == queueIds.lastIndex) {
        return MiniPlayerCoverSpinDirection.Right
    }
    return if (effNext < effPrev) MiniPlayerCoverSpinDirection.Right else MiniPlayerCoverSpinDirection.Left
}

internal data class MiniPlayerCoverSpinFrame(
    val rotationYDeg: Float,
    val showIncoming: Boolean,
    val scale: Float,
)

internal fun evaluateMiniPlayerCoverSpin(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): MiniPlayerCoverSpinFrame {
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    return if (progress < 0.5f) {
        val halfT = (progress / 0.5f).coerceIn(0f, 1f)
        MiniPlayerCoverSpinFrame(
            rotationYDeg = sign * 90f * halfT,
            showIncoming = false,
            scale = 1f - 0.15f * halfT,
        )
    } else {
        val halfT = (progress - 0.5f) / 0.5f
        MiniPlayerCoverSpinFrame(
            rotationYDeg = -sign * 90f * (1f - halfT),
            showIncoming = true,
            scale = 0.85f + 0.15f * halfT.coerceIn(0f, 1.12f),
        )
    }
}

internal const val MINI_PLAYER_HOLD_SCRUB_MS = 260L

internal enum class MiniPlayerGestureMode {
    Idle,
    Swiping,
    Scrubbing,
}

internal fun computeMiniPlayerScrubProgress(xPx: Float, widthPx: Float): Float {
    if (widthPx <= 0f) return 0f
    return (xPx / widthPx).coerceIn(0f, 1f)
}

internal fun shouldStartMiniPlayerSwipe(
    totalDx: Float,
    totalDy: Float,
    touchSlop: Float,
): Boolean = abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * TRACK_SWIPE_SLOP_RATIO

@Composable
fun MiniPlayer(
    player: PlayerUiState,
    isLiked: Boolean,
    onTogglePlay: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenFullscreen: () -> Unit,
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
    onSeek: (Float) -> Unit = {},
    transitionStartFraction: Float? = null,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    positionSecFlow: StateFlow<Float>? = null,
    isAnimationActive: Boolean = true,
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val isNewYearTheme = YaWaveTheme.isNewYearTheme
    val lightMode = LocalLightMode.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val track = player.currentTrack
    var showDevicesSheet by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(20.dp)
    val trackRgb = track?.color?.let { RgbColor(it.r, it.g, it.b) }
    val miniFallbackBg = if (!isDark && !isNewYearTheme) {
        colors.backgroundColorPrimaryEnabledBasic
    } else {
        colors.backgroundColorPrimaryEnabledPlayer
    }
    val targetBgColor = remember(trackRgb, miniFallbackBg, isDark) {
        miniPlayerTintColor(
            rgb = trackRgb,
            fallback = miniFallbackBg,
            isDark = isDark,
        )
    }
    val bgColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "miniPlayerBgTint",
    )
    val targetAccentColor = remember(trackRgb, colors.controlsColorPrimaryDefaultEnabled, isDark) {
        miniPlayerProgressAccentColor(
            rgb = trackRgb,
            fallbackAccent = colors.controlsColorPrimaryDefaultEnabled,
            isDark = isDark,
        )
    }
    val accentColor by animateColorAsState(
        targetValue = targetAccentColor,
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "miniPlayerAccent",
    )
    val cardBase = if (isDark) {
        bgColor.compositeOver(colors.backgroundColorPrimaryEnabledBasic.copy(alpha = 0.94f))
    } else {
        bgColor.compositeOver(Color.White.copy(alpha = 0.96f))
    }
    val radianceBrush = Brush.horizontalGradient(
        0.0f to accentColor.copy(alpha = if (isDark) 0.20f else 0.12f),
        0.45f to accentColor.copy(alpha = if (isDark) 0.06f else 0.04f),
        1.0f to Color.Transparent,
    )
    val bevelBrush = Brush.verticalGradient(
        0.0f to (if (isDark) Color.White.copy(alpha = if (isNewYearTheme) 0.24f else 0.18f) else Color.White.copy(alpha = 0.75f)),
        1.0f to (if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.08f)),
    )
    val swipeController = rememberTrackSwipeController()
    var miniWidthPx by remember { mutableFloatStateOf(1f) }
    var actionClusterWidthPx by remember { mutableFloatStateOf(0f) }
    var scrubActive by remember(track?.id) { mutableStateOf(false) }
    var scrubProgress by remember(track?.id) { mutableStateOf<Float?>(null) }

    val currentHasTrack = rememberUpdatedState(track != null)
    val currentCanScrub = rememberUpdatedState(track != null && player.durationSec > 0f)
    val currentOnPrev = rememberUpdatedState(onPrev)
    val currentOnNext = rememberUpdatedState(onNext)
    val currentOnSeek = rememberUpdatedState(onSeek)
    val currentOnOpenFullscreen = rememberUpdatedState(onOpenFullscreen)

    val distThresholdPx = with(density) { TRACK_SWIPE_MIN_DISTANCE_DP.dp.toPx() }
    val velThresholdPx = with(density) { TRACK_SWIPE_MIN_VELOCITY_DP_PER_SEC.dp.toPx() }
    val maxVisualPx = with(density) { 56.dp.toPx() }

    val positionSecProvider = rememberPlaybackPositionProvider(player.positionSec, positionSecFlow)
    val smoothProgressState = rememberSmoothPlaybackProgressState(
        trackId = track?.id,
        positionSecProvider = positionSecProvider,
        durationSec = player.durationSec,
        isPlaying = player.isPlaying && isAnimationActive,
        isDragging = scrubActive,
    )
    val shownProgressProvider: () -> Float = {
        (if (scrubActive) scrubProgress else null)?.coerceIn(0f, 1f) ?: smoothProgressState.value
    }
    val progressBarHeight by animateDpAsState(
        targetValue = if (scrubActive) 4.dp else 2.5.dp,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "miniScrubBarHeight",
    )
    var pendingSwipeSpinDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
    LaunchedEffect(pendingSwipeSpinDir) {
        if (pendingSwipeSpinDir != null) {
            delay(1200L)
            pendingSwipeSpinDir = null
        }
    }
    var lastTrackId by remember { mutableStateOf(track?.id) }
    var lastTrackIndex by remember { mutableIntStateOf(player.index) }
    var outgoingCover by remember { mutableStateOf(track?.cover) }
    var incomingCover by remember { mutableStateOf(track?.cover) }
    var activeSpinDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    val coverSpinAnim = remember { Animatable(1f) }

    LaunchedEffect(track?.id) {
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = lastTrackId,
            nextTrackId = track?.id,
            prevIndex = lastTrackIndex,
            nextIndex = player.index,
            queueIds = player.queue.map { it.id },
            explicitSwipeDir = pendingSwipeSpinDir,
        )
        pendingSwipeSpinDir = null
        lastTrackId = track?.id
        lastTrackIndex = player.index
        if (dir != null && !lightMode && isAnimationActive) {
            val currentShown = if (coverSpinAnim.value >= 0.5f) incomingCover else outgoingCover
            outgoingCover = currentShown
            incomingCover = track?.cover
            activeSpinDir = dir
            coverSpinAnim.snapTo(0f)
            coverSpinAnim.animateTo(
                targetValue = 0.5f,
                animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
            )
            coverSpinAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
            )
        } else {
            outgoingCover = track?.cover
            incomingCover = track?.cover
            coverSpinAnim.snapTo(1f)
        }
    }
    LaunchedEffect(track?.id, track?.cover) {
        if (track?.id == lastTrackId) {
            incomingCover = track?.cover
            if (coverSpinAnim.value >= 1f) {
                outgoingCover = track?.cover
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (isDark) 12.dp else 8.dp,
                    shape = cardShape,
                    clip = true,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.46f else 0.14f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.16f),
                )
                .background(cardBase, cardShape)
                .background(radianceBrush, cardShape)
                .border(0.8.dp, bevelBrush, cardShape),
        ) {
            val remoteActiveDevice = cloudSync.activeDevice
            if (cloudSync.isRemoteControlling && remoteActiveDevice != null) {
                val remoteAccent = colors.controlsColorPrimaryDefaultEnabled
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(remoteAccent.copy(alpha = if (isDark) 0.16f else 0.10f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { showDevicesSheet = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = YnisonIcons.iconForDeviceType(remoteActiveDevice.type),
                        contentDescription = null,
                        tint = remoteAccent,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = strings.ynisonPlayingOnDevice(remoteActiveDevice.title),
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (cloudSync.simultaneousPlaybackEnabled) {
                                    remoteAccent.copy(alpha = if (isDark) 0.28f else 0.18f)
                                } else if (isDark) {
                                    Color.White.copy(alpha = 0.08f)
                                } else {
                                    Color.Black.copy(alpha = 0.06f)
                                },
                            )
                            .border(
                                width = 0.8.dp,
                                color = if (cloudSync.simultaneousPlaybackEnabled) {
                                    remoteAccent.copy(alpha = 0.70f)
                                } else if (isDark) {
                                    Color.White.copy(alpha = 0.12f)
                                } else {
                                    Color.Black.copy(alpha = 0.10f)
                                },
                                shape = RoundedCornerShape(999.dp),
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onToggleSimultaneousPlayback(!cloudSync.simultaneousPlaybackEnabled) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = strings.ynisonSimultaneousBadge,
                            color = if (cloudSync.simultaneousPlaybackEnabled) remoteAccent else colors.controlsColorPrimaryTextEnabled,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(remoteAccent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onTakeOverHere)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = strings.ynisonSwitchHere,
                            color = colors.controlsColorPrimaryOnDefaultEnabled,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .onSizeChanged { miniWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .then(if (track != null) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .pointerInput(track?.id, distThresholdPx, velThresholdPx, maxVisualPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        if (!currentHasTrack.value) return@awaitEachGesture

                        val touchSlop = viewConfiguration.touchSlop
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)
                        var mode = MiniPlayerGestureMode.Idle
                        var rawDx = 0f
                        var completed = false
                        var latestX = down.position.x
                        var stillDown = true

                        val inActionCluster = actionClusterWidthPx > 0f &&
                            down.position.x > size.width - actionClusterWidthPx - 10.dp.toPx()
                        val holdJob = if (inActionCluster) {
                            null
                        } else {
                            coroutineScope.launch {
                                delay(MINI_PLAYER_HOLD_SCRUB_MS)
                                if (stillDown && mode == MiniPlayerGestureMode.Idle && currentCanScrub.value) {
                                    mode = MiniPlayerGestureMode.Scrubbing
                                    scrubActive = true
                                    scrubProgress = computeMiniPlayerScrubProgress(latestX, miniWidthPx)
                                }
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                latestX = change.position.x

                                if (!change.pressed) {
                                    stillDown = false
                                    holdJob?.cancel()
                                    when (mode) {
                                        MiniPlayerGestureMode.Scrubbing -> {
                                            val target = computeMiniPlayerScrubProgress(change.position.x, miniWidthPx)
                                            scrubActive = false
                                            scrubProgress = null
                                            if (!change.isConsumed) {
                                                change.consume()
                                                currentOnSeek.value(target)
                                            }
                                        }
                                        MiniPlayerGestureMode.Swiping -> {
                                            if (!change.isConsumed) {
                                                change.consume()
                                                completed = true
                                            }
                                        }
                                        MiniPlayerGestureMode.Idle -> {
                                            if (!change.isConsumed) {
                                                val inBounds = change.position.x in 0f..size.width.toFloat() &&
                                                    change.position.y in 0f..size.height.toFloat()
                                                if (inBounds) {
                                                    change.consume()
                                                    currentOnOpenFullscreen.value()
                                                }
                                            }
                                        }
                                    }
                                    break
                                }

                                if (change.isConsumed && mode != MiniPlayerGestureMode.Scrubbing) {
                                    stillDown = false
                                    holdJob?.cancel()
                                    break
                                }

                                when (mode) {
                                    MiniPlayerGestureMode.Scrubbing -> {
                                        change.consume()
                                        scrubProgress = computeMiniPlayerScrubProgress(change.position.x, miniWidthPx)
                                    }
                                    MiniPlayerGestureMode.Swiping -> {
                                        val dx = change.positionChange().x
                                        change.consume()
                                        rawDx += dx
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        val visual = (rawDx * 0.45f).coerceIn(-maxVisualPx, maxVisualPx)
                                        coroutineScope.launch { swipeController.offsetX.snapTo(visual) }
                                    }
                                    MiniPlayerGestureMode.Idle -> {
                                        val totalDx = change.position.x - down.position.x
                                        val totalDy = change.position.y - down.position.y
                                        if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                            holdJob?.cancel()
                                            if (shouldStartMiniPlayerSwipe(totalDx, totalDy, touchSlop)) {
                                                mode = MiniPlayerGestureMode.Swiping
                                                change.consume()
                                                rawDx = totalDx
                                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                                val visual = (rawDx * 0.45f).coerceIn(-maxVisualPx, maxVisualPx)
                                                coroutineScope.launch { swipeController.offsetX.snapTo(visual) }
                                            } else {
                                                stillDown = false
                                                break
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            stillDown = false
                            holdJob?.cancel()
                            if (scrubActive) {
                                scrubActive = false
                                scrubProgress = null
                            }
                        }

                        if (mode == MiniPlayerGestureMode.Swiping) {
                            if (completed) {
                                val velocityX = velocityTracker.calculateVelocity().x
                                when (
                                    resolveTrackSwipeDirection(
                                        dragOffsetPx = rawDx,
                                        velocityXPxPerSec = velocityX,
                                        distanceThresholdPx = distThresholdPx,
                                        velocityThresholdPxPerSec = velThresholdPx,
                                    )
                                ) {
                                    TrackSwipeDirection.Next -> {
                                        pendingSwipeSpinDir = MiniPlayerCoverSpinDirection.Left
                                        currentOnNext.value()
                                    }
                                    TrackSwipeDirection.Prev -> {
                                        pendingSwipeSpinDir = MiniPlayerCoverSpinDirection.Right
                                        currentOnPrev.value()
                                    }
                                    TrackSwipeDirection.None -> Unit
                                }
                            }
                            coroutineScope.launch {
                                swipeController.offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    }
                },
        ) {
            if (scrubActive) {
                val scrubWashColor = accentColor.copy(alpha = if (isDark) 0.22f else 0.16f)
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val progress = shownProgressProvider().coerceIn(0f, 1f)
                            if (progress > 0f) {
                                drawRect(
                                    color = scrubWashColor,
                                    size = Size(size.width * progress, size.height),
                                )
                            }
                        },
                )
            }
            MixTransitionOverlay(
                activeMix = activeMixVisual,
                enabled = mixTransitionAnimation,
                isPlaying = player.isPlaying && isAnimationActive,
                surface = MixVisualSurface.MiniBar,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val coverShape = RoundedCornerShape(10.dp)
                val showOutgoingCover by remember { derivedStateOf { coverSpinAnim.value < 0.5f } }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .graphicsLayer {
                            val spinFrame = evaluateMiniPlayerCoverSpin(coverSpinAnim.value, activeSpinDir)
                            rotationY = spinFrame.rotationYDeg
                            scaleX = spinFrame.scale
                            scaleY = spinFrame.scale
                            cameraDistance = 8.5f * this.density
                        }
                        .shadow(4.dp, coverShape, clip = true)
                        .border(
                            width = 0.5.dp,
                            color = Color.White.copy(alpha = if (isDark) 0.14f else 0.06f),
                            shape = coverShape,
                        ),
                ) {
                    CoverImage(
                        url = incomingCover,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        requestPx = 128,
                        modifier = Modifier.graphicsLayer {
                            alpha = if (coverSpinAnim.value >= 0.5f || outgoingCover == incomingCover) 1f else 0f
                        },
                    )
                    if (showOutgoingCover && outgoingCover != incomingCover) {
                        CoverImage(
                            url = outgoingCover,
                            size = 44.dp,
                            cornerRadius = 10.dp,
                            requestPx = 128,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .drawWithContent {
                            clipRect(
                                left = 0f,
                                top = -8.dp.toPx(),
                                right = size.width,
                                bottom = size.height + 8.dp.toPx(),
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 2.dp)
                            .graphicsLayer {
                                val ox = swipeController.offsetX.value
                                alpha = if (ox > 0f) miniPlayerSwipeHintAlpha(ox, maxVisualPx) else 0f
                            },
                    ) {
                        YaIcon(
                            icon = YaIconId.Prev,
                            size = 16.dp,
                            tint = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 4.dp)
                            .graphicsLayer {
                                val ox = swipeController.offsetX.value
                                alpha = if (ox < 0f) miniPlayerSwipeHintAlpha(ox, maxVisualPx) else 0f
                            },
                    ) {
                        YaIcon(
                            icon = YaIconId.Next,
                            size = 16.dp,
                            tint = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationX = swipeController.offsetX.value },
                    ) {
                            if (scrubActive && player.durationSec > 0f) {
                                PlaybackTimeLabel(
                                    progressProvider = shownProgressProvider,
                                    durationSec = player.durationSec,
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track?.title ?: strings.myWave,
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = track?.title ?: strings.myWave,
                                        color = colors.controlsColorPrimaryTextEnabledVariant,
                                        fontFamily = typo.headlineFontFamily,
                                        fontSize = 14.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .then(
                                                if (lightMode || !isAnimationActive) {
                                                    Modifier
                                                } else {
                                                    Modifier.basicMarquee(
                                                        iterations = Int.MAX_VALUE,
                                                        repeatDelayMillis = 1600,
                                                        initialDelayMillis = 1600,
                                                        spacing = MarqueeSpacing(36.dp),
                                                        velocity = 32.dp,
                                                    )
                                                },
                                            ),
                                    )
                                    if (track?.explicit == true) {
                                        ExplicitMark(tint = colors.controlsColorPrimaryTextEnabled)
                                    }
                                    if (track != null && track.id in LocalSloplessAiTrackIds.current) {
                                        AiBadge()
                                    }
                                }
                                if (!track?.artists.isNullOrEmpty()) {
                                    Text(
                                        text = track.artists,
                                        color = colors.controlsColorPrimaryTextEnabled,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                    }
                }
                Spacer(Modifier.width(6.dp))
                Row(
                    modifier = Modifier.onSizeChanged { actionClusterWidthPx = it.width.toFloat() },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (track != null) {
                        val miniLikeInteraction = remember { MutableInteractionSource() }
                        val miniLikePressed by miniLikeInteraction.collectIsPressedAsState()
                        val miniLikeScale by animateFloatAsState(
                            targetValue = if (miniLikePressed) 0.88f else 1f,
                            animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                            label = "miniLikeScale",
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .scale(miniLikeScale)
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = miniLikeInteraction,
                                    indication = null,
                                    onClick = onToggleLike,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaIcon(
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                size = 20.dp,
                                tint = if (isLiked) Color(0xFFFF3B30) else colors.controlsColorPrimaryTextEnabled,
                                contentDescription = if (isLiked) strings.unlike else strings.like,
                            )
                        }
                    }
                    val miniPlayInteraction = remember { MutableInteractionSource() }
                    val miniPlayPressed by miniPlayInteraction.collectIsPressedAsState()
                    val miniPlayScale by animateFloatAsState(
                        targetValue = if (miniPlayPressed) 0.90f else 1f,
                        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                        label = "miniPlayScale",
                    )
                    val playBg = if (track != null) {
                        if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
                    } else {
                        colors.controlsColorPrimaryDefaultEnabled
                    }
                    val playIconTint = if (track != null) {
                        colors.controlsColorPrimaryTextEnabledVariant
                    } else {
                        colors.controlsColorPrimaryOnDefaultEnabled
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .scale(miniPlayScale)
                            .clip(CircleShape)
                            .background(playBg, CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = miniPlayInteraction, indication = null, onClick = onTogglePlay),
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
                            label = "miniPlayPauseIcon",
                        ) { playing ->
                            YaIcon(
                                icon = if (playing) YaIconId.Pause else YaIconId.Play,
                                size = 20.dp,
                                tint = playIconTint,
                                contentDescription = if (playing) strings.pause else strings.play,
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 3.dp)
                    .height(progressBarHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)),
            ) {
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val progress = shownProgressProvider().coerceIn(0f, 1f)
                            if (progress > 0f) {
                                drawRect(
                                    color = accentColor,
                                    size = Size(size.width * progress, size.height),
                                )
                            }
                        },
                )
                if (track != null && transitionStartFraction != null) {
                    val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                    val markerBase = if (isDark) Color.White else Color.Black
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val markerX = (size.width * clampedMarker)
                            .coerceIn(1.dp.toPx(), (size.width - 1.dp.toPx()).coerceAtLeast(1.dp.toPx()))
                        drawRect(
                            color = markerBase.copy(alpha = 0.24f),
                            topLeft = Offset(markerX, 0f),
                            size = Size((size.width - markerX).coerceAtLeast(0f), size.height),
                        )
                        val tickWidth = 2.dp.toPx()
                        drawRect(
                            color = markerBase.copy(alpha = 0.85f),
                            topLeft = Offset((markerX - tickWidth * 0.5f).coerceAtLeast(0f), 0f),
                            size = Size(tickWidth, size.height),
                        )
                    }
                }
            }
        }
        }
    }

    if (showDevicesSheet) {
        YnisonDevicesBottomSheet(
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
    }
}

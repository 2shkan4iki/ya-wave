package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import com.yawave.app.getPlatform
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.BeatEnvelopeSmoother
import com.yawave.app.audio.easeBeat
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.ClipsApi
import com.yawave.app.network.Fmt
import com.yawave.app.network.artistBrief
import com.yawave.app.network.model.RgbColor as ApiRgbColor
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WheelItem
import com.yawave.app.network.model.formatCutoutUrl
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AiBadge
import com.yawave.app.ui.components.ArtistClickAction
import com.yawave.app.ui.components.ArtistPickerMenu
import com.yawave.app.ui.components.BeatAuraCanvas
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.MobileWaveBlobImage
import com.yawave.app.ui.components.WaveTuneDropdown
import com.yawave.app.ui.components.WaveVibeDropdownMenu
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaVerticalVolumeSlider
import com.yawave.app.ui.components.nextHoverState
import com.yawave.app.ui.components.rememberAuraClockState
import com.yawave.app.ui.components.rememberBeatLevelState
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.components.resolveTrackArtistClick
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.localizeWaveText
import com.yawave.app.ui.shell.LocalIsSwipeBackUnderlay
import com.yawave.app.ui.shell.LocalMobileBottomOverlayPadding
import com.yawave.app.ui.shell.LocalMobileTopOverlayPadding
import com.yawave.app.ui.shell.LocalRouteScrollReadOnly
import com.yawave.app.ui.shell.LocalSplashVisible
import com.yawave.app.ui.shell.LocalWindowControlsHeight
import com.yawave.app.ui.shell.MiniPlayerCoverSpinDirection
import com.yawave.app.ui.shell.MobileTopBarWaveContextPill
import com.yawave.app.ui.shell.RegisterMobileTopBar
import com.yawave.app.ui.shell.evaluateMiniPlayerCoverSpin
import com.yawave.app.ui.shell.interactiveTrackSwipe
import com.yawave.app.ui.shell.isPrimaryPointerPress
import com.yawave.app.ui.shell.rememberInteractiveTrackSwipeController
import com.yawave.app.ui.shell.rememberPlaybackPositionProvider
import com.yawave.app.ui.shell.rememberSmoothPlaybackProgressState
import com.yawave.app.ui.shell.rememberTransitionStartFraction
import com.yawave.app.ui.shell.resolveAdjacentTrack
import com.yawave.app.ui.shell.resolveMiniPlayerCoverSpinDirection
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.DEFAULT_WAVE_FPS
import com.yawave.app.ui.state.WAVE_FPS_VSYNC
import com.yawave.app.ui.state.WavePlaybackMode
import com.yawave.app.ui.state.normalizeWaveFps
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.WinterPalette
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme
import com.yawave.app.ui.wave.OriginalVibeRenderer
import com.yawave.app.ui.wave.StaticWaveBitmapCache
import com.yawave.app.ui.wave.VibePalette
import com.yawave.app.ui.wave.VibeUniforms
import com.yawave.app.ui.wave.VibeWorkerState
import com.yawave.app.ui.wave.WaveClipVideoSurface
import com.yawave.app.ui.wave.createOriginalVibeGpuShader
import com.yawave.app.ui.wave.createPremulRgbaBitmap
import com.yawave.app.ui.wave.rememberWaveClipFrame
import com.yawave.app.ui.wave.renderStaticWaveBitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class WaveSurfacePalette(
    val baseBg: Color,
    val useDarkContent: Boolean,
    val titleColor: Color,
    val controlBg: Color,
    val controlHoverBg: Color,
    val controlPressedBg: Color,
    val controlTint: Color,
    val disabledControlTint: Color,
    val likeIdleTint: Color,
    val pillBg: Color,
    val pillFill: Color,
    val pillSeekFill: Color,
    val pillText: Color,
    val mobilePillBg: Color,
    val mobilePillBorder: Color,
    val mobilePillPlayBg: Color,
    val mobilePillText: Color,
    val contextPillBg: Color,
    val contextPillHoverBg: Color,
    val contextPillText: Color,
    val contextCloseTint: Color,
    val contextCloseHoverTint: Color,
    val playPauseBg: Color,
    val playPauseHoverBg: Color,
    val playPauseFg: Color,
    val tuneIconTint: Color,
    val tuneTextTint: Color,
    val wheelFallbackBg: Color,
    val wheelFallbackIconTint: Color,
    val wheelSubtitle: Color,
    val wheelTitleSelected: Color,
    val wheelTitleNormal: Color,
    val mobileWheelSubtitle: Color,
    val mobileWheelLabelSelected: Color,
    val mobileWheelLabelNormal: Color,
    val auraAlpha: Float,
)

internal fun resolveWaveSurfacePalette(
    isDark: Boolean,
    hasMediaBackdrop: Boolean,
    isWinter: Boolean = false,
): WaveSurfacePalette {
    val lightInk = !isDark && !hasMediaBackdrop
    val baseBg = when {
        isWinter && isDark -> WinterPalette.DarkBaseBg
        isWinter -> WinterPalette.LightBaseBg
        isDark -> Color.Black
        else -> Color(0xFFF5F5F5)
    }
    return if (lightInk) {
        val ink = if (isWinter) Color(0xFF0D2238) else Color(0xFF141414)
        WaveSurfacePalette(
            baseBg = baseBg,
            useDarkContent = true,
            titleColor = ink,
            controlBg = Color.Black.copy(alpha = 0.08f),
            controlHoverBg = Color.Black.copy(alpha = 0.14f),
            controlPressedBg = Color.Black.copy(alpha = 0.20f),
            controlTint = ink.copy(alpha = 0.85f),
            disabledControlTint = ink.copy(alpha = 0.28f),
            likeIdleTint = ink.copy(alpha = 0.72f),
            pillBg = Color.Black.copy(alpha = 0.08f),
            pillFill = Color.Black.copy(alpha = 0.08f),
            pillSeekFill = Color.Black.copy(alpha = 0.15f),
            pillText = ink.copy(alpha = 0.92f),
            mobilePillBg = Color.White.copy(alpha = 0.84f),
            mobilePillBorder = Color.Black.copy(alpha = 0.10f),
            mobilePillPlayBg = Color.Black.copy(alpha = 0.08f),
            mobilePillText = ink,
            contextPillBg = Color.Black.copy(alpha = 0.08f),
            contextPillHoverBg = Color.Black.copy(alpha = 0.14f),
            contextPillText = ink,
            contextCloseTint = ink.copy(alpha = 0.56f),
            contextCloseHoverTint = ink.copy(alpha = 0.90f),
            playPauseBg = Color.Black.copy(alpha = 0.12f),
            playPauseHoverBg = Color.Black.copy(alpha = 0.18f),
            playPauseFg = ink,
            tuneIconTint = ink.copy(alpha = 0.88f),
            tuneTextTint = ink.copy(alpha = 0.92f),
            wheelFallbackBg = Color.Black.copy(alpha = 0.08f),
            wheelFallbackIconTint = ink,
            wheelSubtitle = ink.copy(alpha = 0.54f),
            wheelTitleSelected = ink,
            wheelTitleNormal = ink.copy(alpha = 0.86f),
            mobileWheelSubtitle = ink.copy(alpha = 0.62f),
            mobileWheelLabelSelected = ink,
            mobileWheelLabelNormal = ink.copy(alpha = 0.72f),
            auraAlpha = 0.60f,
        )
    } else {
        WaveSurfacePalette(
            baseBg = baseBg,
            useDarkContent = false,
            titleColor = Color.White,
            controlBg = Color.White.copy(alpha = 0.12f).compositeOver(Color.Black.copy(alpha = 0.34f)),
            controlHoverBg = Color.White.copy(alpha = 0.20f).compositeOver(Color.Black.copy(alpha = 0.38f)),
            controlPressedBg = Color.White.copy(alpha = 0.26f).compositeOver(Color.Black.copy(alpha = 0.42f)),
            controlTint = Color.White.copy(alpha = 0.85f),
            disabledControlTint = Color.White.copy(alpha = 0.25f),
            likeIdleTint = Color.White.copy(alpha = 0.72f),
            pillBg = Color.White.copy(alpha = 0.12f).compositeOver(Color.Black.copy(alpha = 0.34f)),
            pillFill = Color.White.copy(alpha = 0.18f),
            pillSeekFill = Color.White.copy(alpha = 0.16f),
            pillText = Color.White,
            mobilePillBg = if (isWinter) Color(0xC20B1B2E) else Color(0xB8141414),
            mobilePillBorder = Color.White.copy(alpha = 0.10f),
            mobilePillPlayBg = Color.White.copy(alpha = 0.14f),
            mobilePillText = Color.White,
            contextPillBg = Color.Black.copy(alpha = 0.46f),
            contextPillHoverBg = Color(0x66000000),
            contextPillText = Color.White,
            contextCloseTint = Color(0x80FFFFFF),
            contextCloseHoverTint = Color(0xE6FFFFFF),
            playPauseBg = Color.White.copy(alpha = 0.24f),
            playPauseHoverBg = Color.White.copy(alpha = 0.32f),
            playPauseFg = Color.White,
            tuneIconTint = Color.White,
            tuneTextTint = Color.White,
            wheelFallbackBg = Color.White.copy(alpha = 0.12f),
            wheelFallbackIconTint = Color.White,
            wheelSubtitle = Color.White.copy(alpha = 0.68f),
            wheelTitleSelected = Color.White,
            wheelTitleNormal = Color.White.copy(alpha = 0.94f),
            mobileWheelSubtitle = Color.White.copy(alpha = 0.74f),
            mobileWheelLabelSelected = Color.White,
            mobileWheelLabelNormal = Color.White.copy(alpha = 0.94f),
            auraAlpha = 1f,
        )
    }
}

internal fun shouldShowWaveStageCover(
    hasTrack: Boolean,
    waveTrackCoverEnabled: Boolean,
): Boolean = hasTrack && !waveTrackCoverEnabled

internal data class WaveMobileStageMetrics(
    val compactTitle: Boolean,
    val titleAreaHeight: Dp = 112.dp,
    val titleToPlayGap: Dp,
    val playButtonSize: Dp,
    val playIconSize: Dp,
    val coverSize: Dp = 112.dp,
    val playToPillGap: Dp,
    val pillToTuneGap: Dp,
    val wheelHeight: Dp,
)

internal fun computeWaveMobileStageMetrics(availableHeight: Dp, hasTrack: Boolean): WaveMobileStageMetrics {
    val tight = availableHeight < if (hasTrack) 580.dp else 460.dp
    val veryTight = availableHeight < if (hasTrack) 490.dp else 390.dp
    return when {
        veryTight -> WaveMobileStageMetrics(
            compactTitle = true,
            titleAreaHeight = 76.dp,
            titleToPlayGap = 10.dp,
            playButtonSize = 64.dp,
            playIconSize = 26.dp,
            coverSize = 84.dp,
            playToPillGap = 10.dp,
            pillToTuneGap = 8.dp,
            wheelHeight = 152.dp,
        )
        tight -> WaveMobileStageMetrics(
            compactTitle = true,
            titleAreaHeight = 92.dp,
            titleToPlayGap = 14.dp,
            playButtonSize = 72.dp,
            playIconSize = 30.dp,
            coverSize = 98.dp,
            playToPillGap = 14.dp,
            pillToTuneGap = 10.dp,
            wheelHeight = 166.dp,
        )
        else -> WaveMobileStageMetrics(
            compactTitle = false,
            titleAreaHeight = 112.dp,
            titleToPlayGap = 22.dp,
            playButtonSize = 82.dp,
            playIconSize = 34.dp,
            coverSize = 116.dp,
            playToPillGap = 22.dp,
            pillToTuneGap = 14.dp,
            wheelHeight = 182.dp,
        )
    }
}

internal data class WaveDesktopLayout(
    val headerY: Dp,
    val titleTop: Dp,
    val titleAreaH: Dp,
    val coverSize: Dp,
    val coverY: Dp,
    val pillY: Dp,
    val transportY: Dp,
    val tuneY: Dp,
    val auraCenterY: Float,
)

internal fun computeWaveDesktopLayout(
    maxHeight: Dp,
    canPinWave: Boolean,
    windowTop: Dp = 0.dp,
): WaveDesktopLayout {
    val wh = maxHeight + 20.dp
    val dpShift = maxOf(wh - 248.dp, minOf(wh - 200.dp, 600.dp)) - 600.dp
    val dbShift = maxOf(wh / 2f - 458.dp, minOf(wh / 2f - 442.dp, (-42).dp)) + 42.dp
    val auraCenterY = if (maxHeight > 0.dp) ((284.dp + dbShift) / maxHeight).coerceIn(0.25f, 0.65f) else 0.42f
    val defaultHeaderY = maxOf(windowTop + 4.dp, if (canPinWave) 24.dp else 38.dp)
    val defaultTitleTop = if (canPinWave) 84.dp else 98.dp
    val defaultCoverY = (384.dp + dpShift).coerceAtLeast(defaultTitleTop + 96.dp)
    val defaultPillY = defaultCoverY + 112.dp
    val defaultTransportY = defaultCoverY + 196.dp
    val defaultTuneY = defaultCoverY + 280.dp
    val tunePillHeight = 38.dp
    val bottomMargin = 16.dp

    if (defaultTuneY + tunePillHeight + bottomMargin <= maxHeight) {
        return WaveDesktopLayout(
            headerY = defaultHeaderY,
            titleTop = defaultTitleTop,
            titleAreaH = (defaultCoverY - 2.dp - defaultTitleTop).coerceAtLeast(72.dp),
            coverSize = 96.dp,
            coverY = defaultCoverY,
            pillY = defaultPillY,
            transportY = defaultTransportY,
            tuneY = defaultTuneY,
            auraCenterY = auraCenterY,
        )
    }

    val headerY = maxOf(windowTop + 4.dp, if (maxHeight < 480.dp) 12.dp else 20.dp)
    val tuneY = (maxHeight - bottomMargin - tunePillHeight).coerceAtLeast(180.dp)
    val transportGap = if (maxHeight < 480.dp) 10.dp else 18.dp
    val transportY = (tuneY - 64.dp - transportGap).coerceAtLeast(108.dp)
    val pillGap = if (maxHeight < 480.dp) 10.dp else 16.dp
    val pillY = (transportY - 64.dp - pillGap).coerceAtLeast(52.dp)
    val coverGap = if (maxHeight < 480.dp) 8.dp else 14.dp

    val coverSize = when {
        maxHeight < 460.dp -> 56.dp
        maxHeight < 520.dp -> 72.dp
        else -> 86.dp
    }
    val coverY = (pillY - coverSize - coverGap).coerceAtLeast(headerY + 24.dp)
    val titleTop = (headerY + 28.dp).coerceAtMost((coverY - 32.dp).coerceAtLeast(headerY + 18.dp))
    val titleAreaH = (coverY - 4.dp - titleTop).coerceAtLeast(32.dp)
    return WaveDesktopLayout(
        headerY = headerY,
        titleTop = titleTop,
        titleAreaH = titleAreaH,
        coverSize = coverSize,
        coverY = coverY,
        pillY = pillY,
        transportY = transportY,
        tuneY = tuneY,
        auraCenterY = auraCenterY,
    )
}

internal fun resolveWaveStageArtistClick(
    isPlayingWave: Boolean,
    currentTrack: Track?,
): ArtistClickAction =
    if (isPlayingWave && currentTrack != null && currentTrack.artists.isNotBlank()) {
        resolveTrackArtistClick(currentTrack)
    } else {
        ArtistClickAction.None
    }

internal fun resolveWaveSourceLabel(
    canPinWave: Boolean,
    sourceTitle: String,
    selectedName: String?,
    myWaveLabel: String,
    langCode: String,
    hasNonWaveSource: Boolean = false,
): String {
    if (!canPinWave && !hasNonWaveSource) return myWaveLabel
    return sourceTitle.takeIf { it.isNotEmpty() }?.let { localizeWaveText(it, langCode) }
        ?: selectedName
        ?: myWaveLabel
}

internal fun resolveWaveTopHeaderLabel(
    canPinWave: Boolean,
    sourceTitle: String,
    sourceLabel: String,
    myWaveLabel: String,
    langCode: String,
    hasNonWaveSource: Boolean = false,
): String {
    if (!canPinWave && !hasNonWaveSource) return myWaveLabel
    val raw = localizeWaveText(sourceTitle, langCode).trim()
    val stripped = raw
        .removePrefix("Моя волна по ")
        .removePrefix("My Vibe by ")
        .trim()
        .removeSurrounding("«", "»")
    return stripped.ifBlank { sourceLabel }
}

internal fun resolveWaveStageTitle(
    isPlayingWave: Boolean,
    currentTrackArtists: String?,
    topHeaderLabel: String,
): String {
    return if (isPlayingWave && !currentTrackArtists.isNullOrBlank()) {
        currentTrackArtists
    } else {
        topHeaderLabel
    }
}

internal data class WaveSwipeSlotTransform(
    val translationXPx: Float,
    val scale: Float,
    val alpha: Float,
    val visible: Boolean,
)

internal fun evaluateWaveSwipeSlotTransform(
    slotDelta: Int,
    swipeOffsetPx: Float,
    pageWidthPx: Float,
): WaveSwipeSlotTransform {
    val w = pageWidthPx.coerceAtLeast(1f)
    val norm = (swipeOffsetPx / w).coerceIn(-1f, 1f)
    val p = abs(norm)
    return when {
        slotDelta == 0 -> WaveSwipeSlotTransform(
            translationXPx = swipeOffsetPx,
            scale = 1f - 0.06f * p,
            alpha = (1f - 0.32f * p).coerceIn(0f, 1f),
            visible = true,
        )
        slotDelta > 0 -> WaveSwipeSlotTransform(
            translationXPx = w + swipeOffsetPx,
            scale = 0.94f + 0.06f * p,
            alpha = (0.50f + 0.50f * p).coerceIn(0f, 1f),
            visible = swipeOffsetPx < -0.5f,
        )
        else -> WaveSwipeSlotTransform(
            translationXPx = -w + swipeOffsetPx,
            scale = 0.94f + 0.06f * p,
            alpha = (0.50f + 0.50f * p).coerceIn(0f, 1f),
            visible = swipeOffsetPx > 0.5f,
        )
    }
}

@Composable
fun WavePage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val wave = state.wave
    val offlineWave = state.offlineMode || wave.playbackMode == WavePlaybackMode.Offline
    val isGuestInRoom = state.isSyncRoomGuest
    val waveCustomizeBlocked = offlineWave || isGuestInRoom
    val selected = wave.selectedItem
    val currentTrack = state.player.currentTrack
    val isPlayingWave = state.player.isPlaying && currentTrack != null
    val transitionStartFraction = rememberTransitionStartFraction(state)
    val selectedName = selected?.name?.takeIf { it.isNotEmpty() }?.let { localizeWaveText(it, strings.langCode) }
    val activeStation = wave.activeStation
    val canPinWave = activeStation.isNotBlank() && activeStation != com.yawave.app.network.model.WAVE
    val hasNonWaveSource = !state.player.isWaveQueue &&
        currentTrack != null &&
        state.player.sourceTitle.isNotBlank()
    val showContextPill = (canPinWave || hasNonWaveSource) && !isGuestInRoom
    val isWavePinned = canPinWave && state.isTargetPinned("station:$activeStation")
    val sourceLabel = resolveWaveSourceLabel(
        canPinWave = canPinWave,
        sourceTitle = state.player.sourceTitle,
        selectedName = selectedName,
        myWaveLabel = strings.myWave,
        langCode = strings.langCode,
        hasNonWaveSource = hasNonWaveSource,
    )
    val topHeaderLabel = remember(canPinWave, hasNonWaveSource, state.player.sourceTitle, sourceLabel, strings.myWave, strings.langCode) {
        resolveWaveTopHeaderLabel(
            canPinWave = canPinWave,
            sourceTitle = state.player.sourceTitle,
            sourceLabel = sourceLabel,
            myWaveLabel = strings.myWave,
            langCode = strings.langCode,
            hasNonWaveSource = hasNonWaveSource,
        )
    }
    val stageArtistAction = remember(isPlayingWave, currentTrack?.id, currentTrack?.artistList) {
        resolveWaveStageArtistClick(isPlayingWave = isPlayingWave, currentTrack = currentTrack)
    }
    var stageArtistPickerOpen by remember(currentTrack?.id, isPlayingWave) { mutableStateOf(false) }

    val stageTitle = resolveWaveStageTitle(
        isPlayingWave = isPlayingWave,
        currentTrackArtists = currentTrack?.artists,
        topHeaderLabel = topHeaderLabel,
    )
    var tuneOpen by remember { mutableStateOf(false) }
    LaunchedEffect(waveCustomizeBlocked) {
        if (waveCustomizeBlocked) tuneOpen = false
    }
    var volumeOpen by remember { mutableStateOf(false) }
    var volumeIconHovered by remember { mutableStateOf(false) }
    var volumePopupHovered by remember { mutableStateOf(false) }
    var volumeDragging by remember { mutableStateOf(false) }
    var trackMenuOpen by remember { mutableStateOf(false) }
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val currentVolume by rememberUpdatedState(state.player.volume)
    val currentMuted by rememberUpdatedState(state.player.muted)
    LaunchedEffect(volumeIconHovered, volumePopupHovered, volumeDragging) {
        if (volumeIconHovered || volumePopupHovered || volumeDragging) {
            volumeOpen = true
        } else {
            kotlinx.coroutines.delay(200)
            volumeOpen = false
        }
    }

    val isLiked = currentTrack?.id in state.likedTrackIds
    val isDisliked = currentTrack?.id in state.dislikedTrackIds
    var likePulseCount by remember { mutableIntStateOf(0) }
    var prevLikedTrackId by remember { mutableStateOf<String?>(null) }
    var prevWasLiked by remember { mutableStateOf(false) }
    LaunchedEffect(currentTrack?.id, isLiked) {
        val id = currentTrack?.id
        if (id != null && id == prevLikedTrackId && !prevWasLiked && isLiked) {
            likePulseCount++
        }
        prevLikedTrackId = id
        prevWasLiked = isLiked
    }

    val clipsApi = remember(store.api) { ClipsApi(store.api.client) }
    var resolvedClipUrl by remember(currentTrack?.id, state.waveVideoClips) { mutableStateOf<String?>(null) }
    var nativeClipReady by remember(currentTrack?.id, state.waveVideoClips) { mutableStateOf(false) }
    var jvmClipFrameReady by remember(currentTrack?.id, state.waveVideoClips) { mutableStateOf(false) }
    LaunchedEffect(currentTrack?.id, state.waveVideoClips, offlineWave) {
        nativeClipReady = false
        jvmClipFrameReady = false
        if (offlineWave || !state.waveVideoClips || currentTrack == null) {
            resolvedClipUrl = null
        } else {
            resolvedClipUrl = runCatching { clipsApi.resolveVideoUrl(store.api, currentTrack) }.getOrNull()
        }
    }
    val activeClipUrl = if (state.waveVideoClips && !offlineWave && !state.player.fullscreenOpen) resolvedClipUrl else null
    val clipPlaying = state.player.isPlaying && !state.player.fullscreenOpen
    val isDark = YaWaveTheme.isDark
    val resolvedCoverUrl = resolveCoverUrl(currentTrack?.cover, 800)
    var resolvedArtistCutouts by remember(currentTrack?.id) {
        mutableStateOf(
            currentTrack?.allArtists().orEmpty().take(3)
                .filter { it.id.isNotBlank() && WaveArtistCutoutCache.contains(it.id) }
                .associate { it.id to WaveArtistCutoutCache.get(it.id) },
        )
    }
    LaunchedEffect(currentTrack?.id, offlineWave, state.networkAvailable) {
        val track = currentTrack ?: return@LaunchedEffect
        if (offlineWave || !state.networkAvailable) return@LaunchedEffect
        val missingArtists = track.allArtists()
            .take(3)
            .filter { it.cutout.isNullOrBlank() && it.id.isNotBlank() && !WaveArtistCutoutCache.contains(it.id) }
        if (missingArtists.isEmpty()) return@LaunchedEffect
        val fetched = LinkedHashMap<String, String?>()
        for (artist in missingArtists) {
            val briefResult = store.api.artistBrief(artist.id)
            if (briefResult.isSuccess) {
                val cutoutUrl = briefResult.getOrNull()?.first?.cutoutUrl()
                WaveArtistCutoutCache.put(artist.id, cutoutUrl)
                fetched[artist.id] = cutoutUrl
            }
        }
        if (fetched.isNotEmpty()) {
            resolvedArtistCutouts = resolvedArtistCutouts + fetched
        }
    }
    val silhouetteCutoutUrls = remember(
        currentTrack?.id,
        currentTrack?.cutout,
        currentTrack?.artistList,
        resolvedArtistCutouts,
    ) {
        resolveWaveArtistCutoutUrls(currentTrack, resolvedArtistCutouts)
    }
    val prevTrack = remember(
        state.player.queue,
        state.player.index,
        state.player.repeatMode,
        state.player.trailerMode,
        state.player.isWaveQueue,
    ) { resolveAdjacentTrack(state.player, -1) }
    val nextTrack = remember(
        state.player.queue,
        state.player.index,
        state.player.repeatMode,
        state.player.trailerMode,
        state.player.isWaveQueue,
    ) { resolveAdjacentTrack(state.player, +1) }
    val prevCutoutUrls = remember(prevTrack?.id, prevTrack?.cutout, prevTrack?.artistList, resolvedArtistCutouts) {
        val cached = prevTrack?.allArtists().orEmpty().take(3)
            .filter { it.id.isNotBlank() && WaveArtistCutoutCache.contains(it.id) }
            .associate { it.id to WaveArtistCutoutCache.get(it.id) }
        resolveWaveArtistCutoutUrls(prevTrack, cached)
    }
    val nextCutoutUrls = remember(nextTrack?.id, nextTrack?.cutout, nextTrack?.artistList, resolvedArtistCutouts) {
        val cached = nextTrack?.allArtists().orEmpty().take(3)
            .filter { it.id.isNotBlank() && WaveArtistCutoutCache.contains(it.id) }
            .associate { it.id to WaveArtistCutoutCache.get(it.id) }
        resolveWaveArtistCutoutUrls(nextTrack, cached)
    }
    val lightMode = state.effectiveLightMode || LocalLightMode.current
    val hasClipMedia = !lightMode && state.waveVideoClips && (jvmClipFrameReady || nativeClipReady)
    val clipVisibleAlpha by animateFloatAsState(
        targetValue = if (hasClipMedia && state.player.isPlaying) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(
                durationMillis = if (state.player.isPlaying) 420 else 360,
                easing = FastOutSlowInEasing,
            )
        },
        label = "waveClipVisibleAlpha",
    )
    val showCoverBackdrop = state.waveTrackCover && resolvedCoverUrl != null
    val activeCutoutUrls = silhouetteCutoutUrls
    val hasMediaBackdrop = showCoverBackdrop || clipVisibleAlpha > 0.5f
    val stagePalette = resolveWaveSurfacePalette(
        isDark = isDark,
        hasMediaBackdrop = hasMediaBackdrop,
        isWinter = state.isNewYearThemeActive && !hasMediaBackdrop,
    )
    val wheelPalette = resolveWaveSurfacePalette(
        isDark = isDark,
        hasMediaBackdrop = false,
        isWinter = state.isNewYearThemeActive,
    )
    val onResetWaveContext = remember(store, strings.myWave, isGuestInRoom) {
        {
            if (!isGuestInRoom) {
                store.playWave(
                    seedOverride = listOf(com.yawave.app.network.model.WAVE),
                    titleOverride = strings.myWave,
                    headerOverride = strings.myWave,
                    resetSettings = true,
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(stagePalette.baseBg),
    ) {
        if (narrow) {
            val topOverlayPadding = LocalMobileTopOverlayPadding.current
            val bottomOverlayPadding = LocalMobileBottomOverlayPadding.current
            val waveContextPill = remember(
                showContextPill,
                topHeaderLabel,
                strings.backToMyWave,
                stagePalette.useDarkContent,
                hasMediaBackdrop,
                wave.loading,
            ) {
                if (showContextPill) {
                    MobileTopBarWaveContextPill(
                        text = topHeaderLabel,
                        closeContentDescription = strings.backToMyWave,
                        useDarkContent = stagePalette.useDarkContent,
                        hasMediaBackdrop = hasMediaBackdrop,
                        loading = wave.loading,
                    )
                } else {
                    null
                }
            }

            RegisterMobileTopBar(
                enabled = true,
                title = "",
                transparentBackground = true,
                lightIconsOnTransparent = !stagePalette.useDarkContent,
                waveContextPill = waveContextPill,
                onWaveContextReset = if (showContextPill) onResetWaveContext else null,
            )

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val stageAvailableHeight = (maxHeight - topOverlayPadding - bottomOverlayPadding).coerceAtLeast(1.dp)
                val stageMetrics = computeWaveMobileStageMetrics(
                    availableHeight = stageAvailableHeight,
                    hasTrack = currentTrack != null,
                )
                val mobileDensity = LocalDensity.current
                val defaultStageWidthPx = with(mobileDensity) { maxWidth.toPx().coerceAtLeast(1f) }
                var stageWidthPx by remember { mutableFloatStateOf(defaultStageWidthPx) }
                val waveSwipeController = rememberInteractiveTrackSwipeController(currentTrack?.id)
                var activeBurst by remember { mutableStateOf<MobileWaveApplyBurst?>(null) }
                var nextBurstId by remember { mutableIntStateOf(0) }
                var startedBurstId by remember { mutableIntStateOf(0) }
                val burstAnim = remember { Animatable(0f) }

                LaunchedEffect(activeBurst?.id) {
                    val burst = activeBurst
                    if (burst != null) {
                        burstAnim.snapTo(0f)
                        startedBurstId = burst.id
                        burstAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 620, easing = LinearEasing),
                        )
                        if (activeBurst?.id == burst.id) {
                            activeBurst = null
                        }
                    }
                }
                val activeBurstProgress = if (activeBurst != null && startedBurstId == activeBurst?.id) {
                    burstAnim.value
                } else {
                    0f
                }

                WaveBackgroundLayers(
                    state = state,
                    accentRgb = state.activeWaveColor,
                    isPlaying = isPlayingWave,
                    likePulseCount = likePulseCount,
                    jvmClipFrameReady = jvmClipFrameReady,
                    onJvmClipFrameReadyChanged = { jvmClipFrameReady = it },
                    clipPlaying = clipPlaying,
                    clipVideoUrl = activeClipUrl,
                    nativeClipReady = nativeClipReady,
                    onNativeClipReadyChanged = { nativeClipReady = it },
                    clipVisibleAlpha = clipVisibleAlpha,
                    coverUrl = resolvedCoverUrl,
                    beatSharpnessPercent = state.playerPulseSharpness,
                    stageStartFraction = 0f,
                    centerXFraction = 0.5f,
                    centerYFraction = 0.36f,
                    baseBg = stagePalette.baseBg,
                    auraAlpha = stagePalette.auraAlpha,
                    useDarkSnowBackdrop = !stagePalette.useDarkContent,
                    mobileTopFadeHeight = topOverlayPadding + 44.dp,
                    mobileBottomFadeHeight = stageMetrics.wheelHeight + bottomOverlayPadding + 52.dp,
                    swipeOffsetXProvider = { waveSwipeController.effectiveOffsetX(currentTrack?.id) },
                    modifier = Modifier.fillMaxSize(),
                )
                val currentBurst = activeBurst
                if (currentBurst != null) {
                    val density = LocalDensity.current
                    val bottomOverlayPx = with(density) { bottomOverlayPadding.toPx() }
                    val wheelHeightPx = with(density) { stageMetrics.wheelHeight.toPx() }
                    val startRadiusPx = with(density) { 42.dp.toPx() }
                    Spacer(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val originX = (size.width * currentBurst.originXFraction).coerceIn(0f, size.width)
                                val originY = (size.height - bottomOverlayPx - wheelHeightPx + currentBurst.originYInWheelPx)
                                    .coerceIn(0f, size.height)
                                val maxDx = maxOf(originX, size.width - originX)
                                val maxDy = maxOf(originY, size.height - originY)
                                val maxRadius = hypot(maxDx, maxDy) * 1.12f
                                val fillBrush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to currentBurst.color.copy(alpha = 0.72f),
                                        0.62f to currentBurst.color.copy(alpha = 0.42f),
                                        0.92f to currentBurst.color.copy(alpha = 0.16f),
                                        1.0f to Color.Transparent,
                                    ),
                                    center = Offset.Zero,
                                    radius = 1f,
                                )
                                val ringBrush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        0.76f to Color.Transparent,
                                        0.90f to currentBurst.color.copy(alpha = 0.85f),
                                        0.96f to Color.White.copy(alpha = 0.55f),
                                        1.0f to Color.Transparent,
                                    ),
                                    center = Offset.Zero,
                                    radius = 1f,
                                )
                                onDrawBehind {
                                    val metrics = computeWaveApplyBurstMetrics(
                                        progress = activeBurstProgress,
                                        startRadiusPx = startRadiusPx,
                                        maxRadiusPx = maxRadius,
                                    )
                                    val radius = metrics.radiusPx.coerceAtLeast(1f)
                                    withTransform({
                                        translate(left = originX, top = originY)
                                        scale(scaleX = radius, scaleY = radius, pivot = Offset.Zero)
                                    }) {
                                        if (metrics.fillAlpha > 0.005f) {
                                            drawCircle(
                                                brush = fillBrush,
                                                radius = 1f,
                                                center = Offset.Zero,
                                                alpha = metrics.fillAlpha.coerceIn(0f, 1f),
                                            )
                                        }
                                        if (metrics.ringAlpha > 0.005f) {
                                            drawCircle(
                                                brush = ringBrush,
                                                radius = 1f,
                                                center = Offset.Zero,
                                                alpha = metrics.ringAlpha.coerceIn(0f, 1f),
                                            )
                                        }
                                    }
                                }
                            },
                    )
                }
                val showMobilePrevSlot by remember(currentTrack?.id) {
                    derivedStateOf { waveSwipeController.effectiveOffsetX(currentTrack?.id) > 0.5f }
                }
                val showMobileNextSlot by remember(currentTrack?.id) {
                    derivedStateOf { waveSwipeController.effectiveOffsetX(currentTrack?.id) < -0.5f }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topOverlayPadding, bottom = bottomOverlayPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds()
                            .onSizeChanged { if (it.width > 0) stageWidthPx = it.width.toFloat() }
                            .interactiveTrackSwipe(
                                enabled = currentTrack != null,
                                controller = waveSwipeController,
                                pageWidthPxProvider = { stageWidthPx },
                                canPrev = prevTrack != null,
                                canNext = nextTrack != null,
                                onPrev = { store.prevTrack(force = true) },
                                onNext = store::nextTrack,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (prevTrack != null && showMobilePrevSlot) {
                            WaveMobileTrackStagePreview(
                                track = prevTrack,
                                cutoutUrls = prevCutoutUrls,
                                stageTitle = resolveWaveStageTitle(
                                    isPlayingWave = isPlayingWave,
                                    currentTrackArtists = prevTrack.artists,
                                    topHeaderLabel = topHeaderLabel,
                                ),
                                isPlayingWave = isPlayingWave,
                                hasMediaBackdrop = hasMediaBackdrop,
                                waveTrackCoverEnabled = state.waveTrackCover,
                                isLiked = prevTrack.id in state.likedTrackIds,
                                lightMode = lightMode,
                                stageAvailableHeight = stageAvailableHeight,
                                wheelHeight = if (wave.wheel.isNotEmpty()) stageMetrics.wheelHeight else 0.dp,
                                stageMetrics = stageMetrics,
                                stagePalette = stagePalette,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val tf = evaluateWaveSwipeSlotTransform(-1, waveSwipeController.effectiveOffsetX(currentTrack?.id), stageWidthPx)
                                        translationX = tf.translationXPx
                                        scaleX = tf.scale
                                        scaleY = tf.scale
                                        alpha = tf.alpha
                                    },
                            )
                        }
                        if (nextTrack != null && showMobileNextSlot) {
                            WaveMobileTrackStagePreview(
                                track = nextTrack,
                                cutoutUrls = nextCutoutUrls,
                                stageTitle = resolveWaveStageTitle(
                                    isPlayingWave = isPlayingWave,
                                    currentTrackArtists = nextTrack.artists,
                                    topHeaderLabel = topHeaderLabel,
                                ),
                                isPlayingWave = isPlayingWave,
                                hasMediaBackdrop = hasMediaBackdrop,
                                waveTrackCoverEnabled = state.waveTrackCover,
                                isLiked = nextTrack.id in state.likedTrackIds,
                                lightMode = lightMode,
                                stageAvailableHeight = stageAvailableHeight,
                                wheelHeight = if (wave.wheel.isNotEmpty()) stageMetrics.wheelHeight else 0.dp,
                                stageMetrics = stageMetrics,
                                stagePalette = stagePalette,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val tf = evaluateWaveSwipeSlotTransform(+1, waveSwipeController.effectiveOffsetX(currentTrack?.id), stageWidthPx)
                                        translationX = tf.translationXPx
                                        scaleX = tf.scale
                                        scaleY = tf.scale
                                        alpha = tf.alpha
                                    },
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val tf = evaluateWaveSwipeSlotTransform(0, waveSwipeController.effectiveOffsetX(currentTrack?.id), stageWidthPx)
                                    translationX = tf.translationXPx
                                    scaleX = tf.scale
                                    scaleY = tf.scale
                                    alpha = tf.alpha
                                }
                                .padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                        val hasCutoutHero = activeCutoutUrls.isNotEmpty()
                        val mobileStageCoverAlpha = if (showCoverBackdrop) 0f else (1f - clipVisibleAlpha).coerceIn(0f, 1f)
                        val showMobileStageCover = currentTrack != null &&
                            !showCoverBackdrop &&
                            clipVisibleAlpha < 0.99f &&
                            (shouldShowWaveStageCover(hasTrack = true, waveTrackCoverEnabled = state.waveTrackCover) || hasCutoutHero)

                        if (hasCutoutHero) {
                            val wheelReserve = if (wave.wheel.isNotEmpty()) stageMetrics.wheelHeight else 0.dp
                            val stageHeroMaxH = (stageAvailableHeight - wheelReserve - 124.dp)
                                .coerceAtLeast(stageMetrics.titleAreaHeight + stageMetrics.coverSize)
                            val titleOverlap = stageMetrics.titleAreaHeight * 0.22f
                            val cutoutHeight = (stageHeroMaxH - stageMetrics.titleAreaHeight + titleOverlap)
                                .coerceIn(140.dp, 290.dp)
                            val heroBoxHeight = stageMetrics.titleAreaHeight - titleOverlap + cutoutHeight
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(heroBoxHeight),
                            ) {
                                WaveMobileTitleBlock(
                                    stageTitle = stageTitle,
                                    stageMetrics = stageMetrics,
                                    stagePalette = stagePalette,
                                    stageArtistAction = stageArtistAction,
                                    stageArtistPickerOpen = stageArtistPickerOpen,
                                    onStageArtistPickerOpenChange = { stageArtistPickerOpen = it },
                                    onNavigateArtist = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                                    swipeOffsetXProvider = { 0f },
                                    modifier = Modifier.align(Alignment.TopCenter),
                                )
                                WaveArtistSilhouettesLayer(
                                    cutoutUrls = activeCutoutUrls,
                                    isPlaying = isPlayingWave,
                                    lightMode = lightMode,
                                    swipeOffsetXProvider = { 0f },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(cutoutHeight),
                                )
                                WaveMobileHeroMorph(
                                    isPlayingWave = isPlayingWave,
                                    currentTrack = currentTrack,
                                    showMobileStageCover = showMobileStageCover,
                                    hasCutoutHero = true,
                                    stageMetrics = stageMetrics,
                                    playContentDescription = strings.play,
                                    onPlayClick = {
                                        if (currentTrack != null) store.togglePlayPause() else store.playWave()
                                    },
                                    onOpenFullscreen = { store.setFullscreen(true) },
                                    swipeOffsetXProvider = { 0f },
                                    coverAlpha = mobileStageCoverAlpha,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 10.dp),
                                )
                            }
                        } else {
                            WaveMobileTitleBlock(
                                stageTitle = stageTitle,
                                stageMetrics = stageMetrics,
                                stagePalette = stagePalette,
                                stageArtistAction = stageArtistAction,
                                stageArtistPickerOpen = stageArtistPickerOpen,
                                onStageArtistPickerOpenChange = { stageArtistPickerOpen = it },
                                onNavigateArtist = { artistId -> store.navigate(AppRoute.Artist(artistId)) },
                                swipeOffsetXProvider = { 0f },
                            )
                            Spacer(Modifier.height(stageMetrics.titleToPlayGap))
                            WaveMobileHeroMorph(
                                isPlayingWave = isPlayingWave,
                                currentTrack = currentTrack,
                                showMobileStageCover = showMobileStageCover,
                                hasCutoutHero = false,
                                stageMetrics = stageMetrics,
                                playContentDescription = strings.play,
                                onPlayClick = {
                                    if (currentTrack != null) store.togglePlayPause() else store.playWave()
                                },
                                onOpenFullscreen = { store.setFullscreen(true) },
                                swipeOffsetXProvider = { 0f },
                                coverAlpha = mobileStageCoverAlpha,
                            )
                        }
                        if (currentTrack != null) {
                            val playToPillGap by animateDpAsState(
                                targetValue = when {
                                    hasCutoutHero -> 0.dp
                                    !isPlayingWave || showMobileStageCover -> stageMetrics.playToPillGap
                                    else -> 0.dp
                                },
                                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                                label = "mobileWavePlayToPillGap",
                            )
                            Spacer(Modifier.height(playToPillGap))
                            var scrubProgress by remember(currentTrack.id) { mutableStateOf<Float?>(null) }
                            val isScrubbing = scrubProgress != null
                            val positionSecProvider = rememberPlaybackPositionProvider(
                                fallbackPositionSec = state.player.positionSec,
                                positionSecFlow = store.playbackPositionSec,
                            )
                            val smoothProgressState = rememberSmoothPlaybackProgressState(
                                trackId = currentTrack.id,
                                positionSecProvider = positionSecProvider,
                                durationSec = state.player.durationSec,
                                isPlaying = isPlayingWave,
                                isDragging = isScrubbing,
                            )
                            val bubbleBg = if (stagePalette.useDarkContent) {
                                stagePalette.mobilePillBg
                            } else {
                                Color.White.copy(alpha = 0.13f).compositeOver(Color.Black.copy(alpha = 0.38f))
                            }
                            val bubbleBorder = stagePalette.mobilePillBorder
                            val bubbleFill = if (stagePalette.useDarkContent) {
                                stagePalette.pillFill
                            } else {
                                Color.White.copy(alpha = 0.16f)
                            }
                            val bubbleText = if (stagePalette.useDarkContent) {
                                stagePalette.mobilePillText
                            } else {
                                Color.White
                            }
                            val bubbleIconTint = if (stagePalette.useDarkContent) {
                                stagePalette.mobilePillText
                            } else {
                                Color.White
                            }
                            val likeTint = Color.White
                            val likeInteraction = remember { MutableInteractionSource() }
                            val likePressed by likeInteraction.collectIsPressedAsState()
                            val likeScale by animateFloatAsState(
                                targetValue = if (likePressed) 0.90f else 1f,
                                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                                label = "mobileWaveLikeScale",
                            )
                            val showSideCircles = isPlayingWave && !isScrubbing
                            val showInternalLike = !isPlayingWave && !isScrubbing
                            val pillTextEndPadding by animateDpAsState(
                                targetValue = if (showInternalLike) 4.dp else 16.dp,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                label = "mobileWavePillTextEndPadding",
                            )
                            val pillTextStartPadding by animateDpAsState(
                                targetValue = if (showInternalLike) 54.dp else 16.dp,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                label = "mobileWavePillTextStartPadding",
                            )
                            var fullRowWidthPx by remember { mutableIntStateOf(0) }
                            var capsuleOffsetXInRow by remember { mutableFloatStateOf(0f) }

                            Row(
                                modifier = Modifier
                                    .widthIn(max = 380.dp)
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .padding(horizontal = 12.dp)
                                    .onSizeChanged { fullRowWidthPx = it.width },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AnimatedVisibility(
                                    visible = showSideCircles,
                                    enter = expandHorizontally(
                                        expandFrom = Alignment.Start,
                                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                                    ) + fadeIn(tween(220)) + scaleIn(
                                        initialScale = 0.75f,
                                        animationSpec = tween(260),
                                    ),
                                    exit = shrinkHorizontally(
                                        shrinkTowards = Alignment.Start,
                                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                                    ) + fadeOut(tween(160)) + scaleOut(
                                        targetScale = 0.75f,
                                        animationSpec = tween(200),
                                    ),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val pillPlayInteraction = remember { MutableInteractionSource() }
                                        val pillPlayPressed by pillPlayInteraction.collectIsPressedAsState()
                                        val pillPlayScale by animateFloatAsState(
                                            targetValue = if (pillPlayPressed) 0.90f else 1f,
                                            animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                                            label = "mobileWavePillPlayScale",
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(54.dp)
                                                .scale(pillPlayScale)
                                                .clip(CircleShape)
                                                .background(bubbleBg, CircleShape)
                                                .then(
                                                    if (stagePalette.useDarkContent) {
                                                        Modifier.border(1.dp, bubbleBorder, CircleShape)
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable(
                                                    interactionSource = pillPlayInteraction,
                                                    indication = null,
                                                ) { store.togglePlayPause() },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            YaIcon(
                                                icon = YaIconId.Pause,
                                                size = 24.dp,
                                                tint = bubbleIconTint,
                                                contentDescription = strings.pause,
                                            )
                                        }
                                        Spacer(Modifier.width(6.dp))
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .onGloballyPositioned { capsuleOffsetXInRow = it.positionInParent().x }
                                        .clip(RoundedCornerShape(27.dp))
                                        .background(bubbleBg, RoundedCornerShape(27.dp))
                                        .then(
                                            if (stagePalette.useDarkContent) {
                                                Modifier.border(1.dp, bubbleBorder, RoundedCornerShape(27.dp))
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .mobileWaveTitleScrub(
                                            trackId = currentTrack.id,
                                            enabled = state.player.durationSec > 0f,
                                            onPreview = { scrubProgress = it },
                                            onSeek = store::seekTo,
                                            rowWidthPxProvider = { fullRowWidthPx },
                                            offsetInRowPxProvider = { capsuleOffsetXInRow },
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { store.setFullscreen(true) },
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val fillProgress = (scrubProgress ?: smoothProgressState.value).coerceIn(0f, 1f)
                                        if (fillProgress > 0f) {
                                            drawRect(
                                                color = bubbleFill,
                                                size = Size(size.width * fillProgress, size.height),
                                            )
                                        }
                                        if (transitionStartFraction != null) {
                                            val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                                            val markerX = (size.width * clampedMarker)
                                                .coerceIn(2.dp.toPx(), (size.width - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                                            drawRect(
                                                color = bubbleText.copy(alpha = 0.08f),
                                                topLeft = Offset(markerX, 0f),
                                                size = Size((size.width - markerX).coerceAtLeast(0f), size.height),
                                            )
                                            drawLine(
                                                color = bubbleText.copy(alpha = 0.55f),
                                                start = Offset(markerX, 6.dp.toPx()),
                                                end = Offset(markerX, size.height - 6.dp.toPx()),
                                                strokeWidth = 2.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AnimatedContent(
                                            targetState = isPlayingWave to isScrubbing,
                                            transitionSpec = {
                                                fadeIn(tween(200)) togetherWith fadeOut(tween(160))
                                            },
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(start = pillTextStartPadding, end = pillTextEndPadding),
                                            label = "mobileWavePillTextMorph",
                                        ) { (playing, scrubbing) ->
                                            val pillDisplayTitle = if (scrubbing) {
                                                val scrubFraction = (scrubProgress ?: smoothProgressState.value).coerceIn(0f, 1f)
                                                "${Fmt.mmss(scrubFraction * state.player.durationSec)} / ${Fmt.mmss(state.player.durationSec)}"
                                            } else if (!playing && currentTrack.artists.isNotBlank()) {
                                                "${currentTrack.artists} — ${currentTrack.title}"
                                            } else {
                                                currentTrack.title
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                            ) {
                                                key(currentTrack.id, pillDisplayTitle) {
                                                    val lightMode = LocalLightMode.current
                                                    Text(
                                                        text = pillDisplayTitle,
                                                        fontFamily = typo.headlineFontFamily,
                                                        color = bubbleText,
                                                        fontSize = 16.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = if (lightMode) TextOverflow.Ellipsis else TextOverflow.Clip,
                                                        modifier = Modifier
                                                            .weight(1f, fill = false)
                                                            .then(
                                                                if (lightMode) {
                                                                    Modifier
                                                                } else {
                                                                    Modifier.basicMarquee(
                                                                        iterations = Int.MAX_VALUE,
                                                                        animationMode = MarqueeAnimationMode.Immediately,
                                                                        repeatDelayMillis = 1200,
                                                                        initialDelayMillis = 1200,
                                                                        spacing = MarqueeSpacing(40.dp),
                                                                        velocity = 36.dp,
                                                                    )
                                                                },
                                                            ),
                                                    )
                                                }
                                                if (playing && !scrubbing && currentTrack.explicit) {
                                                    ExplicitMark(tint = bubbleText.copy(alpha = 0.65f))
                                                }
                                                if (playing && !scrubbing && currentTrack.id in LocalSloplessAiTrackIds.current) {
                                                    AiBadge()
                                                }
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = showInternalLike,
                                            enter = fadeIn(tween(200)) + expandHorizontally(),
                                            exit = fadeOut(tween(140)) + shrinkHorizontally(),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(54.dp)
                                                    .scale(likeScale)
                                                    .clip(CircleShape)
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable(
                                                        interactionSource = likeInteraction,
                                                        indication = null,
                                                    ) { store.toggleLike(currentTrack) },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                YaIcon(
                                                    icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                                    size = 22.dp,
                                                    tint = likeTint,
                                                    contentDescription = if (isLiked) strings.unlike else strings.like,
                                                )
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(
                                    visible = showSideCircles,
                                    enter = expandHorizontally(
                                        expandFrom = Alignment.End,
                                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                                    ) + fadeIn(tween(220)) + scaleIn(
                                        initialScale = 0.75f,
                                        animationSpec = tween(260),
                                    ),
                                    exit = shrinkHorizontally(
                                        shrinkTowards = Alignment.End,
                                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                                    ) + fadeOut(tween(160)) + scaleOut(
                                        targetScale = 0.75f,
                                        animationSpec = tween(200),
                                    ),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(54.dp)
                                                .scale(likeScale)
                                                .clip(CircleShape)
                                                .background(bubbleBg, CircleShape)
                                                .then(
                                                    if (stagePalette.useDarkContent) {
                                                        Modifier.border(1.dp, bubbleBorder, CircleShape)
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable(
                                                    interactionSource = likeInteraction,
                                                    indication = null,
                                                ) { store.toggleLike(currentTrack) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            YaIcon(
                                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                                size = 22.dp,
                                                tint = likeTint,
                                                contentDescription = if (isLiked) strings.unlike else strings.like,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }

                    Spacer(Modifier.height(stageMetrics.pillToTuneGap))
                    Box {
                            WaveTunePill(
                                badgeCount = wave.selectedSettings.size,
                                enabled = !waveCustomizeBlocked,
                                disabledDescription = if (offlineWave) {
                                    strings.offlineWaveTuningUnavailable
                                } else {
                                    strings.guestPlaybackControlledByHost
                                },
                                palette = stagePalette,
                                onClick = {
                                    if (!waveCustomizeBlocked) {
                                        tuneOpen = !tuneOpen
                                        if (tuneOpen && wave.settingGroups.isEmpty()) {
                                            store.loadWaveSettings()
                                        }
                                    }
                                },
                            )
                            WaveTuneDropdown(
                                expanded = tuneOpen && !waveCustomizeBlocked,
                                onDismiss = { tuneOpen = false },
                                settingGroups = wave.settingGroups,
                                selectedSettings = wave.selectedSettings,
                                onToggleSetting = store::toggleWaveSetting,
                                onApply = { store.playWave() },
                                onClear = store::clearWaveSettings,
                                onSelectOption = store::selectWaveSettingOption,
                                loading = wave.settingsLoading,
                                error = wave.settingsError,
                                onRetry = store::loadWaveSettings,
                            )
                        }
                        if (offlineWave) {
                            Text(
                                text = strings.offlineWave,
                                color = stagePalette.tuneTextTint,
                                fontSize = typo.fontSizeLabelS,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        wave.error?.let { error ->
                            Text(
                                text = error,
                                color = colors.messageColorErrorTextEnabled,
                                fontSize = typo.fontSizeLabelS,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    Spacer(Modifier.height(8.dp))

                    if (wave.wheel.isNotEmpty()) {
                        MobileHorizontalWaveArcWheel(
                            items = wave.wheel,
                            selectedIndex = wave.selectedWheelIndex,
                            activeBurstIndex = activeBurst?.itemIndex,
                            burstProgress = activeBurstProgress,
                            enabled = !isGuestInRoom,
                            palette = stagePalette,
                            onSelect = { idx, item, originXFraction, originYInWheelPx ->
                                if (isGuestInRoom) {
                                    store.selectWheelItem(idx)
                                } else {
                                    val burstColor = item.color?.let { Color(it.r, it.g, it.b) }
                                        ?: colors.controlsColorPrimaryDefaultEnabled
                                    nextBurstId += 1
                                    activeBurst = MobileWaveApplyBurst(
                                        id = nextBurstId,
                                        itemIndex = idx,
                                        color = burstColor,
                                        originXFraction = originXFraction,
                                        originYInWheelPx = originYInWheelPx,
                                    )
                                    val isDefaultWave = item.isDefaultWave()
                                    store.selectWheelItem(idx)
                                    store.playWave(
                                        seedOverride = if (isDefaultWave) listOf(com.yawave.app.network.model.WAVE) else item.seeds,
                                        titleOverride = item.name,
                                        resetSettings = isDefaultWave,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(stageMetrics.wheelHeight),
                        )
                    } else if (wave.loading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(stageMetrics.wheelHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                        }
                    }
                }
            }
            return
        }

        // Desktop: Exact yamusic-rs vertical layout formulas with responsive compression so buttons never disappear
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val pageWidth = maxWidth
            val layout = computeWaveDesktopLayout(maxHeight, canPinWave, LocalWindowControlsHeight.current)

            val wheelWeight = when {
                pageWidth < 520.dp -> 0.26f
                pageWidth < 860.dp -> 0.34f
                else -> 0.40f
            }
            val stageWeight = 1f - wheelWeight
            val desktopDensity = LocalDensity.current
            val desktopWaveSwipeController = rememberInteractiveTrackSwipeController(currentTrack?.id)
            var desktopStageWidthPx by remember {
                mutableFloatStateOf(with(desktopDensity) { (pageWidth * stageWeight).toPx().coerceAtLeast(1f) })
            }

            // Full-bleed animated Wave background centered on the right stage
            WaveBackgroundLayers(
                state = state,
                accentRgb = state.activeWaveColor,
                isPlaying = isPlayingWave,
                likePulseCount = likePulseCount,
                jvmClipFrameReady = jvmClipFrameReady,
                onJvmClipFrameReadyChanged = { jvmClipFrameReady = it },
                clipPlaying = clipPlaying,
                clipVideoUrl = activeClipUrl,
                nativeClipReady = nativeClipReady,
                onNativeClipReadyChanged = { nativeClipReady = it },
                clipVisibleAlpha = clipVisibleAlpha,
                coverUrl = resolvedCoverUrl,
                beatSharpnessPercent = state.playerPulseSharpness,
                stageStartFraction = wheelWeight,
                centerXFraction = wheelWeight + stageWeight / 2f,
                centerYFraction = layout.auraCenterY,
                baseBg = stagePalette.baseBg,
                auraAlpha = stagePalette.auraAlpha,
                useDarkSnowBackdrop = !stagePalette.useDarkContent,
                swipeOffsetXProvider = { desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id) },
                modifier = Modifier.fillMaxSize(),
            )

            Row(modifier = Modifier.fillMaxSize()) {
            // Left: Curved Arc Vibe Wheel (exact Yandex Music geometry)
            Box(
                modifier = Modifier
                    .weight(wheelWeight)
                    .fillMaxHeight(),
            ) {
                if (wave.loading && wave.wheel.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                } else if (wave.wheel.isNotEmpty()) {
                    WaveArcWheel(
                        items = wave.wheel,
                        selectedIndex = wave.selectedWheelIndex,
                        enabled = !isGuestInRoom,
                        palette = wheelPalette,
                        onSelect = { idx, item ->
                            if (isGuestInRoom) {
                                store.selectWheelItem(idx)
                            } else {
                                val isDefaultWave = item.isDefaultWave()
                                store.selectWheelItem(idx)
                                store.playWave(
                                    seedOverride = if (isDefaultWave) listOf(com.yawave.app.network.model.WAVE) else item.seeds,
                                    titleOverride = item.name,
                                    resetSettings = isDefaultWave,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Right: Wave Stage positioned with exact yamusic-rs coordinates + responsive shrink protection
            BoxWithConstraints(
                modifier = Modifier
                    .weight(stageWeight)
                    .fillMaxHeight()
                    .clipToBounds()
                    .onSizeChanged { if (it.width > 0) desktopStageWidthPx = it.width.toFloat() }
                    .interactiveTrackSwipe(
                        enabled = currentTrack != null,
                        controller = desktopWaveSwipeController,
                        pageWidthPxProvider = { desktopStageWidthPx },
                        canPrev = prevTrack != null,
                        canNext = nextTrack != null,
                        onPrev = { store.prevTrack(force = true) },
                        onNext = store::nextTrack,
                    )
                    .padding(horizontal = if (pageWidth < 860.dp) 12.dp else 32.dp),
            ) {
                val stageCompact = maxWidth < 460.dp
                val stageTight = maxWidth < 380.dp
                val stageUltraTight = maxWidth < 310.dp

                val controlCircleSize = when {
                    stageUltraTight -> 34.dp
                    stageTight -> 40.dp
                    else -> 48.dp
                }

                val pillSpacing = when {
                    stageUltraTight -> 3.dp
                    else -> 4.dp
                }

                var pendingDesktopCoverSpinDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
                LaunchedEffect(pendingDesktopCoverSpinDir) {
                    if (pendingDesktopCoverSpinDir != null) {
                        delay(1200L)
                        pendingDesktopCoverSpinDir = null
                    }
                }
                var desktopLastTrackId by remember { mutableStateOf(currentTrack?.id) }
                var desktopLastTrackIndex by remember { mutableIntStateOf(state.player.index) }
                var desktopOutgoingCover by remember { mutableStateOf(currentTrack?.cover) }
                var desktopIncomingCover by remember { mutableStateOf(currentTrack?.cover) }
                var desktopSpinDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
                val desktopCoverSpinAnim = remember { Animatable(1f) }
                val desktopSpinActive = !lightMode &&
                    !state.player.fullscreenOpen &&
                    !state.showOnboarding &&
                    state.activeModal == null &&
                    !state.trailerSheet.open &&
                    !LocalSplashVisible.current

                LaunchedEffect(currentTrack?.id) {
                    val dir = resolveMiniPlayerCoverSpinDirection(
                        prevTrackId = desktopLastTrackId,
                        nextTrackId = currentTrack?.id,
                        prevIndex = desktopLastTrackIndex,
                        nextIndex = state.player.index,
                        queueIds = state.player.queue.map { it.id },
                        explicitSwipeDir = pendingDesktopCoverSpinDir,
                    )
                    pendingDesktopCoverSpinDir = null
                    desktopLastTrackId = currentTrack?.id
                    desktopLastTrackIndex = state.player.index
                    if (dir != null && desktopSpinActive) {
                        val currentShown = if (desktopCoverSpinAnim.value >= 0.5f) desktopIncomingCover else desktopOutgoingCover
                        desktopOutgoingCover = currentShown
                        desktopIncomingCover = currentTrack?.cover
                        desktopSpinDir = dir
                        desktopCoverSpinAnim.snapTo(0f)
                        desktopCoverSpinAnim.animateTo(
                            targetValue = 0.5f,
                            animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
                        )
                        desktopCoverSpinAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
                        )
                    } else {
                        desktopOutgoingCover = currentTrack?.cover
                        desktopIncomingCover = currentTrack?.cover
                        desktopCoverSpinAnim.snapTo(1f)
                    }
                }
                LaunchedEffect(currentTrack?.id, currentTrack?.cover) {
                    if (currentTrack?.id == desktopLastTrackId) {
                        desktopIncomingCover = currentTrack?.cover
                        if (desktopCoverSpinAnim.value >= 1f) {
                            desktopOutgoingCover = currentTrack?.cover
                        }
                    }
                }

                // Top source label / ContextPill (matches yamusic-rs wave.slint ContextPill)
                if (showContextPill) {
                    WaveContextPill(
                        text = topHeaderLabel,
                        onReset = onResetWaveContext,
                        closeContentDescription = strings.backToMyWave,
                        palette = stagePalette,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = layout.headerY),
                    )
                } else {
                    Text(
                        text = if (canPinWave || hasNonWaveSource) topHeaderLabel else strings.myWave,
                        fontFamily = typo.headlineFontFamily,
                        color = stagePalette.titleColor.copy(alpha = 0.85f),
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            shadow = if (!stagePalette.useDarkContent) {
                                Shadow(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    offset = Offset(0f, 1.5f),
                                    blurRadius = 10f,
                                )
                            } else {
                                null
                            },
                        ),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = layout.headerY)
                            .widthIn(max = 360.dp),
                    )
                }

                val showDesktopPrevSlot by remember(currentTrack?.id) {
                    derivedStateOf { desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id) > 0.5f }
                }
                val showDesktopNextSlot by remember(currentTrack?.id) {
                    derivedStateOf { desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id) < -0.5f }
                }
                val desktopSquareCoverAlpha = if (showCoverBackdrop) 0f else (1f - clipVisibleAlpha).coerceIn(0f, 1f)

                if (prevTrack != null && showDesktopPrevSlot) {
                    WaveDesktopTrackStagePreview(
                        track = prevTrack,
                        cutoutUrls = prevCutoutUrls,
                        stageTitle = resolveWaveStageTitle(
                            isPlayingWave = isPlayingWave,
                            currentTrackArtists = prevTrack.artists,
                            topHeaderLabel = topHeaderLabel,
                        ),
                        layout = layout,
                        stagePalette = stagePalette,
                        isPlayingWave = isPlayingWave,
                        lightMode = lightMode,
                        showCover = !showCoverBackdrop,
                        coverAlpha = desktopSquareCoverAlpha,
                        hasMediaBackdrop = hasMediaBackdrop,
                        isLiked = prevTrack.id in state.likedTrackIds,
                        isDisliked = prevTrack.id in state.dislikedTrackIds,
                        controlCircleSize = controlCircleSize,
                        pillSpacing = pillSpacing,
                        stageTight = stageTight,
                        stageUltraTight = stageUltraTight,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val tf = evaluateWaveSwipeSlotTransform(-1, desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id), desktopStageWidthPx)
                                translationX = tf.translationXPx
                                scaleX = tf.scale
                                scaleY = tf.scale
                                alpha = tf.alpha
                            },
                    )
                }
                if (nextTrack != null && showDesktopNextSlot) {
                    WaveDesktopTrackStagePreview(
                        track = nextTrack,
                        cutoutUrls = nextCutoutUrls,
                        stageTitle = resolveWaveStageTitle(
                            isPlayingWave = isPlayingWave,
                            currentTrackArtists = nextTrack.artists,
                            topHeaderLabel = topHeaderLabel,
                        ),
                        layout = layout,
                        stagePalette = stagePalette,
                        isPlayingWave = isPlayingWave,
                        lightMode = lightMode,
                        showCover = !showCoverBackdrop,
                        coverAlpha = desktopSquareCoverAlpha,
                        hasMediaBackdrop = hasMediaBackdrop,
                        isLiked = nextTrack.id in state.likedTrackIds,
                        isDisliked = nextTrack.id in state.dislikedTrackIds,
                        controlCircleSize = controlCircleSize,
                        pillSpacing = pillSpacing,
                        stageTight = stageTight,
                        stageUltraTight = stageUltraTight,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val tf = evaluateWaveSwipeSlotTransform(+1, desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id), desktopStageWidthPx)
                                translationX = tf.translationXPx
                                scaleX = tf.scale
                                scaleY = tf.scale
                                alpha = tf.alpha
                            },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val tf = evaluateWaveSwipeSlotTransform(0, desktopWaveSwipeController.effectiveOffsetX(currentTrack?.id), desktopStageWidthPx)
                            translationX = tf.translationXPx
                            scaleX = tf.scale
                            scaleY = tf.scale
                            alpha = tf.alpha
                        },
                ) {
                // Giant Wave Title centered between titleTop and coverY
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = layout.titleTop)
                        .fillMaxWidth()
                        .height(layout.titleAreaH),
                    contentAlignment = Alignment.Center,
                ) {
                    val titleInteraction = remember { MutableInteractionSource() }
                    val titleHovered by titleInteraction.collectIsHoveredAsState()
                    val desktopTitleColor = if (stageArtistAction != ArtistClickAction.None && titleHovered) {
                        stagePalette.titleColor.copy(alpha = 0.80f)
                    } else {
                        stagePalette.titleColor
                    }
                    AnimatedContent(
                        targetState = stageTitle,
                        transitionSpec = {
                            fadeIn(tween(320, easing = FastOutSlowInEasing))
                                .togetherWith(fadeOut(tween(180, easing = FastOutSlowInEasing)))
                        },
                        label = "waveStageTitleFade",
                    ) { titleText ->
                        FitWaveTitle(
                            text = titleText,
                            maxLines = 2,
                            compact = layout.titleAreaH < 64.dp,
                            color = desktopTitleColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (stageArtistAction != ArtistClickAction.None) {
                                        Modifier
                                            .hoverable(titleInteraction)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(
                                                interactionSource = titleInteraction,
                                                indication = null,
                                            ) {
                                                when (stageArtistAction) {
                                                    is ArtistClickAction.OpenDirect ->
                                                        store.navigate(AppRoute.Artist(stageArtistAction.artistId))
                                                    is ArtistClickAction.ShowPicker ->
                                                        stageArtistPickerOpen = true
                                                    ArtistClickAction.None -> Unit
                                                }
                                            }
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                    }
                    if (stageArtistAction is ArtistClickAction.ShowPicker) {
                        ArtistPickerMenu(
                            artists = stageArtistAction.artists,
                            expanded = stageArtistPickerOpen,
                            onDismiss = { stageArtistPickerOpen = false },
                            onSelectArtist = { artistId ->
                                store.navigate(AppRoute.Artist(artistId))
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        )
                    }
                }

                // Artist cutouts: in front of the lower edge of the title, behind cover and pill
                if (activeCutoutUrls.isNotEmpty()) {
                    val cutoutTopTarget = if (hasMediaBackdrop) {
                        layout.titleTop + layout.titleAreaH * 0.48f
                    } else {
                        (layout.titleTop + layout.titleAreaH * 0.48f)
                            .coerceAtMost((layout.coverY - 40.dp).coerceAtLeast(layout.titleTop))
                    }
                    val cutoutTop by animateDpAsState(
                        targetValue = cutoutTopTarget,
                        animationSpec = if (lightMode) snap() else tween(320, easing = FastOutSlowInEasing),
                        label = "waveDesktopCutoutTop",
                    )
                    val cutoutHeight = (layout.pillY - cutoutTop).coerceAtLeast(120.dp)
                    WaveArtistSilhouettesLayer(
                        cutoutUrls = activeCutoutUrls,
                        isPlaying = isPlayingWave,
                        lightMode = lightMode,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = cutoutTop)
                            .fillMaxWidth()
                            .height(cutoutHeight),
                    )
                }

                // Track cover
                if (currentTrack != null) {
                    if (!showCoverBackdrop && desktopSquareCoverAlpha > 0.01f) {
                        val coverInteraction = remember { MutableInteractionSource() }
                        val showDesktopOutgoing by remember { derivedStateOf { desktopCoverSpinAnim.value < 0.5f } }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(y = layout.coverY)
                                .size(layout.coverSize)
                                .graphicsLayer {
                                    val spinFrame = evaluateMiniPlayerCoverSpin(desktopCoverSpinAnim.value, desktopSpinDir)
                                    rotationY = spinFrame.rotationYDeg
                                    scaleX = spinFrame.scale
                                    scaleY = spinFrame.scale
                                    alpha = desktopSquareCoverAlpha
                                    cameraDistance = 8.5f * this.density
                                }
                                .then(
                                    if (activeCutoutUrls.isNotEmpty()) {
                                        Modifier.shadow(
                                            elevation = 10.dp,
                                            shape = RoundedCornerShape(10.dp),
                                            ambientColor = Color.Black.copy(alpha = 0.45f),
                                            spotColor = Color.Black.copy(alpha = 0.55f),
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(interactionSource = coverInteraction, indication = null) {
                                    if (!currentTrack.albumId.isNullOrBlank()) {
                                        store.openTarget(ApiTarget.album(currentTrack.albumId), currentTrack.albumTitle)
                                    } else {
                                        store.setFullscreen(true)
                                    }
                                },
                        ) {
                            CoverImage(
                                url = desktopIncomingCover,
                                size = layout.coverSize,
                                cornerRadius = 10.dp,
                                requestPx = 200,
                                modifier = Modifier.graphicsLayer {
                                    alpha = if (desktopCoverSpinAnim.value >= 0.5f || desktopOutgoingCover == desktopIncomingCover) 1f else 0f
                                },
                            )
                            if (showDesktopOutgoing && desktopOutgoingCover != desktopIncomingCover) {
                                CoverImage(
                                    url = desktopOutgoingCover,
                                    size = layout.coverSize,
                                    cornerRadius = 10.dp,
                                    requestPx = 200,
                                )
                            }
                        }
                    }

                    // Translucent pill bar: [Volume] [Dislike] [   Track Title   ] [Like] [More ...]
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = layout.pillY)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(pillSpacing, Alignment.CenterHorizontally),
                    ) {
                            Box(
                                modifier = Modifier.pointerInput(Unit) {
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
                                                        store.setVolume((base + delta).coerceIn(0f, 1f))
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        }
                                    }
                                },
                            ) {
                                WaveControlCircle(
                                    icon = if (state.player.muted || state.player.volume <= 0f) YaIconId.VolumeOff else YaIconId.Volume,
                                    onClick = store::toggleMute,
                                    size = controlCircleSize,
                                    palette = stagePalette,
                                    contentDescription = strings.volume,
                                )
                                YaAnchoredPopup(
                                    expanded = volumeOpen,
                                    onDismissRequest = {
                                        volumeIconHovered = false
                                        volumePopupHovered = false
                                        volumeDragging = false
                                        volumeOpen = false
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
                                            volume = state.player.volume,
                                            muted = state.player.muted,
                                            onVolumeChange = store::setVolume,
                                            onToggleMute = store::toggleMute,
                                            onDraggingChange = { volumeDragging = it },
                                        )
                                    }
                                }
                            }

                            WaveControlCircle(
                                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                                tint = if (isDisliked) colors.messageColorErrorTextEnabled else stagePalette.controlTint,
                                onClick = { store.toggleDislike(currentTrack) },
                                size = controlCircleSize,
                                palette = stagePalette,
                                contentDescription = strings.dislike,
                            )

                            // Track title pill: click opens fullscreen, hold or drag scrubs following cursor
                            WaveTrackTitlePill(
                                trackId = currentTrack.id,
                                title = currentTrack.title,
                                artists = currentTrack.artists,
                                progress = state.player.progress,
                                durationSec = state.player.durationSec,
                                isPlaying = state.player.isPlaying,
                                stageTight = stageTight,
                                stageUltraTight = stageUltraTight,
                                palette = stagePalette,
                                onSeek = store::seekTo,
                                onClick = { store.setFullscreen(true) },
                                transitionStartFraction = transitionStartFraction,
                                positionSec = state.player.positionSec,
                                positionSecFlow = store.playbackPositionSec,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .widthIn(min = if (stageUltraTight) 64.dp else 120.dp, max = 346.dp),
                            )

                            WaveControlCircle(
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                tint = Color.White,
                                onClick = { store.toggleLike(currentTrack) },
                                size = controlCircleSize,
                                palette = stagePalette,
                                contentDescription = strings.like,
                            )

                            Box {
                                WaveControlCircle(
                                    icon = YaIconId.More,
                                    onClick = { trackMenuOpen = !trackMenuOpen },
                                    size = controlCircleSize,
                                    palette = stagePalette,
                                    contentDescription = strings.trackMenu,
                                )
                                if (trackMenuCallbacks != null) {
                                    WaveVibeDropdownMenu(
                                        track = currentTrack,
                                        expanded = trackMenuOpen,
                                        onDismiss = { trackMenuOpen = false },
                                        canPinWave = canPinWave,
                                        isWavePinned = isWavePinned,
                                        repeatMode = state.player.repeatMode,
                                        callbacks = trackMenuCallbacks,
                                        onTogglePinWave = { store.togglePin("station:$activeStation") },
                                        onCycleRepeat = store::cycleRepeat,
                                        onOpenSoundSettings = { store.openModal(ActiveModal.SoundSettings) },
                                        preferAbove = true,
                                        horizontalAlignment = Alignment.End,
                                    )
                                }
                            }
                    }
                }
                }

                // Prev / Big Play-Pause / Next
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = layout.transportY),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (stageTight) 16.dp else 28.dp),
                ) {
                    YaIconButton(
                        icon = YaIconId.Prev,
                        onClick = {
                            pendingDesktopCoverSpinDir = MiniPlayerCoverSpinDirection.Right
                            store.prevTrack()
                        },
                        onHoldRepeat = { store.seekBy(-0.5f) },
                        enabled = state.player.index > 0,
                        size = 40.dp,
                        iconSize = 22.dp,
                        tint = if (state.player.index > 0) stagePalette.controlTint else stagePalette.disabledControlTint,
                        contentDescription = strings.previous,
                    )
                    WavePlayButton(
                        isPlaying = isPlayingWave,
                        palette = stagePalette,
                        onClick = {
                            if (currentTrack != null) store.togglePlayPause() else store.playWave()
                        },
                    )
                    YaIconButton(
                        icon = YaIconId.Next,
                        onClick = {
                            pendingDesktopCoverSpinDir = MiniPlayerCoverSpinDirection.Left
                            store.nextTrack()
                        },
                        onHoldRepeat = { store.seekBy(0.5f) },
                        enabled = currentTrack != null,
                        size = 40.dp,
                        iconSize = 22.dp,
                        tint = if (currentTrack != null) stagePalette.controlTint else stagePalette.disabledControlTint,
                        contentDescription = strings.next,
                    )
                }

                // Anchored strings.tuneWaveShort pill button + WaveTuneDropdown popover
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = layout.tuneY),
                ) {
                    WaveTunePill(
                        badgeCount = wave.selectedSettings.size,
                        enabled = !waveCustomizeBlocked,
                        disabledDescription = if (offlineWave) {
                            strings.offlineWaveTuningUnavailable
                        } else {
                            strings.guestPlaybackControlledByHost
                        },
                        palette = stagePalette,
                        onClick = {
                            if (!waveCustomizeBlocked) {
                                tuneOpen = !tuneOpen
                                if (tuneOpen && wave.settingGroups.isEmpty()) {
                                    store.loadWaveSettings()
                                }
                            }
                        },
                    )
                    WaveTuneDropdown(
                        expanded = tuneOpen && !waveCustomizeBlocked,
                        onDismiss = { tuneOpen = false },
                        settingGroups = wave.settingGroups,
                        selectedSettings = wave.selectedSettings,
                        onToggleSetting = store::toggleWaveSetting,
                        onApply = { store.playWave() },
                        onClear = store::clearWaveSettings,
                        onSelectOption = store::selectWaveSettingOption,
                        loading = wave.settingsLoading,
                        error = wave.settingsError,
                        onRetry = store::loadWaveSettings,
                        preferAbove = true,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        openToRight = true,
                    )
                }

                if (offlineWave) {
                    Text(
                        text = strings.offlineWave,
                        color = stagePalette.tuneTextTint,
                        fontSize = typo.fontSizeLabelS,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = layout.tuneY + 46.dp),
                    )
                }
                if (wave.error != null) {
                    Text(
                        text = wave.error,
                        color = colors.messageColorErrorTextEnabled,
                        fontSize = typo.fontSizeLabelS,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = layout.tuneY + if (offlineWave) 70.dp else 46.dp)
                            .padding(horizontal = 20.dp),
                    )
                }
            }
            }
        }
    }
}

internal val WheelEaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * Duration of a smooth wheel step based on scroll delta.
 */
internal fun wheelScrollDurationMs(deltaSlides: Float, slideHeightPx: Float): Int {
    val deltaPx = abs(deltaSlides) * slideHeightPx.coerceAtLeast(48f)
    val frames = (14f - deltaPx / 60f).coerceIn(6f, 12f)
    return (frames * (1000f / 60f)).roundToInt().coerceIn(100, 220)
}

internal data class WheelRetargetSpec(
    val durationMs: Int,
    val initialSlope: Float,
    val easing: CubicBezierEasing,
)

/**
 * Retargeting parameters for the wheel animation while preserving current velocity.
 */
internal fun wheelRetargetSpec(
    remainingDeltaSlides: Float,
    currentVelocitySlidesPerSec: Float,
    slideHeightPx: Float,
): WheelRetargetSpec {
    val baseDurationMs = wheelScrollDurationMs(remainingDeltaSlides, slideHeightPx)
    if (abs(remainingDeltaSlides) < 0.001f || abs(currentVelocitySlidesPerSec) < 0.01f) {
        return WheelRetargetSpec(baseDurationMs, 0f, WheelEaseInOut)
    }
    val baseSec = baseDurationMs / 1000f
    val boundSec = remainingDeltaSlides / currentVelocitySlidesPerSec * 2.5f
    val durationSec = if (boundSec > 0f) minOf(baseSec, boundSec).coerceIn(0.05f, 0.22f) else baseSec
    val slope = (currentVelocitySlidesPerSec * (durationSec / remainingDeltaSlides)).coerceIn(-10f, 10f)
    return WheelRetargetSpec(
        durationMs = (durationSec * 1000f).roundToInt().coerceIn(50, 220),
        initialSlope = slope,
        easing = CubicBezierEasing(0.42f, 0.42f * slope, 0.58f, 1f),
    )
}

/**
 * Nearest ordinal for the target index on the infinite wheel to avoid jumping across the list.
 */
internal fun shortestWheelTarget(currentOffset: Float, targetIndex: Int, itemCount: Int): Float {
    if (itemCount <= 0) return currentOffset
    val normalizedTarget = ((targetIndex % itemCount) + itemCount) % itemCount
    val curMod = ((currentOffset % itemCount) + itemCount) % itemCount
    var diff = normalizedTarget - curMod
    if (diff > itemCount / 2f) diff -= itemCount
    if (diff < -itemCount / 2f) diff += itemCount
    return currentOffset + diff
}

/**
 * Infinite curved vibe wheel.
 */
@Composable
private fun WaveArcWheel(
    items: List<WheelItem>,
    selectedIndex: Int,
    onSelect: (Int, WheelItem) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val presetIconTint = remember(colors.controlsColorPrimaryDefaultEnabled) {
        ColorFilter.tint(colors.controlsColorPrimaryDefaultEnabled)
    }
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val scrollAnim = remember { Animatable(selectedIndex.toFloat()) }
    var targetOffset by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var scrollAnimJob by remember { mutableStateOf<Job?>(null) }
    var lastSlideHPx by remember { mutableFloatStateOf(96f) }
    val currentSlideHPx by rememberUpdatedState(lastSlideHPx)
    val scrollOffset = scrollAnim.value

    LaunchedEffect(selectedIndex, items.size) {
        val n = items.size
        if (n > 0) {
            val currentIdx = ((scrollAnim.value.roundToInt() % n) + n) % n
            if (currentIdx != selectedIndex) {
                val dest = shortestWheelTarget(scrollAnim.value, selectedIndex, n)
                targetOffset = dest
                scrollAnimJob?.cancel()
                scrollAnimJob = launch {
                    scrollAnim.animateTo(
                        targetValue = dest,
                        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .then(
                if (enabled) {
                    Modifier
                        .pointerInput(items.size) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll) {
                                        val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (dy != 0f) {
                                            event.changes.forEach { it.consume() }
                                            val step = dy * 0.45f
                                            val currentVal = scrollAnim.value
                                            val currentVel = scrollAnim.velocity
                                            // If previous animation finished or was idle, start from current settled position
                                            if (scrollAnimJob?.isActive != true) {
                                                targetOffset = currentVal
                                            }
                                            targetOffset += step
                                            val dest = targetOffset
                                            val spec = wheelRetargetSpec(
                                                remainingDeltaSlides = dest - currentVal,
                                                currentVelocitySlidesPerSec = currentVel,
                                                slideHeightPx = currentSlideHPx,
                                            )
                                            scrollAnimJob?.cancel()
                                            scrollAnimJob = coroutineScope.launch {
                                                scrollAnim.animateTo(
                                                    targetValue = dest,
                                                    animationSpec = tween(durationMillis = spec.durationMs, easing = spec.easing),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(items.size) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    scrollAnimJob?.cancel()
                                    targetOffset = scrollAnim.value
                                },
                            ) { change, dragAmount ->
                                change.consume()
                                scrollAnimJob?.cancel()
                                val next = targetOffset - dragAmount / currentSlideHPx.coerceAtLeast(48f)
                                targetOffset = next
                                coroutineScope.launch {
                                    scrollAnim.snapTo(next)
                                }
                            }
                        }
                } else {
                    Modifier
                },
            ),
    ) {
        val n = items.size
        if (n == 0) return@BoxWithConstraints
        val areaW = maxWidth
        val areaH = maxHeight
        val areaHPx = with(density) { areaH.toPx() }
        val perView = (areaH.value / 106f).toInt().coerceIn(4, 9)
        val slideH = areaH / perView
        val slideHPx = with(density) { slideH.toPx() }
        lastSlideHPx = slideHPx
        val wrapX = (areaW - minOf(areaW * 0.80f, 600.dp)).coerceAtLeast(8.dp)
        val firstOrdinal = floor(scrollOffset).toInt() - (perView / 2) - 1
        val slotCount = perView + 4

        for (k in 0 until slotCount) {
            val ordinal = firstOrdinal + k
            val idx = ((ordinal % n) + n) % n
            val item = items[idx]
            val p = ordinal - scrollOffset
            val t = abs(p) / 4f

            val f = when {
                t <= 1f -> PI - t * (PI / 2.0)
                t <= 2f -> (PI / 2.0) - (t - 1f) * (PI / 2.0)
                else -> 0.0
            }
            val a = minOf(t / 2f, 1f)
            val s = ((a - 0.42f) / 0.58f).coerceIn(0f, 1f)
            val ycPx = areaHPx / 2f + p * slideHPx

            val edge = when {
                ycPx < areaHPx * 0.15f -> ycPx / (areaHPx * 0.15f)
                ycPx > areaHPx * 0.85f -> (areaHPx - ycPx) / (areaHPx * 0.15f)
                else -> 1f
            }
            val itemAlpha = (edge.coerceAtLeast(0f) * (1f - 0.86f * s * s * (3f - 2f * s))).coerceIn(0f, 1f)
            if (itemAlpha <= 0.02f) continue

            val arcX = wrapX + 120.dp * (1f + cos(f).toFloat())
            val slotY = with(density) { (ycPx - 40.dp.toPx()).roundToInt() }
            val slotX = with(density) { arcX.toPx().roundToInt() }
            val isSelected = idx == selectedIndex

            key(ordinal) {
                val rowInteraction = remember { MutableInteractionSource() }
                val hovered by rowInteraction.collectIsHoveredAsState()
                val iconInteraction = remember { MutableInteractionSource() }
                val iconHovered by iconInteraction.collectIsHoveredAsState()
                val showPlay = enabled && !item.controlAccent && (hovered || iconHovered) && abs(p) < 2.5f

                val playAlpha by animateFloatAsState(
                    targetValue = if (showPlay) 1f else 0f,
                    animationSpec = tween(durationMillis = 150),
                    label = "wheelPlayReveal",
                )

                val playScale by animateFloatAsState(
                    targetValue = if (iconHovered && abs(p) < 2.5f) 1.08f else 1f,
                    animationSpec = tween(durationMillis = 150),
                    label = "wheelPlayScale",
                )

                Row(
                    modifier = Modifier
                        .offset { IntOffset(slotX, slotY) }
                        .width((areaW - arcX).coerceAtLeast(160.dp))
                        .height(80.dp)
                        .alpha(itemAlpha)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interactionSource = rowInteraction, indication = null) {
                            if (!enabled) {
                                onSelect(idx, item)
                            } else if (abs(p) >= 2.2f) {
                                val dest = ordinal.toFloat()
                                targetOffset = dest
                                scrollAnimJob?.cancel()
                                scrollAnimJob = coroutineScope.launch {
                                    scrollAnim.animateTo(
                                        targetValue = dest,
                                        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                                    )
                                }
                            } else {
                                onSelect(idx, item)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .hoverable(iconInteraction),
                        contentAlignment = Alignment.Center,
                    ) {
                        val resolvedCover = resolveCoverUrl(item.cover, requestPx = 240)
                        if (resolvedCover != null) {
                            val platformContext = LocalPlatformContext.current
                            val decodePx = with(density) { 80.dp.roundToPx() }.coerceIn(48, 800)
                            val iconRequest = remember(platformContext, resolvedCover, decodePx) {
                                ImageRequest.Builder(platformContext)
                                    .data(resolvedCover)
                                    .size(decodePx, decodePx)
                                    .precision(Precision.INEXACT)
                                    .build()
                            }
                            AsyncImage(
                                model = iconRequest,
                                contentDescription = item.name,
                                contentScale = if (item.round) ContentScale.Crop else ContentScale.Fit,
                                filterQuality = FilterQuality.Medium,
                                colorFilter = if (item.isPresetIcon()) presetIconTint else null,
                                modifier = Modifier
                                    .size(80.dp)
                                    .then(if (item.round) Modifier.clip(CircleShape) else Modifier),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(palette.wheelFallbackBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                YaIcon(icon = YaIconId.NavWave, size = 28.dp, tint = palette.wheelFallbackIconTint)
                            }
                        }
                        if (playAlpha > 0.01f) {
                            YaIcon(
                                icon = YaIconId.PlayFilled,
                                size = 40.dp,
                                tint = Color.White,
                                modifier = Modifier
                                    .alpha(playAlpha)
                                    .scale(playScale),
                            )
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val wheelStrings = LocalStrings.current
                        val labelShadow = if (!palette.useDarkContent) {
                            Shadow(
                                color = Color.Black.copy(alpha = 0.45f),
                                offset = Offset(0f, 1.5f),
                                blurRadius = 10f,
                            )
                        } else {
                            null
                        }
                        if (item.description.isNotEmpty()) {
                            Text(
                                text = localizeWaveText(item.description, wheelStrings.langCode),
                                color = palette.wheelSubtitle,
                                fontSize = typo.fontSizeLabelM,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(shadow = labelShadow),
                            )
                        }
                        Text(
                            text = localizeWaveText(item.name, wheelStrings.langCode),
                            color = if (hovered || isSelected) palette.wheelTitleSelected else palette.wheelTitleNormal,
                            fontSize = typo.fontSizeLabelL,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(shadow = labelShadow),
                        )
                    }
                }
            }
        }
    }
}

private val WAVE_WHITESPACE_REGEX = Regex("\\s+")

/**
 * Adaptive wave title that picks the largest font size without mid-word breaks within the max line count.
 */
internal fun measureFitWaveFontSize(
    text: String,
    maxLines: Int,
    compact: Boolean,
    availWidthPx: Int,
    fontFamily: FontFamily?,
    textMeasurer: TextMeasurer,
    availHeightPx: Int = Int.MAX_VALUE,
): Int {
    val candidates = if (compact) {
        listOf(56, 48, 42, 36, 32, 28, 24)
    } else {
        listOf(96, 88, 80, 72, 64, 56, 48, 40, 34, 28)
    }
    val longestWord = text.trim().split(WAVE_WHITESPACE_REGEX).maxByOrNull { it.length }.orEmpty()
    val widthPx = availWidthPx.coerceAtLeast(1)
    return candidates.firstOrNull { sp ->
        val style = TextStyle(
            fontFamily = fontFamily,
            fontSize = sp.sp,
            lineHeight = (sp * 1.06f).sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        val wordWidth = if (longestWord.isNotEmpty()) {
            textMeasurer.measure(
                text = longestWord,
                style = style,
                maxLines = 1,
                softWrap = false,
            ).size.width
        } else {
            0
        }
        if (wordWidth > widthPx) {
            false
        } else {
            val layout = textMeasurer.measure(
                text = text,
                style = style,
                constraints = Constraints(maxWidth = widthPx),
            )
            layout.lineCount <= maxLines && !layout.hasVisualOverflow && layout.size.height <= availHeightPx
        }
    } ?: candidates.last()
}

@Composable
internal fun FitWaveTitle(
    text: String,
    maxLines: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    textShadow: Shadow? = null,
) {
    val typo = YaWaveTheme.typography
    val textMeasurer = rememberTextMeasurer()
    val resolvedShadow = textShadow ?: if (color.luminance() > 0.5f) {
        Shadow(
            color = Color.Black.copy(alpha = 0.50f),
            offset = Offset(0f, 2f),
            blurRadius = 14f,
        )
    } else {
        null
    }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val availWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val availHeightPx = if (constraints.hasBoundedHeight) constraints.maxHeight.coerceAtLeast(1) else Int.MAX_VALUE
        val chosenSize = remember(text, availWidthPx, availHeightPx, compact, typo.headlineFontFamily, maxLines) {
            measureFitWaveFontSize(
                text = text,
                maxLines = maxLines,
                compact = compact,
                availWidthPx = availWidthPx,
                fontFamily = typo.headlineFontFamily,
                textMeasurer = textMeasurer,
                availHeightPx = availHeightPx,
            )
        }

        Text(
            text = text,
            fontFamily = typo.headlineFontFamily,
            color = color,
            fontSize = chosenSize.sp,
            lineHeight = (chosenSize * 1.06f).sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(shadow = resolvedShadow),
        )
    }
}

@Composable
internal fun WaveContextPill(
    text: String,
    onReset: () -> Unit,
    closeContentDescription: String,
    modifier: Modifier = Modifier,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
    compact: Boolean = false,
    loading: Boolean = false,
) {
    val typo = YaWaveTheme.typography
    val pillHeight = if (compact) 36.dp else 48.dp
    val pillRadius = if (compact) 18.dp else 24.dp
    val pillHorizontalPadding = if (compact) 14.dp else 24.dp
    val pillMaxWidth = if (compact) 210.dp else 360.dp
    val closeTouchSize = if (compact) 44.dp else pillHeight
    val rowHeight = maxOf(pillHeight, closeTouchSize)

    val pillInteraction = remember { MutableInteractionSource() }
    val pillHovered by pillInteraction.collectIsHoveredAsState()
    val pillPressed by pillInteraction.collectIsPressedAsState()
    val pillBg by animateColorAsState(
        targetValue = if (pillHovered || pillPressed) palette.contextPillHoverBg else palette.contextPillBg,
        animationSpec = tween(150),
    )

    val closeInteraction = remember { MutableInteractionSource() }
    val closeHovered by closeInteraction.collectIsHoveredAsState()
    val closePressed by closeInteraction.collectIsPressedAsState()
    val closeBg by animateColorAsState(
        targetValue = if (closeHovered || closePressed) palette.contextPillHoverBg else palette.contextPillBg,
        animationSpec = tween(150),
    )
    val closeBaseTint = if (closeHovered || closePressed) palette.contextCloseHoverTint else palette.contextCloseTint
    val closeTint by animateColorAsState(
        targetValue = if (loading) closeBaseTint.copy(alpha = closeBaseTint.alpha * 0.5f) else closeBaseTint,
        animationSpec = tween(150),
    )

    Row(
        modifier = modifier.height(rowHeight),
        verticalAlignment = Alignment.CenterVertically,
        // Compact close target is 44.dp around a 36.dp circle (4.dp inset), matching 4.dp visual gap.
        horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 4.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .height(pillHeight)
                .widthIn(max = pillMaxWidth)
                .clip(RoundedCornerShape(pillRadius))
                .background(pillBg)
                .hoverable(pillInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = pillInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onReset,
                )
                .padding(horizontal = pillHorizontalPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                fontFamily = typo.headlineFontFamily,
                color = palette.contextPillText,
                fontSize = if (compact) typo.fontSizeLabelM else typo.fontSizeHeadlineXs,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier = Modifier
                .requiredSize(closeTouchSize)
                .clip(CircleShape)
                .hoverable(closeInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = closeInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onReset,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(pillHeight)
                    .clip(CircleShape)
                    .background(closeBg),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.CloseSmall,
                    size = if (compact) 18.dp else 24.dp,
                    tint = closeTint,
                    contentDescription = closeContentDescription,
                )
            }
        }
    }
}

internal data class WaveSilhouetteSlot(
    val offsetXFraction: Float,
    val offsetYFraction: Float,
    val scale: Float,
    val alpha: Float,
    val zIndex: Float,
)

internal fun computeWaveSilhouetteSlots(count: Int): List<WaveSilhouetteSlot> = when (count.coerceAtMost(3)) {
    1 -> listOf(
        WaveSilhouetteSlot(
            offsetXFraction = 0f,
            offsetYFraction = 0f,
            scale = 1.0f,
            alpha = 1.0f,
            zIndex = 1f,
        ),
    )
    2 -> listOf(
        WaveSilhouetteSlot(
            offsetXFraction = -0.20f,
            offsetYFraction = 0.02f,
            scale = 0.88f,
            alpha = 1.0f,
            zIndex = 1f,
        ),
        WaveSilhouetteSlot(
            offsetXFraction = 0.20f,
            offsetYFraction = 0.02f,
            scale = 0.88f,
            alpha = 1.0f,
            zIndex = 1f,
        ),
    )
    3 -> listOf(
        WaveSilhouetteSlot(
            offsetXFraction = 0f,
            offsetYFraction = 0f,
            scale = 0.94f,
            alpha = 1.0f,
            zIndex = 2f,
        ),
        WaveSilhouetteSlot(
            offsetXFraction = -0.28f,
            offsetYFraction = 0.05f,
            scale = 0.78f,
            alpha = 0.94f,
            zIndex = 1f,
        ),
        WaveSilhouetteSlot(
            offsetXFraction = 0.28f,
            offsetYFraction = 0.05f,
            scale = 0.78f,
            alpha = 0.94f,
            zIndex = 1f,
        ),
    )
    else -> emptyList()
}

private object WaveArtistCutoutCache {
    private const val MAX_ENTRIES = 64
    private val entries = LinkedHashMap<String, String?>()

    fun contains(artistId: String): Boolean = entries.containsKey(artistId)

    fun get(artistId: String): String? = entries[artistId]

    fun put(artistId: String, cutoutUrl: String?) {
        entries.remove(artistId)
        while (entries.size >= MAX_ENTRIES) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
        entries[artistId] = cutoutUrl
    }
}

internal fun resolveWaveArtistCutoutUrls(
    track: Track?,
    resolvedByArtistId: Map<String, String?>,
    maxCount: Int = 3,
): List<String> {
    if (track == null || maxCount <= 0) return emptyList()
    val out = mutableListOf<String>()
    for (artist in track.allArtists()) {
        val url = artist.cutout?.takeIf { it.isNotBlank() }?.let(::formatCutoutUrl)
            ?: resolvedByArtistId[artist.id]?.takeIf { it.isNotBlank() }
            ?: continue
        if (url !in out) {
            out.add(url)
            if (out.size == maxCount) break
        }
    }
    if (out.isNotEmpty()) return out
    val trackCutout = track.cutout?.takeIf { it.isNotBlank() } ?: return emptyList()
    return listOf(formatCutoutUrl(trackCutout))
}

@Composable
private fun WaveMobileTitleBlock(
    stageTitle: String,
    stageMetrics: WaveMobileStageMetrics,
    stagePalette: WaveSurfacePalette,
    stageArtistAction: ArtistClickAction,
    stageArtistPickerOpen: Boolean,
    onStageArtistPickerOpenChange: (Boolean) -> Unit,
    onNavigateArtist: (String) -> Unit,
    swipeOffsetXProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(stageMetrics.titleAreaHeight)
            .graphicsLayer { translationX = swipeOffsetXProvider() * 0.85f },
        contentAlignment = Alignment.Center,
    ) {
        FitWaveTitle(
            text = stageTitle,
            maxLines = 2,
            compact = stageMetrics.compactTitle,
            color = stagePalette.titleColor,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (stageArtistAction != ArtistClickAction.None) {
                        Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                when (stageArtistAction) {
                                    is ArtistClickAction.OpenDirect ->
                                        onNavigateArtist(stageArtistAction.artistId)
                                    is ArtistClickAction.ShowPicker ->
                                        onStageArtistPickerOpenChange(true)
                                    ArtistClickAction.None -> Unit
                                }
                            }
                    } else {
                        Modifier
                    },
                ),
        )
        if (stageArtistAction is ArtistClickAction.ShowPicker) {
            ArtistPickerMenu(
                artists = stageArtistAction.artists,
                expanded = stageArtistPickerOpen,
                onDismiss = { onStageArtistPickerOpenChange(false) },
                onSelectArtist = onNavigateArtist,
                horizontalAlignment = Alignment.CenterHorizontally,
            )
        }
    }
}

@Composable
private fun WaveMobileHeroMorph(
    isPlayingWave: Boolean,
    currentTrack: Track?,
    showMobileStageCover: Boolean,
    hasCutoutHero: Boolean,
    stageMetrics: WaveMobileStageMetrics,
    playContentDescription: String,
    onPlayClick: () -> Unit,
    onOpenFullscreen: () -> Unit,
    swipeOffsetXProvider: () -> Float,
    modifier: Modifier = Modifier,
    coverAlpha: Float = 1f,
) {
    val colors = YaWaveTheme.colors
    AnimatedContent(
        targetState = isPlayingWave,
        modifier = modifier.graphicsLayer { translationX = swipeOffsetXProvider() },
        transitionSpec = {
            (fadeIn(tween(240)) + scaleIn(
                initialScale = 0.72f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
            )).togetherWith(
                fadeOut(tween(180)) + scaleOut(
                    targetScale = 0.72f,
                    animationSpec = tween(200),
                ),
            ).using(SizeTransform(clip = false))
        },
        contentAlignment = Alignment.Center,
        label = "mobileWaveHeroMorph",
    ) { playing ->
        if (!playing) {
            val mobilePlayInteraction = remember { MutableInteractionSource() }
            val mobilePlayPressed by mobilePlayInteraction.collectIsPressedAsState()
            val mobilePlayScale by animateFloatAsState(
                targetValue = if (mobilePlayPressed) 0.92f else 1f,
                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
                label = "mobileWavePlayScale",
            )
            Box(
                modifier = Modifier
                    .size(stageMetrics.playButtonSize)
                    .scale(mobilePlayScale)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled, CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = mobilePlayInteraction,
                        indication = null,
                        onClick = onPlayClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.PlayBig,
                    size = stageMetrics.playIconSize,
                    tint = colors.controlsColorPrimaryOnDefaultEnabled,
                    contentDescription = playContentDescription,
                )
            }
        } else if (showMobileStageCover && currentTrack != null) {
            val coverCorner = if (hasCutoutHero) 14.dp else 16.dp
            val coverDim = if (hasCutoutHero) {
                stageMetrics.coverSize.coerceAtMost(112.dp)
            } else {
                stageMetrics.coverSize
            }
            CoverImage(
                url = currentTrack.cover,
                size = coverDim,
                cornerRadius = coverCorner,
                requestPx = 400,
                modifier = Modifier
                    .graphicsLayer { alpha = coverAlpha }
                    .then(
                        if (hasCutoutHero) {
                            Modifier.shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(coverCorner),
                                ambientColor = Color.Black.copy(alpha = 0.45f),
                                spotColor = Color.Black.copy(alpha = 0.55f),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onOpenFullscreen),
            )
        } else {
            Spacer(Modifier.size(0.dp))
        }
    }
}

@Composable
private fun WaveMobileTrackStagePreview(
    track: Track,
    cutoutUrls: List<String>,
    stageTitle: String,
    isPlayingWave: Boolean,
    hasMediaBackdrop: Boolean,
    waveTrackCoverEnabled: Boolean,
    isLiked: Boolean,
    lightMode: Boolean,
    stageAvailableHeight: Dp,
    wheelHeight: Dp,
    stageMetrics: WaveMobileStageMetrics,
    stagePalette: WaveSurfacePalette,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val hasCutoutHero = cutoutUrls.isNotEmpty()
    val showMobileStageCover = !hasMediaBackdrop &&
        (shouldShowWaveStageCover(hasTrack = true, waveTrackCoverEnabled = waveTrackCoverEnabled) || hasCutoutHero)

    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (hasCutoutHero) {
            val stageHeroMaxH = (stageAvailableHeight - wheelHeight - 124.dp)
                .coerceAtLeast(stageMetrics.titleAreaHeight + stageMetrics.coverSize)
            val titleOverlap = stageMetrics.titleAreaHeight * 0.22f
            val cutoutHeight = (stageHeroMaxH - stageMetrics.titleAreaHeight + titleOverlap)
                .coerceIn(140.dp, 290.dp)
            val heroBoxHeight = stageMetrics.titleAreaHeight - titleOverlap + cutoutHeight
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heroBoxHeight),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(stageMetrics.titleAreaHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    FitWaveTitle(
                        text = stageTitle,
                        maxLines = 2,
                        compact = stageMetrics.compactTitle,
                        color = stagePalette.titleColor,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                WaveArtistSilhouettesLayer(
                    cutoutUrls = cutoutUrls,
                    isPlaying = isPlayingWave,
                    lightMode = lightMode,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(cutoutHeight),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!isPlayingWave) {
                        Box(
                            modifier = Modifier
                                .size(stageMetrics.playButtonSize)
                                .clip(CircleShape)
                                .background(colors.controlsColorPrimaryDefaultEnabled, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaIcon(
                                icon = YaIconId.PlayBig,
                                size = stageMetrics.playIconSize,
                                tint = colors.controlsColorPrimaryOnDefaultEnabled,
                                contentDescription = null,
                            )
                        }
                    } else if (showMobileStageCover) {
                        val coverDim = stageMetrics.coverSize.coerceAtMost(112.dp)
                        CoverImage(
                            url = track.cover,
                            size = coverDim,
                            cornerRadius = 14.dp,
                            requestPx = 400,
                            modifier = Modifier.shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(14.dp),
                                ambientColor = Color.Black.copy(alpha = 0.45f),
                                spotColor = Color.Black.copy(alpha = 0.55f),
                            ),
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(stageMetrics.titleAreaHeight),
                contentAlignment = Alignment.Center,
            ) {
                FitWaveTitle(
                    text = stageTitle,
                    maxLines = 2,
                    compact = stageMetrics.compactTitle,
                    color = stagePalette.titleColor,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(stageMetrics.titleToPlayGap))
            if (!isPlayingWave) {
                Box(
                    modifier = Modifier
                        .size(stageMetrics.playButtonSize)
                        .clip(CircleShape)
                        .background(colors.controlsColorPrimaryDefaultEnabled, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.PlayBig,
                        size = stageMetrics.playIconSize,
                        tint = colors.controlsColorPrimaryOnDefaultEnabled,
                        contentDescription = null,
                    )
                }
            } else if (showMobileStageCover) {
                CoverImage(
                    url = track.cover,
                    size = stageMetrics.coverSize,
                    cornerRadius = 16.dp,
                    requestPx = 400,
                )
            }
        }

        val playToPillGap = when {
            hasCutoutHero -> 0.dp
            !isPlayingWave || showMobileStageCover -> stageMetrics.playToPillGap
            else -> 0.dp
        }
        Spacer(Modifier.height(playToPillGap))

        val bubbleBg = if (stagePalette.useDarkContent) {
            stagePalette.mobilePillBg
        } else {
            Color.White.copy(alpha = 0.13f).compositeOver(Color.Black.copy(alpha = 0.38f))
        }
        val bubbleBorder = stagePalette.mobilePillBorder
        val bubbleText = if (stagePalette.useDarkContent) stagePalette.mobilePillText else Color.White

        Row(
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isPlayingWave) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(bubbleBg, CircleShape)
                        .then(if (stagePalette.useDarkContent) Modifier.border(1.dp, bubbleBorder, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Pause,
                        size = 24.dp,
                        tint = bubbleText,
                        contentDescription = null,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(bubbleBg, RoundedCornerShape(27.dp))
                    .then(if (stagePalette.useDarkContent) Modifier.border(1.dp, bubbleBorder, RoundedCornerShape(27.dp)) else Modifier),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pillDisplayTitle = if (!isPlayingWave && track.artists.isNotBlank()) {
                        "${track.artists} — ${track.title}"
                    } else {
                        track.title
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                start = if (!isPlayingWave) 54.dp else 16.dp,
                                end = if (!isPlayingWave) 4.dp else 16.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        Text(
                            text = pillDisplayTitle,
                            fontFamily = typo.headlineFontFamily,
                            color = bubbleText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isPlayingWave && track.explicit) {
                            ExplicitMark(tint = bubbleText.copy(alpha = 0.65f))
                        }
                    }
                    if (!isPlayingWave) {
                        Box(
                            modifier = Modifier.size(54.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            YaIcon(
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                size = 22.dp,
                                tint = Color.White,
                                contentDescription = null,
                            )
                        }
                    }
                }
            }

            if (isPlayingWave) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(bubbleBg, CircleShape)
                        .then(if (stagePalette.useDarkContent) Modifier.border(1.dp, bubbleBorder, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = 22.dp,
                        tint = Color.White,
                        contentDescription = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveDesktopTrackStagePreview(
    track: Track,
    cutoutUrls: List<String>,
    stageTitle: String,
    layout: WaveDesktopLayout,
    stagePalette: WaveSurfacePalette,
    isPlayingWave: Boolean,
    lightMode: Boolean,
    showCover: Boolean,
    coverAlpha: Float,
    hasMediaBackdrop: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    controlCircleSize: Dp,
    pillSpacing: Dp,
    stageTight: Boolean,
    stageUltraTight: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val pillHeight = when {
        stageUltraTight -> 34.dp
        stageTight -> 40.dp
        else -> 48.dp
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = layout.titleTop)
                .fillMaxWidth()
                .height(layout.titleAreaH),
            contentAlignment = Alignment.Center,
        ) {
            FitWaveTitle(
                text = stageTitle,
                maxLines = 2,
                compact = layout.titleAreaH < 64.dp,
                color = stagePalette.titleColor,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (cutoutUrls.isNotEmpty()) {
            val cutoutTop = if (hasMediaBackdrop) {
                layout.titleTop + layout.titleAreaH * 0.48f
            } else {
                (layout.titleTop + layout.titleAreaH * 0.48f)
                    .coerceAtMost((layout.coverY - 40.dp).coerceAtLeast(layout.titleTop))
            }
            val cutoutHeight = (layout.pillY - cutoutTop).coerceAtLeast(120.dp)
            WaveArtistSilhouettesLayer(
                cutoutUrls = cutoutUrls,
                isPlaying = isPlayingWave,
                lightMode = lightMode,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = cutoutTop)
                    .fillMaxWidth()
                    .height(cutoutHeight),
            )
        }

        if (showCover && coverAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = layout.coverY)
                    .size(layout.coverSize)
                    .graphicsLayer { alpha = coverAlpha }
                    .then(
                        if (cutoutUrls.isNotEmpty()) {
                            Modifier.shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(10.dp),
                                ambientColor = Color.Black.copy(alpha = 0.45f),
                                spotColor = Color.Black.copy(alpha = 0.55f),
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                CoverImage(
                    url = track.cover,
                    size = layout.coverSize,
                    cornerRadius = 10.dp,
                    requestPx = 200,
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = layout.pillY)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(pillSpacing, Alignment.CenterHorizontally),
        ) {
            WaveControlCircle(
                icon = YaIconId.Volume,
                onClick = {},
                size = controlCircleSize,
                palette = stagePalette,
                contentDescription = null,
            )
            WaveControlCircle(
                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                tint = if (isDisliked) colors.messageColorErrorTextEnabled else stagePalette.controlTint,
                onClick = {},
                size = controlCircleSize,
                palette = stagePalette,
                contentDescription = null,
            )
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(min = if (stageUltraTight) 64.dp else 120.dp, max = 346.dp)
                    .height(pillHeight)
                    .clip(RoundedCornerShape(pillHeight / 2))
                    .background(stagePalette.pillBg)
                    .padding(horizontal = if (stageUltraTight) 12.dp else 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = track.title,
                    fontFamily = typo.headlineFontFamily,
                    color = stagePalette.pillText,
                    fontSize = if (stageUltraTight) 13.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            WaveControlCircle(
                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                tint = Color.White,
                onClick = {},
                size = controlCircleSize,
                palette = stagePalette,
                contentDescription = null,
            )
            WaveControlCircle(
                icon = YaIconId.More,
                onClick = {},
                size = controlCircleSize,
                palette = stagePalette,
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun WaveArtistSilhouettesLayer(
    cutoutUrls: List<String>,
    isPlaying: Boolean,
    lightMode: Boolean,
    swipeOffsetXProvider: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val targetAlpha = if (isPlaying) 1f else 0.90f
    val layerAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (lightMode) 0 else 280),
        label = "waveSilhouettesAlpha",
    )

    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer {
                alpha = layerAlpha
                compositingStrategy = CompositingStrategy.Offscreen
                translationX = (swipeOffsetXProvider?.invoke() ?: 0f) * 0.9f
            }
            .drawWithCache {
                val maskBrush = Brush.verticalGradient(
                    0.00f to Color.White,
                    0.76f to Color.White,
                    0.90f to Color.White.copy(alpha = 0.42f),
                    1.00f to Color.Transparent,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(
                        brush = maskBrush,
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        val stageW = maxWidth
        val stageH = maxHeight
        val slotW = (stageW * 0.88f).coerceIn(160.dp, 460.dp)
        val slotH = stageH.coerceIn(140.dp, 480.dp)
        val platformContext = LocalPlatformContext.current
        val density = LocalDensity.current
        val decodeW = with(density) { slotW.roundToPx() }.coerceIn(200, 900)
        val decodeH = with(density) { slotH.roundToPx() }.coerceIn(200, 900)

        AnimatedContent(
            targetState = cutoutUrls,
            transitionSpec = {
                if (lightMode) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(tween(360)) togetherWith fadeOut(tween(260))
                }
            },
            contentAlignment = Alignment.BottomCenter,
            label = "waveArtistSilhouettes",
        ) { urls ->
            val limited = urls.take(3)
            val slots = remember(limited.size) { computeWaveSilhouetteSlots(limited.size) }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                limited.zip(slots).forEach { (url, slot) ->
                    val request = remember(platformContext, url, decodeW, decodeH) {
                        ImageRequest.Builder(platformContext)
                            .data(url)
                            .size(decodeW, decodeH)
                            .precision(Precision.INEXACT)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.BottomCenter,
                        modifier = Modifier
                            .zIndex(slot.zIndex)
                            .size(width = slotW, height = slotH)
                            .graphicsLayer {
                                translationX = stageW.toPx() * slot.offsetXFraction
                                translationY = stageH.toPx() * slot.offsetYFraction
                                scaleX = slot.scale
                                scaleY = slot.scale
                                alpha = slot.alpha
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveBackgroundClipLayer(
    videoUrl: String?,
    playing: Boolean,
    clipVisibleAlpha: Float,
    stageStartDp: Dp,
    stageStartFraction: Float,
    fadeWidthDp: Dp,
    baseBg: Color,
    mobileTopFadeHeight: Dp,
    mobileBottomFadeHeight: Dp,
    topScrimBrush: Brush,
    bottomScrimBrush: Brush,
    onHasFrameChanged: (Boolean) -> Unit,
) {
    val clipFrame = rememberWaveClipFrame(
        videoUrl = videoUrl,
        playing = playing,
    )
    val latestOnHasFrameChanged by rememberUpdatedState(onHasFrameChanged)
    val hasFrame = clipFrame != null
    LaunchedEffect(hasFrame) {
        latestOnHasFrameChanged(hasFrame)
    }
    DisposableEffect(videoUrl) {
        onDispose { latestOnHasFrameChanged(false) }
    }

    if (clipFrame != null && clipVisibleAlpha > 0.005f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = stageStartDp)
                .graphicsLayer { alpha = clipVisibleAlpha },
        ) {
            Image(
                bitmap = clipFrame,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (mobileTopFadeHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(mobileTopFadeHeight)
                        .background(topScrimBrush),
                )
            }
            if (mobileBottomFadeHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(mobileBottomFadeHeight)
                        .background(bottomScrimBrush),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.38f)),
            )
            if (stageStartFraction > 0f) {
                Box(
                    modifier = Modifier
                        .width(fadeWidthDp)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                0.00f to baseBg,
                                0.16f to baseBg.copy(alpha = 0.95f),
                                0.38f to baseBg.copy(alpha = 0.74f),
                                0.66f to baseBg.copy(alpha = 0.40f),
                                1.00f to Color.Transparent,
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
private fun WaveBackgroundLayers(
    state: AppUiState,
    accentRgb: ApiRgbColor?,
    isPlaying: Boolean,
    likePulseCount: Int,
    jvmClipFrameReady: Boolean,
    onJvmClipFrameReadyChanged: (Boolean) -> Unit,
    clipPlaying: Boolean,
    clipVideoUrl: String? = null,
    nativeClipReady: Boolean = false,
    onNativeClipReadyChanged: (Boolean) -> Unit = {},
    clipVisibleAlpha: Float = 0f,
    coverUrl: String?,
    beatSharpnessPercent: Int,
    stageStartFraction: Float,
    centerXFraction: Float,
    centerYFraction: Float,
    baseBg: Color = Color.Black,
    auraAlpha: Float = 1f,
    useDarkSnowBackdrop: Boolean = true,
    mobileTopFadeHeight: Dp = 0.dp,
    mobileBottomFadeHeight: Dp = 0.dp,
    swipeOffsetXProvider: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val stageStartDp = maxWidth * stageStartFraction
        val stageWidthDp = (maxWidth - stageStartDp).coerceAtLeast(1.dp)
        val fadeWidthDp = minOf(260.dp, stageWidthDp * 0.45f)
        val totalHeightDp = maxHeight.coerceAtLeast(1.dp)
        val topFadeFraction = (mobileTopFadeHeight / totalHeightDp).coerceIn(0f, 0.35f)
        val bottomFadeFraction = (mobileBottomFadeHeight / totalHeightDp).coerceIn(0f, 0.55f)
        val hasMobileEdgeBlur = topFadeFraction > 0f || bottomFadeFraction > 0f

        val lightMode = state.effectiveLightMode || LocalLightMode.current
        val isExitingOrUnderlay = LocalRouteScrollReadOnly.current || LocalIsSwipeBackUnderlay.current
        val waveBackdropActive = !isExitingOrUnderlay &&
            !state.player.fullscreenOpen &&
            !state.showOnboarding &&
            state.activeModal == null &&
            !state.trailerSheet.open &&
            !LocalSplashVisible.current
        val effectiveClipVisibleAlpha = if (isExitingOrUnderlay) 0f else clipVisibleAlpha
        val hasClipMedia = !lightMode && state.waveVideoClips && (jvmClipFrameReady || nativeClipReady)
        val showCover = state.waveTrackCover && coverUrl != null
        val showMediaBeatAura = !lightMode && state.waveAuraPulse && (hasClipMedia || showCover)
        val beatLevelState = rememberBeatLevelState(
            active = showMediaBeatAura && waveBackdropActive,
            isPlaying = state.player.isPlaying,
            sharpnessPercent = beatSharpnessPercent,
            targetFps = state.waveFps,
        )
        val auraTimeState = rememberAuraClockState(
            active = showMediaBeatAura && waveBackdropActive,
            targetFps = state.waveFps,
            isPlaying = state.player.isPlaying,
        )

        val topScrimBrush = remember {
            Brush.verticalGradient(
                0.00f to Color.Black.copy(alpha = 0.74f),
                0.52f to Color.Black.copy(alpha = 0.34f),
                1.00f to Color.Transparent,
            )
        }
        val bottomScrimBrush = remember {
            Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.42f to Color.Black.copy(alpha = 0.34f),
                0.78f to Color.Black.copy(alpha = 0.62f),
                1.00f to Color.Black.copy(alpha = 0.76f),
            )
        }

        val isMobilePlatform = remember { getPlatform().isMobile }

        @Composable
        fun MobileMediaEdgeBlurAndScrim(
            blurMedia: Boolean = true,
            mediaLayer: @Composable (Modifier) -> Unit,
        ) {
            if (!hasMobileEdgeBlur) return
            if (blurMedia && !lightMode) {
                val blurMaskStops = remember(topFadeFraction, bottomFadeFraction) {
                    val topEnd = topFadeFraction.coerceIn(0.01f, 0.35f)
                    val bottomStart = (1f - bottomFadeFraction).coerceIn(0.45f, 0.99f)
                    arrayOf(
                        0.0f to Color.White,
                        (topEnd * 0.45f) to Color.White.copy(alpha = 0.78f),
                        topEnd to Color.Transparent,
                        bottomStart to Color.Transparent,
                        (bottomStart + (1f - bottomStart) * 0.38f) to Color.White.copy(alpha = 0.82f),
                        1.0f to Color.White,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val maskBrush = Brush.verticalGradient(colorStops = blurMaskStops)
                            onDrawWithContent {
                                drawContent()
                                drawRect(
                                    brush = maskBrush,
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                        },
                ) {
                    mediaLayer(if (isMobilePlatform) Modifier.fillMaxSize() else Modifier.fillMaxSize().blur(20.dp))
                }
            }
            if (mobileTopFadeHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(mobileTopFadeHeight)
                        .background(topScrimBrush),
                )
            }
            if (mobileBottomFadeHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(mobileBottomFadeHeight)
                        .background(bottomScrimBrush),
                )
            }
        }

        // 1. Underlay layer (static cover or procedural wave canvas), kept mounted so shader/state survive opaque clip
        if (showCover) {
            val platformContext = LocalPlatformContext.current
            val density = LocalDensity.current
            val decodeW = with(density) { stageWidthDp.roundToPx() }.coerceIn(200, 1200)
            val decodeH = with(density) { totalHeightDp.roundToPx() }.coerceIn(200, 1200)
            val coverRequest = remember(platformContext, coverUrl, decodeW, decodeH) {
                ImageRequest.Builder(platformContext)
                    .data(coverUrl)
                    .size(decodeW, decodeH)
                    .precision(Precision.INEXACT)
                    .build()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = stageStartDp)
                    .graphicsLayer { alpha = if (effectiveClipVisibleAlpha >= 0.995f) 0f else 1f },
            ) {
                AsyncImage(
                    model = coverRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                val edgeBlurCoverRequest = if (isMobilePlatform) {
                    remember(platformContext, coverUrl) {
                        ImageRequest.Builder(platformContext)
                            .data(coverUrl)
                            .size(48, 48)
                            .precision(Precision.INEXACT)
                            .build()
                    }
                } else {
                    coverRequest
                }
                MobileMediaEdgeBlurAndScrim { m ->
                    AsyncImage(
                        model = edgeBlurCoverRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.High,
                        modifier = m,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.38f)),
                )
                if (stageStartFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .width(fadeWidthDp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    0.00f to baseBg,
                                    0.16f to baseBg.copy(alpha = 0.95f),
                                    0.38f to baseBg.copy(alpha = 0.74f),
                                    0.66f to baseBg.copy(alpha = 0.40f),
                                    1.00f to Color.Transparent,
                                ),
                            ),
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (effectiveClipVisibleAlpha >= 0.995f) 0f else 1f },
            ) {
                OriginalWaveVibeCanvas(
                    accentRgb = accentRgb,
                    isPlaying = isPlaying,
                    likePulseCount = likePulseCount,
                    beatSharpnessPercent = beatSharpnessPercent,
                    beatReactive = state.waveAuraPulse && !lightMode,
                    centerXFraction = centerXFraction,
                    centerYFraction = centerYFraction,
                    active = waveBackdropActive && effectiveClipVisibleAlpha < 0.995f,
                    paletteOverride = if (state.isNewYearThemeActive) VibePalette.winterFromRgb(accentRgb) else null,
                    lightMode = lightMode,
                    targetFps = state.waveFps,
                    swipeOffsetXProvider = swipeOffsetXProvider,
                    modifier = Modifier.fillMaxSize().alpha(auraAlpha),
                )
                if (!lightMode && useDarkSnowBackdrop) {
                    val scrimBrush = if (state.isNewYearThemeActive) {
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.42f),
                            0.32f to Color.Black.copy(alpha = 0.30f),
                            0.65f to Color.Black.copy(alpha = 0.32f),
                            1.0f to Color.Black.copy(alpha = 0.48f),
                        )
                    } else {
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.28f),
                            0.32f to Color.Black.copy(alpha = 0.18f),
                            0.65f to Color.Black.copy(alpha = 0.24f),
                            1.0f to Color.Black.copy(alpha = 0.40f),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scrimBrush),
                    )
                }
            }
        }

        // 2. JVM video clip overlay fading smoothly over the underlay (isolated so 24 FPS ticks don't recompose WavePage)
        if (!lightMode && state.waveVideoClips && !clipVideoUrl.isNullOrBlank()) {
            WaveBackgroundClipLayer(
                videoUrl = clipVideoUrl,
                playing = clipPlaying,
                clipVisibleAlpha = effectiveClipVisibleAlpha,
                stageStartDp = stageStartDp,
                stageStartFraction = stageStartFraction,
                fadeWidthDp = fadeWidthDp,
                baseBg = baseBg,
                mobileTopFadeHeight = mobileTopFadeHeight,
                mobileBottomFadeHeight = mobileBottomFadeHeight,
                topScrimBrush = topScrimBrush,
                bottomScrimBrush = bottomScrimBrush,
                onHasFrameChanged = onJvmClipFrameReadyChanged,
            )
        }

        // 3. Native video clip overlay (kept mounted so player stays warm across pause/resume)
        if (!isExitingOrUnderlay && !lightMode && state.waveVideoClips && !jvmClipFrameReady && !clipVideoUrl.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = stageStartDp),
            ) {
                val renderedNatively = WaveClipVideoSurface(
                    videoUrl = clipVideoUrl,
                    playing = state.player.isPlaying && waveBackdropActive,
                    modifier = Modifier.fillMaxSize(),
                    onReadyChanged = onNativeClipReadyChanged,
                    alpha = effectiveClipVisibleAlpha,
                )
                if (renderedNatively && nativeClipReady && effectiveClipVisibleAlpha > 0.005f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = effectiveClipVisibleAlpha },
                    ) {
                        if (mobileTopFadeHeight > 0.dp) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(mobileTopFadeHeight)
                                    .background(topScrimBrush),
                            )
                        }
                        if (mobileBottomFadeHeight > 0.dp) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(mobileBottomFadeHeight)
                                    .background(bottomScrimBrush),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.38f)),
                        )
                    }
                }
            }
        }

        if (showMediaBeatAura) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = stageStartDp),
            ) {
                BeatAuraCanvas(
                    baseColor = state.player.currentTrack?.color ?: accentRgb,
                    bassLevelProvider = { beatLevelState.value },
                    timeSecProvider = { auraTimeState.value },
                    intensity = 0.58f,
                    centerXFraction = if (stageStartFraction > 0f) 0.5f else centerXFraction,
                    centerYFraction = centerYFraction,
                    isWinter = false,
                    isPlaying = state.player.isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )
                if (stageStartFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .width(fadeWidthDp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    0.00f to baseBg,
                                    0.16f to baseBg.copy(alpha = 0.95f),
                                    0.38f to baseBg.copy(alpha = 0.74f),
                                    0.66f to baseBg.copy(alpha = 0.40f),
                                    1.00f to Color.Transparent,
                                ),
                            ),
                    )
                }
            }
        }

        if (state.isNewYearThemeActive && !lightMode && !showMediaBeatAura) {
            WinterSnowOverlay(
                animate = state.waveMotion,
                smoothMotion = state.smoothMotion,
                active = waveBackdropActive,
                darkTheme = useDarkSnowBackdrop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun StaticAdaptiveWaveBackdrop(
    palette: VibePalette,
    centerXFraction: Float,
    centerYFraction: Float,
    swipeOffsetXProvider: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val cached = StaticWaveBitmapCache.get(palette)
    var renderedBitmap by remember { mutableStateOf(cached) }
    val activeBitmap = cached ?: renderedBitmap

    LaunchedEffect(palette) {
        val hit = StaticWaveBitmapCache.get(palette)
        if (hit != null) {
            if (renderedBitmap !== hit) renderedBitmap = hit
            return@LaunchedEffect
        }
        val rendered = withContext(Dispatchers.Default) {
            renderStaticWaveBitmap(palette)
        }
        StaticWaveBitmapCache.put(palette, rendered)
        renderedBitmap = rendered
    }

    Canvas(modifier = modifier) {
        val bmp = activeBitmap ?: return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val cx = size.width * centerXFraction + (swipeOffsetXProvider?.invoke() ?: 0f) * 0.22f
        val cy = size.height * centerYFraction
        val side = maxOf(size.width * 0.6f * 2.35f, size.height * 1.45f).roundToInt().coerceAtLeast(1)
        val dstLeft = (cx - side / 2f).roundToInt()
        val dstTop = (cy - side / 2f).roundToInt()
        drawImage(
            image = bmp,
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(side, side),
            filterQuality = FilterQuality.High,
        )
    }
}

/**
 * My Vibe animation powered by the procedural vibe renderer.
 */
internal fun waveFrameIntervalMs(targetFps: Int, isPlayingOrPulse: Boolean): Double {
    val fps = normalizeWaveFps(targetFps)
    if (fps == WAVE_FPS_VSYNC) {
        return if (isPlayingOrPulse) 0.0 else 66.7
    }
    val activeMs = 1000.0 / fps.toDouble()
    return if (isPlayingOrPulse) activeMs else maxOf(activeMs, 66.7)
}

@Composable
internal fun OriginalWaveVibeCanvas(
    accentRgb: ApiRgbColor?,
    isPlaying: Boolean,
    likePulseCount: Int,
    beatSharpnessPercent: Int,
    beatReactive: Boolean,
    centerXFraction: Float,
    centerYFraction: Float,
    active: Boolean = true,
    paletteOverride: VibePalette? = null,
    lightMode: Boolean = LocalLightMode.current,
    targetFps: Int = DEFAULT_WAVE_FPS,
    swipeOffsetXProvider: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = remember(accentRgb, paletteOverride) {
        paletteOverride ?: if (accentRgb != null) VibePalette.fromRgb(accentRgb) else VibePalette.DEFAULT
    }
    if (lightMode) {
        StaticAdaptiveWaveBackdrop(
            palette = palette,
            centerXFraction = centerXFraction,
            centerYFraction = centerYFraction,
            swipeOffsetXProvider = swipeOffsetXProvider,
            modifier = modifier,
        )
        return
    }
    val currentPalette by rememberUpdatedState(palette)
    val currentPlaying by rememberUpdatedState(isPlaying)
    val currentLikePulse by rememberUpdatedState(likePulseCount)
    val currentBeatReactive by rememberUpdatedState(beatReactive)
    val currentTargetFps by rememberUpdatedState(targetFps)

    LaunchedEffect(beatSharpnessPercent) {
        BassMeterBus.setSharpnessPercent(beatSharpnessPercent)
    }

    val gpuShader = remember { createOriginalVibeGpuShader() }
    DisposableEffect(gpuShader) {
        onDispose { gpuShader?.close() }
    }
    val workerState = remember { VibeWorkerState() }
    val beatSmoother = remember { BeatEnvelopeSmoother() }
    val uniforms = remember { VibeUniforms() }
    var gpuFrameTick by remember { mutableIntStateOf(0) }
    var latestBeatLevel by remember { mutableFloatStateOf(0f) }
    var latestPauseOpacity by remember { mutableFloatStateOf(workerState.pauseOpacityFactor) }
    var latestPauseScale by remember { mutableFloatStateOf(workerState.pauseScaleFactor) }
    var frameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    if (gpuShader != null) {
        LaunchedEffect(gpuShader, active) {
            if (!active) return@LaunchedEffect
            var handledLikePulse = currentLikePulse
            var lastNanos = 0L
            while (isActive) {
                val waitMs = withFrameNanos { frameNanos ->
                    val rawDtMs = if (lastNanos == 0L) {
                        16.6667
                    } else {
                        (frameNanos - lastNanos) / 1_000_000.0
                    }
                    val hasLike = currentLikePulse != handledLikePulse
                    val isPlayingOrPulse = currentPlaying || hasLike || workerState.isTransitioning || latestBeatLevel > 0.002f
                    val minFrameMs = waveFrameIntervalMs(currentTargetFps, isPlayingOrPulse)
                    if (minFrameMs > 0.0 && lastNanos != 0L && rawDtMs < minFrameMs) {
                        val remainingMs = minFrameMs - rawDtMs
                        return@withFrameNanos if (remainingMs >= 4.0) remainingMs.toLong() else 0L
                    }
                    val dtMs = rawDtMs.coerceIn(2.0, 100.0)
                    lastNanos = frameNanos
                    val beatNow = if (currentBeatReactive && currentPlaying) {
                        beatSmoother.step(
                            rawTarget = BassMeterBus.currentTargetEnergy(),
                            dtSec = dtMs / 1000.0,
                            sharpness = BassMeterBus.sharpness,
                        )
                    } else {
                        val decayed = (latestBeatLevel * exp(-dtMs / 240.0)).toFloat()
                        if (decayed < 0.002f) {
                            beatSmoother.reset()
                            0f
                        } else {
                            decayed
                        }
                    }
                    latestBeatLevel = beatNow
                    workerState.setPlaying(currentPlaying)
                    workerState.setPalette(currentPalette)
                    if (hasLike) {
                        handledLikePulse = currentLikePulse
                        workerState.triggerLike()
                    }
                    workerState.step(
                        dtMs = dtMs,
                        out = uniforms,
                        beatLevel = beatNow,
                        beatReactive = currentBeatReactive,
                    )
                    latestPauseOpacity = workerState.pauseOpacityFactor
                    latestPauseScale = workerState.pauseScaleFactor
                    gpuFrameTick++
                    0L
                }
                if (waitMs > 0L) {
                    delay(waitMs)
                }
            }
        }

        Canvas(modifier = modifier) {
            // Read frame tick inside draw scope so only the draw phase invalidates each vsync.
            if (gpuFrameTick == 0) return@Canvas
            val cx = size.width * centerXFraction + (swipeOffsetXProvider?.invoke() ?: 0f) * 0.22f
            val cy = size.height * centerYFraction
            val beatScale = if (currentBeatReactive) 1f + easeBeat(latestBeatLevel) * 0.14f else 1f
            val totalScale = beatScale * latestPauseScale
            val side = (maxOf(size.width * 0.6f * 2.35f, size.height * 1.45f) * totalScale).coerceAtLeast(1f)
            gpuShader.draw(
                scope = this,
                uniforms = uniforms,
                centerX = cx,
                centerY = cy,
                side = side,
                opacity = 0.8f * latestPauseOpacity,
            )
        }
    } else {
        LaunchedEffect(active) {
            if (!active) return@LaunchedEffect
            val renderer = OriginalVibeRenderer(res = 224, grid = 2)
            var handledLikePulse = currentLikePulse
            var lastFrameAtNanos = 0L
            while (isActive) {
                val nowNanos = withFrameNanos { it }
                val rawDtMs = if (lastFrameAtNanos == 0L) {
                    33.3333
                } else {
                    (nowNanos - lastFrameAtNanos) / 1_000_000.0
                }
                val playingNow = currentPlaying
                val hasLike = currentLikePulse != handledLikePulse
                val isPlayingOrPulse = playingNow || hasLike || workerState.isTransitioning || latestBeatLevel > 0.002f
                val minFrameIntervalMs = waveFrameIntervalMs(currentTargetFps, isPlayingOrPulse)
                if (minFrameIntervalMs > 0.0 && lastFrameAtNanos != 0L && rawDtMs < minFrameIntervalMs) {
                    continue
                }
                val dtMs = rawDtMs.coerceIn(4.0, 120.0)
                lastFrameAtNanos = nowNanos
                val beatActive = currentBeatReactive
                val beatNow = if (beatActive && playingNow) {
                    beatSmoother.step(
                        rawTarget = BassMeterBus.currentTargetEnergy(),
                        dtSec = dtMs / 1000.0,
                        sharpness = BassMeterBus.sharpness,
                    )
                } else {
                    val decayed = (latestBeatLevel * exp(-dtMs / 240.0)).toFloat()
                    if (decayed < 0.002f) {
                        beatSmoother.reset()
                        0f
                    } else {
                        decayed
                    }
                }
                latestBeatLevel = beatNow
                workerState.setPlaying(playingNow)
                workerState.setPalette(currentPalette)
                if (hasLike) {
                    handledLikePulse = currentLikePulse
                    workerState.triggerLike()
                }
                val (bmp, pauseOpacity, pauseScale) = withContext(Dispatchers.Default) {
                    workerState.step(dtMs, uniforms, beatLevel = beatNow, beatReactive = beatActive)
                    val pOpacity = workerState.pauseOpacityFactor
                    val pScale = workerState.pauseScaleFactor
                    renderer.renderFrame(uniforms, opacity = 0.8f * pOpacity)
                    Triple(
                        createPremulRgbaBitmap(renderer.res, renderer.res, renderer.rgbaBuffer),
                        pOpacity,
                        pScale,
                    )
                }
                latestPauseOpacity = pauseOpacity
                latestPauseScale = pauseScale
                frameBitmap = bmp
            }
        }

        Canvas(modifier = modifier) {
            val bmp = frameBitmap ?: return@Canvas
            val cx = size.width * centerXFraction + (swipeOffsetXProvider?.invoke() ?: 0f) * 0.22f
            val cy = size.height * centerYFraction
            val beatScale = if (currentBeatReactive) 1f + easeBeat(latestBeatLevel) * 0.14f else 1f
            val totalScale = beatScale * latestPauseScale
            val side = (maxOf(size.width * 0.6f * 2.35f, size.height * 1.45f) * totalScale).roundToInt().coerceAtLeast(1)
            val dstLeft = (cx - side / 2f).roundToInt()
            val dstTop = (cy - side / 2f).roundToInt()
            drawImage(
                image = bmp,
                dstOffset = IntOffset(dstLeft, dstTop),
                dstSize = IntSize(side, side),
                filterQuality = FilterQuality.High,
            )
        }
    }
}

internal fun doesWaveCapsuleTitleOverflow(
    title: String,
    availWidthPx: Int,
    style: TextStyle,
    textMeasurer: TextMeasurer,
): Boolean {
    if (title.isEmpty() || availWidthPx <= 0) return false
    val measured = textMeasurer.measure(
        text = title,
        style = style,
        maxLines = 1,
        softWrap = false,
    ).size.width
    return measured > availWidthPx
}

/** Scrubs within the mobile title bubble while leaving taps and vertical scrolling available. */
@Composable
internal fun Modifier.mobileWaveTitleScrub(
    trackId: String,
    enabled: Boolean,
    onPreview: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    rowWidthPxProvider: (() -> Int)? = null,
    offsetInRowPxProvider: (() -> Float)? = null,
): Modifier {
    val currentOnPreview by rememberUpdatedState(onPreview)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentRowWidthProvider by rememberUpdatedState(rowWidthPxProvider)
    val currentOffsetInRowProvider by rememberUpdatedState(offsetInRowPxProvider)
    return pointerInput(trackId, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var scrubbing = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val rowWidth = currentRowWidthProvider?.invoke() ?: 0
                    val progress = if (rowWidth > 0) {
                        val offsetX = currentOffsetInRowProvider?.invoke() ?: 0f
                        ((offsetX + change.position.x) / rowWidth.toFloat()).coerceIn(0f, 1f)
                    } else {
                        (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    }
                    if (!change.pressed) {
                        if (scrubbing) {
                            change.consume()
                            currentOnSeek(progress)
                        }
                        break
                    }
                    if (!scrubbing) {
                        val delta = change.position - down.position
                        if (abs(delta.x) <= viewConfiguration.touchSlop &&
                            abs(delta.y) <= viewConfiguration.touchSlop
                        ) continue
                        if (abs(delta.x) <= abs(delta.y) * 1.25f) break
                        scrubbing = true
                    }
                    change.consume()
                    currentOnPreview(progress)
                }
            } finally {
                if (scrubbing) currentOnPreview(null)
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun WaveTrackTitlePill(
    trackId: String,
    title: String,
    progress: Float,
    durationSec: Float,
    stageTight: Boolean,
    stageUltraTight: Boolean,
    onSeek: (Float) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artists: String = "",
    isPlaying: Boolean = true,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
    transitionStartFraction: Float? = null,
    positionSec: Float = progress * durationSec,
    positionSecFlow: StateFlow<Float>? = null,
) {
    val typo = YaWaveTheme.typography
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val hoverInteraction = remember { MutableInteractionSource() }
    val hovered by hoverInteraction.collectIsHoveredAsState()
    var pillWidthPx by remember { mutableFloatStateOf(1f) }
    var seekActive by remember(trackId) { mutableStateOf(false) }
    var dragProgress by remember(trackId) { mutableStateOf<Float?>(null) }
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnClick by rememberUpdatedState(onClick)
    val pillHeight = if (stageUltraTight) 54.dp else 64.dp
    val pillRadius = pillHeight / 2
    val positionSecProvider = rememberPlaybackPositionProvider(
        fallbackPositionSec = positionSec,
        positionSecFlow = positionSecFlow,
    )
    val smoothProgressState = rememberSmoothPlaybackProgressState(
        trackId = trackId,
        positionSecProvider = positionSecProvider,
        durationSec = durationSec,
        isPlaying = isPlaying,
        isDragging = seekActive && dragProgress != null,
    )
    val displayTitle = if (!isPlaying && artists.isNotBlank()) {
        "$artists - $title"
    } else {
        title
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(pillHeight)
                .clip(RoundedCornerShape(pillRadius))
                .background(palette.pillBg)
                .hoverable(hoverInteraction)
                .onSizeChanged { pillWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(trackId) {
                    var isPressed = false
                    var pressedX = 0f
                    var latestX = 0f
                    var holdJob: Job? = null
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            when (event.type) {
                                PointerEventType.Press -> {
                                    if (event.isPrimaryPointerPress()) {
                                        isPressed = true
                                        pressedX = change.position.x
                                        latestX = change.position.x
                                        holdJob?.cancel()
                                        holdJob = coroutineScope.launch {
                                            delay(200L)
                                            if (isPressed) {
                                                seekActive = true
                                                dragProgress = (latestX / pillWidthPx).coerceIn(0f, 1f)
                                            }
                                        }
                                    }
                                }
                                PointerEventType.Move, PointerEventType.Enter -> {
                                    if (isPressed) {
                                        latestX = change.position.x
                                        if (!seekActive && abs(latestX - pressedX) > 8f) {
                                            holdJob?.cancel()
                                            seekActive = true
                                        }
                                        if (seekActive) {
                                            dragProgress = (latestX / pillWidthPx).coerceIn(0f, 1f)
                                            change.consume()
                                        }
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (isPressed) {
                                        isPressed = false
                                        holdJob?.cancel()
                                        holdJob = null
                                        if (seekActive) {
                                            val target = (dragProgress ?: (change.position.x / pillWidthPx)).coerceIn(0f, 1f)
                                            seekActive = false
                                            dragProgress = null
                                            currentOnSeek(target)
                                            change.consume()
                                        } else if (
                                            change.position.x in 0f..size.width.toFloat() &&
                                            change.position.y in 0f..size.height.toFloat()
                                        ) {
                                            currentOnClick()
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val fillColor = if (seekActive) palette.pillSeekFill else palette.pillFill
            Canvas(modifier = Modifier.fillMaxSize()) {
                val shownProgress = if (seekActive && dragProgress != null) {
                    dragProgress!!.coerceIn(0f, 1f)
                } else {
                    smoothProgressState.value.coerceIn(0f, 1f)
                }
                val fillW = (size.width * shownProgress).coerceIn(0f, size.width)
                if (fillW > 0f) {
                    drawRect(
                        color = fillColor,
                        size = Size(fillW, size.height),
                    )
                }
                if (transitionStartFraction != null) {
                    val clampedMarker = transitionStartFraction.coerceIn(0.01f, 0.99f)
                    val markerX = (size.width * clampedMarker)
                        .coerceIn(2.dp.toPx(), (size.width - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                    drawRect(
                        color = palette.pillText.copy(alpha = 0.08f),
                        topLeft = Offset(markerX, 0f),
                        size = Size((size.width - markerX).coerceAtLeast(0f), size.height),
                    )
                    drawLine(
                        color = palette.pillText.copy(alpha = 0.55f),
                        start = Offset(markerX, 6.dp.toPx()),
                        end = Offset(markerX, size.height - 6.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            val textMeasurer = rememberTextMeasurer()
            val titleStyle = remember(typo) {
                TextStyle(
                    fontFamily = typo.headlineFontFamily,
                    fontSize = typo.fontSizeHeadlineXs,
                    fontWeight = FontWeight.Bold,
                )
            }

            val showTimeInPill = durationSec > 0f && (hovered || (seekActive && dragProgress != null))
            val pillContentTarget: String? = if (showTimeInPill) null else displayTitle

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (stageTight) 12.dp else 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                val availPx = constraints.maxWidth

                AnimatedContent(
                    targetState = pillContentTarget,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 4 })
                            .togetherWith(
                                fadeOut(tween(130, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(130, easing = FastOutSlowInEasing)) { -it / 4 },
                            )
                            .using(null)
                    },
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth(),
                    label = "wavePillTitleOrTime",
                ) { targetTitle ->
                    if (targetTitle == null) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val shownProgress = if (seekActive && dragProgress != null) {
                                dragProgress!!.coerceIn(0f, 1f)
                            } else {
                                smoothProgressState.value.coerceIn(0f, 1f)
                            }
                            Text(
                                text = "${Fmt.mmss(shownProgress * durationSec)} / ${Fmt.mmss(durationSec)}",
                                fontFamily = typo.headlineFontFamily,
                                color = palette.pillText,
                                fontSize = typo.fontSizeHeadlineXs,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    } else {
                        val overflows = remember(targetTitle, availPx, titleStyle) {
                            doesWaveCapsuleTitleOverflow(targetTitle, availPx, titleStyle, textMeasurer)
                        }
                        val edgeFadeMod = if (overflows) {
                            Modifier
                                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                .drawWithContent {
                                    drawContent()
                                    val fadeFraction = (16.dp.toPx() / size.width.coerceAtLeast(1f)).coerceIn(0.02f, 0.18f)

                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            0f to Color.Transparent,
                                            fadeFraction to Color.Black,
                                            1f - fadeFraction to Color.Black,
                                            1f to Color.Transparent,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                        } else {
                            Modifier
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(edgeFadeMod),
                            contentAlignment = Alignment.Center,
                        ) {
                            key(trackId, targetTitle) {
                                val lightMode = LocalLightMode.current
                                Text(
                                    text = targetTitle,
                                    fontFamily = typo.headlineFontFamily,
                                    color = palette.pillText,
                                    fontSize = typo.fontSizeHeadlineXs,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = if (lightMode) TextOverflow.Ellipsis else TextOverflow.Clip,
                                    modifier = if (overflows && !lightMode) {
                                        Modifier.basicMarquee(
                                            iterations = Int.MAX_VALUE,
                                            animationMode = MarqueeAnimationMode.Immediately,
                                            repeatDelayMillis = 1200,
                                            initialDelayMillis = 1200,
                                            spacing = MarqueeSpacing(40.dp),
                                            velocity = 36.dp,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WaveControlCircle(
    icon: YaIconId,
    onClick: () -> Unit,
    size: Dp = 48.dp,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
    tint: Color = palette.controlTint,
    contentDescription: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val bg by animateColorAsState(
        targetValue = when {
            pressed -> palette.controlPressedBg
            hovered -> palette.controlHoverBg
            else -> palette.controlBg
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "waveControlBg",
    )

    val btnScale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.93f
            hovered -> 1.04f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "waveControlScale",
    )
    Box(
        modifier = Modifier
            .size(size)
            .scale(btnScale)
            .clip(CircleShape)
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(icon = icon, size = if (size < 40.dp) 18.dp else 24.dp, tint = tint, contentDescription = contentDescription)
    }
}

@Composable
private fun WavePlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val targetBg = if (isPlaying) {
        if (hovered) palette.playPauseHoverBg else palette.playPauseBg
    } else {
        if (hovered) colors.controlsColorPrimaryDefaultHovered else colors.controlsColorPrimaryDefaultEnabled
    }
    val targetFg = if (isPlaying) palette.playPauseFg else colors.controlsColorPrimaryOnDefaultEnabled

    val bg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        label = "wavePlayBg",
    )

    val fg by animateColorAsState(
        targetValue = targetFg,
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        label = "wavePlayFg",
    )

    val btnScale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.92f
            hovered -> 1.05f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "wavePlayScale",
    )
    Box(
        modifier = Modifier
            .size(64.dp)
            .scale(btnScale)
            .clip(CircleShape)
            .background(bg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = {
                (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                    .togetherWith(
                        fadeOut(tween(140, easing = FastOutSlowInEasing)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                    )
            },
            label = "wavePlayPauseIcon",
        ) { playing ->
            YaIcon(
                icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                size = 30.dp,
                tint = fg,
                contentDescription = if (playing) strings.pause else strings.play,
            )
        }
    }
}

@Composable
private fun WaveTunePill(
    badgeCount: Int,
    onClick: () -> Unit,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
    enabled: Boolean = true,
    disabledDescription: String? = null,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = if (enabled && hovered) palette.controlHoverBg else palette.controlBg,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "waveTuneBg",
    )
    Row(
        modifier = Modifier
            .height(38.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(19.dp))
            .background(bg)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .semantics {
                if (!enabled && !disabledDescription.isNullOrBlank()) {
                    stateDescription = disabledDescription
                }
            }
            .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        YaIcon(icon = YaIconId.Settings, size = 16.dp, tint = palette.tuneIconTint)
        Text(
            text = strings.tuneWaveShort,
            color = palette.tuneTextTint,
            fontSize = typo.fontSizeLabelM,
            fontWeight = FontWeight.Medium,
        )
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.tuneTextTint.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badgeCount.toString(),
                    color = palette.tuneTextTint,
                    fontSize = typo.fontSizeLabelXs,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

internal fun mobileWaveCyclicIndex(ordinal: Int, count: Int): Int {
    if (count <= 0) return 0
    return ((ordinal % count) + count) % count
}

internal fun mobileWaveArcYDp(p: Float): Float {
    val t = (abs(p) / 2.2f).coerceAtMost(2f)
    val f = if (t <= 1f) PI - t * (PI / 2.0) else (PI / 2.0) - (t - 1f) * (PI / 2.0)
    return 8f + 54f * (1f + cos(f).toFloat())
}

internal fun mobileWaveSlotAlpha(xcPx: Float, areaWPx: Float, p: Float): Float {
    if (areaWPx <= 0f) return 0f
    val edgeBand = areaWPx * 0.12f
    val edge = when {
        xcPx < edgeBand -> xcPx / edgeBand
        xcPx > areaWPx - edgeBand -> (areaWPx - xcPx) / edgeBand
        else -> 1f
    }
    val t = (abs(p) / 2.2f).coerceAtMost(2f)
    val a = minOf(t / 2f, 1f)
    val s = ((a - 0.42f) / 0.58f).coerceIn(0f, 1f)
    return (edge.coerceAtLeast(0f) * (1f - 0.86f * s * s * (3f - 2f * s))).coerceIn(0f, 1f)
}

internal fun mobileWaveSnapTarget(
    currentOffset: Float,
    velocityXPxPerSec: Float,
    slideWPx: Float,
): Float {
    val safeSlide = slideWPx.coerceAtLeast(48f)
    return round(currentOffset - (velocityXPxPerSec / safeSlide) * 0.12f)
}

internal data class WaveApplyBurstMetrics(
    val radiusPx: Float,
    val fillAlpha: Float,
    val ringAlpha: Float,
    val orbScale: Float,
)

internal fun computeWaveApplyBurstMetrics(
    progress: Float,
    startRadiusPx: Float,
    maxRadiusPx: Float,
): WaveApplyBurstMetrics {
    val p = progress.coerceIn(0f, 1f)
    val safeStart = startRadiusPx.coerceAtLeast(0f)
    val safeMax = maxRadiusPx.coerceAtLeast(safeStart)
    val inv = 1f - p
    val expandT = 1f - inv * inv * inv
    val radiusPx = safeStart + (safeMax - safeStart) * expandT

    val fillAlpha = when {
        p < 0.28f -> (p / 0.28f) * 0.52f
        else -> ((1f - p) / 0.72f) * 0.52f
    }.coerceIn(0f, 1f)

    val ringAlpha = when {
        p < 0.16f -> (p / 0.16f) * 0.85f
        p < 0.85f -> ((0.85f - p) / 0.69f) * 0.85f
        else -> 0f
    }.coerceIn(0f, 1f)

    val orbScale = when {
        p < 0.30f -> 1f + (p / 0.30f) * 0.30f
        p < 0.85f -> 1.30f - ((p - 0.30f) / 0.55f) * 0.30f
        else -> 1f
    }

    return WaveApplyBurstMetrics(
        radiusPx = radiusPx,
        fillAlpha = fillAlpha,
        ringAlpha = ringAlpha,
        orbScale = orbScale,
    )
}

private data class MobileWaveApplyBurst(
    val id: Int,
    val itemIndex: Int,
    val color: Color,
    val originXFraction: Float,
    val originYInWheelPx: Float,
)

internal fun shouldShowMobileWaveBlob(item: WheelItem): Boolean =
    !item.isPresetIcon() && !item.controlAccent

@Composable
private fun MobileHorizontalWaveArcWheel(
    items: List<WheelItem>,
    selectedIndex: Int,
    activeBurstIndex: Int? = null,
    burstProgress: Float = 0f,
    onSelect: (Int, WheelItem, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    palette: WaveSurfacePalette = resolveWaveSurfacePalette(isDark = true, hasMediaBackdrop = false),
) {
    val colors = YaWaveTheme.colors
    val presetIconTint = remember(colors.controlsColorPrimaryDefaultEnabled) {
        ColorFilter.tint(colors.controlsColorPrimaryDefaultEnabled)
    }
    val strings = LocalStrings.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val scrollAnim = remember { Animatable(selectedIndex.toFloat()) }
    var targetOffset by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var scrollAnimJob by remember { mutableStateOf<Job?>(null) }
    var lastSlideWPx by remember { mutableFloatStateOf(118f) }
    val currentSlideWPx by rememberUpdatedState(lastSlideWPx)
    val scrollOffset = scrollAnim.value

    LaunchedEffect(selectedIndex, items.size) {
        val n = items.size
        if (n > 0) {
            val currentIdx = mobileWaveCyclicIndex(targetOffset.roundToInt(), n)
            if (currentIdx != selectedIndex) {
                val dest = shortestWheelTarget(scrollAnim.value, selectedIndex, n)
                targetOffset = dest
                scrollAnimJob?.cancel()
                scrollAnimJob = launch {
                    scrollAnim.animateTo(
                        targetValue = dest,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .then(
                if (enabled) {
                    Modifier.pointerInput(items.size) {
                        val velocityTracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = {
                                velocityTracker.resetTracking()
                                scrollAnimJob?.cancel()
                                targetOffset = scrollAnim.value
                            },
                            onDragEnd = {
                                val velocityX = velocityTracker.calculateVelocity().x
                                val snapped = mobileWaveSnapTarget(
                                    currentOffset = targetOffset,
                                    velocityXPxPerSec = velocityX,
                                    slideWPx = currentSlideWPx,
                                )
                                targetOffset = snapped
                                scrollAnimJob?.cancel()
                                scrollAnimJob = coroutineScope.launch {
                                    scrollAnim.animateTo(
                                        targetValue = snapped,
                                        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                    )
                                }
                            },
                            onDragCancel = {
                                val snapped = round(targetOffset)
                                targetOffset = snapped
                                scrollAnimJob?.cancel()
                                scrollAnimJob = coroutineScope.launch {
                                    scrollAnim.animateTo(
                                        targetValue = snapped,
                                        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                    )
                                }
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            scrollAnimJob?.cancel()
                            val next = targetOffset - dragAmount / currentSlideWPx.coerceAtLeast(48f)
                            targetOffset = next
                            coroutineScope.launch {
                                scrollAnim.snapTo(next)
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        val n = items.size
        if (n == 0) return@BoxWithConstraints
        val areaW = maxWidth
        val areaWPx = with(density) { areaW.toPx() }
        val perView = (areaW.value / 118f).toInt().coerceIn(3, 5)
        val slideWPx = areaWPx / perView
        lastSlideWPx = slideWPx

        val slotWidth = 130.dp
        val slotWidthPx = with(density) { slotWidth.toPx() }
        val firstOrdinal = floor(scrollOffset).toInt() - (perView / 2) - 2
        val slotCount = perView + 5

        for (k in 0 until slotCount) {
            val ordinal = firstOrdinal + k
            val idx = mobileWaveCyclicIndex(ordinal, n)
            val item = items[idx]
            val p = ordinal - scrollOffset
            val xcPx = areaWPx / 2f + p * slideWPx
            val itemAlpha = mobileWaveSlotAlpha(xcPx = xcPx, areaWPx = areaWPx, p = p)
            if (itemAlpha <= 0.02f) continue

            val arcY = mobileWaveArcYDp(p).dp
            val slotX = (xcPx - slotWidthPx / 2f).roundToInt()
            val slotY = with(density) { arcY.toPx().roundToInt() }
            val orbCenterYInWheelPx = slotY + with(density) { 40.dp.toPx() }
            val isSelected = idx == selectedIndex
            val isBursting = activeBurstIndex == idx && burstProgress > 0f && burstProgress < 1f
            val burstMetrics = if (isBursting) {
                computeWaveApplyBurstMetrics(
                    progress = burstProgress,
                    startRadiusPx = 0f,
                    maxRadiusPx = 1f,
                )
            } else {
                null
            }
            val orbScale = burstMetrics?.orbScale ?: 1f
            val itemScale = orbScale * (if (isSelected) 1.04f else 0.94f)
            val blobAlpha = when {
                isBursting -> 1f
                isSelected -> 1f
                else -> 0.94f
            }
            val showBlob = shouldShowMobileWaveBlob(item)

            key(ordinal) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(slotX, slotY) }
                        .width(slotWidth)
                        .scale(itemScale)
                        .alpha(itemAlpha)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (enabled) {
                                val dest = ordinal.toFloat()
                                targetOffset = dest
                                scrollAnimJob?.cancel()
                                scrollAnimJob = coroutineScope.launch {
                                    scrollAnim.animateTo(
                                        targetValue = dest,
                                        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                    )
                                }
                            }
                            val originXFraction = (xcPx / areaWPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onSelect(idx, item, originXFraction, orbCenterYInWheelPx)
                        },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (showBlob) {
                        MobileWaveBlobImage(
                            coverColor = item.color,
                            modifier = Modifier
                                .padding(top = 24.dp)
                                .requiredWidth(216.dp)
                                .height(204.dp)
                                .alpha(blobAlpha),
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier.size(64.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val resolvedCover = resolveCoverUrl(item.cover, requestPx = 200)
                            if (resolvedCover != null) {
                                val isPreset = item.isPresetIcon()
                                val iconSize = if (isPreset) 54.dp else 64.dp
                                val platformContext = LocalPlatformContext.current
                                val decodePx = with(density) { iconSize.roundToPx() }.coerceIn(48, 800)
                                val iconRequest = remember(platformContext, resolvedCover, decodePx) {
                                    ImageRequest.Builder(platformContext)
                                        .data(resolvedCover)
                                        .size(decodePx, decodePx)
                                        .precision(Precision.INEXACT)
                                        .build()
                                }
                                AsyncImage(
                                    model = iconRequest,
                                    contentDescription = item.name,
                                    contentScale = if (!isPreset && item.round) ContentScale.Crop else ContentScale.Fit,
                                    filterQuality = FilterQuality.Medium,
                                    colorFilter = if (isPreset) presetIconTint else null,
                                    modifier = Modifier
                                        .size(iconSize)
                                        .then(
                                            if (!isPreset && item.round) {
                                                Modifier
                                                    .clip(CircleShape)
                                                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                            } else {
                                                Modifier
                                            },
                                        ),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(palette.wheelFallbackBg)
                                        .then(
                                            if (showBlob) {
                                                Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                            } else {
                                                Modifier
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    YaIcon(icon = YaIconId.NavWave, size = 26.dp, tint = palette.wheelFallbackIconTint)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val labelShadow = if (showBlob || !palette.useDarkContent) {
                            Shadow(
                                color = Color.Black.copy(alpha = 0.45f),
                                offset = Offset(0f, 1.5f),
                                blurRadius = 10f,
                            )
                        } else {
                            null
                        }
                        val subtitle = item.description.trim()
                        if (subtitle.isNotEmpty()) {
                            Text(
                                text = localizeWaveText(subtitle, strings.langCode),
                                color = if (showBlob) Color.White.copy(alpha = 0.78f) else palette.mobileWheelSubtitle,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = TextStyle(shadow = labelShadow),
                            )
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = localizeWaveText(item.name, strings.langCode),
                            color = if (showBlob) {
                                Color.White
                            } else if (isSelected) {
                                palette.mobileWheelLabelSelected
                            } else {
                                palette.mobileWheelLabelNormal
                            },
                            fontSize = 15.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            style = TextStyle(shadow = labelShadow),
                        )
                    }
                }
            }
        }
    }
}

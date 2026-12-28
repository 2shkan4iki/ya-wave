package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.ClipsApi
import com.yawave.app.network.Fmt
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.hasMeaningfulContent
import com.yawave.app.network.model.hasMeaningfulSyncedLyrics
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
import com.yawave.app.ui.components.TrackTitleVersionRow
import com.yawave.app.ui.components.YaAnchoredPopup
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaVerticalVolumeSlider
import com.yawave.app.ui.components.YnisonIcons
import com.yawave.app.ui.components.computeBeatCoverScale
import com.yawave.app.ui.components.nextHoverState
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
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.player.toReadableImageBitmap
import com.yawave.app.ui.state.ActiveMixVisual
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncUiState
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
import com.yawave.app.ui.wave.WaveClipVideoSurface
import com.yawave.app.ui.wave.rememberWaveClipFrame
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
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
internal val MOBILE_PLAYER_TOP_BAR_HEIGHT = 58.dp
internal const val MOBILE_HERO_ASPECT_RATIO = 0.90f
internal const val MOBILE_LYRICS_COVER_BLUR_DP = 28f
internal const val MOBILE_FIXED_BELOW_HERO_DP = 386f
internal const val MOBILE_HERO_MIN_SPACER_DP = 136f
internal const val MOBILE_HERO_MAX_WIDTH_RATIO = 1.15f
internal const val MOBILE_HERO_BACKDROP_OVERHANG_DP = 74f
internal const val MOBILE_HERO_BACKDROP_MIN_HEIGHT_DP = 240f

internal data class MobileFullscreenHeroMetrics(
    val heroSpacerDp: Float,
    val heroBackdropHeightDp: Float,
    val inlineLyricsHeightDp: Float,
)

internal fun computeMobileFullscreenHeroMetrics(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    headerReservedDp: Float,
    bottomInsetDp: Float,
    heroTopOffsetDp: Float,
): MobileFullscreenHeroMetrics {
    val maxHeroSpacerDp = (viewportWidthDp * MOBILE_HERO_MAX_WIDTH_RATIO)
        .coerceAtLeast(MOBILE_HERO_MIN_SPACER_DP)
    val availableHeroSpacerDp =
        viewportHeightDp - headerReservedDp - bottomInsetDp - MOBILE_FIXED_BELOW_HERO_DP
    val heroSpacerDp = availableHeroSpacerDp.coerceIn(MOBILE_HERO_MIN_SPACER_DP, maxHeroSpacerDp)
    val heroBackdropHeightDp =
        (heroSpacerDp + (headerReservedDp + 6f - heroTopOffsetDp) + MOBILE_HERO_BACKDROP_OVERHANG_DP)
            .coerceAtLeast(MOBILE_HERO_BACKDROP_MIN_HEIGHT_DP)
    val inlineLyricsHeightDp = heroSpacerDp.coerceAtLeast(220f)
    return MobileFullscreenHeroMetrics(
        heroSpacerDp = heroSpacerDp,
        heroBackdropHeightDp = heroBackdropHeightDp,
        inlineLyricsHeightDp = inlineLyricsHeightDp,
    )
}

internal fun shouldShowDesktopFullscreenSyncButton(
    cloudSync: CloudSyncUiState,
    showDevicesPopup: Boolean,
): Boolean =
    cloudSync.isRemoteControlling ||
        cloudSync.v1IncompatibleActiveDevice ||
        showDevicesPopup

internal fun resolveMobileLyricsCoverBlurDp(lyricsOpen: Boolean): Float =
    if (lyricsOpen) MOBILE_LYRICS_COVER_BLUR_DP else 0f

internal fun shouldKeepMobileHeroBackdrop(
    narrow: Boolean,
    hasHeroCover: Boolean,
    sidePanel: PlayerSidePanel,
): Boolean = narrow && hasHeroCover && sidePanel != PlayerSidePanel.Queue

internal fun computeFullscreenSpinButtonLift(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return kotlin.math.sin(p * kotlin.math.PI).toFloat().coerceIn(0f, 1f)
}

internal data class FullscreenSpinControlsTransform(
    val rotationYDeg: Float,
    val scaleX: Float,
    val scaleY: Float,
    val translationYDp: Float,
)

internal fun computeFullscreenSpinControlsTransform(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
    attachedControls: Boolean,
    coverScale: Float = 1f,
): FullscreenSpinControlsTransform {
    return if (attachedControls) {
        val spinFrame = evaluateMiniPlayerCoverSpin(progress, direction)
        FullscreenSpinControlsTransform(
            rotationYDeg = spinFrame.rotationYDeg,
            scaleX = coverScale * spinFrame.scale,
            scaleY = coverScale * spinFrame.scale,
            translationYDp = 0f,
        )
    } else {
        val lift = computeFullscreenSpinButtonLift(progress)
        val sc = 1f + 0.07f * lift
        FullscreenSpinControlsTransform(
            rotationYDeg = 0f,
            scaleX = sc,
            scaleY = sc,
            translationYDp = -12f * lift,
        )
    }
}

internal data class MobileCoverCarouselSlotTransform(
    val translationXPx: Float,
    val scale: Float,
    val rotationYDeg: Float,
    val alpha: Float,
    val visible: Boolean,
)

internal fun evaluateMobileCoverCarouselSlot(
    slotDelta: Int, // -1 = prev, 0 = current, +1 = next
    swipeOffsetPx: Float,
    pageWidthPx: Float,
): MobileCoverCarouselSlotTransform {
    val w = pageWidthPx.coerceAtLeast(1f)
    val norm = (swipeOffsetPx / w).coerceIn(-1f, 1f)
    val p = abs(norm)
    return when {
        slotDelta == 0 -> MobileCoverCarouselSlotTransform(
            translationXPx = swipeOffsetPx,
            scale = 1f - 0.10f * p,
            rotationYDeg = norm * 14f,
            alpha = (1f - 0.35f * p).coerceIn(0f, 1f),
            visible = true,
        )
        slotDelta > 0 -> MobileCoverCarouselSlotTransform(
            translationXPx = w + swipeOffsetPx,
            scale = 0.90f + 0.10f * p,
            rotationYDeg = -14f * (1f - p),
            alpha = (0.45f + 0.55f * p).coerceIn(0f, 1f),
            visible = swipeOffsetPx < -0.5f,
        )
        else -> MobileCoverCarouselSlotTransform(
            translationXPx = -w + swipeOffsetPx,
            scale = 0.90f + 0.10f * p,
            rotationYDeg = 14f * (1f - p),
            alpha = (0.45f + 0.55f * p).coerceIn(0f, 1f),
            visible = swipeOffsetPx > 0.5f,
        )
    }
}

internal fun computeMobileHeroSwipeCornerRadiusDp(
    swipeOffsetPx: Float,
    pageWidthPx: Float,
    maxCornerRadiusDp: Float = 24f,
): Float {
    val absOffset = abs(swipeOffsetPx)
    if (absOffset <= 0.5f) return 0f
    val w = pageWidthPx.coerceAtLeast(1f)
    val p = (absOffset / (w * 0.25f)).coerceIn(0f, 1f)
    return maxCornerRadiusDp * p
}

internal fun computeQueueEdgeBlurFactors(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    canScrollForward: Boolean,
    lastVisibleItemIndex: Int?,
    lastVisibleItemBottomOverflowPx: Int,
    totalItemsCount: Int,
    topFadePx: Float,
    bottomFadePx: Float,
): Pair<Float, Float> {
    val top = if (firstVisibleItemIndex > 0) {
        1f
    } else {
        (firstVisibleItemScrollOffset / topFadePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
    }
    val bottom = when {
        !canScrollForward || totalItemsCount <= 0 || lastVisibleItemIndex == null -> 0f
        lastVisibleItemIndex < totalItemsCount - 1 -> 1f
        else -> (lastVisibleItemBottomOverflowPx / bottomFadePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
    }
    return top to bottom
}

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
    heroTopOffsetPx: Float = 0f,
): Pair<Float, Float> {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f) {
        return 0f to 0f
    }
    val totalHeroSpan = (heroTopOffsetPx + heroHeightPx).coerceAtLeast(1f)
    val visibleHeroRatio = ((totalHeroSpan - scrollY) / totalHeroSpan).coerceIn(0f, 1f)
    val heroPresence = mobileHeroAlpha * visibleHeroRatio
    if (heroPresence <= 0.005f) {
        return 0f to 0f
    }
    val rawStartY = (heroTopOffsetPx + heroHeightPx * 0.46f - scrollY).coerceAtLeast(0f)
    val rawEndY = (heroTopOffsetPx + heroHeightPx * 0.96f - scrollY).coerceAtLeast(rawStartY + 1f)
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
    heroTopOffsetPx: Float = 0f,
): Float {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f || containerHeightPx <= 0f) {
        return 0.50f
    }
    val totalHeroSpan = heroTopOffsetPx + heroHeightPx
    val heroBottomFrac = ((totalHeroSpan - scrollY).coerceIn(0f, totalHeroSpan) / containerHeightPx)
        .coerceIn(0f, 0.72f) * mobileHeroAlpha
    return 0.50f + heroBottomFrac * 0.42f
}

internal fun computeMobileAuraIntensity(
    hasHeroCover: Boolean,
    mobileHeroAlpha: Float,
    scrollY: Float = 0f,
    heroHeightPx: Float = 1f,
    heroTopOffsetPx: Float = 0f,
): Float {
    if (!hasHeroCover || mobileHeroAlpha <= 0.005f || heroHeightPx <= 0f) return 0.86f
    val totalHeroSpan = (heroTopOffsetPx + heroHeightPx).coerceAtLeast(1f)
    val visibleHeroRatio = ((totalHeroSpan - scrollY) / totalHeroSpan).coerceIn(0f, 1f)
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
    lyrics.hasMeaningfulSyncedLyrics()

internal fun hasAvailableLyricsContent(lyrics: Lyrics?): Boolean =
    lyrics.hasMeaningfulContent()

internal fun isLyricsViewEffectivelyVisible(
    sidePanel: PlayerSidePanel,
    lyrics: Lyrics?,
): Boolean = sidePanel == PlayerSidePanel.Lyrics && hasAvailableLyricsContent(lyrics)

private val LYRIC_WHITESPACE_REGEX = Regex("\\s+")

internal fun computeWordSafeLyricFontSizeSp(
    line: String,
    baseFontSizeSp: Float,
    availWidthPx: Float,
    fontFamily: FontFamily?,
    textMeasurer: TextMeasurer,
    minFontSizeSp: Float = 14f,
    activeScale: Float = 1.06f,
): Float {
    if (availWidthPx <= 0f || baseFontSizeSp <= minFontSizeSp) return baseFontSizeSp
    val words = line.trim().split(LYRIC_WHITESPACE_REGEX).filter { it.isNotEmpty() }
    if (words.isEmpty()) return baseFontSizeSp

    val safeScale = activeScale.coerceAtLeast(1f)
    val maxAllowedPx = availWidthPx / safeScale

    fun measureWordWidthPx(word: String, sizeSp: Float): Float =
        textMeasurer.measure(
            text = word,
            style = TextStyle(
                fontFamily = fontFamily,
                fontSize = sizeSp.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
            softWrap = false,
        ).size.width.toFloat()

    var widestWord = words.first()
    var maxWordWidthPx = 0f
    for (word in words) {
        val w = measureWordWidthPx(word, baseFontSizeSp)
        if (w > maxWordWidthPx) {
            maxWordWidthPx = w
            widestWord = word
        }
    }

    val effectiveMaxWidthPx = maxWordWidthPx * safeScale
    if (effectiveMaxWidthPx <= availWidthPx) return baseFontSizeSp

    var fitted = (baseFontSizeSp * (availWidthPx / effectiveMaxWidthPx) * 0.96f)
        .coerceIn(minFontSizeSp, baseFontSizeSp)
    while (fitted > minFontSizeSp && measureWordWidthPx(widestWord, fitted) > maxAllowedPx) {
        fitted = (fitted - 1f).coerceAtLeast(minFontSizeSp)
    }
    return fitted
}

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
    controlsBelowCover: Boolean = false,
    pulseSharpness: Int = 25,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onPrevForce: () -> Unit = onPrev,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekBy: (Float) -> Unit = {},
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit = {},
    onToggleLikeArtist: (String, String) -> Unit = { _, _ -> },
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit = {},
    onToggleMute: () -> Unit = {},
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
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    playerVideoClips: Boolean = false,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    fullscreenCoverSpinEnabled: Boolean = false,
    fullscreenCoverSpinAttachedControls: Boolean = false,
    api: YaMusicApi? = null,
    offlineMode: Boolean = false,
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    showNewPlayerPromo: Boolean = false,
    onTryNewPlayer: (() -> Unit)? = null,
    onDismissNewPlayerPromo: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val track = player.currentTrack
    val prevTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentTrack(player, -1)
    }
    val nextTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentTrack(player, +1)
    }
    val heroCoverUrl = resolveCoverUrl(track?.cover, 1000)
    val prevCoverUrl = resolveCoverUrl(prevTrack?.cover, 1000)
    val nextCoverUrl = resolveCoverUrl(nextTrack?.cover, 1000)
    val mobileCoverSwipeController = rememberInteractiveTrackSwipeController(track?.id)
    val platformContext = LocalPlatformContext.current
    val heroRequest = remember(platformContext, heroCoverUrl) {
        ImageRequest.Builder(platformContext)
            .data(heroCoverUrl)
            .size(1000, 1000)
            .disableHardwareBitmaps()
            .precision(Precision.INEXACT)
            .build()
    }
    val heroPainter = rememberAsyncImagePainter(model = heroRequest)
    val painterState by heroPainter.state.collectAsState()
    val prevHeroRequest = remember(platformContext, prevCoverUrl, narrow, player.fullscreenOpen) {
        if (narrow && player.fullscreenOpen && prevCoverUrl != null) {
            ImageRequest.Builder(platformContext)
                .data(prevCoverUrl)
                .size(1000, 1000)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        } else {
            null
        }
    }
    val nextHeroRequest = remember(platformContext, nextCoverUrl, narrow, player.fullscreenOpen) {
        if (narrow && player.fullscreenOpen && nextCoverUrl != null) {
            ImageRequest.Builder(platformContext)
                .data(nextCoverUrl)
                .size(1000, 1000)
                .disableHardwareBitmaps()
                .precision(Precision.INEXACT)
                .build()
        } else {
            null
        }
    }
    LaunchedEffect(narrow, player.fullscreenOpen, prevHeroRequest, nextHeroRequest, platformContext) {
        if (narrow && player.fullscreenOpen) {
            val imageLoader = SingletonImageLoader.get(platformContext)
            prevHeroRequest?.let { imageLoader.enqueue(it) }
            nextHeroRequest?.let { imageLoader.enqueue(it) }
        }
    }
    val prevHeroPainter = rememberAsyncImagePainter(model = prevHeroRequest)
    val nextHeroPainter = rememberAsyncImagePainter(model = nextHeroRequest)
    val prevHeroState by prevHeroPainter.state.collectAsState()
    val nextHeroState by nextHeroPainter.state.collectAsState()

    val coverBitmapCache = remember { androidx.compose.runtime.mutableStateMapOf<String, ImageBitmap>() }
    val coverBitmapCacheOrder = remember { ArrayDeque<String>() }
    fun cacheCoverBitmap(url: String, bitmap: ImageBitmap) {
        if (url !in coverBitmapCache) {
            while (coverBitmapCacheOrder.size >= 12) {
                val oldest = coverBitmapCacheOrder.removeFirstOrNull() ?: break
                coverBitmapCache.remove(oldest)
            }
            coverBitmapCacheOrder.addLast(url)
        }
        coverBitmapCache[url] = bitmap
    }

    LaunchedEffect(prevHeroState, prevCoverUrl) {
        val url = prevCoverUrl ?: return@LaunchedEffect
        val state = prevHeroState
        if (state is AsyncImagePainter.State.Success && state.result.request.data == url && url !in coverBitmapCache) {
            val bmp = withContext(Dispatchers.Default) { state.result.image.toReadableImageBitmap() }
            if (bmp != null) cacheCoverBitmap(url, bmp)
        }
    }
    LaunchedEffect(nextHeroState, nextCoverUrl) {
        val url = nextCoverUrl ?: return@LaunchedEffect
        val state = nextHeroState
        if (state is AsyncImagePainter.State.Success && state.result.request.data == url && url !in coverBitmapCache) {
            val bmp = withContext(Dispatchers.Default) { state.result.image.toReadableImageBitmap() }
            if (bmp != null) cacheCoverBitmap(url, bmp)
        }
    }

    var swipeCommittedCoverUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(mobileCoverSwipeController.isCommitting, mobileCoverSwipeController.pendingDirection) {
        if (mobileCoverSwipeController.isCommitting) {
            val targetUrl = when (mobileCoverSwipeController.pendingDirection) {
                TrackSwipeDirection.Next -> nextCoverUrl
                TrackSwipeDirection.Prev -> prevCoverUrl
                TrackSwipeDirection.None -> null
            }
            if (targetUrl != null) {
                swipeCommittedCoverUrl = targetUrl
            }
        }
    }
    LaunchedEffect(mobileCoverSwipeController.isCommitting, heroCoverUrl) {
        if (!mobileCoverSwipeController.isCommitting && heroCoverUrl != swipeCommittedCoverUrl) {
            swipeCommittedCoverUrl = null
        }
    }

    val lightMode = LocalLightMode.current
    val latestLightMode by rememberUpdatedState(lightMode)
    val latestActiveMixVisual by rememberUpdatedState(activeMixVisual)
    val latestMixTransitionAnimation by rememberUpdatedState(mixTransitionAnimation)
    val latestCoverTransitionStyle by rememberUpdatedState(coverTransitionStyle)
    val mixSyncProgressState = rememberMixSyncedTransitionProgress(
        activeMix = activeMixVisual,
        currentTrackId = track?.id,
        isPlaying = player.isPlaying,
        enabled = mixTransitionAnimation && !lightMode,
    )
    var backdropMixSynced by remember { mutableStateOf(false) }

    val clipsApi = remember(api) { api?.let { ClipsApi(it.client) } }
    var resolvedClipUrl by remember(playerVideoClips, offlineMode, lightMode) { mutableStateOf<String?>(null) }
    var isResolvingClip by remember(playerVideoClips, offlineMode, lightMode) { mutableStateOf(false) }
    var nativeClipReady by remember(playerVideoClips, offlineMode, lightMode) { mutableStateOf(false) }
    var hadNativeClipVisual by remember(playerVideoClips, offlineMode, lightMode) { mutableStateOf(false) }
    var displayedClipFrame by remember(playerVideoClips, offlineMode, lightMode) { mutableStateOf<ImageBitmap?>(null) }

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

    LaunchedEffect(track?.id, playerVideoClips, offlineMode, lightMode, clipsApi, api) {
        if (playerVideoClips && !offlineMode && !lightMode && track != null && clipsApi != null && api != null) {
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
        } else {
            resolvedClipUrl = null
            isResolvingClip = false
        }
    }
    val activeClipUrl = if (playerVideoClips && !offlineMode && !lightMode) resolvedClipUrl else null
    LaunchedEffect(player.sidePanel) {
        if (player.sidePanel == PlayerSidePanel.Queue) {
            nativeClipReady = false
            hadNativeClipVisual = false
        }
    }
    val liveClipFrame = rememberWaveClipFrame(
        videoUrl = activeClipUrl,
        playing = player.isPlaying && player.fullscreenOpen && !lightMode,
    )
    if (liveClipFrame != null && displayedClipFrame !== liveClipFrame) {
        displayedClipFrame = liveClipFrame
    }
    if (nativeClipReady && !hadNativeClipVisual) {
        hadNativeClipVisual = true
    }
    val clipFrame = displayedClipFrame
    val clipPendingOrActive = activeClipUrl != null || isResolvingClip
    val hasClipVisual = !lightMode && playerVideoClips && clipPendingOrActive && (
        clipFrame != null || nativeClipReady || hadNativeClipVisual
    )
    val clipVisibleAlpha by animateFloatAsState(
        targetValue = if (hasClipVisual && player.isPlaying) 1f else 0f,
        animationSpec = if (lightMode) {
            snap()
        } else {
            tween(
                durationMillis = if (player.isPlaying) 420 else 360,
                easing = FastOutSlowInEasing,
            )
        },
        label = "fullscreenClipVisibleAlpha",
    )
    LaunchedEffect(activeClipUrl, isResolvingClip, clipVisibleAlpha) {
        if (activeClipUrl == null && !isResolvingClip && clipVisibleAlpha <= 0.005f) {
            displayedClipFrame = null
            nativeClipReady = false
            hadNativeClipVisual = false
        }
    }

    var currentBackdrop by remember { mutableStateOf<ProcessedArtwork?>(null) }
    var previousBackdrop by remember { mutableStateOf<ProcessedArtwork?>(null) }
    var backdropCrossfadeDurationMs by remember { mutableIntStateOf(750) }
    var skipLayer1CrossfadeForUrl by remember { mutableStateOf<String?>(null) }
    val backdropCrossfade = remember { Animatable(1f) }
    val cachedHeroBitmap = heroCoverUrl?.let { coverBitmapCache[it] }

    LaunchedEffect(painterState, heroCoverUrl, cachedHeroBitmap) {
        if (heroCoverUrl == null) {
            previousBackdrop = null
            currentBackdrop = null
            skipLayer1CrossfadeForUrl = null
            backdropCrossfade.snapTo(1f)
            return@LaunchedEffect
        }
        if (currentBackdrop?.coverUrl == heroCoverUrl) return@LaunchedEffect

        val preloadedBitmap = cachedHeroBitmap
        val currentState = painterState
        val resolvedBitmap: ImageBitmap? = when {
            preloadedBitmap != null -> preloadedBitmap
            currentState is AsyncImagePainter.State.Success && currentState.result.request.data == heroCoverUrl -> {
                withContext(Dispatchers.Default) {
                    currentState.result.image.toReadableImageBitmap()
                }?.also { cacheCoverBitmap(heroCoverUrl, it) }
            }
            currentState is AsyncImagePainter.State.Empty || currentState is AsyncImagePainter.State.Error -> {
                previousBackdrop = null
                currentBackdrop = null
                skipLayer1CrossfadeForUrl = null
                backdropCrossfade.snapTo(1f)
                return@LaunchedEffect
            }
            else -> return@LaunchedEffect
        }

        if (resolvedBitmap != null) {
            val wasAlreadyShownDirectly = heroCoverUrl != null && heroCoverUrl == swipeCommittedCoverUrl
            val processed = withContext(Dispatchers.Default) {
                val avgColor = extractBottomAverageColor(resolvedBitmap)
                val auraColors = extractCoverAuraColors(resolvedBitmap)
                val topLuminance = extractTopRegionLuminance(resolvedBitmap)
                val useCpuBlur = needsCpuBlurFallback()
                ProcessedArtwork(
                    coverUrl = heroCoverUrl,
                    rawBitmap = resolvedBitmap,
                    color = avgColor,
                    auraColors = auraColors,
                    blurredBottom = if (useCpuBlur) {
                        createBlurredBottomBitmap(resolvedBitmap, startYFraction = 0.55f)
                    } else {
                        null
                    },
                    blurredFull = if (useCpuBlur) {
                        createBlurredFullBitmap(resolvedBitmap)
                    } else {
                        null
                    },
                    topLuminance = topLuminance,
                )
            }
            val prev = currentBackdrop
            skipLayer1CrossfadeForUrl = if (wasAlreadyShownDirectly) heroCoverUrl else null
            if (swipeCommittedCoverUrl == heroCoverUrl) {
                swipeCommittedCoverUrl = null
            }
            if (prev != null && !latestLightMode) {
                val mix = latestActiveMixVisual
                val isDepthDissolve = latestCoverTransitionStyle == CoverTransitionStyle.DepthDissolve
                backdropCrossfadeDurationMs = if (mix != null && latestMixTransitionAnimation) {
                    if (isDepthDissolve) {
                        (mix.durationMs * 0.70).toInt().coerceIn(950, 1800)
                    } else {
                        (mix.durationMs * 0.65).toInt().coerceIn(850, 1800)
                    }
                } else if (isDepthDissolve) {
                    950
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
            skipLayer1CrossfadeForUrl = null
            backdropCrossfade.snapTo(1f)
        }
    }

    LaunchedEffect(currentBackdrop) {
        if (currentBackdrop != null && previousBackdrop != null && !latestLightMode) {
            val syncP = mixSyncProgressState.value
            if (syncP != null) {
                backdropMixSynced = true
                backdropCrossfade.snapTo(syncP)
                if (syncP >= 1f) {
                    backdropMixSynced = false
                    previousBackdrop = null
                }
            } else {
                backdropMixSynced = false
                backdropCrossfade.snapTo(0f)
                backdropCrossfade.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = backdropCrossfadeDurationMs,
                        easing = if (latestCoverTransitionStyle == CoverTransitionStyle.DepthDissolve) {
                            CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
                        } else {
                            FastOutSlowInEasing
                        },
                    ),
                )
                previousBackdrop = null
            }
        } else {
            backdropMixSynced = false
            if (backdropCrossfade.value != 1f) {
                backdropCrossfade.snapTo(1f)
            }
            previousBackdrop = null
        }
    }

    LaunchedEffect(mixSyncProgressState.value) {
        if (currentBackdrop == null || previousBackdrop == null || latestLightMode) {
            backdropMixSynced = false
            return@LaunchedEffect
        }
        val syncP = mixSyncProgressState.value
        if (syncP != null) {
            backdropMixSynced = true
            backdropCrossfade.snapTo(syncP)
            if (syncP >= 1f) {
                backdropMixSynced = false
                previousBackdrop = null
            }
        } else if (backdropMixSynced) {
            backdropMixSynced = false
            if (backdropCrossfade.value < 0.999f) {
                val isDepthDissolve = latestCoverTransitionStyle == CoverTransitionStyle.DepthDissolve
                val remainingFraction = (1f - backdropCrossfade.value).coerceIn(0f, 1f)
                backdropCrossfade.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = (backdropCrossfadeDurationMs * remainingFraction)
                            .toInt()
                            .coerceIn(120, if (isDepthDissolve) 950 else 750),
                        easing = if (isDepthDissolve) {
                            CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
                        } else {
                            FastOutSlowInEasing
                        },
                    ),
                )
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
            durationMillis = if (coverTransitionStyle == CoverTransitionStyle.DepthDissolve) {
                950
            } else if (activeMixVisual != null && mixTransitionAnimation) {
                1100
            } else {
                700
            },
            easing = if (coverTransitionStyle == CoverTransitionStyle.DepthDissolve) {
                CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
            } else {
                FastOutSlowInEasing
            },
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
        active = beatPulse,
        targetFps = waveFps,
        isPlaying = player.isPlaying,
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
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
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
        val windowTop = LocalWindowControlsHeight.current
        val safePadding = WindowInsets.safeDrawing.asPaddingValues()
        val topSafeInset = safePadding.calculateTopPadding()
        val bottomSafeInset = safePadding.calculateBottomPadding()
        val showRemoteBanner = cloudSync.isRemoteControlling && cloudSync.activeDevice != null
        val headerReservedDp = topSafeInset + windowTop + MOBILE_PLAYER_TOP_BAR_HEIGHT +
            if (showRemoteBanner) 48.dp else 0.dp
        val heroTopOffsetDp = (topSafeInset + windowTop + if (showRemoteBanner) 44.dp else 0.dp).coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val heroTopOffsetPx = with(density) { heroTopOffsetDp.toPx() }
        val mobileHeroMetrics = computeMobileFullscreenHeroMetrics(
            viewportWidthDp = maxWidth.value,
            viewportHeightDp = maxHeight.value,
            headerReservedDp = headerReservedDp.value,
            bottomInsetDp = bottomSafeInset.value,
            heroTopOffsetDp = heroTopOffsetDp.value,
        )
        val heroBackdropHeightDp = mobileHeroMetrics.heroBackdropHeightDp.dp
        var lyricsWasVisible by remember { mutableStateOf(false) }
        val rawLyricsHasContent = hasAvailableLyricsContent(player.lyrics)
        val effectiveHasLyrics = rawLyricsHasContent ||
            (lyricsWasVisible && player.lyricsLoading && player.sidePanel == PlayerSidePanel.Lyrics)
        SideEffect {
            lyricsWasVisible = player.sidePanel == PlayerSidePanel.Lyrics && effectiveHasLyrics
        }
        val mobileLyricsOpen = narrow && player.sidePanel == PlayerSidePanel.Lyrics && effectiveHasLyrics
        val effectiveMobileLyricsFullscreen = mobileLyricsFullscreen && mobileLyricsOpen
        val mobileHeroAlphaState = animateFloatAsState(
            targetValue = if (
                shouldKeepMobileHeroBackdrop(
                    narrow = narrow,
                    hasHeroCover = heroCoverUrl != null,
                    sidePanel = player.sidePanel,
                )
            ) 1f else 0f,
            animationSpec = tween(durationMillis = 280),
            label = "mobileHeroBackdropAlpha",
        )
        val mobileHeroAlpha = mobileHeroAlphaState.value
        val heroLayer1LyricsAlpha by animateFloatAsState(
            targetValue = if (effectiveMobileLyricsFullscreen) 0f else 1f,
            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            label = "mobileHeroLayer1LyricsAlpha",
        )
        val lyricsBlurProgress by animateFloatAsState(
            targetValue = if (mobileLyricsOpen) 1f else 0f,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            label = "mobileLyricsCoverBlur",
        )
        val heroHeightPx = with(density) { heroBackdropHeightDp.toPx() }
        val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val cpuBlurFallback = needsCpuBlurFallback()

        if (narrow) {
            if (heroCoverUrl != null && mobileHeroAlpha > 0.005f) {
                val fade = backdropCrossfade.value.coerceIn(0f, 1f)
                val prevSlot = previousBackdrop
                val currSlot = currentBackdrop

                // Layer 0: Full-screen creamy blurred artwork ambient bleed (iOS Lock Screen feel)
                if (!lightMode) {
                    val ambientAlpha = 1.0f * mobileHeroAlphaState.value
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.06f
                                scaleY = 1.06f
                            },
                    ) {
                        if (prevSlot != null && fade < 1f) {
                            val prevAmbientAlpha = ambientAlpha * (1f - fade)
                            if (cpuBlurFallback) {
                                prevSlot.blurredFull?.let { prevBlurred ->
                                    Image(
                                        bitmap = prevBlurred,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        alpha = prevAmbientAlpha,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            } else {
                                prevSlot.rawBitmap?.let { prevRaw ->
                                    Image(
                                        bitmap = prevRaw,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        alpha = prevAmbientAlpha,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .blur(24.dp),
                                    )
                                }
                            }
                        }
                        if (cpuBlurFallback) {
                            currSlot?.blurredFull?.let { currBlurred ->
                                Image(
                                    bitmap = currBlurred,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alpha = ambientAlpha * fade,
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
                                    alpha = ambientAlpha * fade,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(24.dp),
                                )
                            } else {
                                Image(
                                    painter = heroPainter,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alpha = ambientAlpha,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .blur(24.dp),
                                )
                            }
                        }
                        if (clipFrame != null && clipVisibleAlpha > 0.005f) {
                            Image(
                                bitmap = clipFrame,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alpha = ambientAlpha * clipVisibleAlpha,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(24.dp),
                            )
                        }
                    }
                }

                // Layer 1: Raised crisp hero cover / video clip with compact edge blur & seamless feather mask
                val containerWidthDp = maxWidth
                val heroAspect = containerWidthPx / heroHeightPx.coerceAtLeast(1f)
                val useHorizontalFit = heroAspect > 1.08f
                val heroMediaAspect = when {
                    clipFrame != null && clipFrame.height > 0 ->
                        clipFrame.width.toFloat() / clipFrame.height.toFloat()
                    currSlot?.rawBitmap != null && currSlot.rawBitmap.height > 0 ->
                        currSlot.rawBitmap.width.toFloat() / currSlot.rawBitmap.height.toFloat()
                    else -> 1f
                }.coerceIn(0.45f, 2.2f)
                val heroContentScale = if (useHorizontalFit) ContentScale.Fit else ContentScale.Crop
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(heroBackdropHeightDp)
                        .graphicsLayer {
                            val effectiveScrollY = if (effectiveMobileLyricsFullscreen) 0f else mobileScrollState.value.toFloat()
                            translationY = heroTopOffsetPx - effectiveScrollY
                            alpha = if (effectiveScrollY >= heroTopOffsetPx + heroHeightPx) {
                                0f
                            } else {
                                val layer1LyricsFade = if (lightMode) 1f else (1f - lyricsBlurProgress)
                                mobileHeroAlphaState.value * layer1LyricsFade * heroLayer1LyricsAlpha
                            }
                            clip = true
                        },
                ) {
                    val heroImageModifier = if (!cpuBlurFallback) {
                        Modifier
                            .fillMaxSize()
                            .progressiveEdgeBlur(
                                topHeightPx = heroHeightPx * 0.12f,
                                bottomHeightPx = heroHeightPx * 0.24f,
                                topMaxRadiusPx = 18f,
                                bottomMaxRadiusPx = 32f,
                            )
                    } else {
                        Modifier
                            .fillMaxSize()
                            .progressiveBottomBlur(startYFraction = 0.72f, maxRadiusPx = 32f)
                    }
                    val heroContentBoxModifier = if (useHorizontalFit) {
                        Modifier
                            .align(Alignment.Center)
                            .width((heroBackdropHeightDp * heroMediaAspect).coerceAtMost(containerWidthDp))
                            .fillMaxHeight()
                    } else {
                        Modifier.fillMaxSize()
                    }
                    val heroFeatherMaskModifier = Modifier
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.03f to Color.White.copy(alpha = 0.22f),
                                    0.07f to Color.White.copy(alpha = 0.78f),
                                    0.12f to Color.White,
                                    0.72f to Color.White,
                                    0.80f to Color.White.copy(alpha = 0.74f),
                                    0.88f to Color.White.copy(alpha = 0.30f),
                                    0.95f to Color.White.copy(alpha = 0.05f),
                                    1.00f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                            if (useHorizontalFit) {
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        0.00f to Color.Transparent,
                                        0.08f to Color.White,
                                        0.92f to Color.White,
                                        1.00f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                        }
                    val showPrevHeroSlot by remember(prevCoverUrl, track?.id) {
                        derivedStateOf {
                            prevCoverUrl != null && mobileCoverSwipeController.effectiveOffsetX(track?.id) > 0.5f
                        }
                    }
                    val showNextHeroSlot by remember(nextCoverUrl, track?.id) {
                        derivedStateOf {
                            nextCoverUrl != null && mobileCoverSwipeController.effectiveOffsetX(track?.id) < -0.5f
                        }
                    }
                    if (showPrevHeroSlot) {
                        val cachedPrevBitmap = prevCoverUrl?.let { coverBitmapCache[it] }
                        Box(
                            modifier = heroContentBoxModifier
                                .graphicsLayer {
                                    val swipeOffset = mobileCoverSwipeController.effectiveOffsetX(track?.id)
                                    val slot = evaluateMobileCoverCarouselSlot(
                                        slotDelta = -1,
                                        swipeOffsetPx = swipeOffset,
                                        pageWidthPx = containerWidthPx,
                                    )
                                    translationX = slot.translationXPx
                                    scaleX = slot.scale
                                    scaleY = slot.scale
                                    rotationY = slot.rotationYDeg
                                    cameraDistance = 12f * this.density
                                    alpha = if (slot.visible) slot.alpha else 0f
                                    val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, containerWidthPx)
                                    if (cornerDp > 0.1f) {
                                        shape = RoundedCornerShape(cornerDp.dp)
                                        clip = true
                                    } else {
                                        clip = false
                                    }
                                }
                                .then(heroFeatherMaskModifier),
                        ) {
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                if (cachedPrevBitmap != null) {
                                    Image(
                                        bitmap = cachedPrevBitmap,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        modifier = heroImageModifier,
                                    )
                                } else {
                                    Image(
                                        painter = prevHeroPainter,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        modifier = heroImageModifier,
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        modifier = heroContentBoxModifier
                            .graphicsLayer {
                                val swipeOffset = mobileCoverSwipeController.effectiveOffsetX(track?.id)
                                val slot = evaluateMobileCoverCarouselSlot(
                                    slotDelta = 0,
                                    swipeOffsetPx = swipeOffset,
                                    pageWidthPx = containerWidthPx,
                                )
                                translationX = slot.translationXPx
                                scaleX = slot.scale
                                scaleY = slot.scale
                                rotationY = slot.rotationYDeg
                                cameraDistance = 12f * this.density
                                alpha = slot.alpha
                                val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, containerWidthPx)
                                if (cornerDp > 0.1f) {
                                    shape = RoundedCornerShape(cornerDp.dp)
                                    clip = true
                                } else {
                                    clip = false
                                }
                            }
                            .then(heroFeatherMaskModifier),
                    ) {
                        val currRaw = currSlot?.rawBitmap
                        val currMatchesCurrentTrack = currSlot != null && currSlot.coverUrl == heroCoverUrl
                        val currentPainterState = painterState
                        val heroPainterReadyForCurrent =
                            currentPainterState is AsyncImagePainter.State.Success &&
                                currentPainterState.result.request.data == heroCoverUrl
                        if (currMatchesCurrentTrack && currRaw != null) {
                            val layer1Fade = if (skipLayer1CrossfadeForUrl == heroCoverUrl) 1f else fade
                            if (prevSlot != null && prevSlot.rawBitmap != null && layer1Fade < 1f) {
                                CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides prevSlot.blurredBottom) {
                                    Image(
                                        bitmap = prevSlot.rawBitmap,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        alpha = 1f - layer1Fade,
                                        modifier = heroImageModifier,
                                    )
                                }
                            }
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides currSlot?.blurredBottom) {
                                Image(
                                    bitmap = currRaw,
                                    contentDescription = null,
                                    contentScale = heroContentScale,
                                    alpha = layer1Fade,
                                    modifier = heroImageModifier,
                                )
                            }
                        } else if (cachedHeroBitmap != null && (heroCoverUrl == swipeCommittedCoverUrl || currRaw == null)) {
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                Image(
                                    bitmap = cachedHeroBitmap,
                                    contentDescription = null,
                                    contentScale = heroContentScale,
                                    alpha = 1f,
                                    modifier = heroImageModifier,
                                )
                            }
                        } else if (heroCoverUrl == swipeCommittedCoverUrl && heroPainterReadyForCurrent) {
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                Image(
                                    painter = heroPainter,
                                    contentDescription = null,
                                    contentScale = heroContentScale,
                                    alpha = 1f,
                                    modifier = heroImageModifier,
                                )
                            }
                        } else {
                            if (currRaw != null) {
                                CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides currSlot?.blurredBottom) {
                                    Image(
                                        bitmap = currRaw,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        alpha = 1f,
                                        modifier = heroImageModifier,
                                    )
                                }
                            } else {
                                CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                    Image(
                                        painter = heroPainter,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        modifier = heroImageModifier,
                                    )
                                }
                            }
                        }
                        if (clipFrame != null && clipVisibleAlpha > 0.005f) {
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                Image(
                                    bitmap = clipFrame,
                                    contentDescription = null,
                                    contentScale = heroContentScale,
                                    alpha = clipVisibleAlpha,
                                    modifier = heroImageModifier,
                                )
                            }
                        }
                    }
                    if (showNextHeroSlot) {
                        val cachedNextBitmap = nextCoverUrl?.let { coverBitmapCache[it] }
                        Box(
                            modifier = heroContentBoxModifier
                                .graphicsLayer {
                                    val swipeOffset = mobileCoverSwipeController.effectiveOffsetX(track?.id)
                                    val slot = evaluateMobileCoverCarouselSlot(
                                        slotDelta = +1,
                                        swipeOffsetPx = swipeOffset,
                                        pageWidthPx = containerWidthPx,
                                    )
                                    translationX = slot.translationXPx
                                    scaleX = slot.scale
                                    scaleY = slot.scale
                                    rotationY = slot.rotationYDeg
                                    cameraDistance = 12f * this.density
                                    alpha = if (slot.visible) slot.alpha else 0f
                                    val cornerDp = computeMobileHeroSwipeCornerRadiusDp(swipeOffset, containerWidthPx)
                                    if (cornerDp > 0.1f) {
                                        shape = RoundedCornerShape(cornerDp.dp)
                                        clip = true
                                    } else {
                                        clip = false
                                    }
                                }
                                .then(heroFeatherMaskModifier),
                        ) {
                            CompositionLocalProvider(LocalProgressiveBlurFallbackBitmap provides null) {
                                if (cachedNextBitmap != null) {
                                    Image(
                                        bitmap = cachedNextBitmap,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        modifier = heroImageModifier,
                                    )
                                } else {
                                    Image(
                                        painter = nextHeroPainter,
                                        contentDescription = null,
                                        contentScale = heroContentScale,
                                        modifier = heroImageModifier,
                                    )
                                }
                            }
                        }
                    }
                }
                if (
                    clipFrame == null &&
                    !activeClipUrl.isNullOrBlank() &&
                    player.sidePanel != PlayerSidePanel.Queue
                ) {
                    val containerHeightDp = maxHeight.value.coerceAtLeast(1f)
                    val clipBlurTopEnd = (headerReservedDp.value / containerHeightDp).coerceIn(0f, 0.35f)
                    val clipBlurBottomStart = ((headerReservedDp.value + mobileHeroMetrics.heroSpacerDp + 16f) / containerHeightDp).coerceIn(0.45f, 0.96f)
                    val scrollClipBlur = if (effectiveMobileLyricsFullscreen) {
                        0f
                    } else {
                        (mobileScrollState.value.toFloat() / (heroHeightPx * 0.55f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    }
                    val swipeFade = (1f - (abs(mobileCoverSwipeController.effectiveOffsetX(track?.id)) / containerWidthPx).coerceIn(0f, 1f) * 0.85f)
                    WaveClipVideoSurface(
                        videoUrl = activeClipUrl,
                        playing = player.isPlaying && player.fullscreenOpen && !effectiveMobileLyricsFullscreen,
                        modifier = Modifier.fillMaxSize(),
                        onReadyChanged = { nativeClipReady = it },
                        blurProgress = maxOf(lyricsBlurProgress, scrollClipBlur),
                        blurTopEndFraction = clipBlurTopEnd,
                        blurBottomStartFraction = clipBlurBottomStart,
                        alpha = clipVisibleAlpha * mobileHeroAlphaState.value * swipeFade,
                    )
                    if (nativeClipReady && clipVisibleAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = clipVisibleAlpha }
                                .background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Black.copy(alpha = 0.28f),
                                        0.14f to Color.Transparent,
                                        0.62f to Color.Transparent,
                                        0.80f to Color.Black.copy(alpha = 0.36f),
                                        1.00f to Color.Black.copy(alpha = 0.56f),
                                    ),
                                ),
                        )
                    }
                }
                // Unified dark contrast gradient spanning Layer 0 and Layer 1 for seamless luminance continuity
                if (!lightMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = mobileHeroAlphaState.value * (1f - if (nativeClipReady) clipVisibleAlpha else 0f)
                            }
                            .background(
                                Brush.verticalGradient(
                                    0.00f to Color.Black.copy(alpha = 0.28f),
                                    0.14f to Color.Black.copy(alpha = 0.06f),
                                    0.48f to Color.Black.copy(alpha = 0.12f),
                                    0.72f to Color.Black.copy(alpha = 0.32f),
                                    1.00f to Color.Black.copy(alpha = 0.56f),
                                ),
                            ),
                    )
                }
            }
            if (lyricsBlurProgress > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.24f * lyricsBlurProgress)),
                )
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
                            scrollY = if (effectiveMobileLyricsFullscreen) 0f else mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                            containerHeightPx = containerHeightPx,
                            heroTopOffsetPx = heroTopOffsetPx,
                        )
                    },
                    intensityProvider = {
                        computeMobileAuraIntensity(
                            hasHeroCover = heroCoverUrl != null,
                            mobileHeroAlpha = mobileHeroAlphaState.value,
                            scrollY = if (effectiveMobileLyricsFullscreen) 0f else mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                            heroTopOffsetPx = heroTopOffsetPx,
                        )
                    },
                    verticalFadeMaskPxProvider = {
                        computeMobileAuraVerticalMaskPx(
                            hasHeroCover = heroCoverUrl != null,
                            mobileHeroAlpha = mobileHeroAlphaState.value,
                            scrollY = if (effectiveMobileLyricsFullscreen) 0f else mobileScrollState.value.toFloat(),
                            heroHeightPx = heroHeightPx,
                            heroTopOffsetPx = heroTopOffsetPx,
                        )
                    },
                    fallbackColor = extractedColor,
                    coverColors = extractedAuraColors,
                    isPlaying = player.isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            val showDesktopClipBg = !lightMode && playerVideoClips && clipFrame != null && clipVisibleAlpha > 0.005f
            if (blurredBg && heroCoverUrl != null) {
                val desktopDriftTimeState = rememberAuraClockState(
                    active = !lightMode,
                    targetFps = waveFps,
                    isPlaying = player.isPlaying,
                )
                val driftModifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = desktopDriftTimeState.value
                        val s = 1.17f + 0.05f * sin(t * 0.39f)
                        scaleX = s
                        scaleY = s
                        translationX = 20f * sin(t * 0.33f)
                        translationY = 14f * sin(t * 0.48f)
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
            }
            if (showDesktopClipBg) {
                Image(
                    bitmap = clipFrame,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                    alpha = clipVisibleAlpha,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.34f * clipVisibleAlpha)),
                )
            }
            if ((blurredBg && heroCoverUrl != null) || showDesktopClipBg) {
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
                    intensity = if ((blurredBg && heroCoverUrl != null) || showDesktopClipBg) 0.58f else 0.86f,
                    fallbackColor = extractedColor,
                    coverColors = extractedAuraColors,
                    isPlaying = player.isPlaying,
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
        val containerMaxHeight = (maxHeight - windowTop).coerceAtLeast(0.dp)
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
                heroSpacerDp = mobileHeroMetrics.heroSpacerDp.dp,
                inlineLyricsHeightDp = mobileHeroMetrics.inlineLyricsHeightDp.dp,
                scrollState = mobileScrollState,
                lyricsFullscreen = mobileLyricsFullscreen,
                onLyricsFullscreenChange = { mobileLyricsFullscreen = it },
                topBarDarkContent = false,
                windowTop = windowTop,
                cloudSync = cloudSync,
                onTakeOverHere = onTakeOverHere,
                onTransferTo = onTransferTo,
                onDeviceVolumeChange = onDeviceVolumeChange,
                onTogglePrivateGroup = onTogglePrivateGroup,
                onReconnectSync = onReconnectSync,
                onOpenSyncSettings = onOpenSyncSettings,
                onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                coverSwipeController = mobileCoverSwipeController,
                prevTrack = prevTrack,
                nextTrack = nextTrack,
                pageWidthPxProvider = { containerWidthPx },
                onPrevSwipe = onPrevForce,
                showNewPlayerPromo = showNewPlayerPromo,
                onTryNewPlayer = onTryNewPlayer,
                onDismissNewPlayerPromo = onDismissNewPlayerPromo,
            )
        } else {
            Box(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(top = windowTop)) {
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
                    onPrevForce = onPrevForce,
                    onNext = onNext,
                    onSeek = onSeek,
                    onSeekBy = onSeekBy,
                    onToggleLike = onToggleLike,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onVolumeChange = onVolumeChange,
                    onToggleMute = onToggleMute,
                    onSelectSidePanel = onSelectSidePanel,
                    onSelectQueueIndex = onSelectQueueIndex,
                    onOpenAlbum = onOpenAlbum,
                    onArtistClick = onArtistClick,
                    cloudSync = cloudSync,
                    onTakeOverHere = onTakeOverHere,
                    onTransferTo = onTransferTo,
                    onDeviceVolumeChange = onDeviceVolumeChange,
                    onTogglePrivateGroup = onTogglePrivateGroup,
                    onReconnectSync = onReconnectSync,
                    onOpenSyncSettings = onOpenSyncSettings,
                    onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                    coverTransitionStyle = coverTransitionStyle,
                    fullscreenCoverSpinEnabled = fullscreenCoverSpinEnabled,
                    fullscreenCoverSpinAttachedControls = fullscreenCoverSpinAttachedControls,
                    controlsBelowCover = controlsBelowCover,
                    activeMixVisual = activeMixVisual,
                    mixTransitionAnimation = mixTransitionAnimation,
                    showNewPlayerPromo = showNewPlayerPromo,
                    onTryNewPlayer = onTryNewPlayer,
                    onDismissNewPlayerPromo = onDismissNewPlayerPromo,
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
    onPrevForce: () -> Unit = onPrev,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekBy: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit = {},
    onToggleMute: () -> Unit = {},
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    cloudSync: CloudSyncUiState = CloudSyncUiState(),
    onTakeOverHere: () -> Unit = {},
    onTransferTo: (String) -> Unit = {},
    onDeviceVolumeChange: (String, Float) -> Unit = { _, _ -> },
    onTogglePrivateGroup: (Boolean) -> Unit = {},
    onReconnectSync: () -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onToggleSimultaneousPlayback: (Boolean) -> Unit = {},
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    fullscreenCoverSpinEnabled: Boolean = false,
    fullscreenCoverSpinAttachedControls: Boolean = false,
    controlsBelowCover: Boolean = false,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    showNewPlayerPromo: Boolean = false,
    onTryNewPlayer: (() -> Unit)? = null,
    onDismissNewPlayerPromo: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    var showDevicesPopup by remember { mutableStateOf(false) }
    val track = player.currentTrack
    var lyricsWasVisible by remember { mutableStateOf(false) }
    val rawLyricsHasContent = hasAvailableLyricsContent(player.lyrics)
    val effectiveHasLyrics = rawLyricsHasContent ||
        (lyricsWasVisible && player.lyricsLoading && player.sidePanel == PlayerSidePanel.Lyrics)
    SideEffect {
        lyricsWasVisible = player.sidePanel == PlayerSidePanel.Lyrics && effectiveHasLyrics
    }
    val showDesktopLyricsSide = player.sidePanel == PlayerSidePanel.Lyrics && effectiveHasLyrics
    val hasSide = player.sidePanel == PlayerSidePanel.Queue || showDesktopLyricsSide
    val extraBelow = if (controlsBelowCover) 192.dp else 108.dp
    val basePosterSize = if (maxWidth < 960.dp) 340.dp else 400.dp
    val posterSize = minOf(basePosterSize, (maxHeight - extraBelow - 48.dp).coerceAtLeast(220.dp))
    val posterTotalHeight = posterSize + extraBelow
    val posterY = ((maxHeight - posterTotalHeight) / 2).coerceAtLeast(24.dp)
    val centeredX = ((maxWidth - posterSize) / 2).coerceAtLeast(24.dp)
    val sideX = ((maxWidth / 4) - (posterSize / 2)).coerceAtLeast(32.dp)
    val isRemoteVolume = cloudSync.isRemoteControlling && cloudSync.activeDevice != null
    val effectiveVolume = if (isRemoteVolume) cloudSync.activeDevice!!.volume else player.volume
    val effectiveMuted = if (isRemoteVolume) cloudSync.activeDevice!!.volume <= 0f else player.muted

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
            coverTransitionStyle = coverTransitionStyle,
            fullscreenCoverSpinEnabled = fullscreenCoverSpinEnabled,
            fullscreenCoverSpinAttachedControls = fullscreenCoverSpinAttachedControls,
            controlsBelowCover = controlsBelowCover,
            activeMixVisual = activeMixVisual,
            mixTransitionAnimation = mixTransitionAnimation,
            volume = effectiveVolume,
            muted = effectiveMuted,
            lightMode = LocalLightMode.current,
            coverScaleProvider = coverScaleProvider,
            displayProgressProvider = displayProgressProvider,
            displayPositionSecProvider = displayPositionSecProvider,
            isLiked = track != null && track.id in likedTrackIds,
            transitionStartFraction = transitionStartFraction,
            onDragProgress = onDragProgress,
            onCommitSeek = onCommitSeek,
            onTogglePlay = onTogglePlay,
            onPrev = onPrev,
            onPrevForce = onPrevForce,
            onNext = onNext,
            onSeekBy = onSeekBy,
            onToggleLike = { track?.let(onToggleLike) },
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
            onToggleQueue = { onSelectSidePanel(PlayerSidePanel.Queue) },
            onToggleLyrics = { onSelectSidePanel(PlayerSidePanel.Lyrics) },
            showLyricsSide = showDesktopLyricsSide,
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
            onTryNewPlayer = onTryNewPlayer,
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
                            edgeBlur = false,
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
                            edgeBlur = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    else -> Unit
                }
            }
        }

        // Top-center remote device banner when controlling another device
        val remoteActiveDevice = cloudSync.activeDevice
        if (cloudSync.isRemoteControlling && remoteActiveDevice != null) {
            RemoteDeviceBannerStrip(
                activeDevice = remoteActiveDevice,
                onOpenDevices = { showDevicesPopup = true },
                onSwitchHere = onTakeOverHere,
                onToggleSimultaneousPlayback = onToggleSimultaneousPlayback,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 32.dp),
            )
        }

        // Top-right controls: Devices (when remote/sync active) + Close button (chevron down)
        val showDesktopSyncButton = shouldShowDesktopFullscreenSyncButton(
            cloudSync = cloudSync,
            showDevicesPopup = showDevicesPopup,
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 32.dp, end = 36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showNewPlayerPromo && onTryNewPlayer != null) {
                val pillShape = RoundedCornerShape(999.dp)
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(pillShape)
                        .background(Color.White.copy(alpha = 0.14f), pillShape)
                        .border(1.dp, Color.White.copy(alpha = 0.22f), pillShape)
                        .padding(start = 14.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(pillShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onTryNewPlayer)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        YaIcon(
                            icon = YaIconId.Settings,
                            size = 15.dp,
                            tint = Color.White,
                        )
                        Text(
                            text = strings.tryNewFullscreenPlayer,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onDismissNewPlayerPromo),
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(
                            icon = YaIconId.CloseSmall,
                            size = 12.dp,
                            tint = Color.White.copy(alpha = 0.78f),
                            contentDescription = strings.close,
                        )
                    }
                }
            }
            if (showDesktopSyncButton) {
                Box {
                    val devicesAccent = cloudSync.isRemoteControlling ||
                        cloudSync.v1IncompatibleActiveDevice ||
                        cloudSync.connectionState == CloudSyncConnectionState.ProtocolV1Incompatible
                    val devicesInteraction = remember { MutableInteractionSource() }
                    val devicesHovered by devicesInteraction.collectIsHoveredAsState()
                    val devicesBg by animateColorAsState(
                        targetValue = if (devicesHovered || showDevicesPopup) {
                            Color.White.copy(alpha = 0.18f)
                        } else {
                            Color.White.copy(alpha = 0.08f)
                        },
                        animationSpec = tween(durationMillis = 140),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(devicesBg, CircleShape)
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
                            tint = if (devicesAccent) {
                                colors.controlsColorPrimaryDefaultEnabled
                            } else {
                                Color.White
                            },
                            modifier = Modifier.size(24.dp),
                        )
                        if (devicesAccent) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 9.dp, end = 9.dp)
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
                        preferAbove = false,
                    )
                }
            }
            FullscreenCloseButton(onClick = onClose)
        }
    }
}

@Composable
private fun DesktopPoster(
    track: Track?,
    player: PlayerUiState,
    posterSize: Dp,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    fullscreenCoverSpinEnabled: Boolean = false,
    fullscreenCoverSpinAttachedControls: Boolean = false,
    controlsBelowCover: Boolean = false,
    activeMixVisual: ActiveMixVisual? = null,
    mixTransitionAnimation: Boolean = true,
    volume: Float = player.volume,
    muted: Boolean = player.muted,
    lightMode: Boolean = false,
    coverScaleProvider: () -> Float = { 1f },
    displayProgressProvider: () -> Float,
    displayPositionSecProvider: () -> Float,
    isLiked: Boolean,
    transitionStartFraction: Float? = null,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onPrevForce: () -> Unit = onPrev,
    onNext: () -> Unit,
    onSeekBy: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit = {},
    onToggleMute: () -> Unit = {},
    onToggleQueue: () -> Unit,
    onToggleLyrics: () -> Unit,
    showLyricsSide: Boolean = false,
    onOpenAlbum: () -> Unit,
    onArtistClick: (String) -> Unit,
    onTryNewPlayer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val density = LocalDensity.current
    val prevTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentQueueTrack(player, -1)
    }
    val nextTrack = remember(player.queue, player.index, player.repeatMode, player.trailerMode, player.isWaveQueue) {
        resolveAdjacentQueueTrack(player, +1)
    }
    val coverSpinController = rememberInteractiveCoverSpinController()
    val coverInteraction = remember { MutableInteractionSource() }
    val coverHovered by coverInteraction.collectIsHoveredAsState()
    var posterHovered by remember { mutableStateOf(false) }
    var trackMenuOpen by remember(track?.id) { mutableStateOf(false) }
    var showVolumePopup by remember { mutableStateOf(false) }
    var volumeIconHovered by remember { mutableStateOf(false) }
    var volumePopupHovered by remember { mutableStateOf(false) }
    var volumeDragging by remember { mutableStateOf(false) }
    var belowVolumeDragging by remember { mutableStateOf(false) }
    var belowVolumeHovered by remember { mutableStateOf(false) }
    val currentVolume by rememberUpdatedState(volume)
    val currentMuted by rememberUpdatedState(muted)
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    LaunchedEffect(controlsBelowCover, volumeIconHovered, volumePopupHovered, volumeDragging) {
        if (controlsBelowCover) {
            showVolumePopup = false
            volumeIconHovered = false
            volumePopupHovered = false
            volumeDragging = false
        } else if (volumeIconHovered || volumePopupHovered || volumeDragging) {
            showVolumePopup = true
        } else {
            delay(200)
            showVolumePopup = false
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            posterHovered = false
            volumeIconHovered = false
            volumePopupHovered = false
            volumeDragging = false
            showVolumePopup = false
            belowVolumeDragging = false
            belowVolumeHovered = false
        }
    }
    val showOverlay = !controlsBelowCover && (
        coverHovered ||
            trackMenuOpen ||
            showVolumePopup ||
            volumeIconHovered ||
            volumePopupHovered ||
            volumeDragging
        )
    val showBelowControls = controlsBelowCover && (
        posterHovered ||
            coverHovered ||
            trackMenuOpen ||
            belowVolumeDragging ||
            belowVolumeHovered
        )

    val overlayAlpha by animateFloatAsState(
        targetValue = if (showOverlay) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
    )
    val belowControlsAlpha by animateFloatAsState(
        targetValue = if (showBelowControls) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
    )
    var pendingPosterSpinDir by remember { mutableStateOf<MiniPlayerCoverSpinDirection?>(null) }
    LaunchedEffect(pendingPosterSpinDir) {
        if (pendingPosterSpinDir != null) {
            delay(1200L)
            pendingPosterSpinDir = null
        }
    }
    var lastTrackId by remember { mutableStateOf(track?.id) }
    var lastTrackIndex by remember { mutableIntStateOf(player.index) }
    var outgoingCover by remember { mutableStateOf(track?.cover) }
    var incomingCover by remember { mutableStateOf(track?.cover) }
    var outgoingTrack by remember { mutableStateOf(track) }
    var incomingTrack by remember { mutableStateOf(track) }
    var activeSpinDir by remember { mutableStateOf(MiniPlayerCoverSpinDirection.Left) }
    val posterSpinAnim = remember { Animatable(1f) }
    val spinEnabled = fullscreenCoverSpinEnabled && !lightMode && track != null
    val mixSyncProgressState = rememberMixSyncedTransitionProgress(
        activeMix = activeMixVisual,
        currentTrackId = track?.id,
        isPlaying = player.isPlaying,
        enabled = mixTransitionAnimation && spinEnabled,
    )
    var isMixDrivenSpin by remember { mutableStateOf(false) }
    val latestCoverTransitionStyle by rememberUpdatedState(coverTransitionStyle)

    LaunchedEffect(track?.id, fullscreenCoverSpinEnabled, lightMode) {
        val newId = track?.id
        val newCover = track?.cover
        val newIndex = player.index
        val prevTrackId = lastTrackId
        if ((!fullscreenCoverSpinEnabled || lightMode) && coverSpinController.isInteracting) {
            coverSpinController.resetImmediate()
        }
        if (coverSpinController.consumeCommittedFromTrackId(prevTrackId)) {
            pendingPosterSpinDir = null
            lastTrackId = newId
            lastTrackIndex = newIndex
            outgoingCover = newCover
            incomingCover = newCover
            outgoingTrack = track
            incomingTrack = track
            isMixDrivenSpin = false
            posterSpinAnim.snapTo(1f)
            return@LaunchedEffect
        }
        val dir = resolveMiniPlayerCoverSpinDirection(
            prevTrackId = prevTrackId,
            nextTrackId = newId,
            prevIndex = lastTrackIndex,
            nextIndex = newIndex,
            queueIds = player.queue.map { it.id },
            explicitSwipeDir = pendingPosterSpinDir,
        )
        pendingPosterSpinDir = null
        val prevCover = if (posterSpinAnim.value >= 0.5f) incomingCover else outgoingCover
        val prevTrackDisplayed = if (posterSpinAnim.value >= 0.5f) incomingTrack else outgoingTrack
        lastTrackId = newId
        lastTrackIndex = newIndex
        if (dir != null && fullscreenCoverSpinEnabled && !lightMode) {
            outgoingCover = prevCover
            incomingCover = newCover
            outgoingTrack = prevTrackDisplayed
            incomingTrack = track
            activeSpinDir = dir
            val mixMatches = mixTransitionAnimation &&
                activeMixVisual != null &&
                !activeMixVisual.isLeadIn &&
                (activeMixVisual.incomingTrackId.isEmpty() || activeMixVisual.incomingTrackId == newId)
            val initialMixP = if (mixMatches) mixSyncProgressState.value else null
            if (initialMixP != null) {
                isMixDrivenSpin = true
                posterSpinAnim.snapTo(initialMixP)
            } else {
                isMixDrivenSpin = false
                posterSpinAnim.snapTo(0f)
                posterSpinAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = coverTransitionAutoAnimationSpec(latestCoverTransitionStyle),
                )
                outgoingTrack = track
            }
        } else {
            isMixDrivenSpin = false
            outgoingCover = newCover
            incomingCover = newCover
            outgoingTrack = track
            incomingTrack = track
            posterSpinAnim.snapTo(1f)
        }
    }

    LaunchedEffect(mixSyncProgressState.value) {
        val syncP = mixSyncProgressState.value
        if (syncP != null) {
            if (isMixDrivenSpin && !coverSpinController.isInteracting) {
                posterSpinAnim.snapTo(syncP)
                if (syncP >= 1f) {
                    isMixDrivenSpin = false
                    outgoingCover = incomingCover
                    outgoingTrack = incomingTrack
                }
            }
        } else if (isMixDrivenSpin) {
            isMixDrivenSpin = false
            if (posterSpinAnim.value < 0.999f) {
                posterSpinAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = coverTransitionAutoAnimationSpec(latestCoverTransitionStyle),
                )
            } else {
                posterSpinAnim.snapTo(1f)
            }
            outgoingCover = incomingCover
            outgoingTrack = incomingTrack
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

    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val roundBtnSize = if (posterSize < 380.dp) 54.dp else 64.dp
    val roundBtnIconSize = if (posterSize < 380.dp) 24.dp else 28.dp

    Column(
        modifier = modifier
            .width(posterSize)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Exit -> {
                                posterHovered = event.nextHoverState(posterHovered)
                            }
                            else -> Unit
                        }
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Cover square with hover controls overlay (unclipped outer container so lifted buttons can float cleanly)
        Box(
            modifier = Modifier
                .size(posterSize)
                .hoverable(coverInteraction)
                .then(
                    if (controlsBelowCover) {
                        Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = coverInteraction,
                                indication = null,
                                onClick = onTogglePlay,
                            )
                    } else {
                        Modifier
                    },
                )
                .interactiveCoverSpin(
                    enabled = spinEnabled,
                    controller = coverSpinController,
                    currentTrackId = track?.id,
                    currentCoverUrl = track?.cover,
                    prevCoverUrl = prevTrack?.cover,
                    nextCoverUrl = nextTrack?.cover,
                    canPrev = prevTrack != null,
                    canNext = nextTrack != null,
                    dragSpanPx = with(density) { (posterSize * 0.68f).coerceAtLeast(160.dp).toPx() },
                    onPrev = onPrevForce,
                    onNext = onNext,
                    allowMultiTurn = (coverTransitionStyle == CoverTransitionStyle.Spin),
                ),
        ) {
            // Layer A — Animated Cover Stage + Hover Scrim
            AnimatedCoverStage(
                style = if (spinEnabled) coverTransitionStyle else CoverTransitionStyle.Spin,
                progressProvider = {
                    val mixP = mixSyncProgressState.value
                    when {
                        coverSpinController.isInteracting -> coverSpinController.dragProgress
                        isMixDrivenSpin && mixP != null -> mixP
                        else -> posterSpinAnim.value
                    }
                },
                directionProvider = {
                    if (coverSpinController.isInteracting) {
                        coverSpinController.dragDirection
                    } else {
                        activeSpinDir
                    }
                },
                isInteractive = coverSpinController.isInteracting,
                outgoingCoverUrl = if (coverSpinController.isInteracting) {
                    coverSpinController.lockedOutgoingCoverUrl ?: track?.cover ?: incomingCover
                } else {
                    outgoingCover
                },
                incomingCoverUrl = if (coverSpinController.isInteracting) {
                    coverSpinController.previewCoverUrl
                } else {
                    incomingCover
                },
                prevNeighborCoverUrl = prevTrack?.cover,
                nextNeighborCoverUrl = nextTrack?.cover,
                size = posterSize,
                cornerRadius = 12.dp,
                requestPx = 600,
                baseScaleProvider = {
                    val mixP = mixSyncProgressState.value
                    val transitionProgress = when {
                        coverSpinController.isInteracting -> coverSpinController.dragProgress
                        isMixDrivenSpin && mixP != null -> mixP
                        else -> posterSpinAnim.value
                    }
                    dampBeatCoverScale(
                        beatScale = coverScaleProvider(),
                        style = if (spinEnabled) coverTransitionStyle else CoverTransitionStyle.Spin,
                        progress = transitionProgress,
                    )
                },
                shadowElevation = 24.dp,
                compact = false,
                modifier = Modifier.fillMaxSize(),
                overlayContent = if (!controlsBelowCover && overlayAlpha > 0.01f) {
                    {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.48f * overlayAlpha)),
                        )
                    }
                } else {
                    null
                },
            )

            // Layer B — Floating or Cover-Attached Overlay Buttons
            if (!controlsBelowCover && overlayAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (coverTransitionStyle != CoverTransitionStyle.Spin) {
                                val mixP = mixSyncProgressState.value
                                val progress = when {
                                    coverSpinController.isInteracting -> coverSpinController.dragProgress
                                    isMixDrivenSpin && mixP != null -> mixP
                                    else -> posterSpinAnim.value
                                }
                                val lift = computeInteractiveSpinButtonLift(progress)
                                val sc = 1f + 0.04f * lift
                                rotationY = 0f
                                scaleX = sc
                                scaleY = sc
                                translationY = (-8f * lift).dp.toPx()
                            } else if (coverSpinController.isInteracting) {
                                if (fullscreenCoverSpinAttachedControls) {
                                    val spinFrame = evaluateInteractiveCoverSpin(
                                        coverSpinController.dragProgress,
                                        coverSpinController.dragDirection,
                                    )
                                    val sc = coverScaleProvider() * spinFrame.scale
                                    rotationY = spinFrame.rotationYDeg
                                    scaleX = sc
                                    scaleY = sc
                                    translationY = 0f
                                    cameraDistance = 8.5f * this.density
                                } else {
                                    val lift = computeInteractiveSpinButtonLift(coverSpinController.dragProgress)
                                    val sc = 1f + 0.07f * lift
                                    rotationY = 0f
                                    scaleX = sc
                                    scaleY = sc
                                    translationY = (-12f * lift).dp.toPx()
                                }
                            } else {
                                val mixP = mixSyncProgressState.value
                                val progress = if (isMixDrivenSpin && mixP != null) mixP else posterSpinAnim.value
                                val t = computeFullscreenSpinControlsTransform(
                                    progress = progress,
                                    direction = activeSpinDir,
                                    attachedControls = fullscreenCoverSpinAttachedControls,
                                    coverScale = coverScaleProvider(),
                                )
                                rotationY = t.rotationYDeg
                                scaleX = t.scaleX
                                scaleY = t.scaleY
                                translationY = t.translationYDp.dp.toPx()
                                if (fullscreenCoverSpinAttachedControls) {
                                    cameraDistance = 8.5f * this.density
                                }
                            }
                            alpha = overlayAlpha
                        }
                        .padding(16.dp),
                ) {
                    // Top-left: Volume button with hover vertical slider popup
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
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
                        DisposableEffect(Unit) {
                            onDispose {
                                volumeIconHovered = false
                            }
                        }
                        PosterRoundButton(
                            icon = if (muted || volume <= 0.001f) YaIconId.VolumeOff else YaIconId.Volume,
                            size = roundBtnSize,
                            iconSize = roundBtnIconSize,
                            tint = if (showVolumePopup) Color.White else Color.White.copy(alpha = 0.72f),
                            onClick = onToggleMute,
                        )
                        YaAnchoredPopup(
                            expanded = showVolumePopup,
                            onDismissRequest = {
                                volumeIconHovered = false
                                volumePopupHovered = false
                                volumeDragging = false
                                showVolumePopup = false
                            },
                            preferAbove = false,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            gap = 6.dp,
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
                                    },
                            ) {
                                YaVerticalVolumeSlider(
                                    volume = volume,
                                    muted = muted,
                                    onVolumeChange = onVolumeChange,
                                    onToggleMute = onToggleMute,
                                    onDraggingChange = { volumeDragging = it },
                                )
                            }
                        }
                    }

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
                            onClick = {
                                pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Right
                                onPrev()
                            },
                        )
                        // Play/Pause primary circle
                        FullscreenPlayPauseButton(
                            isPlaying = player.isPlaying,
                            size = 68.dp,
                            iconSize = 32.dp,
                            onClick = onTogglePlay,
                        )
                        PosterRoundButton(
                            icon = YaIconId.NextSmall,
                            size = 44.dp,
                            iconSize = 20.dp,
                            tint = Color.White,
                            onClick = {
                                pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Left
                                onNext()
                            },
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
                                fullscreenPlayerSwitchLabel = if (onTryNewPlayer != null) strings.switchToNewFullscreenPlayer else null,
                                onToggleFullscreenPlayerVersion = onTryNewPlayer,
                            )
                        }
                    }

                    val overlayLyricsButtonEnabled = track != null &&
                        (hasAvailableLyricsContent(player.lyrics) || player.lyricsLoading || showLyricsSide)
                    PosterRoundButton(
                        icon = YaIconId.Lyrics,
                        size = roundBtnSize,
                        iconSize = roundBtnIconSize,
                        tint = if (showLyricsSide) Color.White else Color.White.copy(alpha = 0.72f),
                        onClick = onToggleLyrics,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enabled = overlayLyricsButtonEnabled,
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

        if (track != null && incomingTrack?.id == track.id && incomingTrack != track) {
            incomingTrack = track
            if (outgoingTrack?.id == track.id) {
                outgoingTrack = track
            }
        }
        val (lockedClassicTrack, lockedClassicPrev, lockedClassicNext) = rememberLockedInteractiveTracks(
            isInteracting = coverSpinController.isInteracting,
            track = track,
            prevTrack = prevTrack,
            nextTrack = nextTrack,
        )
        val classicTextOut = if (coverSpinController.isInteracting) lockedClassicTrack else outgoingTrack
        val classicTextIn = if (coverSpinController.isInteracting) {
            val preview = if (coverSpinController.dragDirection == MiniPlayerCoverSpinDirection.Left) {
                lockedClassicNext
            } else {
                lockedClassicPrev
            }
            preview ?: lockedClassicTrack
        } else {
            incomingTrack
        }

        AnimatedTrackTextStage(
            style = if (spinEnabled) coverTransitionStyle else CoverTransitionStyle.Spin,
            progressProvider = {
                val mixP = mixSyncProgressState.value
                when {
                    coverSpinController.isInteracting -> coverSpinController.dragProgress
                    isMixDrivenSpin && mixP != null -> mixP
                    else -> posterSpinAnim.value
                }
            },
            directionProvider = {
                if (coverSpinController.isInteracting) {
                    coverSpinController.dragDirection
                } else {
                    activeSpinDir
                }
            },
            outgoingTrack = classicTextOut,
            incomingTrack = classicTextIn,
            compact = false,
            contentAlignment = Alignment.Center,
        ) { displayTrack, layerInteractive ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Track title + explicit badge
                val titleInteraction = remember { MutableInteractionSource() }
                val titleHovered by titleInteraction.collectIsHoveredAsState()
                val hasAlbum = layerInteractive && !displayTrack?.albumId.isNullOrBlank()
                val hasBadges = displayTrack?.explicit == true ||
                    (displayTrack != null && displayTrack.id in LocalSloplessAiTrackIds.current)
                TrackTitleVersionRow(
                    modifier = Modifier.widthIn(max = posterSize),
                    spacing = 6.dp,
                    title = {
                        Text(
                            text = displayTrack?.title ?: "",
                            color = Color.White,
                            fontSize = typo.fontSizeLabelL,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = if (hasAlbum && titleHovered) TextDecoration.Underline else TextDecoration.None,
                            modifier = Modifier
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
                    },
                    version = if (displayTrack?.version?.isNotBlank() == true) {
                        {
                            Text(
                                text = displayTrack.version,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = typo.fontSizeLabelL,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        null
                    },
                    trailing = if (hasBadges && displayTrack != null) {
                        {
                            if (displayTrack.explicit) {
                                ExplicitMark(tint = Color.White.copy(alpha = 0.55f))
                            }
                            if (displayTrack.id in LocalSloplessAiTrackIds.current) {
                                AiBadge()
                            }
                        }
                    } else {
                        null
                    },
                )

                Spacer(Modifier.height(4.dp))

                // Artist links
                val artistAction = remember(displayTrack?.id, displayTrack?.artistList) {
                    resolveTrackArtistClick(displayTrack)
                }
                var artistPickerOpen by remember(displayTrack?.id) { mutableStateOf(false) }
                val artistInteraction = remember { MutableInteractionSource() }
                val artistHovered by artistInteraction.collectIsHoveredAsState()
                val artistClickable = layerInteractive && artistAction != ArtistClickAction.None
                Box {
                    Text(
                        text = displayTrack?.artists ?: "",
                        color = if (artistClickable && artistHovered) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.62f),
                        fontSize = typo.fontSizeLabelM,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(max = posterSize)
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
                    if (layerInteractive && artistAction is ArtistClickAction.ShowPicker) {
                        ArtistPickerMenu(
                            artists = artistAction.artists,
                            expanded = artistPickerOpen,
                            onDismiss = { artistPickerOpen = false },
                            onSelectArtist = onArtistClick,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        )
                    }
                }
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

        if (controlsBelowCover) {
            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp),
            ) {
                if (belowControlsAlpha > 0.01f) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = belowControlsAlpha
                                translationY = (-6).dp.toPx() * (1f - belowControlsAlpha)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Row 1 — Compact symmetric 2 + 1 + 2 transport
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        ) {
                            if (player.queue.size > 1 && !player.isWaveQueue) {
                                PosterRoundButton(
                                    icon = YaIconId.ShuffleSmall,
                                    size = 32.dp,
                                    iconSize = 16.dp,
                                    tint = if (player.shuffle) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                    onClick = onToggleShuffle,
                                    showBackground = false,
                                )
                            } else {
                                Spacer(Modifier.size(32.dp))
                            }
                            PosterRoundButton(
                                icon = YaIconId.PrevSmall,
                                size = 36.dp,
                                iconSize = 18.dp,
                                tint = Color.White,
                                onClick = {
                                    pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Right
                                    onPrev()
                                },
                                showBackground = false,
                            )
                            FullscreenPlayPauseButton(
                                isPlaying = player.isPlaying,
                                size = 44.dp,
                                iconSize = 20.dp,
                                onClick = onTogglePlay,
                            )
                            PosterRoundButton(
                                icon = YaIconId.NextSmall,
                                size = 36.dp,
                                iconSize = 18.dp,
                                tint = Color.White,
                                onClick = {
                                    pendingPosterSpinDir = MiniPlayerCoverSpinDirection.Left
                                    onNext()
                                },
                                showBackground = false,
                            )
                            PosterRoundButton(
                                icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
                                size = 32.dp,
                                iconSize = 16.dp,
                                tint = if (player.repeatMode != RepeatMode.Off) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                onClick = onCycleRepeat,
                                showBackground = false,
                            )
                        }

                        Spacer(Modifier.height(4.dp))

                        // Row 2 — Compact secondary actions + slim volume bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Box {
                                PosterRoundButton(
                                    icon = YaIconId.More,
                                    size = 30.dp,
                                    iconSize = 16.dp,
                                    tint = if (trackMenuOpen) Color.White else Color.White.copy(alpha = 0.72f),
                                    onClick = { if (track != null) trackMenuOpen = true },
                                    showBackground = false,
                                )
                                if (track != null && trackMenuCallbacks != null) {
                                    TrackDropdownMenu(
                                        track = track,
                                        expanded = trackMenuOpen,
                                        onDismiss = { trackMenuOpen = false },
                                        callbacks = trackMenuCallbacks,
                                        preferAbove = true,
                                        horizontalAlignment = Alignment.Start,
                                        fullscreenPlayerSwitchLabel = if (onTryNewPlayer != null) strings.switchToNewFullscreenPlayer else null,
                                        onToggleFullscreenPlayerVersion = onTryNewPlayer,
                                    )
                                }
                            }
                            val belowLyricsButtonEnabled = track != null &&
                                (hasAvailableLyricsContent(player.lyrics) || player.lyricsLoading || showLyricsSide)
                            PosterRoundButton(
                                icon = YaIconId.Lyrics,
                                size = 30.dp,
                                iconSize = 16.dp,
                                tint = if (showLyricsSide) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                onClick = onToggleLyrics,
                                showBackground = false,
                                enabled = belowLyricsButtonEnabled,
                            )
                            PosterRoundButton(
                                icon = YaIconId.Queue,
                                size = 30.dp,
                                iconSize = 16.dp,
                                tint = if (player.sidePanel == PlayerSidePanel.Queue) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                onClick = onToggleQueue,
                                showBackground = false,
                            )
                            PosterRoundButton(
                                icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                size = 30.dp,
                                iconSize = 16.dp,
                                tint = if (isLiked) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.72f),
                                onClick = onToggleLike,
                                showBackground = false,
                            )
                            Spacer(Modifier.width(6.dp))
                            FullscreenVolumeBar(
                                volume = volume,
                                muted = muted,
                                onVolumeChange = onVolumeChange,
                                onToggleMute = onToggleMute,
                                onDraggingChange = { belowVolumeDragging = it },
                                onHoveredChange = { belowVolumeHovered = it },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenPlayPauseButton(
    isPlaying: Boolean,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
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
        modifier = modifier
            .size(size)
            .scale(playScale)
            .clip(CircleShape)
            .background(playBg)
            .hoverable(playInteraction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = playInteraction, indication = null, onClick = onClick),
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
            label = "fullscreenPlayPauseIcon",
        ) { playing ->
            YaIcon(
                icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                size = iconSize,
                tint = colors.controlsColorPrimaryOnDefaultEnabled,
            )
        }
    }
}

@Composable
private fun FullscreenVolumeBar(
    volume: Float,
    muted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onDraggingChange: (Boolean) -> Unit = {},
    onHoveredChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val accentColor = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragVolume by remember { mutableStateOf<Float?>(null) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val currentOnHoveredChange by rememberUpdatedState(onHoveredChange)
    val active = hovered || dragging
    val displayVolume = (dragVolume ?: if (muted) 0f else volume).coerceIn(0f, 1f)

    val trackHeight by animateDpAsState(
        targetValue = if (active) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 140),
    )

    val fillColorState = animateColorAsState(
        targetValue = if (active) accentColor else Color.White.copy(alpha = 0.85f),
        animationSpec = tween(durationMillis = 140),
    )

    val muteInteraction = remember { MutableInteractionSource() }
    val muteHovered by muteInteraction.collectIsHoveredAsState()
    val muteBg by animateColorAsState(
        targetValue = if (muteHovered) Color.White.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(durationMillis = 140),
    )
    val anyHovered = hovered || muteHovered

    LaunchedEffect(dragging) {
        currentOnDraggingChange(dragging)
    }
    LaunchedEffect(anyHovered) {
        currentOnHoveredChange(anyHovered)
    }
    DisposableEffect(Unit) {
        onDispose {
            currentOnDraggingChange(false)
            currentOnHoveredChange(false)
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(muteBg)
                .hoverable(muteInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = muteInteraction,
                    indication = null,
                    onClick = onToggleMute,
                ),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = if (muted || displayVolume <= 0.001f) YaIconId.VolumeOff else YaIconId.Volume,
                size = 16.dp,
                tint = if (muteHovered) Color.White else Color.White.copy(alpha = 0.72f),
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(20.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        currentOnVolumeChange((offset.x / barWidthPx).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    try {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                dragVolume = frac
                                currentOnVolumeChange(frac)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                                dragVolume = frac
                                currentOnVolumeChange(frac)
                            },
                            onDragEnd = {
                                dragging = false
                                dragVolume = null
                            },
                            onDragCancel = {
                                dragging = false
                                dragVolume = null
                            },
                        )
                    } finally {
                        dragging = false
                        dragVolume = null
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            if (displayVolume > 0f) {
                                drawRect(
                                    color = fillColorState.value,
                                    size = Size(size.width * displayVolume, size.height),
                                )
                            }
                        },
                )
            }
        }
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
                val thumbHalfPx = with(density) { 5.dp.toPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            val thumbX = (barWidthPx * progressProvider().coerceIn(0f, 1f) - thumbHalfPx)
                                .coerceIn(0f, (barWidthPx - thumbHalfPx * 2f).coerceAtLeast(0f))
                            IntOffset(thumbX.roundToInt(), 0)
                        }
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(fillColorState.value),
                )
            }
        }

        val timeFontSize = typo.fontSizeLabelXs
        val timeColor = Color.White.copy(alpha = 0.65f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(timesAlpha),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SeekBarPositionText(
                positionSecProvider = positionSecProvider,
                color = timeColor,
                fontSize = timeFontSize,
            )
            Text(
                text = Fmt.mmss(durationSec),
                color = timeColor,
                fontSize = timeFontSize,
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
    edgeBlur: Boolean = false,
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
            val listState = rememberLazyListState()
            val density = LocalDensity.current
            val topFadePx = with(density) { 28.dp.toPx() }
            val bottomFadePx = with(density) { 32.dp.toPx() }
            val queueBlurFactors by remember(listState, topFadePx, bottomFadePx) {
                derivedStateOf {
                    val layoutInfo = listState.layoutInfo
                    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()
                    val lastOverflowPx = if (lastVisible != null) {
                        (lastVisible.offset + lastVisible.size - layoutInfo.viewportEndOffset).coerceAtLeast(0)
                    } else {
                        0
                    }
                    computeQueueEdgeBlurFactors(
                        firstVisibleItemIndex = listState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                        canScrollForward = listState.canScrollForward,
                        lastVisibleItemIndex = lastVisible?.index,
                        lastVisibleItemBottomOverflowPx = lastOverflowPx,
                        totalItemsCount = layoutInfo.totalItemsCount,
                        topFadePx = topFadePx,
                        bottomFadePx = bottomFadePx,
                    )
                }
            }
            val (topBlurFactor, bottomBlurFactor) = queueBlurFactors
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .progressiveEdgeBlur(
                        topHeight = 28.dp,
                        bottomHeight = 32.dp,
                        topMaxRadius = 16.dp * topBlurFactor,
                        bottomMaxRadius = 16.dp * bottomBlurFactor,
                        enabled = edgeBlur && !LocalLightMode.current && (topBlurFactor > 0.01f || bottomBlurFactor > 0.01f),
                    ),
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
    edgeBlur: Boolean = false,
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
            .progressiveEdgeBlur(
                topHeight = 28.dp,
                bottomHeight = 32.dp,
                topMaxRadius = 16.dp,
                bottomMaxRadius = 16.dp,
                enabled = edgeBlur && !LocalLightMode.current,
            )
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
        val textMeasurer = rememberTextMeasurer()
        val lyricTextStyle = LocalTextStyle.current.copy(
            lineBreak = LineBreak.Heading,
            hyphens = Hyphens.None,
        )
        val topInset = if (compact) (maxHeight * 0.42f).coerceAtLeast(48.dp) else (maxHeight * 0.50f).coerceAtLeast(80.dp)
        val bottomInset = if (compact) (maxHeight * 0.42f).coerceAtLeast(48.dp) else (maxHeight * 0.50f).coerceAtLeast(80.dp)
        val horizontalPad = if (compact) 16.dp else 20.dp
        val activeLineScale = if (compact) 1.04f else 1.06f
        val availLineWidthPx = with(density) { (maxWidth - horizontalPad * 2).toPx().coerceAtLeast(1f) }
        val edgeFadeHeight = if (compact) 28.dp else 36.dp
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
                        style = lyricTextStyle,
                    )
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = topInset, bottom = bottomInset, start = horizontalPad, end = horizontalPad),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val fadePx = edgeFadeHeight.toPx().coerceAtMost(size.height / 2f)
                            if (fadePx > 0f && size.height > 0f) {
                                val topStop = (fadePx / size.height).coerceIn(0f, 0.5f)
                                val bottomStop = (1f - fadePx / size.height).coerceIn(0.5f, 1f)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        topStop to Color.White,
                                        bottomStop to Color.White,
                                        1f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                        },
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
                                    style = lyricTextStyle,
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
                                val lineFontSizeSp = remember(line, lyricFontSize, availLineWidthPx, typo.headlineFontFamily, activeLineScale, density.fontScale) {
                                    computeWordSafeLyricFontSizeSp(
                                        line = line,
                                        baseFontSizeSp = lyricFontSize.value,
                                        availWidthPx = availLineWidthPx,
                                        fontFamily = typo.headlineFontFamily,
                                        textMeasurer = textMeasurer,
                                        activeScale = activeLineScale,
                                    )
                                }
                                Text(
                                    text = line,
                                    fontFamily = typo.headlineFontFamily,
                                    fontSize = lineFontSizeSp.sp,
                                    lineHeight = (lineFontSizeSp * 1.24f).sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF2F2F2).copy(alpha = 0.88f),
                                    textAlign = TextAlign.Center,
                                    style = lyricTextStyle,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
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
                            targetValue = if (isActive) activeLineScale else 1.0f,
                            animationSpec = tween(durationMillis = 280),
                        )
                        val lineFontSizeSp = remember(line.text, lyricFontSize, availLineWidthPx, typo.headlineFontFamily, activeLineScale, density.fontScale) {
                            computeWordSafeLyricFontSizeSp(
                                line = line.text,
                                baseFontSizeSp = lyricFontSize.value,
                                availWidthPx = availLineWidthPx,
                                fontFamily = typo.headlineFontFamily,
                                textMeasurer = textMeasurer,
                                activeScale = activeLineScale,
                            )
                        }
                        val lineClickInteraction = remember { MutableInteractionSource() }

                        Text(
                            text = line.text,
                            fontFamily = typo.headlineFontFamily,
                            fontSize = lineFontSizeSp.sp,
                            lineHeight = (lineFontSizeSp * 1.24f).sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF2F2F2).copy(alpha = animatedAlpha),
                            textAlign = TextAlign.Center,
                            style = lyricTextStyle,
                            modifier = Modifier
                                .fillMaxWidth()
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
    }
}

@Composable
private fun LyricsCreditsFooter(
    writers: String,
    source: String,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val creditTextStyle = LocalTextStyle.current.copy(
        lineBreak = LineBreak.Heading,
        hyphens = Hyphens.None,
    )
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
                style = creditTextStyle,
            )
        }
        if (source.isNotBlank()) {
            Text(
                text = strings.sourceLabel(source),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                style = creditTextStyle,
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
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val effectiveHovered = enabled && hovered

    val bg by animateColorAsState(
        targetValue = if (effectiveHovered) Color(0x99333333) else Color(0x991A1A1A),
        animationSpec = tween(durationMillis = 140),
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(if (showBackground) Modifier.background(bg) else Modifier)
            .then(
                if (enabled) {
                    Modifier
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = when {
                !enabled -> tint.copy(alpha = 0.28f)
                effectiveHovered -> Color.White
                else -> tint
            },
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

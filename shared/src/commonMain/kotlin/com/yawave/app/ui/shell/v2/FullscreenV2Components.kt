package com.yawave.app.ui.shell.v2

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.audio.DjTelemetryBus
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.TrackAudioProfile
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LocalSloplessAiArtistIds
import com.yawave.app.ui.components.LocalSloplessAiTrackIds
import com.yawave.app.ui.components.LocalSloplessHideFromLists
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.isTrackHiddenBySlopless
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LyricsPhase
import com.yawave.app.ui.shell.computeLyricsSyncState
import com.yawave.app.ui.shell.computeWordSafeLyricFontSizeSp
import com.yawave.app.ui.shell.hasAvailableLyricsContent
import com.yawave.app.ui.shell.hasSyncedLyrics
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// 1. Frosted-Glass Primitives
// ---------------------------------------------------------------------------

/**
 * Adaptive frosted-glass container with a 1dp vertical highlight gradient border
 * (brighter at top edge for tactile glass depth).
 */
@Composable
fun V2GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    isDarkStage: Boolean = true,
    highlighted: Boolean = false,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val fillColor = when {
        highlighted && isDarkStage -> lerp(Color.White.copy(alpha = 0.14f), accentColor.copy(alpha = 0.28f), 0.55f)
        highlighted -> lerp(Color.Black.copy(alpha = 0.08f), accentColor.copy(alpha = 0.20f), 0.55f)
        isDarkStage -> Color.White.copy(alpha = 0.11f)
        else -> Color.Black.copy(alpha = 0.06f)
    }
    val borderBrush = remember(isDarkStage, highlighted, accentColor) {
        if (isDarkStage) {
            val top = if (highlighted) accentColor.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.26f)
            val bot = if (highlighted) accentColor.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f)
            Brush.verticalGradient(listOf(top, bot))
        } else {
            val top = if (highlighted) accentColor.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.14f)
            val bot = if (highlighted) accentColor.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.04f)
            Brush.verticalGradient(listOf(top, bot))
        }
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor)
            .border(width = 1.dp, brush = borderBrush, shape = shape),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Frosted-glass capsule button with press-scale spring (`0.94f`) and hover highlight.
 */
@Composable
fun V2GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    isDarkStage: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "v2PillScale",
    )
    val hoverOverlayAlpha by animateFloatAsState(
        targetValue = if (isHovered && enabled) 0.08f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "v2PillHover",
    )
    val shape = RoundedCornerShape(999.dp)

    V2GlassSurface(
        shape = shape,
        isDarkStage = isDarkStage,
        highlighted = active,
        accentColor = accentColor,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .hoverable(interactionSource)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
    ) {
        if (hoverOverlayAlpha > 0.001f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background((if (isDarkStage) Color.White else Color.Black).copy(alpha = hoverOverlayAlpha)),
            )
        }
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

/**
 * Circular frosted-glass icon button using [YaIconId] with press-scale spring (`0.94f`).
 */
@Composable
fun V2GlassIconButton(
    onClick: () -> Unit,
    icon: YaIconId,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp,
    enabled: Boolean = true,
    active: Boolean = false,
    isDarkStage: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    tint: Color = if (active) {
        accentColor
    } else if (isDarkStage) {
        Color.White.copy(alpha = 0.92f)
    } else {
        Color(0xFF1D1D1F)
    },
) {
    V2GlassIconButton(
        onClick = onClick,
        modifier = modifier,
        size = size,
        enabled = enabled,
        active = active,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
    ) {
        YaIcon(
            icon = icon,
            size = iconSize,
            tint = tint,
            contentDescription = contentDescription,
        )
    }
}

/**
 * Slot-based circular frosted-glass icon button for custom vector icons.
 */
@Composable
fun V2GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    active: Boolean = false,
    isDarkStage: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "v2IconBtnScale",
    )
    val hoverOverlayAlpha by animateFloatAsState(
        targetValue = if (isHovered && enabled) 0.09f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "v2IconBtnHover",
    )

    V2GlassSurface(
        shape = CircleShape,
        isDarkStage = isDarkStage,
        highlighted = active,
        accentColor = accentColor,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.42f
            }
            .hoverable(interactionSource)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
    ) {
        if (hoverOverlayAlpha > 0.001f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background((if (isDarkStage) Color.White else Color.Black).copy(alpha = hoverOverlayAlpha)),
            )
        }
        content()
    }
}

// ---------------------------------------------------------------------------
// 2. Waveform & Capsule Seekbar
// ---------------------------------------------------------------------------

/**
 * Adaptive V2 seekbar:
 * - [FullscreenV2FxMode.Calm]: sleek minimal capsule track (`4.dp` -> `8.dp` on hover/drag)
 *   with glowing accent fill, hover/drag thumb dot, and DJ transition marker dot.
 * - [FullscreenV2FxMode.Wave] & [FullscreenV2FxMode.Stage]: interactive [barCount]-bar
 *   waveform sampled from [TrackAudioProfile] via [sampleV2WaveformBars], with floating
 *   frosted time preview pill during scrub and vertical DJ transition cue line.
 */
@Composable
fun V2WaveformSeekBar(
    positionSec: Float,
    durationSec: Float,
    audioProfile: TrackAudioProfile?,
    trackId: String,
    fxMode: FullscreenV2FxMode,
    accentColor: Color,
    transitionStartFraction: Float? = null,
    isPlaying: Boolean = false,
    beatLevel: Float = 0f,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    barCount: Int = 56,
    isDarkStage: Boolean = true,
    showRemainingTime: Boolean = true,
    beatLevelProvider: () -> Float = { beatLevel },
) {
    val safeDuration = durationSec.coerceAtLeast(0f)
    val liveFraction = if (safeDuration > 0f) (positionSec / safeDuration).coerceIn(0f, 1f) else 0f

    var isScrubbing by remember(trackId) { mutableStateOf(false) }
    var scrubFraction by remember(trackId) { mutableFloatStateOf(liveFraction) }
    var trackWidthPx by remember { mutableIntStateOf(0) }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentSafeDuration by rememberUpdatedState(safeDuration)

    val displayFraction = if (isScrubbing) scrubFraction else liveFraction
    val displaySec = displayFraction * safeDuration
    val remainingSec = (safeDuration - displaySec).coerceAtLeast(0f)

    val waveformBars = remember(audioProfile, barCount, trackId) {
        sampleV2WaveformBars(
            profile = audioProfile,
            barCount = barCount,
            trackSeed = trackId,
        )
    }

    val isWaveform = fxMode != FullscreenV2FxMode.Calm
    val capsuleHeight by animateDpAsState(
        targetValue = if (isHovered || isScrubbing) 8.dp else 4.dp,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "v2CapsuleHeight",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = if (isHovered || isScrubbing) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "v2ThumbAlpha",
    )

    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.66f else 0.58f)
    val trackUnplayedColor = inkPrimary.copy(alpha = if (isDarkStage) 0.24f else 0.18f)
    val density = LocalDensity.current

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isWaveform) 42.dp else 24.dp)
                .hoverable(interactionSource)
                .pointerHoverIcon(if (safeDuration > 0f) PointerIcon.Hand else PointerIcon.Default)
                .onSizeChanged { trackWidthPx = it.width }
                .pointerInput(trackId, safeDuration > 0f) {
                    if (safeDuration <= 0f) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        isScrubbing = true
                        try {
                            scrubFraction = (down.position.x / width).coerceIn(0f, 1f)
                            down.consume()

                            val pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                scrubFraction = (change.position.x / width).coerceIn(0f, 1f)
                                change.consume()
                            }
                        } finally {
                            isScrubbing = false
                        }
                        val targetSec = scrubFraction * currentSafeDuration
                        currentOnSeek(targetSec)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (isWaveform) {
                Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 3.dp)) {
                    val w = size.width
                    val h = size.height
                    val count = waveformBars.size
                    if (w <= 1f || h <= 1f || count <= 0) return@Canvas

                    val slotW = w / count.toFloat()
                    val barW = (slotW * 0.56f).coerceIn(1.8.dp.toPx(), 4.dp.toPx())
                    val radius = CornerRadius(barW * 0.5f, barW * 0.5f)
                    val playheadX = w * displayFraction
                    val activeBarIndex = (displayFraction * count).toInt().coerceIn(0, count - 1)
                    val stageBoost = if (fxMode == FullscreenV2FxMode.Stage && isPlaying) {
                        beatLevelProvider().coerceIn(0f, 1f)
                    } else {
                        0f
                    }

                    for (i in 0 until count) {
                        val barCenterX = (i + 0.5f) * slotW
                        var barNorm = waveformBars[i]
                        if (stageBoost > 0.01f) {
                            val dist = abs(i - activeBarIndex)
                            if (dist <= 2) {
                                val falloff = 1f - dist * 0.34f
                                barNorm = (barNorm + stageBoost * 0.24f * falloff).coerceAtMost(1f)
                            }
                        }
                        val barH = (h * barNorm).coerceAtLeast(3.dp.toPx())
                        val top = (h - barH) * 0.5f
                        val isPlayed = barCenterX <= playheadX
                        val barColor = when {
                            i == activeBarIndex && isScrubbing -> lerp(accentColor, Color.White, 0.35f)
                            isPlayed -> accentColor
                            else -> trackUnplayedColor
                        }
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(barCenterX - barW * 0.5f, top),
                            size = Size(barW, barH),
                            cornerRadius = radius,
                        )
                    }

                    // DJ transition vertical cue line
                    val cueFrac = transitionStartFraction?.takeIf { it.isFinite() && it in 0.01f..0.99f }
                    if (cueFrac != null) {
                        val cueX = w * cueFrac
                        val cueColor = lerp(accentColor, Color.White, 0.45f)
                        drawLine(
                            color = cueColor.copy(alpha = 0.85f),
                            start = Offset(cueX, 0f),
                            end = Offset(cueX, h),
                            strokeWidth = 1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawCircle(
                            color = cueColor,
                            radius = 2.6.dp.toPx(),
                            center = Offset(cueX, 2.dp.toPx()),
                        )
                    }
                }
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val cy = size.height * 0.5f
                    val trackH = capsuleHeight.toPx()
                    val halfH = trackH * 0.5f
                    val corner = CornerRadius(halfH, halfH)

                    // Background track
                    drawRoundRect(
                        color = trackUnplayedColor,
                        topLeft = Offset(0f, cy - halfH),
                        size = Size(w, trackH),
                        cornerRadius = corner,
                    )

                    // Active glowing fill
                    val activeW = (w * displayFraction).coerceIn(0f, w)
                    if (activeW > 0.5f) {
                        drawRoundRect(
                            color = accentColor.copy(alpha = 0.28f),
                            topLeft = Offset(0f, cy - halfH - 2.dp.toPx()),
                            size = Size(activeW, trackH + 4.dp.toPx()),
                            cornerRadius = CornerRadius(halfH + 2.dp.toPx(), halfH + 2.dp.toPx()),
                        )
                        drawRoundRect(
                            color = accentColor,
                            topLeft = Offset(0f, cy - halfH),
                            size = Size(activeW, trackH),
                            cornerRadius = corner,
                        )
                    }

                    // DJ transition marker dot
                    val cueFrac = transitionStartFraction?.takeIf { it.isFinite() && it in 0.01f..0.99f }
                    if (cueFrac != null) {
                        drawCircle(
                            color = lerp(accentColor, Color.White, 0.55f),
                            radius = (trackH * 0.58f).coerceAtLeast(3.dp.toPx()),
                            center = Offset(w * cueFrac, cy),
                        )
                    }

                    // Thumb dot on hover/drag
                    if (thumbAlpha > 0.01f) {
                        val thumbColor = if (isDarkStage) Color.White else Color(0xFF141416)
                        drawCircle(
                            color = thumbColor.copy(alpha = thumbAlpha),
                            radius = 6.dp.toPx(),
                            center = Offset(activeW.coerceIn(6.dp.toPx(), (w - 6.dp.toPx()).coerceAtLeast(6.dp.toPx())), cy),
                        )
                    }
                }
            }

            // Floating frosted time preview pill above cursor/finger while scrubbing
            if (isScrubbing && trackWidthPx > 0) {
                val pillHalfWidthPx = with(density) { 28.dp.toPx() }
                val rawX = trackWidthPx * scrubFraction
                val clampedX = (rawX - pillHalfWidthPx).coerceIn(0f, (trackWidthPx - pillHalfWidthPx * 2f).coerceAtLeast(0f))
                val liftPx = with(density) { (if (isWaveform) -36.dp else -28.dp).toPx() }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(clampedX.roundToInt(), liftPx.roundToInt()) },
                ) {
                    V2GlassSurface(
                        shape = RoundedCornerShape(999.dp),
                        isDarkStage = isDarkStage,
                        highlighted = true,
                        accentColor = accentColor,
                    ) {
                        Text(
                            text = Fmt.mmss(displaySec),
                            color = inkPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = Fmt.mmss(displaySec),
                color = inkMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                text = if (showRemainingTime && safeDuration > 0f) {
                    "-${Fmt.mmss(remainingSec)}"
                } else {
                    Fmt.mmss(safeDuration)
                },
                color = inkMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 3. Studio Customization Popover & Inline Top Mode Chips
// ---------------------------------------------------------------------------

/**
 * Frosted glass customization popover with segmented pills for all 5 V2 settings.
 */
@Composable
fun V2StudioCustomizationPopover(
    settings: FullscreenV2Settings,
    onSettingsChange: (FullscreenV2Settings) -> Unit,
    onDismiss: () -> Unit,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    isDarkStage: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)

    V2GlassSurface(
        shape = RoundedCornerShape(22.dp),
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        contentAlignment = Alignment.TopStart,
        modifier = modifier
            .widthIn(min = 276.dp, max = 340.dp)
            .background(
                color = if (isDarkStage) Color(0xCC12141A) else Color(0xE6F7F8FC),
                shape = RoundedCornerShape(22.dp),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.fsV2StudioTitle,
                    color = inkPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                V2GlassIconButton(
                    onClick = onDismiss,
                    icon = YaIconId.CloseSmall,
                    contentDescription = strings.close,
                    size = 30.dp,
                    iconSize = 14.dp,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                )
            }

            V2SegmentedSettingRow(
                label = strings.fsV2StageStyle,
                options = listOf(
                    FullscreenV2StageStyle.FluidGlass to strings.fsV2StageFluidGlass,
                    FullscreenV2StageStyle.Cinematic to strings.fsV2StageCinematic,
                ),
                selected = settings.stageStyle,
                onSelect = { onSettingsChange(settings.copy(stageStyle = it)) },
                accentColor = accentColor,
                isDarkStage = isDarkStage,
            )

            V2SegmentedSettingRow(
                label = strings.fsV2FxMode,
                options = listOf(
                    FullscreenV2FxMode.Calm to strings.fsV2FxCalm,
                    FullscreenV2FxMode.Wave to strings.fsV2FxWave,
                    FullscreenV2FxMode.Stage to strings.fsV2FxStage,
                ),
                selected = settings.fxMode,
                onSelect = { onSettingsChange(settings.copy(fxMode = it)) },
                accentColor = accentColor,
                isDarkStage = isDarkStage,
            )

            V2SegmentedSettingRow(
                label = strings.fsV2DockDensity,
                options = listOf(
                    FullscreenV2DockDensity.Minimal to strings.fsV2DockMinimal,
                    FullscreenV2DockDensity.Balanced to strings.fsV2DockBalanced,
                    FullscreenV2DockDensity.Rich to strings.fsV2DockRich,
                ),
                selected = settings.dockDensity,
                onSelect = { onSettingsChange(settings.copy(dockDensity = it)) },
                accentColor = accentColor,
                isDarkStage = isDarkStage,
            )

            V2SegmentedSettingRow(
                label = strings.fsV2PanelLayout,
                options = listOf(
                    FullscreenV2PanelLayout.CenterStage to strings.fsV2LayoutCenter,
                    FullscreenV2PanelLayout.Split to strings.fsV2LayoutSplit,
                    FullscreenV2PanelLayout.Sheet to strings.fsV2LayoutSheet,
                ),
                selected = settings.panelLayout,
                onSelect = { onSettingsChange(settings.copy(panelLayout = it)) },
                accentColor = accentColor,
                isDarkStage = isDarkStage,
            )

            V2SegmentedSettingRow(
                label = strings.fsV2SwitcherStyle,
                options = listOf(
                    FullscreenV2SwitcherStyle.Popover to strings.fsV2SwitcherPopover,
                    FullscreenV2SwitcherStyle.TopChips to strings.fsV2SwitcherTopChips,
                ),
                selected = settings.switcherStyle,
                onSelect = { onSettingsChange(settings.copy(switcherStyle = it)) },
                accentColor = accentColor,
                isDarkStage = isDarkStage,
            )
        }
    }
}

@Composable
private fun <T> V2SegmentedSettingRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    accentColor: Color,
    isDarkStage: Boolean,
) {
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.65f else 0.56f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            color = inkMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isDarkStage) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEach { (value, title) ->
                val isSelected = value == selected
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        accentColor.copy(alpha = if (isDarkStage) 0.34f else 0.22f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = tween(durationMillis = 180),
                    label = "v2SegmentBg",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) inkPrimary else inkMuted,
                    animationSpec = tween(durationMillis = 180),
                    label = "v2SegmentText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(bgColor)
                        .then(
                            if (isSelected) {
                                Modifier.border(
                                    width = 1.dp,
                                    color = accentColor.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(9.dp),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 6.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        color = textColor,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Ultra-compact inline frosted glass chips showing current StageStyle, FxMode,
 * DockDensity, and PanelLayout (1 tap cycles each mode), plus a compact button
 * to switch back to the Popover style.
 */
@Composable
fun V2TopModeChipsRow(
    settings: FullscreenV2Settings,
    onSettingsChange: (FullscreenV2Settings) -> Unit,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    isDarkStage: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)

    val stageLabel = when (settings.stageStyle) {
        FullscreenV2StageStyle.FluidGlass -> strings.fsV2StageFluidGlass
        FullscreenV2StageStyle.Cinematic -> strings.fsV2StageCinematic
    }
    val fxLabel = when (settings.fxMode) {
        FullscreenV2FxMode.Calm -> strings.fsV2FxCalm
        FullscreenV2FxMode.Wave -> strings.fsV2FxWave
        FullscreenV2FxMode.Stage -> strings.fsV2FxStage
    }
    val dockLabel = when (settings.dockDensity) {
        FullscreenV2DockDensity.Minimal -> strings.fsV2DockMinimal
        FullscreenV2DockDensity.Balanced -> strings.fsV2DockBalanced
        FullscreenV2DockDensity.Rich -> strings.fsV2DockRich
    }
    val layoutLabel = when (settings.panelLayout) {
        FullscreenV2PanelLayout.CenterStage -> strings.fsV2LayoutCenter
        FullscreenV2PanelLayout.Split -> strings.fsV2LayoutSplit
        FullscreenV2PanelLayout.Sheet -> strings.fsV2LayoutSheet
    }

    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        V2CompactModeChip(
            text = stageLabel,
            active = settings.stageStyle == FullscreenV2StageStyle.Cinematic,
            accentColor = accentColor,
            isDarkStage = isDarkStage,
            inkPrimary = inkPrimary,
            onClick = { onSettingsChange(settings.copy(stageStyle = settings.stageStyle.next())) },
        )
        V2CompactModeChip(
            text = fxLabel,
            active = settings.fxMode == FullscreenV2FxMode.Stage,
            accentColor = accentColor,
            isDarkStage = isDarkStage,
            inkPrimary = inkPrimary,
            onClick = { onSettingsChange(settings.copy(fxMode = settings.fxMode.next())) },
        )
        V2CompactModeChip(
            text = dockLabel,
            active = settings.dockDensity == FullscreenV2DockDensity.Rich,
            accentColor = accentColor,
            isDarkStage = isDarkStage,
            inkPrimary = inkPrimary,
            onClick = { onSettingsChange(settings.copy(dockDensity = settings.dockDensity.next())) },
        )
        V2CompactModeChip(
            text = layoutLabel,
            active = settings.panelLayout != FullscreenV2PanelLayout.CenterStage,
            accentColor = accentColor,
            isDarkStage = isDarkStage,
            inkPrimary = inkPrimary,
            onClick = { onSettingsChange(settings.copy(panelLayout = settings.panelLayout.next())) },
        )
        V2GlassIconButton(
            onClick = {
                onSettingsChange(settings.copy(switcherStyle = FullscreenV2SwitcherStyle.Popover))
            },
            icon = YaIconId.Settings,
            contentDescription = strings.fsV2SwitcherPopover,
            size = 30.dp,
            iconSize = 14.dp,
            isDarkStage = isDarkStage,
            accentColor = accentColor,
        )
    }
}

@Composable
private fun V2CompactModeChip(
    text: String,
    active: Boolean,
    accentColor: Color,
    isDarkStage: Boolean,
    inkPrimary: Color,
    onClick: () -> Unit,
) {
    V2GlassPillButton(
        onClick = onClick,
        active = active,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            color = inkPrimary.copy(alpha = if (active) 1f else 0.86f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// 4. Up Next Pill
// ---------------------------------------------------------------------------

/**
 * Compact frosted glass pill displaying mini rounded cover, "Up Next" label,
 * and next track title/artist. Clicking opens the Queue drawer/sheet.
 */
@Composable
fun V2UpNextPill(
    nextTrack: Track?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDarkStage: Boolean = true,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
) {
    if (nextTrack == null) return
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.68f else 0.60f)

    V2GlassPillButton(
        onClick = onClick,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        contentPadding = PaddingValues(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        modifier = modifier,
    ) {
        CoverImage(
            url = nextTrack.cover,
            size = 28.dp,
            cornerRadius = 7.dp,
            requestPx = 100,
        )
        Column(
            modifier = Modifier.widthIn(max = 180.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = strings.fsV2UpNext.uppercase(),
                color = accentColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
            Text(
                text = if (nextTrack.artists.isNotBlank()) {
                    "${nextTrack.title} • ${nextTrack.artists}"
                } else {
                    nextTrack.title
                },
                color = inkPrimary.copy(alpha = 0.92f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        YaIcon(
            icon = YaIconId.ArrowRightSmall,
            size = 12.dp,
            tint = inkMuted,
        )
    }
}

// ---------------------------------------------------------------------------
// 5. BPM & DJ Telemetry Badge
// ---------------------------------------------------------------------------

/**
 * Observes [DjTelemetryBus] at ~15fps only while [visible] is true.
 * Renders a frosted live BPM pill, beat-phase pulsing dot, and active DJ transition label.
 */
@Composable
fun V2BpmTelemetryBadge(
    visible: Boolean,
    isPlaying: Boolean,
    accentColor: Color,
    fallbackBpm: Float? = null,
    isDarkStage: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val lightMode = LocalLightMode.current

    var detectedBpm by remember { mutableFloatStateOf(0f) }
    var beatPhase by remember { mutableFloatStateOf(0f) }
    var transitionActive by remember { mutableStateOf(false) }
    var activeStyle by remember { mutableStateOf<DjTransitionStyle?>(null) }

    LaunchedEffect(visible, isPlaying, lightMode) {
        if (!visible) return@LaunchedEffect
        while (true) {
            val liveBpm = if (DjTelemetryBus.bpmConfidence >= 0.25f) DjTelemetryBus.detectedBpm else 0f
            detectedBpm = liveBpm
            beatPhase = DjTelemetryBus.beatPhase01
            transitionActive = DjTelemetryBus.isTransitionActive
            activeStyle = DjTelemetryBus.activeStyle
            if (lightMode || !isPlaying) {
                delay(250L)
            } else {
                delay(66L) // ~15fps
            }
        }
    }

    val effectiveBpm = when {
        detectedBpm in 40f..240f -> detectedBpm.roundToInt()
        fallbackBpm != null && fallbackBpm in 40f..240f -> fallbackBpm.roundToInt()
        else -> null
    }
    if (effectiveBpm == null && !transitionActive) return

    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val pulse = if (isPlaying && !lightMode) {
        (1f - abs(beatPhase.coerceIn(0f, 1f) * 2f - 1f)).coerceIn(0f, 1f)
    } else {
        0.35f
    }

    V2GlassSurface(
        shape = RoundedCornerShape(999.dp),
        isDarkStage = isDarkStage,
        highlighted = transitionActive,
        accentColor = accentColor,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(modifier = Modifier.size(8.dp)) {
                val r = (2.6f + pulse * 1.4f).dp.toPx()
                drawCircle(
                    color = accentColor.copy(alpha = 0.28f * pulse),
                    radius = r * 1.65f,
                )
                drawCircle(
                    color = accentColor.copy(alpha = 0.65f + 0.35f * pulse),
                    radius = r,
                )
            }
            if (effectiveBpm != null) {
                Text(
                    text = "$effectiveBpm BPM",
                    color = inkPrimary.copy(alpha = 0.92f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            if (transitionActive) {
                val styleLabel = activeStyle?.toV2Label() ?: "DJ Mix"
                Text(
                    text = "• $styleLabel",
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun DjTransitionStyle.toV2Label(): String = when (this) {
    DjTransitionStyle.BassSwap -> "Bass Swap"
    DjTransitionStyle.FilterSweep -> "Filter Sweep"
    DjTransitionStyle.HybridClub -> "Hybrid Club"
    DjTransitionStyle.DropSlam -> "Drop Slam"
    DjTransitionStyle.EchoWash -> "Echo Wash"
    DjTransitionStyle.VinylBrake -> "Vinyl Brake"
    DjTransitionStyle.VocalDuck -> "Vocal Duck"
}

// ---------------------------------------------------------------------------
// 6. Editorial & Split Synced Lyrics Canvas
// ---------------------------------------------------------------------------

/**
 * Oversized editorial centered synced lyrics (for `CenterStage`) or clean left-aligned
 * synced lyrics (for `Split` / `Sheet`). Built on [computeLyricsSyncState],
 * [hasAvailableLyricsContent], and [computeWordSafeLyricFontSizeSp].
 */
@Composable
fun V2LyricsCanvas(
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    trackId: String?,
    positionSec: Float,
    isPlaying: Boolean,
    fxMode: FullscreenV2FxMode,
    accentColor: Color,
    beatLevel: Float = 0f,
    centered: Boolean = true,
    isDarkStage: Boolean = true,
    onSeekSec: (Float) -> Unit,
    positionSecProvider: (() -> Float)? = null,
    swipeModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
    beatLevelProvider: () -> Float = { beatLevel },
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val lightMode = LocalLightMode.current
    val synced = lyrics?.synced.orEmpty()
    val plain = lyrics?.text.orEmpty()
    val hasSynced = hasSyncedLyrics(lyrics)
    val hasContent = hasAvailableLyricsContent(lyrics)

    val listState = rememberLazyListState()
    LaunchedEffect(trackId, hasSynced) {
        if (!hasSynced) listState.scrollToItem(0)
    }

    var userScrolled by remember(trackId) { mutableStateOf(false) }
    var scrollResetEpoch by remember(trackId) { mutableIntStateOf(0) }
    LaunchedEffect(scrollResetEpoch, trackId) {
        if (scrollResetEpoch > 0 && hasSynced) {
            userScrolled = true
            delay(3000L)
            userScrolled = false
        }
    }
    LaunchedEffect(listState.interactionSource, trackId, hasSynced) {
        if (!hasSynced) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start || interaction is DragInteraction.Stop) {
                scrollResetEpoch++
            }
        }
    }

    val latestPositionSecState = rememberUpdatedState(positionSec)
    val latestPositionSecProviderState = rememberUpdatedState(positionSecProvider)
    val syncState by remember(synced) {
        derivedStateOf {
            val sec = latestPositionSecProviderState.value?.invoke() ?: latestPositionSecState.value
            computeLyricsSyncState(synced, sec)
        }
    }

    val inkPrimary = if (isDarkStage) Color(0xFFF6F6F8) else Color(0xFF161618)
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start
    val columnAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start

    BoxWithConstraints(
        modifier = modifier
            .then(swipeModifier)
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
        val horizontalPad = if (centered) 24.dp else 16.dp
        val topInset = (maxHeight * if (centered) 0.42f else 0.34f).coerceAtLeast(48.dp)
        val bottomInset = (maxHeight * if (centered) 0.44f else 0.40f).coerceAtLeast(64.dp)
        val availLineWidthPx = with(density) { (maxWidth - horizontalPad * 2).toPx().coerceAtLeast(1f) }
        val baseFontSizeSp = if (centered) {
            (maxWidth.value * 0.064f).coerceIn(24f, 40f)
        } else {
            (maxWidth.value * 0.056f).coerceIn(19f, 28f)
        }
        val fallbackLinePx = with(density) { (baseFontSizeSp * 1.28f).sp.toPx() }.toInt().coerceAtLeast(24)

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
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    V2LyricsWaitingDots(
                        accentColor = accentColor,
                        paused = !isPlaying,
                    )
                }
            }

            !hasContent -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.fsV2NoLyrics,
                        fontFamily = typo.headlineFontFamily,
                        fontSize = (baseFontSizeSp * 0.72f).coerceIn(16f, 24f).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = inkPrimary.copy(alpha = 0.46f),
                        textAlign = TextAlign.Center,
                        style = lyricTextStyle,
                    )
                }
            }

            else -> {
                val edgeFadeHeight = if (centered) 44.dp else 32.dp

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        top = topInset,
                        bottom = bottomInset,
                        start = horizontalPad,
                        end = horizontalPad,
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (centered) 26.dp else 18.dp),
                    horizontalAlignment = columnAlignment,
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
                    item(key = "v2_lyrics_intro") {
                        when {
                            hasSynced && !userScrolled && syncState.phase == LyricsPhase.Waiting -> {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                    contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
                                ) {
                                    V2LyricsWaitingDots(accentColor = accentColor, paused = !isPlaying)
                                }
                            }
                            hasSynced && !userScrolled && syncState.phase == LyricsPhase.Countdown -> {
                                Text(
                                    text = syncState.countdownSec.toString(),
                                    fontFamily = typo.headlineFontFamily,
                                    fontSize = baseFontSizeSp.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor.copy(alpha = 0.85f),
                                    textAlign = textAlign,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                )
                            }
                            else -> Spacer(Modifier.height(1.dp))
                        }
                    }

                    if (!hasSynced) {
                        itemsIndexed(plain, key = { i, _ -> "v2_plain:$i" }) { _, line ->
                            if (line.isBlank()) {
                                Spacer(Modifier.height(12.dp))
                            } else {
                                val lineSizeSp = remember(line, baseFontSizeSp, availLineWidthPx, typo.headlineFontFamily, density.fontScale) {
                                    computeWordSafeLyricFontSizeSp(
                                        line = line,
                                        baseFontSizeSp = baseFontSizeSp,
                                        availWidthPx = availLineWidthPx,
                                        fontFamily = typo.headlineFontFamily,
                                        textMeasurer = textMeasurer,
                                        activeScale = 1.02f,
                                    )
                                }
                                Text(
                                    text = line,
                                    fontFamily = typo.headlineFontFamily,
                                    fontSize = lineSizeSp.sp,
                                    lineHeight = (lineSizeSp * 1.26f).sp,
                                    fontWeight = FontWeight.Bold,
                                    color = inkPrimary.copy(alpha = 0.88f),
                                    textAlign = textAlign,
                                    style = lyricTextStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    } else {
                        itemsIndexed(synced, key = { i, line -> "v2_sync:$i:${line.from}" }) { i, line ->
                            if (line.text.isBlank()) {
                                Spacer(Modifier.height(0.dp))
                                return@itemsIndexed
                            }
                            val isActive = !userScrolled && i == syncState.activeIndex
                            val distance = if (syncState.activeIndex >= 0) abs(i - syncState.activeIndex) else Int.MAX_VALUE

                            val targetAlpha = when {
                                userScrolled -> 0.84f
                                isActive -> 1.0f
                                syncState.activeIndex >= 0 && distance == 1 -> 0.38f
                                syncState.activeIndex >= 0 && distance == 2 -> 0.22f
                                syncState.activeIndex >= 0 && distance >= 3 -> 0.11f
                                (syncState.phase == LyricsPhase.Waiting || syncState.phase == LyricsPhase.Countdown) && i == 0 -> 0.42f
                                syncState.phase == LyricsPhase.Finished && i == synced.lastIndex -> 0.26f
                                else -> 0.16f
                            }
                            val animatedAlpha by animateFloatAsState(
                                targetValue = targetAlpha,
                                animationSpec = tween(durationMillis = 260),
                                label = "v2LyricAlpha",
                            )
                            val baseScale by animateFloatAsState(
                                targetValue = if (isActive) 1.02f else 0.92f,
                                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                                label = "v2LyricScale",
                            )

                            val lineSizeSp = remember(line.text, baseFontSizeSp, availLineWidthPx, typo.headlineFontFamily, density.fontScale) {
                                computeWordSafeLyricFontSizeSp(
                                    line = line.text,
                                    baseFontSizeSp = baseFontSizeSp,
                                    availWidthPx = availLineWidthPx,
                                    fontFamily = typo.headlineFontFamily,
                                    textMeasurer = textMeasurer,
                                    activeScale = 1.06f,
                                )
                            }
                            val lineClickInteraction = remember { MutableInteractionSource() }
                            val activeStyle = if (isActive && !lightMode && isDarkStage) {
                                lyricTextStyle.copy(
                                    shadow = Shadow(
                                        color = accentColor.copy(alpha = 0.48f),
                                        offset = Offset.Zero,
                                        blurRadius = 20f,
                                    ),
                                )
                            } else {
                                lyricTextStyle
                            }

                            Text(
                                text = line.text,
                                fontFamily = typo.headlineFontFamily,
                                fontSize = lineSizeSp.sp,
                                lineHeight = (lineSizeSp * 1.24f).sp,
                                fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                                color = inkPrimary.copy(alpha = animatedAlpha),
                                textAlign = textAlign,
                                style = activeStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        val stageScaleBoost = if (isActive) {
                                            computeV2StageLyricScale(
                                                fxMode = fxMode,
                                                beatLevel = beatLevelProvider(),
                                                isPlaying = isPlaying,
                                                lightMode = lightMode,
                                            )
                                        } else {
                                            1f
                                        }
                                        val effectiveScale = baseScale * stageScaleBoost
                                        scaleX = effectiveScale
                                        scaleY = effectiveScale
                                        transformOrigin = if (centered) {
                                            androidx.compose.ui.graphics.TransformOrigin.Center
                                        } else {
                                            androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                                        }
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
                    }

                    if (!lyrics?.writers.isNullOrBlank() || !lyrics?.source.isNullOrBlank()) {
                        item(key = "v2_lyrics_credits") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                                horizontalAlignment = columnAlignment,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (!lyrics?.writers.isNullOrBlank()) {
                                    Text(
                                        text = strings.lyricsWriters(lyrics!!.writers),
                                        color = inkPrimary.copy(alpha = 0.46f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = textAlign,
                                    )
                                }
                                if (!lyrics?.source.isNullOrBlank()) {
                                    Text(
                                        text = strings.sourceLabel(lyrics!!.source),
                                        color = inkPrimary.copy(alpha = 0.46f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = textAlign,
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

@Composable
private fun V2LyricsWaitingDots(
    accentColor: Color,
    paused: Boolean,
) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(paused) {
        if (paused) return@LaunchedEffect
        while (true) {
            delay(320L)
            tick = (tick + 1) % 3
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { idx ->
            val alpha by animateFloatAsState(
                targetValue = if (!paused && idx == tick) 0.95f else 0.30f,
                animationSpec = tween(durationMillis = 260),
                label = "v2LyricsDot$idx",
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = alpha)),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 7. Unified Panel Content (Queue / Lyrics / Track Info + Artists + Wave)
// ---------------------------------------------------------------------------

/**
 * Reusable tabbed frosted-glass panel content for both the Desktop right drawer
 * and the Mobile bottom sheet.
 */
@Composable
fun V2UnifiedPanelContent(
    player: PlayerUiState,
    activeTab: FullscreenV2SheetTab,
    availableTabs: List<FullscreenV2SheetTab> = listOf(
        FullscreenV2SheetTab.Queue,
        FullscreenV2SheetTab.Lyrics,
        FullscreenV2SheetTab.Info,
    ),
    onSelectTab: (FullscreenV2SheetTab) -> Unit,
    likedTrackIds: Set<String>,
    likedArtistIds: Set<String> = emptySet(),
    audioProfile: TrackAudioProfile? = null,
    fxMode: FullscreenV2FxMode = FullscreenV2FxMode.Wave,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    beatLevel: Float = 0f,
    isDarkStage: Boolean = true,
    positionSecProvider: (() -> Float)? = null,
    onTogglePlay: () -> Unit,
    onToggleLikeTrack: (Track) -> Unit,
    onToggleLikeArtist: (String) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    onSeekSec: (Float) -> Unit,
    onStartTrackWave: (Track) -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onGetCachedArtistBrief: (String) -> ArtistFull? = { null },
    onFetchArtistBrief: suspend (String) -> ArtistFull? = { null },
    onOpenEqualizer: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {},
    onShareTrack: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    showTabBar: Boolean = availableTabs.size > 1,
    modifier: Modifier = Modifier,
    beatLevelProvider: () -> Float = { beatLevel },
) {
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.64f else 0.56f)

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showTabBar && availableTabs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                availableTabs.forEach { tab ->
                    val isSelected = tab == activeTab
                    val label = when (tab) {
                        FullscreenV2SheetTab.Queue -> strings.fsV2TabQueue
                        FullscreenV2SheetTab.Lyrics -> strings.fsV2TabLyrics
                        FullscreenV2SheetTab.Info -> strings.fsV2TabInfo
                    }
                    val tabBg by animateColorAsState(
                        targetValue = if (isSelected) {
                            accentColor.copy(alpha = if (isDarkStage) 0.30f else 0.20f)
                        } else {
                            Color.Transparent
                        },
                        animationSpec = tween(durationMillis = 180),
                        label = "v2TabBg",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(tabBg)
                            .then(
                                if (isSelected) {
                                    Modifier.border(1.dp, accentColor.copy(alpha = 0.42f), RoundedCornerShape(11.dp))
                                } else {
                                    Modifier
                                },
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) inkPrimary else inkMuted,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                FullscreenV2SheetTab.Queue -> {
                    V2GlassQueueTab(
                        player = player,
                        likedTrackIds = likedTrackIds,
                        accentColor = accentColor,
                        isDarkStage = isDarkStage,
                        onTogglePlay = onTogglePlay,
                        onToggleLikeTrack = onToggleLikeTrack,
                        onSelectQueueIndex = onSelectQueueIndex,
                    )
                }

                FullscreenV2SheetTab.Lyrics -> {
                    V2LyricsCanvas(
                        lyrics = player.lyrics,
                        lyricsLoading = player.lyricsLoading,
                        trackId = player.currentTrack?.id,
                        positionSec = player.positionSec,
                        isPlaying = player.isPlaying,
                        fxMode = fxMode,
                        accentColor = accentColor,
                        beatLevel = beatLevel,
                        beatLevelProvider = beatLevelProvider,
                        centered = false,
                        isDarkStage = isDarkStage,
                        onSeekSec = onSeekSec,
                        positionSecProvider = positionSecProvider,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                FullscreenV2SheetTab.Info -> {
                    V2TrackInfoTab(
                        player = player,
                        likedArtistIds = likedArtistIds,
                        audioProfile = audioProfile,
                        accentColor = accentColor,
                        isDarkStage = isDarkStage,
                        onStartTrackWave = onStartTrackWave,
                        onOpenArtist = onOpenArtist,
                        onToggleLikeArtist = onToggleLikeArtist,
                        onGetCachedArtistBrief = onGetCachedArtistBrief,
                        onFetchArtistBrief = onFetchArtistBrief,
                        onOpenEqualizer = onOpenEqualizer,
                        onOpenSleepTimer = onOpenSleepTimer,
                        onShareTrack = onShareTrack,
                        onAddToPlaylist = onAddToPlaylist,
                    )
                }
            }
        }
    }
}

@Composable
private fun V2GlassQueueTab(
    player: PlayerUiState,
    likedTrackIds: Set<String>,
    accentColor: Color,
    isDarkStage: Boolean,
    onTogglePlay: () -> Unit,
    onToggleLikeTrack: (Track) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
) {
    val strings = LocalStrings.current
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.64f else 0.56f)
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

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = headerPrefix,
            color = inkMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = headline,
            color = inkPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))

        if (current != null) {
            V2QueueTrackRow(
                track = current,
                isCurrent = true,
                isPlaying = player.isPlaying,
                isLiked = current.id in likedTrackIds,
                accentColor = accentColor,
                isDarkStage = isDarkStage,
                onClick = onTogglePlay,
                onLike = { onToggleLikeTrack(current) },
            )
        }

        if (upcoming.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = strings.nextInQueue,
                color = inkMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(upcoming, key = { _, (idx, t) -> "v2q:$idx:${t.id}" }) { _, (queueIdx, t) ->
                    V2QueueTrackRow(
                        track = t,
                        isCurrent = false,
                        isPlaying = false,
                        isLiked = t.id in likedTrackIds,
                        accentColor = accentColor,
                        isDarkStage = isDarkStage,
                        onClick = { onSelectQueueIndex(queueIdx) },
                        onLike = { onToggleLikeTrack(t) },
                    )
                }
            }
        }
    }
}

@Composable
private fun V2QueueTrackRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean,
    accentColor: Color,
    isDarkStage: Boolean,
    onClick: () -> Unit,
    onLike: () -> Unit,
) {
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.66f else 0.56f)
    val shape = RoundedCornerShape(12.dp)
    val rowBg = when {
        isCurrent && isDarkStage -> accentColor.copy(alpha = 0.20f)
        isCurrent -> accentColor.copy(alpha = 0.14f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(rowBg)
            .then(
                if (isCurrent) {
                    Modifier.border(1.dp, accentColor.copy(alpha = 0.35f), shape)
                } else {
                    Modifier
                },
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverImage(
                url = track.cover,
                size = 42.dp,
                cornerRadius = 8.dp,
                requestPx = 120,
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.36f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                        size = 16.dp,
                        tint = Color.White,
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = track.title,
                color = if (isCurrent) accentColor else inkPrimary,
                fontSize = 13.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artists,
                color = inkMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (track.durationMs > 0L) {
            Text(
                text = Fmt.mmSs(track.durationMs),
                color = inkMuted,
                fontSize = 11.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }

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
                size = 16.dp,
                tint = if (isLiked) accentColor else inkMuted,
            )
        }
    }
}

@Composable
private fun V2TrackInfoTab(
    player: PlayerUiState,
    likedArtistIds: Set<String>,
    audioProfile: TrackAudioProfile?,
    accentColor: Color,
    isDarkStage: Boolean,
    onStartTrackWave: (Track) -> Unit,
    onOpenArtist: (String) -> Unit,
    onToggleLikeArtist: (String) -> Unit,
    onGetCachedArtistBrief: (String) -> ArtistFull?,
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
    onOpenEqualizer: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onShareTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    val strings = LocalStrings.current
    val track = player.currentTrack ?: return
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    val inkMuted = inkPrimary.copy(alpha = if (isDarkStage) 0.66f else 0.56f)

    val artists = remember(track.id, track.artistList) { track.allArtists() }
    val artistCache = remember(track.id) { mutableStateMapOf<String, ArtistFull>() }

    LaunchedEffect(track.id, artists) {
        for (artist in artists) {
            if (artist.id.isBlank()) continue
            val cached = onGetCachedArtistBrief(artist.id)
            if (cached != null) {
                artistCache[artist.id] = cached
            } else {
                val loaded = runCatching { onFetchArtistBrief(artist.id) }.getOrNull()
                if (loaded != null) {
                    artistCache[artist.id] = loaded
                }
            }
        }
    }

    val effectiveBpm = audioProfile?.bpm?.takeIf { it in 40f..240f }
        ?: DjTelemetryBus.detectedBpm.takeIf { DjTelemetryBus.bpmConfidence >= 0.25f && it in 40f..240f }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Mini Track Summary Card
        V2GlassSurface(
            shape = RoundedCornerShape(16.dp),
            isDarkStage = isDarkStage,
            accentColor = accentColor,
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CoverImage(
                    url = track.cover,
                    size = 56.dp,
                    cornerRadius = 11.dp,
                    requestPx = 200,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = track.title,
                        color = inkPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (track.artists.isNotBlank()) {
                        Text(
                            text = track.artists,
                            color = inkMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val albumLine = buildString {
                        if (track.albumTitle.isNotBlank()) append(track.albumTitle)
                        if (track.year != null && track.year > 0) {
                            if (isNotEmpty()) append(" • ")
                            append(track.year)
                        }
                    }
                    if (albumLine.isNotBlank()) {
                        Text(
                            text = albumLine,
                            color = inkMuted.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 2. Metadata Chips (Quality / Format / BPM / Duration)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (player.formatLabel.isNotBlank()) {
                V2InfoMetaChip(
                    text = player.formatLabel,
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                    highlighted = true,
                )
            }
            if (effectiveBpm != null) {
                V2InfoMetaChip(
                    text = "${effectiveBpm.roundToInt()} BPM",
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )
            }
            if (track.durationMs > 0L) {
                V2InfoMetaChip(
                    text = Fmt.mmSs(track.durationMs),
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )
            }
        }

        // 3. "My Wave by Track" vibrant glass action card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    brush = Brush.horizontalGradient(
                        listOf(
                            accentColor.copy(alpha = if (isDarkStage) 0.42f else 0.26f),
                            lerp(accentColor, Color(0xFF7B61FF), 0.45f).copy(alpha = if (isDarkStage) 0.30f else 0.18f),
                        ),
                    ),
                )
                .border(
                    width = 1.dp,
                    color = accentColor.copy(alpha = 0.50f),
                    shape = RoundedCornerShape(16.dp),
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { onStartTrackWave(track) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.30f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Vibe,
                        size = 18.dp,
                        tint = if (isDarkStage) Color.White else Color(0xFF1D1D1F),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.fsV2TrackWave,
                        color = inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.title,
                        color = inkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = 16.dp,
                    tint = inkPrimary.copy(alpha = 0.8f),
                )
            }
        }

        // 4. Artists section
        if (artists.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.fsV2ArtistsSection,
                    color = inkMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                artists.forEach { artist ->
                    val brief = artistCache[artist.id] ?: onGetCachedArtistBrief(artist.id)
                    val isArtistLiked = artist.id.isNotBlank() && artist.id in likedArtistIds
                    V2GlassSurface(
                        shape = RoundedCornerShape(14.dp),
                        isDarkStage = isDarkStage,
                        accentColor = accentColor,
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerHoverIcon(if (artist.id.isNotBlank()) PointerIcon.Hand else PointerIcon.Default)
                            .clickable(enabled = artist.id.isNotBlank()) { onOpenArtist(artist.id) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CoverImage(
                                url = brief?.cover ?: artist.cover,
                                size = 40.dp,
                                round = true,
                                requestPx = 120,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name,
                                    color = inkPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val listeners = brief?.listeners
                                if (listeners != null && listeners > 0L) {
                                    Text(
                                        text = Fmt.listenersWord(listeners),
                                        color = inkMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (artist.id.isNotBlank()) {
                                V2GlassIconButton(
                                    onClick = { onToggleLikeArtist(artist.id) },
                                    icon = if (isArtistLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                                    contentDescription = strings.like,
                                    size = 34.dp,
                                    iconSize = 16.dp,
                                    active = isArtistLiked,
                                    isDarkStage = isDarkStage,
                                    accentColor = accentColor,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Quick Actions (EQ, Sleep Timer, Share, Add to Playlist)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.fsV2QuickActions,
                color = inkMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                V2QuickActionTile(
                    label = strings.equalizer,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    onClick = onOpenEqualizer,
                    modifier = Modifier.weight(1f),
                ) {
                    V2EqualizerIcon(tint = inkPrimary, size = 18.dp)
                }
                V2QuickActionTile(
                    label = strings.sleepTimer,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    active = player.sleepTimerEndOfTrack || player.sleepTimerRemainingSec != null,
                    onClick = onOpenSleepTimer,
                    modifier = Modifier.weight(1f),
                ) {
                    V2StopwatchIcon(
                        tint = if (player.sleepTimerEndOfTrack || player.sleepTimerRemainingSec != null) {
                            accentColor
                        } else {
                            inkPrimary
                        },
                        size = 18.dp,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                V2QuickActionTile(
                    label = strings.share,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    onClick = { onShareTrack(track) },
                    modifier = Modifier.weight(1f),
                ) {
                    YaIcon(icon = YaIconId.Share, size = 18.dp, tint = inkPrimary)
                }
                V2QuickActionTile(
                    label = strings.addToPlaylist,
                    isDarkStage = isDarkStage,
                    accentColor = accentColor,
                    onClick = { onAddToPlaylist(track) },
                    modifier = Modifier.weight(1f),
                ) {
                    YaIcon(icon = YaIconId.AddToPlaylist, size = 18.dp, tint = inkPrimary)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun V2InfoMetaChip(
    text: String,
    accentColor: Color,
    isDarkStage: Boolean,
    highlighted: Boolean = false,
) {
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    V2GlassSurface(
        shape = RoundedCornerShape(999.dp),
        isDarkStage = isDarkStage,
        highlighted = highlighted,
        accentColor = accentColor,
    ) {
        Text(
            text = text,
            color = if (highlighted) accentColor else inkPrimary.copy(alpha = 0.85f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun V2QuickActionTile(
    label: String,
    isDarkStage: Boolean,
    accentColor: Color,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    val inkPrimary = if (isDarkStage) Color.White else Color(0xFF1D1D1F)
    V2GlassSurface(
        shape = RoundedCornerShape(14.dp),
        isDarkStage = isDarkStage,
        highlighted = active,
        accentColor = accentColor,
        modifier = modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(
                text = label,
                color = inkPrimary.copy(alpha = 0.92f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Compact Vector Icons (EQ Sliders & Sleep Timer Stopwatch)
// ---------------------------------------------------------------------------

@Composable
fun V2EqualizerIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = (w * 0.095f).coerceAtLeast(1.4f)
        val knobR = w * 0.11f
        val cols = listOf(0.22f to 0.34f, 0.50f to 0.66f, 0.78f to 0.42f)
        cols.forEach { (xf, knobY) ->
            val x = w * xf
            drawLine(
                color = tint,
                start = Offset(x, h * 0.16f),
                end = Offset(x, h * 0.84f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = tint,
                radius = knobR,
                center = Offset(x, h * knobY),
            )
        }
    }
}

@Composable
fun V2StopwatchIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = (w * 0.095f).coerceAtLeast(1.4f)
        val cx = w * 0.50f
        val cy = h * 0.56f
        val r = w * 0.34f

        drawCircle(
            color = tint,
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(cx - w * 0.12f, h * 0.14f),
            end = Offset(cx + w * 0.12f, h * 0.14f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(cx, h * 0.14f),
            end = Offset(cx, cy - r),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        // Clock hand pointing ~2 o'clock
        val rad = (-45.0 * PI / 180.0)
        drawLine(
            color = tint,
            start = Offset(cx, cy),
            end = Offset(cx + (r * 0.58f * cos(rad)).toFloat(), cy + (r * 0.58f * sin(rad)).toFloat()),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

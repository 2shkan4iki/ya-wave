package com.yawave.app.ui.shell.v2

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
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
import com.yawave.app.ui.shell.CoverTransitionStyle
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
// 1. Native Matte-Translucent Primitives
// ---------------------------------------------------------------------------

/**
 * When `true`, suppresses idle translucent backdrops and hairline borders on V2 HUD controls
 * (pills, icon buttons, and floating docks) while keeping subtle hover/press/active feedback.
 * Popovers, drawers, and sheets override this back to `false`.
 */
val LocalV2HideControlsBackdrop = compositionLocalOf { false }

@Composable
private fun v2PopoverSurfaceBase(isDarkStage: Boolean): Color {
    val colors = YaWaveTheme.colors
    return if (isDarkStage) {
        if (YaWaveTheme.isDark) colors.backgroundColorPrimaryEnabledPopover else Color(0xFF1A1A1A)
    } else {
        if (!YaWaveTheme.isDark) colors.backgroundColorPrimaryEnabledPopover else Color(0xFFF5F5F5)
    }
}

@Composable
private fun v2PrimaryInk(isDarkStage: Boolean): Color {
    val colors = YaWaveTheme.colors
    return if (isDarkStage) {
        Color.White
    } else if (!YaWaveTheme.isDark) {
        colors.controlsColorPrimaryTextEnabledVariant
    } else {
        Color(0xFF1A1A1A)
    }
}

@Composable
private fun v2MutedInk(isDarkStage: Boolean): Color {
    val colors = YaWaveTheme.colors
    return if (isDarkStage) {
        Color.White.copy(alpha = 0.62f)
    } else if (!YaWaveTheme.isDark) {
        colors.controlsColorPrimaryTextEnabled
    } else {
        Color(0xFF666666)
    }
}

/**
 * Adaptive matte-translucent neutral charcoal surface matching native `ya-wave` styling,
 * with a quiet flat 1dp hairline border.
 */
@Composable
fun V2GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(YaWaveTheme.sizes.radiusSizeXl),
    isDarkStage: Boolean = true,
    highlighted: Boolean = false,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    tintColor: Color? = null,
    showBorder: Boolean = true,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedAccent = accentColor
    val base = v2PopoverSurfaceBase(isDarkStage)
    val fillColor = tintColor ?: when {
        highlighted && isDarkStage -> base.copy(alpha = 0.86f)
        highlighted -> base.copy(alpha = 0.94f)
        isDarkStage -> base.copy(alpha = 0.80f)
        else -> base.copy(alpha = 0.90f)
    }
    val borderAlpha = if (tintColor != null) 0.06f else 0.08f
    val borderColor = if (isDarkStage) {
        Color.White.copy(alpha = borderAlpha)
    } else {
        Color.Black.copy(alpha = borderAlpha)
    }
    val surfaceModifier = modifier
        .clip(shape)
        .background(fillColor)
        .then(
            if (showBorder) {
                Modifier.border(width = 1.dp, color = borderColor, shape = shape)
            } else {
                Modifier
            },
        )
    Box(
        modifier = surfaceModifier,
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Flat borderless translucent capsule button with subtle hover lift and crisp press scale (`0.95f`).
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
    @Suppress("UNUSED_VARIABLE")
    val unusedAccent = accentColor
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.95f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "v2PillScale",
    )
    val hoverBoost by animateFloatAsState(
        targetValue = if ((isHovered || isPressed) && enabled) 0.05f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "v2PillHover",
    )
    val hideBackdrop = LocalV2HideControlsBackdrop.current
    val baseAlpha = when {
        hideBackdrop -> if (active) 0.12f else 0f
        isDarkStage -> if (active) 0.16f else 0.08f
        else -> if (active) 0.11f else 0.06f
    }
    val fillAlpha = baseAlpha + hoverBoost
    val fillColor = if (fillAlpha <= 0f) {
        Color.Transparent
    } else {
        (if (isDarkStage) Color.White else Color.Black).copy(alpha = fillAlpha)
    }
    val shape = RoundedCornerShape(999.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .clip(shape)
            .background(fillColor)
            .hoverable(interactionSource)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

/**
 * Circular flat icon button using [YaIconId] with crisp press scale (`0.95f`) and no border.
 * Set [showBackground] to `false` for dock transport icons with transparent idle fill.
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
        v2PrimaryInk(isDarkStage = false)
    },
    showBackground: Boolean = true,
) {
    V2GlassIconButton(
        onClick = onClick,
        modifier = modifier,
        size = size,
        enabled = enabled,
        active = active,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        showBackground = showBackground,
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
 * Slot-based circular flat icon button for custom vector icons.
 * Set [showBackground] to `false` for dock transport icons with transparent idle fill.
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
    showBackground: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedAccent = accentColor
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.95f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "v2IconBtnScale",
    )
    val engaged = (isHovered || isPressed) && enabled
    val effectiveShowBackground = showBackground && !LocalV2HideControlsBackdrop.current
    val targetBg = if (effectiveShowBackground) {
        if (isDarkStage) {
            when {
                engaged -> Color.White.copy(alpha = if (active) 0.20f else 0.16f)
                active -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.10f)
            }
        } else {
            when {
                engaged -> Color.Black.copy(alpha = if (active) 0.15f else 0.12f)
                active -> Color.Black.copy(alpha = 0.11f)
                else -> Color.Black.copy(alpha = 0.07f)
            }
        }
    } else {
        if (isDarkStage) {
            when {
                engaged -> Color.White.copy(alpha = 0.12f)
                active -> Color.White.copy(alpha = 0.08f)
                else -> Color.Transparent
            }
        } else {
            when {
                engaged -> Color.Black.copy(alpha = 0.08f)
                active -> Color.Black.copy(alpha = 0.05f)
                else -> Color.Transparent
            }
        }
    }
    val bgColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 140),
        label = "v2IconBtnBg",
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.42f
            }
            .clip(CircleShape)
            .background(bgColor)
            .hoverable(interactionSource)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

// ---------------------------------------------------------------------------
// 2. Expanding Capsule Seekbar
// ---------------------------------------------------------------------------

/**
 * Clean, refined expanding capsule seekbar (`4.dp` resting -> `6.dp` hover/scrub),
 * with matte fill transitioning to [accentColor] on hover/scrub, hover/drag thumb dot,
 * dark-halo + crisp white DJ transition cue tick, floating scrub time preview pill,
 * and `12.sp` `tnum` timestamps.
 *
 * @param onSeek Callback receiving the committed seek fraction in `[0f, 1f]` (for `AppStore.seekTo`).
 */
@Composable
fun V2WaveformSeekBar(
    positionSec: Float,
    durationSec: Float,
    audioProfile: TrackAudioProfile? = null,
    trackId: String = "",
    accentColor: Color,
    transitionStartFraction: Float? = null,
    isPlaying: Boolean = false,
    beatLevel: Float = 0f,
    onSeek: (fraction: Float) -> Unit,
    modifier: Modifier = Modifier,
    barCount: Int = 56,
    isDarkStage: Boolean = true,
    showRemainingTime: Boolean = true,
    beatLevelProvider: () -> Float = { beatLevel },
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedAudioProfile = audioProfile
    @Suppress("UNUSED_VARIABLE")
    val unusedIsPlaying = isPlaying
    @Suppress("UNUSED_VARIABLE")
    val unusedBarCount = barCount
    @Suppress("UNUSED_VARIABLE")
    val unusedBeatLevelProvider = beatLevelProvider

    val typo = YaWaveTheme.typography
    val safeDuration = durationSec.coerceAtLeast(0f)
    val liveFraction = if (safeDuration > 0f) (positionSec / safeDuration).coerceIn(0f, 1f) else 0f

    var isScrubbing by remember(trackId) { mutableStateOf(false) }
    var scrubFraction by remember(trackId) { mutableFloatStateOf(liveFraction) }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val currentOnSeek by rememberUpdatedState(onSeek)

    val displayFraction = if (isScrubbing) scrubFraction else liveFraction
    val displaySec = displayFraction * safeDuration
    val remainingSec = (safeDuration - displaySec).coerceAtLeast(0f)

    val isEngaged = isHovered || isScrubbing
    val capsuleHeight by animateDpAsState(
        targetValue = if (isEngaged) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "v2CapsuleHeight",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = if (isEngaged) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "v2ThumbAlpha",
    )

    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
    val trackColor = if (isDarkStage) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.14f)
    val idleFillColor = if (isDarkStage) Color.White.copy(alpha = 0.85f) else inkPrimary.copy(alpha = 0.85f)
    val fillColor by animateColorAsState(
        targetValue = if (isEngaged) accentColor else idleFillColor,
        animationSpec = tween(durationMillis = 140),
        label = "v2CapsuleFillColor",
    )
    val bubbleFill = v2PopoverSurfaceBase(isDarkStage).copy(alpha = 0.92f)
    val bubbleBorder = if (isDarkStage) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
    val density = LocalDensity.current

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .hoverable(interactionSource)
                .pointerHoverIcon(if (safeDuration > 0f) PointerIcon.Hand else PointerIcon.Default)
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
                        currentOnSeek(scrubFraction.coerceIn(0f, 1f))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val cy = size.height * 0.5f
                val trackH = capsuleHeight.toPx()
                val halfH = trackH * 0.5f
                val corner = CornerRadius(halfH, halfH)

                // Background track
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, cy - halfH),
                    size = Size(w, trackH),
                    cornerRadius = corner,
                )

                // Clean matte fill (transitions to accent on hover/scrub)
                val activeW = (w * displayFraction).coerceIn(0f, w)
                if (activeW > 0.5f) {
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(0f, cy - halfH),
                        size = Size(activeW, trackH),
                        cornerRadius = corner,
                    )
                }

                // DJ transition cue (dark halo + crisp white vertical tick)
                val cueFrac = transitionStartFraction?.takeIf { it.isFinite() && it in 0.01f..0.99f }
                if (cueFrac != null) {
                    val cueX = (w * cueFrac).coerceIn(2.dp.toPx(), (w - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                    val halfTick = 5.dp.toPx()
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(cueX, cy - halfTick),
                        end = Offset(cueX, cy + halfTick),
                        strokeWidth = 3.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = if (isDarkStage) Color.White.copy(alpha = 0.92f) else inkPrimary.copy(alpha = 0.92f),
                        start = Offset(cueX, cy - halfTick),
                        end = Offset(cueX, cy + halfTick),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Matte thumb dot on hover/scrub
                if (thumbAlpha > 0.01f) {
                    val thumbColor = if (isDarkStage) Color.White else inkPrimary
                    drawCircle(
                        color = thumbColor.copy(alpha = thumbAlpha),
                        radius = 5.5.dp.toPx(),
                        center = Offset(
                            activeW.coerceIn(5.5.dp.toPx(), (w - 5.5.dp.toPx()).coerceAtLeast(5.5.dp.toPx())),
                            cy,
                        ),
                    )
                }
            }

            // Floating matte time preview bubble above cursor/finger while scrubbing
            if (isScrubbing && safeDuration > 0f) {
                val gapPx = with(density) { 8.dp.roundToPx() }
                val activeFraction = scrubFraction.coerceIn(0f, 1f)
                val positionProvider = remember(activeFraction, gapPx) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(
                            anchorBounds: IntRect,
                            windowSize: IntSize,
                            layoutDirection: LayoutDirection,
                            popupContentSize: IntSize,
                        ): IntOffset {
                            val minX = anchorBounds.left
                            val maxX = (anchorBounds.right - popupContentSize.width).coerceAtLeast(minX)
                            val x = (anchorBounds.left + (anchorBounds.width * activeFraction).roundToInt() - popupContentSize.width / 2)
                                .coerceIn(minX, maxX)
                            val y = anchorBounds.top - popupContentSize.height - gapPx
                            return IntOffset(x, y)
                        }
                    }
                }
                val bubbleShape = RoundedCornerShape(999.dp)
                Popup(
                    popupPositionProvider = positionProvider,
                    properties = PopupProperties(focusable = false),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(bubbleShape)
                            .background(bubbleFill)
                            .border(width = 1.dp, color = bubbleBorder, shape = bubbleShape),
                    ) {
                        Text(
                            text = Fmt.mmss(displaySec),
                            color = inkPrimary,
                            fontSize = typo.fontSizeLabelXs,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = Fmt.mmss(displaySec),
                color = inkMuted,
                fontSize = typo.fontSizeLabelXs,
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
                fontSize = typo.fontSizeLabelXs,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 3. Studio Customization Popover
// ---------------------------------------------------------------------------

/**
 * Matte-translucent customization popover with controls for Stage Style,
 * Fullscreen Lyrics mode, and optional Auto-hide Controls toggle.
 */
@Composable
fun V2StudioCustomizationPopover(
    settings: FullscreenV2Settings,
    onSettingsChange: (FullscreenV2Settings) -> Unit,
    onDismiss: () -> Unit,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    isDarkStage: Boolean = true,
    showAutoHideToggle: Boolean = true,
    coverTransitionStyle: CoverTransitionStyle = CoverTransitionStyle.DepthDissolve,
    onCoverTransitionStyleChange: ((CoverTransitionStyle) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val popoverShape = RoundedCornerShape(16.dp)
    val popoverBg = v2PopoverSurfaceBase(isDarkStage).copy(alpha = 0.94f)
    val borderColor = if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)

    CompositionLocalProvider(LocalV2HideControlsBackdrop provides false) {
        Box(
            modifier = modifier
                .widthIn(min = 276.dp, max = 340.dp)
                .clip(popoverShape)
                .background(popoverBg)
                .border(width = 1.dp, color = borderColor, shape = popoverShape),
            contentAlignment = Alignment.TopStart,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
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
                        fontFamily = typo.headlineFontFamily,
                        color = inkPrimary,
                        fontSize = 16.sp,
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
                    isDarkStage = isDarkStage,
                )

                if (onCoverTransitionStyleChange != null) {
                    V2CoverTransitionStyleRow(
                        label = strings.settingsCoverTransitionStyle,
                        selected = coverTransitionStyle,
                        onSelect = onCoverTransitionStyleChange,
                        accentColor = accentColor,
                        isDarkStage = isDarkStage,
                    )
                }

                V2ScaleSliderSettingRow(
                    label = strings.fsV2PlayerScale,
                    valuePercent = settings.playerScalePercent,
                    onValueChange = { next ->
                        onSettingsChange(
                            settings.copy(playerScalePercent = normalizeV2PlayerScalePercent(next)),
                        )
                    },
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )

                V2ToggleSettingRow(
                    label = strings.fsV2LyricsFullscreen,
                    description = strings.fsV2LyricsFullscreenDesc,
                    checked = settings.lyricsFullscreen,
                    onCheckedChange = { onSettingsChange(settings.copy(lyricsFullscreen = it)) },
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )

                if (showAutoHideToggle) {
                    V2ToggleSettingRow(
                        label = strings.fsV2AutoHideHud,
                        description = strings.fsV2AutoHideHudDesc,
                        checked = settings.autoHideHud,
                        onCheckedChange = { onSettingsChange(settings.copy(autoHideHud = it)) },
                        accentColor = accentColor,
                        isDarkStage = isDarkStage,
                    )
                }

                V2ToggleSettingRow(
                    label = strings.fsV2HideControlsBackdrop,
                    description = strings.fsV2HideControlsBackdropDesc,
                    checked = settings.hideControlsBackdrop,
                    onCheckedChange = { onSettingsChange(settings.copy(hideControlsBackdrop = it)) },
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )

                V2ToggleSettingRow(
                    label = strings.fsV2ControlsProgressiveBlur,
                    description = strings.fsV2ControlsProgressiveBlurDesc,
                    checked = settings.controlsProgressiveBlur,
                    onCheckedChange = { onSettingsChange(settings.copy(controlsProgressiveBlur = it)) },
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )
            }
        }
    }
}

@Composable
private fun V2ScaleSliderSettingRow(
    label: String,
    valuePercent: Int,
    onValueChange: (Int) -> Unit,
    accentColor: Color,
    isDarkStage: Boolean,
) {
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
    val clampedPercent = normalizeV2PlayerScalePercent(valuePercent)
    val minP = V2_PLAYER_SCALE_MIN_PERCENT
    val maxP = V2_PLAYER_SCALE_MAX_PERCENT
    val defaultP = V2_PLAYER_SCALE_DEFAULT_PERCENT
    val stepP = V2_PLAYER_SCALE_STEP_PERCENT
    val span = (maxP - minP).coerceAtLeast(1)
    val fraction = ((clampedPercent - minP).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val defaultFraction = ((defaultP - minP).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val isModified = clampedPercent != defaultP
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentPercent by rememberUpdatedState(clampedPercent)
    var isDragging by remember { mutableStateOf(false) }

    val cardBg = if (isDarkStage) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)
    val btnBg = if (isDarkStage) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val trackUnfilled = if (isDarkStage) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.14f)
    val tickColor = if (isDarkStage) Color.White.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.34f)
    val thumbColor = if (isDarkStage) Color.White else inkPrimary
    val thumbStrokeColor = if (isDarkStage) Color.Black.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.85f)

    fun fractionToPercent(rawFraction: Float): Int {
        val raw = minP + rawFraction.coerceIn(0f, 1f) * span
        val snapped = (raw / stepP).roundToInt() * stepP
        return normalizeV2PlayerScalePercent(snapped)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cardBg)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = inkPrimary,
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (isModified) {
                            accentColor.copy(alpha = 0.22f)
                        } else if (isDarkStage) {
                            Color.White.copy(alpha = 0.10f)
                        } else {
                            Color.Black.copy(alpha = 0.08f)
                        },
                    )
                    .then(
                        if (isModified) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { currentOnValueChange(defaultP) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${clampedPercent}%",
                    color = if (isModified) accentColor else inkMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val canDec = clampedPercent > minP
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(btnBg.copy(alpha = if (canDec) btnBg.alpha else btnBg.alpha * 0.45f))
                    .then(
                        if (canDec) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    currentOnValueChange(normalizeV2PlayerScalePercent(currentPercent - stepP))
                                }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "−",
                    color = inkPrimary.copy(alpha = if (canDec) 0.92f else 0.35f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            isDragging = true
                            try {
                                val padPx = 7.dp.toPx()
                                val usableW = (size.width.toFloat() - padPx * 2f).coerceAtLeast(1f)
                                val firstNext = fractionToPercent((down.position.x - padPx) / usableW)
                                if (firstNext != currentPercent) {
                                    currentOnValueChange(firstNext)
                                }
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    if (!change.pressed) break
                                    val next = fractionToPercent((change.position.x - padPx) / usableW)
                                    if (next != currentPercent) {
                                        currentOnValueChange(next)
                                    }
                                    change.consume()
                                }
                            } finally {
                                isDragging = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val padPx = 7.dp.toPx()
                    val centerY = size.height / 2f
                    val startX = padPx
                    val endX = (size.width - padPx).coerceAtLeast(startX + 1f)
                    val trackWidth = (endX - startX).coerceAtLeast(1f)
                    val trackHeight = 4.dp.toPx()
                    val trackTop = centerY - trackHeight / 2f
                    val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                    // Unfilled track
                    drawRoundRect(
                        color = trackUnfilled,
                        topLeft = Offset(startX, trackTop),
                        size = Size(trackWidth, trackHeight),
                        cornerRadius = corner,
                    )

                    // Filled track
                    val thumbX = startX + trackWidth * fraction
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(startX, trackTop),
                        size = Size((thumbX - startX).coerceAtLeast(0f), trackHeight),
                        cornerRadius = corner,
                    )

                    // 100% reference tick mark
                    val tickX = startX + trackWidth * defaultFraction
                    drawLine(
                        color = tickColor,
                        start = Offset(tickX, centerY - 6.dp.toPx()),
                        end = Offset(tickX, centerY + 6.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )

                    // Thumb
                    val thumbRadius = if (isDragging) 8.dp.toPx() else 6.5.dp.toPx()
                    drawCircle(
                        color = thumbStrokeColor,
                        radius = thumbRadius + 1.dp.toPx(),
                        center = Offset(thumbX, centerY),
                    )
                    drawCircle(
                        color = thumbColor,
                        radius = thumbRadius,
                        center = Offset(thumbX, centerY),
                    )
                }
            }

            val canInc = clampedPercent < maxP
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(btnBg.copy(alpha = if (canInc) btnBg.alpha else btnBg.alpha * 0.45f))
                    .then(
                        if (canInc) {
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    currentOnValueChange(normalizeV2PlayerScalePercent(currentPercent + stepP))
                                }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+",
                    color = inkPrimary.copy(alpha = if (canInc) 0.92f else 0.35f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun V2ToggleSettingRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accentColor: Color,
    isDarkStage: Boolean,
) {
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
    val trackBg by animateColorAsState(
        targetValue = if (checked) {
            accentColor
        } else if (isDarkStage) {
            Color.White.copy(alpha = 0.14f)
        } else {
            Color.Black.copy(alpha = 0.12f)
        },
        animationSpec = tween(durationMillis = 160),
        label = "v2ToggleTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "v2ToggleThumb",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isDarkStage) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                color = inkPrimary,
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    color = inkMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(22.dp)
                .clip(CircleShape)
                .background(trackBg),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.White),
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
    isDarkStage: Boolean,
) {
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            color = inkMuted,
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (isDarkStage) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEach { (value, title) ->
                val isSelected = value == selected
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (isDarkStage) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = tween(durationMillis = 160),
                    label = "v2SegmentBg",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) inkPrimary else inkMuted,
                    animationSpec = tween(durationMillis = 160),
                    label = "v2SegmentText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bgColor)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 6.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        color = textColor,
                        fontSize = typo.fontSizeLabelXs,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun V2CoverTransitionStyleRow(
    label: String,
    selected: CoverTransitionStyle,
    onSelect: (CoverTransitionStyle) -> Unit,
    accentColor: Color,
    isDarkStage: Boolean,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
    val cardBg = if (isDarkStage) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            color = inkMuted,
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(cardBg)
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            V2CoverTransitionChip(
                style = CoverTransitionStyle.DepthDissolve,
                title = strings.coverTransitionDepthDissolve,
                selected = selected == CoverTransitionStyle.DepthDissolve,
                onClick = { onSelect(CoverTransitionStyle.DepthDissolve) },
                accentColor = accentColor,
                inkPrimary = inkPrimary,
                inkMuted = inkMuted,
                isDarkStage = isDarkStage,
                modifier = Modifier.fillMaxWidth(),
            )
            CoverTransitionStyle.entries
                .filter { it != CoverTransitionStyle.DepthDissolve }
                .chunked(2)
                .forEach { rowEntries ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        rowEntries.forEach { style ->
                            val chipTitle = when (style) {
                                CoverTransitionStyle.DepthDissolve -> strings.coverTransitionDepthDissolve
                                CoverTransitionStyle.Prism -> strings.coverTransitionPrism
                                CoverTransitionStyle.DeckPeel -> strings.coverTransitionDeckPeel
                                CoverTransitionStyle.CinemaWipe -> strings.coverTransitionCinemaWipe
                                CoverTransitionStyle.Aperture -> strings.coverTransitionAperture
                                CoverTransitionStyle.CoverFlow -> strings.coverTransitionCoverFlow
                                CoverTransitionStyle.Spin -> strings.coverTransitionSpin
                            }
                            V2CoverTransitionChip(
                                style = style,
                                title = chipTitle,
                                selected = style == selected,
                                onClick = { onSelect(style) },
                                accentColor = accentColor,
                                inkPrimary = inkPrimary,
                                inkMuted = inkMuted,
                                isDarkStage = isDarkStage,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
        }
    }
}

@Composable
private fun V2CoverTransitionChip(
    style: CoverTransitionStyle,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color,
    inkPrimary: Color,
    inkMuted: Color,
    isDarkStage: Boolean,
    modifier: Modifier = Modifier,
) {
    val typo = YaWaveTheme.typography
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = if (isDarkStage) 0.24f else 0.18f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 160),
        label = "v2CoverTransitionBg_${style.storageKey}",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = if (isDarkStage) 0.55f else 0.45f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 160),
        label = "v2CoverTransitionBorder_${style.storageKey}",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) inkPrimary else inkMuted,
        animationSpec = tween(durationMillis = 160),
        label = "v2CoverTransitionText_${style.storageKey}",
    )
    val chipShape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(chipShape)
            .background(bgColor)
            .border(width = 1.dp, color = borderColor, shape = chipShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            color = textColor,
            fontSize = typo.fontSizeLabelXs,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------------
// 4. Up Next Pill
// ---------------------------------------------------------------------------

/**
 * Clean compact translucent pill displaying mini rounded cover, muted "Далее:" label,
 * and next track title. Clicking opens the Queue drawer/sheet.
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
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)

    V2GlassPillButton(
        onClick = onClick,
        isDarkStage = isDarkStage,
        accentColor = accentColor,
        contentPadding = PaddingValues(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        modifier = modifier,
    ) {
        CoverImage(
            url = nextTrack.cover,
            size = 24.dp,
            cornerRadius = 6.dp,
            requestPx = 100,
        )
        Text(
            text = "${strings.fsV2UpNext}:",
            color = inkMuted,
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = nextTrack.title,
            color = inkPrimary.copy(alpha = 0.92f),
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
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
 * Renders a quiet neutral BPM pill, subtle beat dot, and active DJ transition label.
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
    val typo = YaWaveTheme.typography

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

    val inkPrimary = v2PrimaryInk(isDarkStage)
    val pulse = if (isPlaying && !lightMode) {
        (1f - abs(beatPhase.coerceIn(0f, 1f) * 2f - 1f)).coerceIn(0f, 1f)
    } else {
        0.30f
    }
    val pillFill = if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(pillFill),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(modifier = Modifier.size(6.dp)) {
                val r = (2.2f + pulse * 0.7f).dp.toPx()
                drawCircle(
                    color = accentColor.copy(alpha = 0.50f + 0.35f * pulse),
                    radius = r,
                )
            }
            if (effectiveBpm != null) {
                Text(
                    text = "$effectiveBpm BPM",
                    color = inkPrimary.copy(alpha = 0.88f),
                    fontSize = typo.fontSizeLabelXs,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            if (transitionActive) {
                val styleLabel = activeStyle?.toV2Label() ?: "DJ Mix"
                Text(
                    text = "• $styleLabel",
                    color = accentColor,
                    fontSize = typo.fontSizeLabelXs,
                    fontWeight = FontWeight.Medium,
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
    accentColor: Color,
    beatLevel: Float = 0f,
    centered: Boolean = true,
    isDarkStage: Boolean = true,
    textScale: Float = 1f,
    onSeekSec: (Float) -> Unit,
    positionSecProvider: (() -> Float)? = null,
    swipeModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
    beatLevelProvider: () -> Float = { beatLevel },
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedBeatLevel = beatLevel
    @Suppress("UNUSED_VARIABLE")
    val unusedBeatLevelProvider = beatLevelProvider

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

    val inkPrimary = v2PrimaryInk(isDarkStage)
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
        val isCompact = maxWidth < 460.dp
        val horizontalPad = if (isCompact) 18.dp else if (centered) 24.dp else 22.dp
        val topInset = (maxHeight * if (centered) 0.44f else 0.42f).coerceAtLeast(56.dp)
        val bottomInset = (maxHeight * if (centered) 0.46f else 0.44f).coerceAtLeast(68.dp)
        val availLineWidthPx = with(density) { (maxWidth - horizontalPad * 2).toPx().coerceAtLeast(1f) }
        val lineHeightMultiplier = 1.26f
        val clampedTextScale = textScale.coerceIn(0.75f, 1.30f)
        val baseFontSizeSp = if (isCompact) {
            (if (centered) {
                (maxWidth.value * 0.068f).coerceIn(22f, 30f)
            } else {
                (maxWidth.value * 0.064f).coerceIn(21f, 28f)
            } * clampedTextScale).coerceIn(18f, 38f)
        } else {
            (if (centered) {
                (maxWidth.value * 0.105f).coerceIn(40f, 56f)
            } else {
                (maxWidth.value * 0.098f).coerceIn(38f, 52f)
            } * clampedTextScale).coerceIn(28f, 72f)
        }
        val fallbackLinePx = with(density) { (baseFontSizeSp * lineHeightMultiplier).sp.toPx() }.toInt().coerceAtLeast(24)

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
                val edgeFadeHeight = (maxHeight * 0.16f).coerceIn(48.dp, 96.dp)

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        top = topInset,
                        bottom = bottomInset,
                        start = horizontalPad,
                        end = horizontalPad,
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (isCompact) 18.dp else if (centered) 28.dp else 32.dp),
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
                                    lineHeight = (lineSizeSp * lineHeightMultiplier).sp,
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
                                syncState.activeIndex >= 0 && distance == 1 -> 0.34f
                                syncState.activeIndex >= 0 && distance == 2 -> 0.13f
                                syncState.activeIndex >= 0 && distance >= 3 -> 0.04f
                                (syncState.phase == LyricsPhase.Waiting || syncState.phase == LyricsPhase.Countdown) && i == 0 -> 0.38f
                                syncState.phase == LyricsPhase.Finished && i == synced.lastIndex -> 0.22f
                                else -> 0.08f
                            }
                            val animatedAlpha by animateFloatAsState(
                                targetValue = targetAlpha,
                                animationSpec = tween(durationMillis = 260),
                                label = "v2LyricAlpha",
                            )
                            val baseScale by animateFloatAsState(
                                targetValue = if (isActive) 1.03f else 0.94f,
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
                                lineHeight = (lineSizeSp * lineHeightMultiplier).sp,
                                fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                                color = inkPrimary.copy(alpha = animatedAlpha),
                                textAlign = textAlign,
                                style = activeStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = baseScale
                                        scaleY = baseScale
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
// 7. Unified Panel Content (Queue / Track Info + Artists + Wave)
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
        FullscreenV2SheetTab.Info,
    ),
    onSelectTab: (FullscreenV2SheetTab) -> Unit,
    likedTrackIds: Set<String>,
    likedArtistIds: Set<String> = emptySet(),
    audioProfile: TrackAudioProfile? = null,
    accentColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    beatLevel: Float = 0f,
    isDarkStage: Boolean = true,
    positionSecProvider: (() -> Float)? = null,
    onTogglePlay: () -> Unit,
    onToggleLikeTrack: (Track) -> Unit,
    onToggleLikeArtist: (String) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    onSeekSec: (Float) -> Unit = {},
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
    @Suppress("UNUSED_VARIABLE")
    val unusedBeatLevel = beatLevel
    @Suppress("UNUSED_VARIABLE")
    val unusedPositionSecProvider = positionSecProvider
    @Suppress("UNUSED_VARIABLE")
    val unusedOnSeekSec = onSeekSec
    @Suppress("UNUSED_VARIABLE")
    val unusedBeatLevelProvider = beatLevelProvider

    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showTabBar && availableTabs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isDarkStage) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                availableTabs.forEach { tab ->
                    val isSelected = tab == activeTab
                    val label = when (tab) {
                        FullscreenV2SheetTab.Queue -> strings.fsV2TabQueue
                        FullscreenV2SheetTab.Info -> strings.fsV2TabInfo
                    }
                    val tabBg by animateColorAsState(
                        targetValue = if (isSelected) {
                            if (isDarkStage) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f)
                        } else {
                            Color.Transparent
                        },
                        animationSpec = tween(durationMillis = 160),
                        label = "v2TabBg",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(tabBg)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) inkPrimary else inkMuted,
                            fontSize = typo.fontSizeLabelXs,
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
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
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
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = headline,
            fontFamily = typo.headlineFontFamily,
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
                fontFamily = typo.headlineFontFamily,
                color = inkMuted,
                fontSize = typo.fontSizeLabelS,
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
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)
    val shape = RoundedCornerShape(12.dp)
    val rowBg = when {
        isCurrent && isDarkStage -> Color.White.copy(alpha = 0.10f)
        isCurrent -> Color.Black.copy(alpha = 0.07f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(rowBg)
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
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artists,
                color = inkMuted,
                fontSize = typo.fontSizeLabelXs,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (track.durationMs > 0L) {
            Text(
                text = Fmt.mmSs(track.durationMs),
                color = inkMuted,
                fontSize = typo.fontSizeLabelXs,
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
    val typo = YaWaveTheme.typography
    val track = player.currentTrack ?: return
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val inkMuted = v2MutedInk(isDarkStage)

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Mini Track Summary Card
        V2GlassSurface(
            shape = RoundedCornerShape(12.dp),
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
                    cornerRadius = 10.dp,
                    requestPx = 200,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = track.title,
                        fontFamily = typo.headlineFontFamily,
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
                            color = inkMuted,
                            fontSize = typo.fontSizeLabelXs,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 2. Metadata Chips (Duration)
        if (track.durationMs > 0L) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                V2InfoMetaChip(
                    text = Fmt.mmSs(track.durationMs),
                    accentColor = accentColor,
                    isDarkStage = isDarkStage,
                )
            }
        }

        // 3. "My Wave by Track" native matte card (matching TrackWaveBannerCard tone)
        val waveCardShape = RoundedCornerShape(12.dp)
        val waveCardBg = if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
        val waveCardBorder = if (isDarkStage) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(waveCardShape)
                .background(waveCardBg)
                .border(width = 1.dp, color = waveCardBorder, shape = waveCardShape)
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
                        .background(if (isDarkStage) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Vibe,
                        size = 18.dp,
                        tint = inkPrimary,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.fsV2TrackWave,
                        fontFamily = typo.headlineFontFamily,
                        color = inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.title,
                        color = inkMuted,
                        fontSize = typo.fontSizeLabelXs,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = 16.dp,
                    tint = inkMuted,
                )
            }
        }

        // 4. Artists section
        if (artists.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.fsV2ArtistsSection,
                    fontFamily = typo.headlineFontFamily,
                    color = inkMuted,
                    fontSize = typo.fontSizeLabelS,
                    fontWeight = FontWeight.SemiBold,
                )
                artists.forEach { artist ->
                    val brief = artistCache[artist.id] ?: onGetCachedArtistBrief(artist.id)
                    val isArtistLiked = artist.id.isNotBlank() && artist.id in likedArtistIds
                    V2GlassSurface(
                        shape = RoundedCornerShape(12.dp),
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
                                        fontSize = typo.fontSizeLabelXs,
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
                fontFamily = typo.headlineFontFamily,
                color = inkMuted,
                fontSize = typo.fontSizeLabelS,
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
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    val fill = if (isDarkStage) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(fill),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (highlighted) accentColor else inkPrimary.copy(alpha = 0.85f),
            fontSize = typo.fontSizeLabelXs,
            fontWeight = FontWeight.Medium,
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
    val typo = YaWaveTheme.typography
    val inkPrimary = v2PrimaryInk(isDarkStage)
    V2GlassSurface(
        shape = RoundedCornerShape(12.dp),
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
                fontSize = typo.fontSizeLabelXs,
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

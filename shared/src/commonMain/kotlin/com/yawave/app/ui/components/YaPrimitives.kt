package com.yawave.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

/**
 * Native loading indicator in the style of Yandex Music.
 */
@Composable
fun YaSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    strokeWidth: Dp = 2.5.dp,
    color: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    trackColor: Color = YaWaveTheme.colors.controlsColorSecondaryDefaultEnabled,
) {
    val transition = rememberInfiniteTransition(label = "yaSpinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "yaSpinnerAngle",
    )

    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)

        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )

        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

/**
 * Native Yandex Music switch.
 */
@Composable
fun YaSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = YaWaveTheme.colors
    val isDark = YaWaveTheme.isDark

    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.controlsColorSecondaryDefaultDisabled
            checked -> colors.controlsColorPrimaryDefaultEnabled
            else -> colors.controlsColorPrimaryDefaultDisabled
        },
        animationSpec = tween(durationMillis = 160),
        label = "yaSwitchTrack",
    )

    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 16.dp else 2.dp,
        animationSpec = tween(durationMillis = 160),
        label = "yaSwitchThumb",
    )

    val thumbColor = if (checked) {
        colors.controlsColorPrimaryOnDefaultEnabled
    } else if (isDark) {
        Color(0xFFE6E6E6)
    } else {
        Color.White
    }

    Box(
        modifier = modifier
            .size(width = 36.dp, height = 22.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(trackColor)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(vertical = 3.dp),
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(16.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

/**
 * Native horizontal slider of Yandex Music.
 */
@Composable
fun YaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trackHeight: Dp = 4.dp,
    activeColor: Color = YaWaveTheme.colors.controlsColorPrimaryDefaultEnabled,
    inactiveColor: Color = YaWaveTheme.colors.sliderColorPrimaryProgress,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val clamped = value.coerceIn(0f, 1f)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    Box(
        modifier = modifier
            .height(22.dp)
            .fillMaxWidth()
            .hoverable(interactionSource = interaction, enabled = enabled)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        currentOnValueChange((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                        currentOnValueChangeFinished?.invoke()
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        if (size.width > 0) {
                            currentOnValueChange((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width > 0) {
                            currentOnValueChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            val h = trackHeight.toPx()
            val cy = size.height / 2f
            val r = h / 2f

            drawRoundRect(
                color = inactiveColor,
                topLeft = Offset(0f, cy - r),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(r, r),
            )

            val fillW = (size.width * clamped).coerceIn(0f, size.width)
            if (fillW > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - r),
                    size = Size(fillW, h),
                    cornerRadius = CornerRadius(r, r),
                )
            }

            if (hovered || dragging) {
                val thumbR = 6.dp.toPx()
                val cx = fillW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
                drawCircle(
                    color = activeColor,
                    radius = thumbR,
                    center = Offset(cx, cy),
                )
            }
        }
    }
}

/**
 * Vertical volume slider of Yandex Music.
 */
@Composable
fun YaVerticalVolumeSlider(
    volume: Float,
    muted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit = {},
    onDraggingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val shown = if (muted) 0f else volume.coerceIn(0f, 1f)
    val currentVolume by rememberUpdatedState(volume)
    val currentMuted by rememberUpdatedState(muted)
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)

    Column(
        modifier = modifier
            .width(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.backgroundColorPrimaryEnabledPopover)
            .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(22.dp))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) {
                            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (dy != 0f) {
                                event.changes.forEach { it.consume() }
                                val base = if (currentMuted) 0f else currentVolume
                                val delta = if (dy < 0f) 0.05f else -0.05f
                                currentOnVolumeChange((base + delta).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(32.dp)
                .height(136.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.height > 0) {
                            currentOnVolumeChange((1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            currentOnDraggingChange(true)
                            if (size.height > 0) {
                                currentOnVolumeChange((1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f))
                            }
                        },
                        onDragEnd = { currentOnDraggingChange(false) },
                        onDragCancel = { currentOnDraggingChange(false) },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            if (size.height > 0) {
                                currentOnVolumeChange((1f - change.position.y / size.height.toFloat()).coerceIn(0f, 1f))
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(width = 16.dp, height = 136.dp)) {
                val railW = 6.dp.toPx()
                val cx = size.width / 2f
                val r = railW / 2f

                drawRoundRect(
                    color = colors.controlsColorSecondaryDefaultEnabled,
                    topLeft = Offset(cx - r, 0f),
                    size = Size(railW, size.height),
                    cornerRadius = CornerRadius(r, r),
                )

                val fillH = (size.height * shown).coerceIn(0f, size.height)
                if (fillH > 0f) {
                    drawRoundRect(
                        color = colors.controlsColorPrimaryDefaultEnabled,
                        topLeft = Offset(cx - r, size.height - fillH),
                        size = Size(railW, fillH),
                        cornerRadius = CornerRadius(r, r),
                    )
                }

                val thumbR = 7.dp.toPx()
                val ty = (size.height - fillH).coerceIn(thumbR, size.height - thumbR)
                drawCircle(
                    color = colors.controlsColorPrimaryDefaultEnabled,
                    radius = thumbR,
                    center = Offset(cx, ty),
                )
            }
        }
    }
}

/**
 * Thin divider in the style of Yandex Music.
 */
@Composable
fun YaDivider(
    modifier: Modifier = Modifier,
    color: Color = YaWaveTheme.colors.outlineColorPrimaryDisabled,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

/**
 * Dropdown popover position provider: opens the menu strictly above or below the anchor
 * with density-independent offset, automatically flips when there is not enough space
 * and keeps the popover within the window bounds.
 */
internal class YaAnchorPopupPositionProvider(
    private val preferAbove: Boolean = false,
    private val horizontalAlignment: Alignment.Horizontal = Alignment.End,
    private val gapPx: Int = 0,
    private val edgeMarginPx: Int = 0,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val rawX = when (horizontalAlignment) {
            Alignment.Start -> anchorBounds.left
            Alignment.CenterHorizontally -> anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
            else -> anchorBounds.right - popupContentSize.width
        }

        val maxX = (windowSize.width - popupContentSize.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val x = rawX.coerceIn(edgeMarginPx, maxX)

        val aboveY = anchorBounds.top - popupContentSize.height - gapPx
        val belowY = anchorBounds.bottom + gapPx
        val fitsAbove = aboveY >= edgeMarginPx
        val fitsBelow = belowY + popupContentSize.height <= windowSize.height - edgeMarginPx

        val chosenY = when {
            preferAbove && fitsAbove -> aboveY
            !preferAbove && fitsBelow -> belowY
            fitsAbove -> aboveY
            fitsBelow -> belowY
            else -> if (preferAbove) aboveY else belowY
        }

        val maxY = (windowSize.height - popupContentSize.height - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val y = chosenY.coerceIn(edgeMarginPx, maxY)

        return IntOffset(x, y)
    }
}

/**
 * Side popover position provider: opens a popover to the right of the anchor
 * with alignment to the bottom edge of the anchor and keeping within the window boundaries.
 */
internal class YaSideAnchorPopupPositionProvider(
    private val gapPx: Int = 0,
    private val edgeMarginPx: Int = 0,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val rightX = anchorBounds.right + gapPx
        val maxX = (windowSize.width - popupContentSize.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val x = rightX.coerceIn(edgeMarginPx, maxX)

        val rawY = anchorBounds.bottom - popupContentSize.height
        val maxY = (windowSize.height - popupContentSize.height - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val y = rawY.coerceIn(edgeMarginPx, maxY)

        return IntOffset(x, y)
    }
}

/**
 * Anchor-attached popover with automatic positioning (above/below or to the right) and clipping protection.
 */
private class PopupAnimState(
    val mounted: Boolean,
    val alpha: Float,
    val scale: Float,
    val slide: Float,
)

@Composable
private fun rememberPopupAnimState(
    expanded: Boolean,
    initialScale: Float,
    exitScale: Float,
    enterFadeMs: Int,
    enterTransformMs: Int,
    exitMs: Int,
    exitSlideTarget: Float = 0f,
): PopupAnimState {
    var mounted by remember { mutableStateOf(expanded) }
    val alphaAnim = remember { Animatable(0f) }
    val scaleAnim = remember { Animatable(initialScale) }
    val slideAnim = remember { Animatable(1f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            mounted = true
            alphaAnim.snapTo(0f)
            scaleAnim.snapTo(initialScale)
            slideAnim.snapTo(1f)
            launch {
                alphaAnim.animateTo(1f, tween(durationMillis = enterFadeMs, easing = FastOutSlowInEasing))
            }
            launch {
                scaleAnim.animateTo(1f, tween(durationMillis = enterTransformMs, easing = FastOutSlowInEasing))
            }
            launch {
                slideAnim.animateTo(0f, tween(durationMillis = enterTransformMs, easing = FastOutSlowInEasing))
            }
        } else if (mounted) {
            val fadeJob = launch {
                alphaAnim.animateTo(0f, tween(durationMillis = exitMs, easing = FastOutSlowInEasing))
            }
            val scaleJob = launch {
                scaleAnim.animateTo(exitScale, tween(durationMillis = exitMs, easing = FastOutSlowInEasing))
            }
            val slideJob = if (exitSlideTarget != 0f) {
                launch {
                    slideAnim.animateTo(exitSlideTarget, tween(durationMillis = exitMs, easing = FastOutSlowInEasing))
                }
            } else {
                null
            }
            fadeJob.join()
            scaleJob.join()
            slideJob?.join()
            mounted = false
        }
    }

    return PopupAnimState(
        mounted = mounted,
        alpha = alphaAnim.value,
        scale = scaleAnim.value,
        slide = slideAnim.value,
    )
}

@Composable
fun YaAnchoredPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    preferAbove: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    openToRight: Boolean = false,
    gap: Dp = 6.dp,
    edgeMargin: Dp = 8.dp,
    focusable: Boolean = true,
    content: @Composable () -> Unit,
) {
    val anim = rememberPopupAnimState(
        expanded = expanded,
        initialScale = 0.94f,
        exitScale = 0.96f,
        enterFadeMs = 160,
        enterTransformMs = 180,
        exitMs = 110,
        exitSlideTarget = 0.5f,
    )
    if (!anim.mounted) return

    val density = LocalDensity.current
    val gapPx = with(density) { gap.roundToPx() }
    val edgeMarginPx = with(density) { edgeMargin.roundToPx() }
    val slideDistancePx = with(density) { 8.dp.toPx() }
    val pivotX = when {
        openToRight -> 0f
        horizontalAlignment == Alignment.Start -> 0.15f
        horizontalAlignment == Alignment.CenterHorizontally -> 0.5f
        else -> 0.85f
    }
    val pivotY = if (preferAbove) 0.9f else 0.1f

    val provider = remember(preferAbove, horizontalAlignment, openToRight, gapPx, edgeMarginPx) {
        if (openToRight) {
            YaSideAnchorPopupPositionProvider(
                gapPx = gapPx,
                edgeMarginPx = edgeMarginPx,
            )
        } else {
            YaAnchorPopupPositionProvider(
                preferAbove = preferAbove,
                horizontalAlignment = horizontalAlignment,
                gapPx = gapPx,
                edgeMarginPx = edgeMarginPx,
            )
        }
    }

    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = focusable && expanded),
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                alpha = anim.alpha
                scaleX = anim.scale
                scaleY = anim.scale
                transformOrigin = TransformOrigin(pivotX, pivotY)
                if (openToRight) {
                    translationX = -slideDistancePx * anim.slide
                } else {
                    translationY = (if (preferAbove) slideDistancePx else -slideDistancePx) * anim.slide
                }
            },
        ) {
            content()
        }
    }
}

/**
 * Sidebar submenu position provider: opens the submenu to the right of the trigger line
 * (or to the left if there is not enough space) and keeps it within the window boundaries.
 */
internal class YaSubmenuPopupPositionProvider(
    private val gapPx: Int = 0,
    private val verticalOffsetPx: Int = 0,
    private val edgeMarginPx: Int = 0,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val rightX = anchorBounds.right + gapPx
        val leftX = anchorBounds.left - popupContentSize.width - gapPx
        val fitsRight = rightX + popupContentSize.width <= windowSize.width - edgeMarginPx
        val fitsLeft = leftX >= edgeMarginPx

        val rawX = when {
            fitsRight -> rightX
            fitsLeft -> leftX
            else -> rightX
        }

        val maxX = (windowSize.width - popupContentSize.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val x = rawX.coerceIn(edgeMarginPx, maxX)

        val rawY = anchorBounds.top + verticalOffsetPx
        val maxY = (windowSize.height - popupContentSize.height - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val y = rawY.coerceIn(edgeMarginPx, maxY)

        return IntOffset(x, y)
    }
}

/**
 * A side pop-up submenu for context menu items.
 */
@Composable
fun YaSubmenuPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit = {},
    gap: Dp = 12.dp,
    verticalOffset: Dp = (-8).dp,
    edgeMargin: Dp = 8.dp,
    minWidth: Dp = 216.dp,
    maxWidth: Dp = 280.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val anim = rememberPopupAnimState(
        expanded = expanded,
        initialScale = 0.95f,
        exitScale = 0.97f,
        enterFadeMs = 150,
        enterTransformMs = 170,
        exitMs = 100,
    )
    if (!anim.mounted) return

    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val density = LocalDensity.current
    val gapPx = with(density) { gap.roundToPx() }
    val verticalOffsetPx = with(density) { verticalOffset.roundToPx() }
    val edgeMarginPx = with(density) { edgeMargin.roundToPx() }
    val slideDistancePx = with(density) { 8.dp.toPx() }

    val provider = remember(gapPx, verticalOffsetPx, edgeMarginPx) {
        YaSubmenuPopupPositionProvider(
            gapPx = gapPx,
            verticalOffsetPx = verticalOffsetPx,
            edgeMarginPx = edgeMarginPx,
        )
    }

    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = false),
    ) {
        BoxWithConstraints {
            val effectiveMaxHeight = (maxHeight - 24.dp).coerceAtLeast(160.dp)
            val effectiveMaxWidth = (maxWidth - 16.dp).coerceAtLeast(180.dp)
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        alpha = anim.alpha
                        scaleX = anim.scale
                        scaleY = anim.scale
                        transformOrigin = TransformOrigin(0f, 0.2f)
                        translationX = -slideDistancePx * anim.slide
                    }
                    .widthIn(min = minWidth.coerceAtMost(effectiveMaxWidth), max = maxWidth.coerceAtMost(effectiveMaxWidth))
                    .heightIn(max = effectiveMaxHeight)
                    .shadow(elevation = 16.dp, shape = shape, ambientColor = Color(0x7A000000), spotColor = Color(0x7A000000))
                    .clip(shape)
                    .background(colors.backgroundColorPrimaryEnabledPopover)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                content = content,
            )
        }
    }
}

private val LocalMobileSheetDepth = compositionLocalOf { 0 }

internal fun shouldDismissBottomSheetDrag(dragOffsetPx: Float, dismissThresholdPx: Float): Boolean =
    dragOffsetPx >= dismissThresholdPx

internal object FullScreenWindowPopupPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}

/**
 * Full-screen mobile bottom-sheet overlay with backdrop scrim, rounded top corners,
 * top drag-handle with swipe-down-to-dismiss, safe navigation bar padding, and
 * nested sheet stacking support.
 */
@Composable
fun YaMobileBottomSheetOverlay(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    backgroundColor: Color = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover,
    maxHeightFraction: Float = 0.88f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetDepth = LocalMobileSheetDepth.current
    var mounted by remember { mutableStateOf(expanded) }
    val progressAnim = remember { Animatable(0f) }
    val dragOffsetAnim = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    val coroutineScope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)

    LaunchedEffect(expanded) {
        if (expanded) {
            mounted = true
            dragOffsetAnim.snapTo(0f)
            progressAnim.snapTo(0f)
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
            )
        } else if (mounted) {
            progressAnim.animateTo(0f, tween(durationMillis = 200, easing = FastOutSlowInEasing))
            dragOffsetAnim.snapTo(0f)
            mounted = false
        }
    }

    if (!mounted) return

    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 84.dp.toPx() }
    val fallbackSlidePx = with(density) { 320.dp.toPx() }
    val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val effectiveMaxHeightFraction = (maxHeightFraction - 0.04f * sheetDepth).coerceAtLeast(0.50f)
    val baseScrimAlpha = if (sheetDepth > 0) 0.42f else 0.58f

    Popup(
        popupPositionProvider = FullScreenWindowPopupPositionProvider,
        onDismissRequest = { currentOnDismiss() },
        properties = mobileBottomSheetPopupProperties(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val sheetMaxHeight = (maxHeight * effectiveMaxHeightFraction)
                .coerceAtLeast(240.dp)
                .coerceAtMost((maxHeight - 96.dp).coerceAtLeast(160.dp))
            val progress = progressAnim.value.coerceIn(0f, 1f)
            val dragOffsetPx = dragOffsetAnim.value.coerceAtLeast(0f)
            val slideBasePx = if (sheetHeightPx > 1f) sheetHeightPx else fallbackSlidePx
            val scrimAlpha = (baseScrimAlpha * progress * (1f - (dragOffsetPx / (dismissThresholdPx * 3f)).coerceIn(0f, 0.7f))).coerceIn(0f, 0.6f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { currentOnDismiss() },
            )

            val morphScale = 0.90f + 0.10f * progress
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = sheetMaxHeight)
                    .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                    .graphicsLayer {
                        val animSlide = (1f - progress) * slideBasePx
                        translationY = animSlide + dragOffsetPx
                        scaleX = morphScale
                        scaleY = morphScale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        alpha = progress.coerceIn(0f, 1f)
                    }
                    .shadow(24.dp, sheetShape, ambientColor = Color(0x88000000), spotColor = Color(0x88000000))
                    .clip(sheetShape)
                    .background(backgroundColor, sheetShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(dismissThresholdPx) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { change, dragAmount ->
                                    val cur = dragOffsetAnim.value
                                    if (dragAmount > 0f || cur > 0f) {
                                        change.consume()
                                        val next = (cur + dragAmount).coerceAtLeast(0f)
                                        coroutineScope.launch { dragOffsetAnim.snapTo(next) }
                                    }
                                },
                                onDragEnd = {
                                    if (shouldDismissBottomSheetDrag(dragOffsetAnim.value, dismissThresholdPx)) {
                                        currentOnDismiss()
                                    } else {
                                        coroutineScope.launch {
                                            dragOffsetAnim.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    coroutineScope.launch {
                                        dragOffsetAnim.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                },
                            )
                        }
                        .heightIn(min = 44.dp)
                        .padding(top = 10.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val handleColor = if (backgroundColor.luminance() > 0.5f) {
                        Color.Black.copy(alpha = 0.20f)
                    } else {
                        Color.White.copy(alpha = 0.28f)
                    }
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(handleColor),
                    )
                }

                CompositionLocalProvider(LocalMobileSheetDepth provides (sheetDepth + 1)) {
                    content()
                }
            }
            }
        }
    }
}

/**
 * Yandex Music dropdown menu: anchored Popup on desktop, bottom-sheet overlay on mobile.
 */
@Composable
fun YaDropdownPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    preferAbove: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    gap: Dp = 6.dp,
    minWidth: Dp = 224.dp,
    maxWidth: Dp = 300.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YaWaveTheme.colors
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null

    if (isMobile) {
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content,
            )
        }
        return
    }

    val shape = RoundedCornerShape(16.dp)

    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        gap = gap,
    ) {
        BoxWithConstraints {
            val effectiveMaxHeight = (maxHeight - 24.dp).coerceAtLeast(180.dp)
            val effectiveMaxWidth = (maxWidth - 16.dp).coerceAtLeast(200.dp)
            Column(
                modifier = Modifier
                    .widthIn(
                        min = minWidth.coerceAtMost(effectiveMaxWidth),
                        max = maxWidth.coerceAtMost(effectiveMaxWidth),
                    )
                    .heightIn(max = effectiveMaxHeight)
                    .shadow(elevation = 16.dp, shape = shape, ambientColor = Color(0x7A000000), spotColor = Color(0x7A000000))
                    .clip(shape)
                    .background(colors.backgroundColorPrimaryEnabledPopover)
                    .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                content = content,
            )
        }
    }
}

@Composable
fun YaDropdownMenuItem(
    text: String,
    icon: YaIconId? = null,
    checked: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val ink by animateColorAsState(
        targetValue = when {
            destructive -> colors.messageColorErrorTextEnabled
            hovered || checked -> colors.controlsColorPrimaryTextEnabledVariant
            else -> colors.controlsColorPrimaryTextEnabled
        },
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "dropdownItemInk",
    )

    val itemBg by animateColorAsState(
        targetValue = if (hovered) colors.surfaceColorPrimaryEnabledList else Color.Transparent,
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "dropdownItemBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isMobile) Modifier.heightIn(min = 48.dp) else Modifier.height(36.dp))
            .clip(RoundedCornerShape(if (isMobile) 12.dp else 8.dp))
            .background(itemBg)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (isMobile) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            YaIcon(icon = icon, size = if (isMobile) 20.dp else 18.dp, tint = ink)
            Spacer(Modifier.width(if (isMobile) 14.dp else 12.dp))
        }

        Text(
            text = text,
            color = if (destructive) colors.messageColorErrorTextEnabled else colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = if (isMobile) 15.sp else typo.fontSizeLabelM,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (checked) {
            Spacer(Modifier.width(8.dp))
            YaIcon(icon = YaIconId.Check, size = if (isMobile) 18.dp else 16.dp, tint = colors.controlsColorPrimaryDefaultEnabled)
        }
    }
}

@Composable
fun YaTooltipPopup(
    text: String,
    preferAbove: Boolean = true,
    gap: Dp = 6.dp,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(10.dp)
    val density = LocalDensity.current
    val gapPx = with(density) { gap.roundToPx() }
    val edgeMarginPx = with(density) { 8.dp.roundToPx() }

    val provider = remember(preferAbove, gapPx, edgeMarginPx) {
        YaAnchorPopupPositionProvider(
            preferAbove = preferAbove,
            horizontalAlignment = Alignment.CenterHorizontally,
            gapPx = gapPx,
            edgeMarginPx = edgeMarginPx,
        )
    }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shown = true
    }
    val tooltipAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "tooltipAlpha",
    )
    val tooltipScale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.94f,
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "tooltipScale",
    )

    Popup(
        popupPositionProvider = provider,
        properties = PopupProperties(focusable = false),
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    alpha = tooltipAlpha
                    scaleX = tooltipScale
                    scaleY = tooltipScale
                    transformOrigin = TransformOrigin(0.5f, if (preferAbove) 1f else 0f)
                }
                .shadow(elevation = 12.dp, shape = shape, ambientColor = Color(0x66000000), spotColor = Color(0x66000000))
                .clip(shape)
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, shape)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun YaMenuDivider() {
    YaDivider(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        color = YaWaveTheme.colors.surfaceColorPrimaryEnabledList,
    )
}

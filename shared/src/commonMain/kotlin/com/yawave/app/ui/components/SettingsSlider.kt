package com.yawave.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private val SLIDER_THUMB_SIZE = 16.dp
private val SLIDER_TRACK_HEIGHT = 4.dp
private val SLIDER_TOUCH_HEIGHT = 24.dp

@Composable
internal fun SettingsSliderTrack(
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    pointerInputKey: Any? = Unit,
    fillThumb: Boolean = true,
    onDragStart: (() -> Unit)? = null,
    onChangeFinished: ((Float) -> Unit)? = null,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val thumbPx = with(density) { SLIDER_THUMB_SIZE.toPx() }
    val clampedFraction = fraction.coerceIn(0f, 1f)
    val currentOnChange by rememberUpdatedState(onFractionChange)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnChangeFinished by rememberUpdatedState(onChangeFinished)

    BoxWithConstraints(
        modifier = modifier.height(SLIDER_TOUCH_HEIGHT),
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidthPx = with(density) { maxWidth.toPx() }
        val usablePx = (trackWidthPx - thumbPx).coerceAtLeast(1f)
        val currentUsablePx by rememberUpdatedState(usablePx)

        fun pickFromX(xPx: Float): Float {
            val frac = ((xPx - thumbPx / 2f) / currentUsablePx).coerceIn(0f, 1f)
            if (enabled) currentOnChange(frac)
            return frac
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (enabled) {
                        Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .pointerInput(pointerInputKey) {
                                detectTapGestures { offset ->
                                    if (!enabled) return@detectTapGestures
                                    currentOnDragStart?.invoke()
                                    val finalFraction = pickFromX(offset.x)
                                    currentOnChangeFinished?.invoke(finalFraction)
                                }
                            }
                            .pointerInput(pointerInputKey) {
                                var lastDragFraction = clampedFraction
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        if (!enabled) return@detectHorizontalDragGestures
                                        currentOnDragStart?.invoke()
                                        lastDragFraction = pickFromX(offset.x)
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        if (!enabled) return@detectHorizontalDragGestures
                                        lastDragFraction = pickFromX(change.position.x)
                                    },
                                    onDragEnd = {
                                        if (!enabled) return@detectHorizontalDragGestures
                                        currentOnChangeFinished?.invoke(lastDragFraction)
                                    },
                                    onDragCancel = {
                                        if (!enabled) return@detectHorizontalDragGestures
                                        currentOnChangeFinished?.invoke(lastDragFraction)
                                    },
                                )
                            }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SLIDER_THUMB_SIZE / 2)
                    .height(SLIDER_TRACK_HEIGHT)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.controlsColorPrimaryDefaultDisabled),
            )
            val fillDp = with(density) { (usablePx * clampedFraction).toDp() }
            val thumbX = (usablePx * clampedFraction).roundToInt()
            Box(
                modifier = Modifier
                    .padding(start = SLIDER_THUMB_SIZE / 2)
                    .width(fillDp)
                    .height(SLIDER_TRACK_HEIGHT)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.controlsColorPrimaryDefaultEnabled),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbX, 0) }
                    .size(SLIDER_THUMB_SIZE)
                    .clip(CircleShape)
                    .then(
                        if (fillThumb) {
                            Modifier
                                .background(colors.controlsColorPrimaryDefaultEnabled)
                                .border(2.dp, Color.White, CircleShape)
                        } else {
                            Modifier
                                .background(colors.backgroundColorSecondaryEnabledBlur)
                                .border(1.5.dp, colors.controlsColorPrimaryDefaultEnabled, CircleShape)
                        },
                    ),
            )
        }
    }
}

@Composable
internal fun SettingsRangeSliderTrack(
    startFraction: Float,
    endFraction: Float,
    onFractionMove: (isStart: Boolean, fraction: Float) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val thumbPx = with(density) { SLIDER_THUMB_SIZE.toPx() }
    val safeStart = startFraction.coerceIn(0f, 1f)
    val safeEnd = endFraction.coerceIn(safeStart, 1f)
    val currentStart by rememberUpdatedState(safeStart)
    val currentEnd by rememberUpdatedState(safeEnd)
    val currentOnMove by rememberUpdatedState(onFractionMove)
    var draggingStartThumb by remember { mutableStateOf(true) }

    BoxWithConstraints(
        modifier = modifier.height(SLIDER_TOUCH_HEIGHT),
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidthPx = with(density) { maxWidth.toPx() }
        val usablePx = (trackWidthPx - thumbPx).coerceAtLeast(1f)
        val currentUsablePx by rememberUpdatedState(usablePx)

        fun fractionAtX(xPx: Float): Float =
            ((xPx - thumbPx / 2f) / currentUsablePx).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val frac = fractionAtX(offset.x)
                        val pickStart = abs(frac - currentStart) <= abs(frac - currentEnd)
                        currentOnMove(pickStart, frac)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val frac = fractionAtX(offset.x)
                            draggingStartThumb = abs(frac - currentStart) <= abs(frac - currentEnd)
                            currentOnMove(draggingStartThumb, frac)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            currentOnMove(draggingStartThumb, fractionAtX(change.position.x))
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SLIDER_THUMB_SIZE / 2)
                    .height(SLIDER_TRACK_HEIGHT)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.controlsColorPrimaryDefaultDisabled),
            )
            val startOffsetPx = usablePx * safeStart
            val endOffsetPx = usablePx * safeEnd
            val startOffsetDp = with(density) { startOffsetPx.toDp() }
            val fillWidthDp = with(density) { (endOffsetPx - startOffsetPx).coerceAtLeast(0f).toDp() }

            Box(
                modifier = Modifier
                    .padding(start = SLIDER_THUMB_SIZE / 2 + startOffsetDp)
                    .width(fillWidthDp)
                    .height(SLIDER_TRACK_HEIGHT)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.controlsColorPrimaryDefaultEnabled),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(startOffsetPx.roundToInt(), 0) }
                    .size(SLIDER_THUMB_SIZE)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled)
                    .border(2.dp, Color.White, CircleShape),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(endOffsetPx.roundToInt(), 0) }
                    .size(SLIDER_THUMB_SIZE)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryDefaultEnabled)
                    .border(2.dp, Color.White, CircleShape),
            )
        }
    }
}

package com.yawave.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class LazyScrollbarMetrics(
    val visible: Boolean,
    val thumbFraction: Float,
    val scrollFraction: Float,
)

internal fun computeLazyScrollbarMetrics(
    totalItems: Int,
    visibleItemsCount: Int,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    firstVisibleItemSize: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    minItemsToShow: Int = 1,
): LazyScrollbarMetrics {
    if (totalItems < minItemsToShow || totalItems <= 0 || visibleItemsCount <= 0) {
        return LazyScrollbarMetrics(visible = false, thumbFraction = 1f, scrollFraction = 0f)
    }
    if (!canScrollBackward && !canScrollForward) {
        return LazyScrollbarMetrics(visible = false, thumbFraction = 1f, scrollFraction = 0f)
    }
    if (totalItems <= visibleItemsCount) {
        return LazyScrollbarMetrics(visible = false, thumbFraction = 1f, scrollFraction = 0f)
    }
    val firstItemProgress = if (firstVisibleItemSize > 0) {
        (firstVisibleItemScrollOffset.toFloat() / firstVisibleItemSize.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val scrollableItems = (totalItems - visibleItemsCount).coerceAtLeast(1).toFloat()
    val scrollFraction = when {
        !canScrollBackward -> 0f
        !canScrollForward -> 1f
        else -> ((firstVisibleItemIndex + firstItemProgress) / scrollableItems).coerceIn(0f, 1f)
    }
    val thumbFraction = (visibleItemsCount.toFloat() / totalItems.toFloat()).coerceIn(0.06f, 0.85f)
    return LazyScrollbarMetrics(
        visible = true,
        thumbFraction = thumbFraction,
        scrollFraction = scrollFraction,
    )
}

internal fun computeScrollbarTopPaddingPx(
    minTopPaddingPx: Float,
    anchorBottomPx: Float?,
): Float {
    if (anchorBottomPx == null) return minTopPaddingPx
    return maxOf(minTopPaddingPx, anchorBottomPx)
}

/**
 * Interactive vertical scrollbar overlay for long [androidx.compose.foundation.lazy.LazyColumn] lists
 * (playlists, albums, etc.). Supports drag-to-fast-scroll and tap-to-jump on both mobile and desktop.
 *
 * When [startAfterItemKey] is provided, the top of the scrollbar track starts directly below that
 * item while it is visible (e.g. below the track search bar), and smoothly docks at [topPadding]
 * once the item scrolls out of view.
 */
@Composable
fun LazyColumnScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    topPadding: Dp = 8.dp,
    bottomPadding: Dp = 8.dp,
    minThumbHeight: Dp = 38.dp,
    touchWidth: Dp = 22.dp,
    startAfterItemKey: Any? = null,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var frozenDragTopPaddingPx by remember { mutableFloatStateOf(-1f) }
    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var recentlyScrolled by remember { mutableStateOf(false) }

    val minTopPaddingPx = with(density) { topPadding.toPx() }
    val dynamicTopPaddingPx by remember(listState, startAfterItemKey, minTopPaddingPx) {
        derivedStateOf {
            if (startAfterItemKey == null) {
                minTopPaddingPx
            } else {
                val info = listState.layoutInfo
                val anchor = info.visibleItemsInfo.firstOrNull { it.key == startAfterItemKey }
                val anchorBottomPx = anchor?.let { (info.beforeContentPadding + it.offset + it.size).toFloat() }
                computeScrollbarTopPaddingPx(
                    minTopPaddingPx = minTopPaddingPx,
                    anchorBottomPx = anchorBottomPx,
                )
            }
        }
    }
    val effectiveTopPaddingPx = if (isDragging && frozenDragTopPaddingPx >= 0f) {
        frozenDragTopPaddingPx
    } else {
        dynamicTopPaddingPx
    }
    val effectiveTopPaddingDp = with(density) { effectiveTopPaddingPx.toDp() }

    val metrics by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            computeLazyScrollbarMetrics(
                totalItems = info.totalItemsCount,
                visibleItemsCount = info.visibleItemsInfo.size,
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                firstVisibleItemSize = first?.size ?: 0,
                canScrollBackward = listState.canScrollBackward,
                canScrollForward = listState.canScrollForward,
            )
        }
    }

    LaunchedEffect(listState.isScrollInProgress, isDragging) {
        if (listState.isScrollInProgress || isDragging) {
            recentlyScrolled = true
        } else if (recentlyScrolled) {
            delay(1200L)
            recentlyScrolled = false
        }
    }

    if (!metrics.visible) return

    val active = isDragging || isHovered || recentlyScrolled
    val thumbAlpha by animateFloatAsState(
        targetValue = if (active) 0.78f else 0.30f,
        animationSpec = tween(durationMillis = if (active) 120 else 320),
        label = "lazyScrollbarAlpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging || isHovered) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 120),
        label = "lazyScrollbarWidth",
    )

    val effectiveFraction = if (isDragging) dragFraction else metrics.scrollFraction
    val minThumbPx = with(density) { minThumbHeight.toPx() }
    val thumbEndMarginPx = with(density) { 3.dp.toPx() }

    fun jumpToY(yPx: Float) {
        val totalItems = listState.layoutInfo.totalItemsCount
        if (totalItems <= 1 || trackHeightPx <= 1f) return
        val thumbHeightPx = (trackHeightPx * metrics.thumbFraction).coerceIn(minThumbPx, trackHeightPx)
        val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val fraction = ((yPx - thumbHeightPx / 2f) / travelPx).coerceIn(0f, 1f)
        dragFraction = fraction
        val maxIndex = (totalItems - 1).coerceAtLeast(0)
        val targetIndex = (fraction * maxIndex).roundToInt().coerceIn(0, maxIndex)
        scope.launch {
            listState.scrollToItem(targetIndex)
        }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(top = effectiveTopPaddingDp, bottom = bottomPadding)
            .width(touchWidth)
            .onSizeChanged { trackHeightPx = it.height.toFloat() }
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(listState) {
                detectTapGestures { offset ->
                    jumpToY(offset.y)
                }
            }
            .pointerInput(listState) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        frozenDragTopPaddingPx = dynamicTopPaddingPx
                        isDragging = true
                        jumpToY(offset.y)
                    },
                    onDragEnd = {
                        isDragging = false
                        frozenDragTopPaddingPx = -1f
                    },
                    onDragCancel = {
                        isDragging = false
                        frozenDragTopPaddingPx = -1f
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        jumpToY(change.position.y)
                    },
                )
            },
    ) {
        val thumbColor = colors.controlsColorPrimaryTextEnabled.copy(alpha = thumbAlpha)
        Canvas(modifier = Modifier.matchParentSize()) {
            val h = size.height
            if (h <= 1f) return@Canvas
            val thumbH = (h * metrics.thumbFraction).coerceIn(minThumbPx.coerceAtMost(h), h)
            val travel = (h - thumbH).coerceAtLeast(0f)
            val top = travel * effectiveFraction
            val barW = thumbWidth.toPx()
            val left = (size.width - barW - thumbEndMarginPx).coerceAtLeast(0f)
            val radius = barW / 2f
            drawRoundRect(
                color = thumbColor,
                topLeft = Offset(left, top),
                size = Size(barW, thumbH),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}

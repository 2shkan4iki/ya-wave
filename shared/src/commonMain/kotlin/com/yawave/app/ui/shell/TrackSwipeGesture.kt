package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class TrackSwipeDirection {
    None,
    Next,
    Prev,
}

internal const val TRACK_SWIPE_MIN_DISTANCE_DP = 56f
internal const val TRACK_SWIPE_MIN_VELOCITY_DP_PER_SEC = 500f
internal const val TRACK_SWIPE_SLOP_RATIO = 1.25f

internal fun resolveTrackSwipeDirection(
    dragOffsetPx: Float,
    velocityXPxPerSec: Float,
    distanceThresholdPx: Float,
    velocityThresholdPxPerSec: Float,
    canPrev: Boolean = true,
    canNext: Boolean = true,
): TrackSwipeDirection {
    val dist = distanceThresholdPx.coerceAtLeast(1f)
    val vel = velocityThresholdPxPerSec.coerceAtLeast(1f)
    if (canNext && (dragOffsetPx <= -dist || (dragOffsetPx < -dist * 0.3f && velocityXPxPerSec <= -vel))) {
        return TrackSwipeDirection.Next
    }
    if (canPrev && (dragOffsetPx >= dist || (dragOffsetPx > dist * 0.3f && velocityXPxPerSec >= vel))) {
        return TrackSwipeDirection.Prev
    }
    return TrackSwipeDirection.None
}

internal class TrackSwipeController(
    val offsetX: Animatable<Float, *>,
)

@Composable
internal fun rememberTrackSwipeController(): TrackSwipeController {
    val anim = remember { Animatable(0f) }
    return remember(anim) { TrackSwipeController(anim) }
}

/**
 * Horizontal swipe gesture for switching tracks (swipe left -> next, swipe right -> prev).
 * Yields to vertical scrolling, taps, and already-consumed edge swipe-back gestures.
 */
@Composable
internal fun Modifier.horizontalTrackSwipe(
    enabled: Boolean,
    controller: TrackSwipeController,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    canPrev: Boolean = true,
    canNext: Boolean = true,
    maxVisualOffsetDp: Float = 72f,
    visualDamping: Float = 0.45f,
): Modifier {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentEnabled = rememberUpdatedState(enabled)
    val currentOnPrev = rememberUpdatedState(onPrev)
    val currentOnNext = rememberUpdatedState(onNext)
    val currentCanPrev = rememberUpdatedState(canPrev)
    val currentCanNext = rememberUpdatedState(canNext)

    val distThresholdPx = with(density) { TRACK_SWIPE_MIN_DISTANCE_DP.dp.toPx() }
    val velThresholdPx = with(density) { TRACK_SWIPE_MIN_VELOCITY_DP_PER_SEC.dp.toPx() }
    val maxVisualPx = with(density) { maxVisualOffsetDp.dp.toPx() }

    return this.pointerInput(controller, distThresholdPx, velThresholdPx, maxVisualPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (!currentEnabled.value) return@awaitEachGesture

            val touchSlop = viewConfiguration.touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            var dragStarted = false
            var rawDx = 0f
            var completed = false

            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (dragStarted && !change.isConsumed) {
                        change.consume()
                        completed = true
                    }
                    break
                }
                if (change.isConsumed) {
                    if (dragStarted) {
                        scope.launch {
                            controller.offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                        }
                    }
                    return@awaitEachGesture
                }

                val totalDx = change.position.x - down.position.x
                val totalDy = change.position.y - down.position.y

                if (!dragStarted) {
                    if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                        if (abs(totalDx) > abs(totalDy) * TRACK_SWIPE_SLOP_RATIO) {
                            dragStarted = true
                            change.consume()
                            rawDx = totalDx
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val visual = (rawDx * visualDamping).coerceIn(-maxVisualPx, maxVisualPx)
                            scope.launch { controller.offsetX.snapTo(visual) }
                        } else {
                            return@awaitEachGesture
                        }
                    }
                } else {
                    val dx = change.positionChange().x
                    change.consume()
                    rawDx += dx
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val visual = (rawDx * visualDamping).coerceIn(-maxVisualPx, maxVisualPx)
                    scope.launch { controller.offsetX.snapTo(visual) }
                }
            }

            if (dragStarted) {
                if (completed) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    when (
                        resolveTrackSwipeDirection(
                            dragOffsetPx = rawDx,
                            velocityXPxPerSec = velocityX,
                            distanceThresholdPx = distThresholdPx,
                            velocityThresholdPxPerSec = velThresholdPx,
                            canPrev = currentCanPrev.value,
                            canNext = currentCanNext.value,
                        )
                    ) {
                        TrackSwipeDirection.Next -> currentOnNext.value()
                        TrackSwipeDirection.Prev -> currentOnPrev.value()
                        TrackSwipeDirection.None -> Unit
                    }
                }
                scope.launch {
                    controller.offsetX.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                    )
                }
            }
        }
    }
}

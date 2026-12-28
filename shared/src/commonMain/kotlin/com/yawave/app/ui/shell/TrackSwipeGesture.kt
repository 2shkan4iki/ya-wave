package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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

internal fun resolveAdjacentTrack(player: PlayerUiState, delta: Int): Track? {
    if (player.queue.isEmpty() || player.index !in player.queue.indices) return null
    return when {
        delta < 0 -> when {
            player.index > 0 -> player.queue[player.index - 1]
            player.repeatMode == RepeatMode.All && !player.trailerMode && player.queue.size > 1 ->
                player.queue.last()
            else -> null
        }
        delta > 0 -> when {
            player.index + 1 < player.queue.size -> player.queue[player.index + 1]
            player.repeatMode == RepeatMode.All && !player.trailerMode && !player.isWaveQueue && player.queue.size > 1 ->
                player.queue.first()
            else -> null
        }
        else -> null
    }
}

internal class InteractiveTrackSwipeController(
    val offsetX: Animatable<Float, *>,
) {
    var isDragging: Boolean by mutableStateOf(false)
        internal set
    var isCommitting: Boolean by mutableStateOf(false)
        internal set
    var pendingDirection: TrackSwipeDirection by mutableStateOf(TrackSwipeDirection.None)
        internal set
    var committedTrackId: String? by mutableStateOf(null)
        internal set
    internal var activeTrackId: String? = null
    private var commitGeneration: Long = 0L

    fun effectiveOffsetX(currentTrackId: String?): Float {
        if (isCommitting && committedTrackId != currentTrackId) {
            return 0f
        }
        return offsetX.value
    }

    suspend fun animateProgrammaticSwitch(
        direction: TrackSwipeDirection,
        pageWidthPx: Float,
        currentTrackId: String? = activeTrackId,
    ): Boolean {
        if (direction == TrackSwipeDirection.None || isCommitting || pageWidthPx <= 1f) return false
        val generation = ++commitGeneration
        isDragging = false
        isCommitting = true
        pendingDirection = direction
        committedTrackId = currentTrackId
        val targetX = if (direction == TrackSwipeDirection.Next) -pageWidthPx else pageWidthPx
        return try {
            val result = offsetX.animateTo(
                targetValue = targetX,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            )
            val finished = result.endReason == AnimationEndReason.Finished && commitGeneration == generation
            if (!finished && commitGeneration == generation) {
                resetImmediate()
            }
            finished
        } catch (e: CancellationException) {
            if (commitGeneration == generation) {
                resetImmediate()
            }
            if (!currentCoroutineContext().isActive) throw e
            false
        }
    }

    internal fun interruptCommit() {
        resetImmediate()
    }

    internal fun resetImmediate() {
        commitGeneration++
        isDragging = false
        isCommitting = false
        pendingDirection = TrackSwipeDirection.None
        committedTrackId = null
    }
}

@Composable
internal fun rememberInteractiveTrackSwipeController(trackId: String?): InteractiveTrackSwipeController {
    val anim = remember { Animatable(0f) }
    val controller = remember(anim) { InteractiveTrackSwipeController(anim) }
    controller.activeTrackId = trackId

    LaunchedEffect(trackId, controller) {
        if (controller.isCommitting) {
            if (trackId != controller.committedTrackId) {
                controller.offsetX.snapTo(0f)
                controller.resetImmediate()
            }
        } else if (!controller.isDragging && controller.offsetX.value != 0f) {
            controller.offsetX.snapTo(0f)
        }
    }

    LaunchedEffect(controller.isCommitting, controller.committedTrackId, controller) {
        if (!controller.isCommitting) return@LaunchedEffect
        delay(1200L)
        if (controller.isCommitting && controller.activeTrackId == controller.committedTrackId) {
            controller.isCommitting = false
            controller.pendingDirection = TrackSwipeDirection.None
            controller.committedTrackId = null
            controller.offsetX.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    return controller
}

/**
 * Full-width interactive horizontal track swipe modifier driving a pager-style [offsetX] in pixels.
 * Tracks 1:1 when an adjacent track exists, rubber-bands when at a boundary, commits with a smooth
 * slide-out animation before invoking [onPrev]/[onNext], and yields to vertical scrolls and taps.
 */
@Composable
internal fun Modifier.interactiveTrackSwipe(
    enabled: Boolean,
    controller: InteractiveTrackSwipeController,
    pageWidthPxProvider: () -> Float,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
): Modifier {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentEnabled = rememberUpdatedState(enabled)
    val currentPageWidthPx = rememberUpdatedState(pageWidthPxProvider)
    val currentCanPrev = rememberUpdatedState(canPrev)
    val currentCanNext = rememberUpdatedState(canNext)
    val currentOnPrev = rememberUpdatedState(onPrev)
    val currentOnNext = rememberUpdatedState(onNext)

    val rubberBandMaxPx = with(density) { 56.dp.toPx() }
    val minDistPx = with(density) { 48.dp.toPx() }
    val maxDistPx = with(density) { 96.dp.toPx() }
    val velThresholdPx = with(density) { 480.dp.toPx() }

    return this.pointerInput(controller, rubberBandMaxPx, minDistPx, maxDistPx, velThresholdPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!currentEnabled.value || controller.isCommitting) return@awaitEachGesture

            val touchSlop = viewConfiguration.touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            var dragStarted = false
            var rawDx = 0f
            var completed = false

            fun mapVisualOffset(dx: Float, pageWidth: Float): Float = when {
                dx > 0f && currentCanPrev.value -> dx.coerceIn(0f, pageWidth)
                dx > 0f -> (dx * 0.22f).coerceIn(0f, rubberBandMaxPx)
                dx < 0f && currentCanNext.value -> dx.coerceIn(-pageWidth, 0f)
                dx < 0f -> (dx * 0.22f).coerceIn(-rubberBandMaxPx, 0f)
                else -> 0f
            }

            try {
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
                            controller.isDragging = false
                            scope.launch {
                                controller.offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                )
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
                                controller.isDragging = true
                                change.consume()
                                rawDx = totalDx
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val pageWidth = currentPageWidthPx.value().coerceAtLeast(1f)
                                val visual = mapVisualOffset(rawDx, pageWidth)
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
                        val pageWidth = currentPageWidthPx.value().coerceAtLeast(1f)
                        val visual = mapVisualOffset(rawDx, pageWidth)
                        scope.launch { controller.offsetX.snapTo(visual) }
                    }
                }

                if (dragStarted) {
                    controller.isDragging = false
                    val pageWidth = currentPageWidthPx.value()
                    val distThreshold = if (pageWidth > 1f) {
                        minOf(pageWidth * 0.22f, maxDistPx).coerceAtLeast(minDistPx)
                    } else {
                        minDistPx
                    }
                    val direction = if (completed) {
                        val velocityX = velocityTracker.calculateVelocity().x
                        resolveTrackSwipeDirection(
                            dragOffsetPx = rawDx,
                            velocityXPxPerSec = velocityX,
                            distanceThresholdPx = distThreshold,
                            velocityThresholdPxPerSec = velThresholdPx,
                            canPrev = currentCanPrev.value,
                            canNext = currentCanNext.value,
                        )
                    } else {
                        TrackSwipeDirection.None
                    }

                    when (direction) {
                        TrackSwipeDirection.Next -> {
                            if (pageWidth <= 1f) {
                                currentOnNext.value()
                            } else {
                                scope.launch {
                                    if (
                                        controller.animateProgrammaticSwitch(
                                            direction = TrackSwipeDirection.Next,
                                            pageWidthPx = pageWidth,
                                        )
                                    ) {
                                        currentOnNext.value()
                                    }
                                }
                            }
                        }
                        TrackSwipeDirection.Prev -> {
                            if (pageWidth <= 1f) {
                                currentOnPrev.value()
                            } else {
                                scope.launch {
                                    if (
                                        controller.animateProgrammaticSwitch(
                                            direction = TrackSwipeDirection.Prev,
                                            pageWidthPx = pageWidth,
                                        )
                                    ) {
                                        currentOnPrev.value()
                                    }
                                }
                            }
                        }
                        TrackSwipeDirection.None -> {
                            scope.launch {
                                controller.offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    }
                }
            } finally {
                if (controller.isDragging) {
                    controller.isDragging = false
                }
            }
        }
    }
}

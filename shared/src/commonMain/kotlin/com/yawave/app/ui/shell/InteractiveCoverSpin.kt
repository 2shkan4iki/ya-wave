package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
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
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun computeInteractiveCoverSpinProgress(
    dragDxPx: Float,
    dragSpanPx: Float,
    canSpinInDirection: Boolean,
): Float {
    val safeSpan = dragSpanPx.coerceAtLeast(1f)
    val absDx = abs(dragDxPx)
    return if (canSpinInDirection) {
        (absDx / safeSpan).coerceIn(0f, 1f)
    } else {
        (absDx / (safeSpan * 4f)).coerceIn(0f, 0.16f)
    }
}

internal fun shouldCommitInteractiveCoverSpin(
    progress: Float,
    velocityXPxPerSec: Float,
    direction: MiniPlayerCoverSpinDirection,
    canSpinInDirection: Boolean,
): Boolean {
    if (!canSpinInDirection) return false
    val directionalVelocity = if (direction == MiniPlayerCoverSpinDirection.Left) {
        -velocityXPxPerSec
    } else {
        velocityXPxPerSec
    }
    if (directionalVelocity <= -320f && progress < 0.70f) return false
    return progress >= 0.36f || (directionalVelocity >= 420f && progress >= 0.10f)
}

internal fun resolveAdjacentQueueTrack(player: PlayerUiState, delta: Int): Track? {
    if (player.trailerMode) return null
    val queue = player.queue
    if (queue.size <= 1 || player.index !in queue.indices) return null
    val candidate = player.index + delta
    return when {
        candidate in queue.indices -> queue[candidate]
        player.repeatMode == RepeatMode.All && (delta < 0 || !player.isWaveQueue) ->
            queue[candidate.mod(queue.size)]
        else -> null
    }
}

@Stable
internal class InteractiveCoverSpinController(
    internal val scope: CoroutineScope,
) {
    var isInteracting by mutableStateOf(false)
        internal set
    val progressAnim = Animatable(0f)
    val dragProgress: Float
        get() = progressAnim.value
    var dragDirection by mutableStateOf(MiniPlayerCoverSpinDirection.Left)
        internal set
    var previewCoverUrl by mutableStateOf<String?>(null)
        internal set

    private var committedFromTrackId: String? = null
    private var settleJob: Job? = null
    private var settleToken: Long = 0L

    internal fun cancelSettleJob() {
        settleToken++
        settleJob?.cancel()
        settleJob = null
    }

    internal fun launchSettle(block: suspend (isCurrent: () -> Boolean) -> Unit) {
        val token = ++settleToken
        settleJob?.cancel()
        settleJob = scope.launch {
            block { settleToken == token }
        }
    }

    internal fun markCommitted(fromTrackId: String?) {
        committedFromTrackId = fromTrackId
    }

    fun consumeCommittedFromTrackId(prevTrackId: String?): Boolean {
        if (committedFromTrackId != null && committedFromTrackId == prevTrackId) {
            committedFromTrackId = null
            return true
        }
        return false
    }

    fun resetImmediate() {
        cancelSettleJob()
        isInteracting = false
        previewCoverUrl = null
        committedFromTrackId = null
        scope.launch {
            progressAnim.snapTo(0f)
        }
    }
}

@Composable
internal fun rememberInteractiveCoverSpinController(): InteractiveCoverSpinController {
    val scope = rememberCoroutineScope()
    return remember(scope) { InteractiveCoverSpinController(scope) }
}

@Composable
internal fun Modifier.interactiveCoverSpin(
    enabled: Boolean,
    controller: InteractiveCoverSpinController,
    currentTrackId: String?,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    canPrev: Boolean,
    canNext: Boolean,
    dragSpanPx: Float,
    onPrev: () -> Unit,
    onNext: () -> Unit,
): Modifier {
    if (!enabled) return this

    val currentTrackIdState = rememberUpdatedState(currentTrackId)
    val prevCoverUrlState = rememberUpdatedState(prevCoverUrl)
    val nextCoverUrlState = rememberUpdatedState(nextCoverUrl)
    val canPrevState = rememberUpdatedState(canPrev)
    val canNextState = rememberUpdatedState(canNext)
    val dragSpanPxState = rememberUpdatedState(dragSpanPx)
    val onPrevState = rememberUpdatedState(onPrev)
    val onNextState = rememberUpdatedState(onNext)

    return this.pointerInput(enabled, controller) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val touchSlop = viewConfiguration.touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)

            var dragStarted = false
            var settled = false
            var totalDx = 0f
            var totalDy = 0f
            var activeDir = MiniPlayerCoverSpinDirection.Left
            var activeCanSpin = false
            var completed = false

            fun updateDragVisual(dx: Float) {
                val dir = when {
                    dx < 0f -> MiniPlayerCoverSpinDirection.Left
                    dx > 0f -> MiniPlayerCoverSpinDirection.Right
                    else -> activeDir
                }
                val canSpin = if (dir == MiniPlayerCoverSpinDirection.Left) {
                    canNextState.value
                } else {
                    canPrevState.value
                }
                val preview = if (dir == MiniPlayerCoverSpinDirection.Left) {
                    nextCoverUrlState.value
                } else {
                    prevCoverUrlState.value
                }
                activeDir = dir
                activeCanSpin = canSpin
                controller.isInteracting = true
                controller.dragDirection = dir
                controller.previewCoverUrl = preview
                val targetProgress = computeInteractiveCoverSpinProgress(
                    dragDxPx = dx,
                    dragSpanPx = dragSpanPxState.value,
                    canSpinInDirection = canSpin,
                )
                controller.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    controller.progressAnim.snapTo(targetProgress)
                }
            }

            fun launchCancelSettle() {
                settled = true
                controller.launchSettle { isCurrent ->
                    try {
                        controller.progressAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 440f),
                        )
                    } finally {
                        if (isCurrent()) {
                            controller.isInteracting = false
                            controller.previewCoverUrl = null
                        }
                    }
                }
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
                            launchCancelSettle()
                        }
                        return@awaitEachGesture
                    }

                    if (!dragStarted) {
                        totalDx = change.position.x - down.position.x
                        totalDy = change.position.y - down.position.y
                        if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                            dragStarted = true
                            controller.cancelSettleJob()
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            updateDragVisual(totalDx)
                        } else if (abs(totalDy) > touchSlop) {
                            return@awaitEachGesture
                        }
                    } else {
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        updateDragVisual(totalDx)
                    }
                }

                if (dragStarted) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    val dir = activeDir
                    val canSpin = activeCanSpin
                    val progress = controller.dragProgress
                    val commit = completed && shouldCommitInteractiveCoverSpin(
                        progress = progress,
                        velocityXPxPerSec = velocityX,
                        direction = dir,
                        canSpinInDirection = canSpin,
                    )
                    if (commit) {
                        settled = true
                        val fromTrackId = currentTrackIdState.value
                        val onCommit = if (dir == MiniPlayerCoverSpinDirection.Left) {
                            onNextState.value
                        } else {
                            onPrevState.value
                        }
                        controller.launchSettle { isCurrent ->
                            try {
                                controller.markCommitted(fromTrackId)
                                if (controller.dragProgress < 0.5f) {
                                    controller.progressAnim.animateTo(
                                        targetValue = 0.5f,
                                        animationSpec = tween(durationMillis = 110, easing = FastOutLinearInEasing),
                                    )
                                    onCommit()
                                    controller.progressAnim.animateTo(
                                        targetValue = 1f,
                                        animationSpec = spring(dampingRatio = 0.54f, stiffness = 460f),
                                    )
                                } else {
                                    onCommit()
                                    controller.progressAnim.animateTo(
                                        targetValue = 1f,
                                        animationSpec = spring(dampingRatio = 0.56f, stiffness = 460f),
                                    )
                                }
                            } finally {
                                if (isCurrent()) {
                                    controller.isInteracting = false
                                    controller.previewCoverUrl = null
                                    controller.progressAnim.snapTo(0f)
                                }
                            }
                        }
                    } else {
                        launchCancelSettle()
                    }
                }
            } finally {
                if (dragStarted && !settled) {
                    controller.isInteracting = false
                    controller.previewCoverUrl = null
                    controller.scope.launch {
                        controller.progressAnim.snapTo(0f)
                    }
                }
            }
        }
    }
}

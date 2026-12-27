package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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

    /**
     * Signed 3D spin progress in `[-1f, +1f]`: negative spins Left (next track),
     * positive spins Right (previous track). Kept continuous across `0f` so reversing
     * drag direction glides smoothly without snapping.
     */
    val signedProgressAnim = Animatable(0f)

    val dragProgress: Float
        get() = abs(signedProgressAnim.value)

    private var preferredDirection by mutableStateOf(MiniPlayerCoverSpinDirection.Left)

    val dragDirection: MiniPlayerCoverSpinDirection
        get() = when {
            signedProgressAnim.value < -0.0005f -> MiniPlayerCoverSpinDirection.Left
            signedProgressAnim.value > 0.0005f -> MiniPlayerCoverSpinDirection.Right
            else -> preferredDirection
        }

    var previewCoverUrl by mutableStateOf<String?>(null)
        internal set

    private var committedFromTrackId: String? = null
    private var motionJob: Job? = null
    private var motionToken: Long = 0L

    internal fun cancelMotionJob() {
        motionToken++
        motionJob?.cancel()
        motionJob = null
    }

    internal fun setPreferredDirection(dir: MiniPlayerCoverSpinDirection) {
        preferredDirection = dir
    }

    internal fun trackToward(signedTarget: Float) {
        motionJob?.cancel()
        motionJob = scope.launch {
            signedProgressAnim.animateTo(
                targetValue = signedTarget,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 780f,
                ),
            )
        }
    }

    internal fun launchSettle(block: suspend (isCurrent: () -> Boolean) -> Unit) {
        val token = ++motionToken
        motionJob?.cancel()
        motionJob = scope.launch {
            block { motionToken == token }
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
        cancelMotionJob()
        isInteracting = false
        previewCoverUrl = null
        committedFromTrackId = null
        scope.launch {
            signedProgressAnim.snapTo(0f)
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
            var rawTotalDx = 0f
            var rawTotalDy = 0f
            var effectiveDx = 0f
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
                controller.setPreferredDirection(dir)
                controller.previewCoverUrl = preview
                val magnitude = computeInteractiveCoverSpinProgress(
                    dragDxPx = dx,
                    dragSpanPx = dragSpanPxState.value,
                    canSpinInDirection = canSpin,
                )
                val signedTarget = if (dir == MiniPlayerCoverSpinDirection.Left) -magnitude else magnitude
                controller.trackToward(signedTarget)
            }

            fun launchCancelSettle(releaseVelocityX: Float = 0f) {
                settled = true
                val span = dragSpanPxState.value.coerceAtLeast(1f)
                val signedInitialVelocity = (releaseVelocityX / span).coerceIn(-5f, 5f)
                controller.launchSettle { isCurrent ->
                    try {
                        controller.signedProgressAnim.animateTo(
                            targetValue = 0f,
                            initialVelocity = signedInitialVelocity,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = 300f),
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
                        rawTotalDx = change.position.x - down.position.x
                        rawTotalDy = change.position.y - down.position.y
                        if (abs(rawTotalDx) > touchSlop && abs(rawTotalDx) > abs(rawTotalDy) * 1.15f) {
                            dragStarted = true
                            controller.cancelMotionJob()
                            change.consume()
                            // Subtract touchSlop so rotation starts seamlessly from 0° with zero snap
                            effectiveDx = if (rawTotalDx > 0f) {
                                (rawTotalDx - touchSlop).coerceAtLeast(0f)
                            } else {
                                (rawTotalDx + touchSlop).coerceAtMost(0f)
                            }
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            updateDragVisual(effectiveDx)
                        } else if (abs(rawTotalDy) > touchSlop) {
                            return@awaitEachGesture
                        }
                    } else {
                        val delta = change.positionChange()
                        effectiveDx += delta.x
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        updateDragVisual(effectiveDx)
                    }
                }

                if (dragStarted) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    val dir = activeDir
                    val canSpin = activeCanSpin
                    val progress = maxOf(
                        controller.dragProgress,
                        computeInteractiveCoverSpinProgress(effectiveDx, dragSpanPxState.value, canSpin),
                    )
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
                        val targetSigned = if (dir == MiniPlayerCoverSpinDirection.Left) -1f else 1f
                        val span = dragSpanPxState.value.coerceAtLeast(1f)
                        val rawVel = (velocityX / span).coerceIn(-6.5f, 6.5f)
                        // Guarantee smooth forward momentum even after a slow drag release
                        val initialVel = if (targetSigned < 0f) {
                            minOf(rawVel, -1.35f)
                        } else {
                            maxOf(rawVel, 1.35f)
                        }
                        controller.launchSettle { isCurrent ->
                            try {
                                controller.markCommitted(fromTrackId)
                                var callbackFired = false
                                if (abs(controller.signedProgressAnim.value) >= 0.5f) {
                                    callbackFired = true
                                    onCommit()
                                }
                                controller.signedProgressAnim.animateTo(
                                    targetValue = targetSigned,
                                    initialVelocity = initialVel,
                                    animationSpec = spring(
                                        dampingRatio = 0.74f,
                                        stiffness = 240f,
                                    ),
                                ) {
                                    if (!callbackFired && abs(value) >= 0.5f) {
                                        callbackFired = true
                                        onCommit()
                                    }
                                }
                                if (!callbackFired && isCurrent()) {
                                    onCommit()
                                }
                            } finally {
                                if (isCurrent()) {
                                    controller.isInteracting = false
                                    controller.previewCoverUrl = null
                                    controller.signedProgressAnim.snapTo(0f)
                                }
                            }
                        }
                    } else {
                        launchCancelSettle(releaseVelocityX = velocityX)
                    }
                }
            } finally {
                if (dragStarted && !settled) {
                    controller.isInteracting = false
                    controller.previewCoverUrl = null
                    controller.scope.launch {
                        controller.signedProgressAnim.snapTo(0f)
                    }
                }
            }
        }
    }
}

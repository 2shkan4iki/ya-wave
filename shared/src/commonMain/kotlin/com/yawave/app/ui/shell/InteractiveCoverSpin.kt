package com.yawave.app.ui.shell

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS = 9f

internal fun computeInteractiveCoverSpinProgress(
    dragDxPx: Float,
    dragSpanPx: Float,
    canSpinInDirection: Boolean,
    maxHalfTurns: Float = MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
): Float {
    val safeSpan = dragSpanPx.coerceAtLeast(1f)
    val absDx = abs(dragDxPx)
    return if (canSpinInDirection) {
        (absDx / safeSpan).coerceIn(0f, maxHalfTurns.coerceAtLeast(1f))
    } else {
        (absDx / (safeSpan * 4f)).coerceIn(0f, 0.16f)
    }
}

internal fun computeMultiTurnCommitTarget(
    currentProgress: Float,
    directionalVelocity: Float,
    maxHalfTurns: Float = MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
): Float {
    val safeProgress = currentProgress.coerceAtLeast(0f)
    val vel = directionalVelocity.coerceAtLeast(0f)
    val extraFullTurns = when {
        vel >= 5.2f -> 3
        vel >= 2.8f -> 2
        vel >= 1.1f -> 1
        else -> 0
    }
    val minHalfTurn = if (safeProgress <= 0.92f) {
        1
    } else {
        val base = kotlin.math.ceil(safeProgress - 0.15f).toInt().coerceAtLeast(1)
        if (base % 2 == 1) base else base + 1
    }
    val maxOdd = maxHalfTurns.toInt().let { if (it % 2 == 1) it else (it - 1).coerceAtLeast(1) }
    val target = (minHalfTurn + extraFullTurns * 2).coerceAtMost(maxOdd)
    return (if (target % 2 == 1) target else (target - 1).coerceAtLeast(1)).toFloat()
}

internal fun evaluateInteractiveCoverSpin(
    progress: Float,
    direction: MiniPlayerCoverSpinDirection,
): MiniPlayerCoverSpinFrame {
    val p = progress.coerceAtLeast(0f)
    val sign = if (direction == MiniPlayerCoverSpinDirection.Left) -1f else 1f
    val halfTurnIndex = kotlin.math.floor(p + 0.5f).toInt()
    val showIncoming = (halfTurnIndex % 2) != 0
    val localPhase = p - halfTurnIndex
    val rotationYDeg = sign * (localPhase * 180f)
    val edgeFactor = abs(kotlin.math.sin(p * kotlin.math.PI)).toFloat()
    val scale = 1f - 0.14f * edgeFactor
    return MiniPlayerCoverSpinFrame(
        rotationYDeg = rotationYDeg,
        showIncoming = showIncoming,
        scale = scale,
    )
}

internal fun computeInteractiveSpinButtonLift(progress: Float): Float =
    abs(kotlin.math.sin(progress.coerceAtLeast(0f) * kotlin.math.PI)).toFloat().coerceIn(0f, 1f)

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
     * Signed 3D spin progress in `[-MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS, +MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS]`:
     * negative spins Left (next track), positive spins Right (previous track). Kept continuous across `0f`
     * so reversing drag direction glides smoothly without snapping.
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

    var lockedOutgoingCoverUrl by mutableStateOf<String?>(null)
        internal set
    private var prevPreviewUrl by mutableStateOf<String?>(null)
    private var nextPreviewUrl by mutableStateOf<String?>(null)

    val previewCoverUrl: String?
        get() = if (dragDirection == MiniPlayerCoverSpinDirection.Left) nextPreviewUrl else prevPreviewUrl

    private var committedFromTrackId: String? = null
    private var motionJob: Job? = null
    private var motionToken: Long = 0L
    private var targetSignedProgress: Float = 0f
    internal var lastSmoothVelocity: Float = 0f
        private set

    internal fun cancelMotionJob() {
        motionToken++
        motionJob?.cancel()
        motionJob = null
    }

    internal fun setPreferredDirection(dir: MiniPlayerCoverSpinDirection) {
        preferredDirection = dir
    }

    internal fun setCoverUrls(outgoingUrl: String?, prevUrl: String?, nextUrl: String?) {
        lockedOutgoingCoverUrl = outgoingUrl
        prevPreviewUrl = prevUrl
        nextPreviewUrl = nextUrl
    }

    internal fun updateTarget(signedTarget: Float) {
        targetSignedProgress = signedTarget.coerceIn(
            -MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
            MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
        )
    }

    /**
     * Runs a single vsync-locked exponential smoothing loop for the duration of a drag
     * so high-frequency mouse polling never cancels/restarts animations or resets velocity.
     */
    internal fun startDragTracking(initialTarget: Float) {
        val token = ++motionToken
        motionJob?.cancel()
        targetSignedProgress = initialTarget.coerceIn(
            -MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
            MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS,
        )
        lastSmoothVelocity = 0f
        motionJob = scope.launch {
            if (abs(signedProgressAnim.value) > 0.5f) {
                signedProgressAnim.snapTo(
                    signedProgressAnim.value - kotlin.math.round(signedProgressAnim.value),
                )
            }
            var lastNanos = withFrameNanos { it }
            while (motionToken == token) {
                val nowNanos = withFrameNanos { it }
                val dtSec = ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = nowNanos
                val current = signedProgressAnim.value
                val target = targetSignedProgress
                val diff = target - current
                if (abs(diff) > 0.0001f) {
                    val blend = 1f - exp(-26f * dtSec)
                    val next = current + diff * blend
                    lastSmoothVelocity = (next - current) / dtSec
                    signedProgressAnim.snapTo(next)
                } else {
                    lastSmoothVelocity *= 0.5f
                }
            }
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
        lockedOutgoingCoverUrl = null
        prevPreviewUrl = null
        nextPreviewUrl = null
        targetSignedProgress = 0f
        lastSmoothVelocity = 0f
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
    currentCoverUrl: String? = null,
    prevCoverUrl: String?,
    nextCoverUrl: String?,
    canPrev: Boolean,
    canNext: Boolean,
    dragSpanPx: Float,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    allowMultiTurn: Boolean = false,
): Modifier {
    if (!enabled) return this

    val currentTrackIdState = rememberUpdatedState(currentTrackId)
    val currentCoverUrlState = rememberUpdatedState(currentCoverUrl)
    val prevCoverUrlState = rememberUpdatedState(prevCoverUrl)
    val nextCoverUrlState = rememberUpdatedState(nextCoverUrl)
    val canPrevState = rememberUpdatedState(canPrev)
    val canNextState = rememberUpdatedState(canNext)
    val dragSpanPxState = rememberUpdatedState(dragSpanPx)
    val onPrevState = rememberUpdatedState(onPrev)
    val onNextState = rememberUpdatedState(onNext)
    val allowMultiTurnState = rememberUpdatedState(allowMultiTurn)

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

            fun computeSignedTarget(dx: Float): Float {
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
                activeDir = dir
                activeCanSpin = canSpin
                controller.setPreferredDirection(dir)
                val maxHalfTurns = if (allowMultiTurnState.value) MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS else 1f
                val magnitude = computeInteractiveCoverSpinProgress(
                    dragDxPx = dx,
                    dragSpanPx = dragSpanPxState.value,
                    canSpinInDirection = canSpin,
                    maxHalfTurns = maxHalfTurns,
                )
                return if (dir == MiniPlayerCoverSpinDirection.Left) -magnitude else magnitude
            }

            fun launchCancelSettle(releaseVelocityX: Float = 0f) {
                settled = true
                val span = dragSpanPxState.value.coerceAtLeast(1f)
                val trackerVel = (releaseVelocityX / span).coerceIn(-5f, 5f)
                val smoothVel = controller.lastSmoothVelocity.coerceIn(-5f, 5f)
                val blendedVel = (smoothVel * 0.65f + trackerVel * 0.35f).coerceIn(-5f, 5f)
                controller.launchSettle { isCurrent ->
                    try {
                        controller.signedProgressAnim.animateTo(
                            targetValue = 0f,
                            initialVelocity = blendedVel,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 280f),
                        )
                    } finally {
                        if (isCurrent()) {
                            controller.isInteracting = false
                            controller.setCoverUrls(null, null, null)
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
                            change.consume()
                            effectiveDx = if (rawTotalDx > 0f) {
                                (rawTotalDx - touchSlop).coerceAtLeast(0f)
                            } else {
                                (rawTotalDx + touchSlop).coerceAtMost(0f)
                            }
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            controller.isInteracting = true
                            controller.setCoverUrls(
                                outgoingUrl = currentCoverUrlState.value,
                                prevUrl = prevCoverUrlState.value,
                                nextUrl = nextCoverUrlState.value,
                            )
                            controller.startDragTracking(computeSignedTarget(effectiveDx))
                        } else if (abs(rawTotalDy) > touchSlop) {
                            return@awaitEachGesture
                        }
                    } else {
                        val delta = change.positionChange()
                        effectiveDx += delta.x
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        controller.updateTarget(computeSignedTarget(effectiveDx))
                    }
                }

                if (dragStarted) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    val dir = activeDir
                    val canSpin = activeCanSpin
                    val allowMultiTurn = allowMultiTurnState.value
                    val maxHalfTurns = if (allowMultiTurn) MAX_INTERACTIVE_COVER_SPIN_HALF_TURNS else 1f
                    val progress = maxOf(
                        controller.dragProgress,
                        computeInteractiveCoverSpinProgress(
                            dragDxPx = effectiveDx,
                            dragSpanPx = dragSpanPxState.value,
                            canSpinInDirection = canSpin,
                            maxHalfTurns = maxHalfTurns,
                        ),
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
                        val span = dragSpanPxState.value.coerceAtLeast(1f)
                        val trackerVel = (velocityX / span).coerceIn(-14f, 14f)
                        val smoothVel = controller.lastSmoothVelocity.coerceIn(-14f, 14f)
                        val blendedVel = (smoothVel * 0.55f + trackerVel * 0.45f).coerceIn(-14f, 14f)
                        val directionalVel = if (dir == MiniPlayerCoverSpinDirection.Left) -blendedVel else blendedVel
                        val targetTurns = if (allowMultiTurn) {
                            computeMultiTurnCommitTarget(
                                currentProgress = progress,
                                directionalVelocity = directionalVel,
                            )
                        } else {
                            1f
                        }
                        val targetSigned = if (dir == MiniPlayerCoverSpinDirection.Left) -targetTurns else targetTurns
                        val remainingTurns = abs(targetSigned - controller.signedProgressAnim.value)
                        val minKick = if (allowMultiTurn && targetTurns >= 3f) 3.2f else 1.35f
                        val initialVel = if (targetSigned < 0f) {
                            minOf(blendedVel, -minKick)
                        } else {
                            maxOf(blendedVel, minKick)
                        }
                        val settleSpec = if (!allowMultiTurn) {
                            spring<Float>(dampingRatio = 0.84f, stiffness = 210f)
                        } else when {
                            remainingTurns <= 1.2f -> spring<Float>(dampingRatio = 0.80f, stiffness = 240f)
                            remainingTurns <= 3.2f -> spring<Float>(dampingRatio = 0.86f, stiffness = 95f)
                            remainingTurns <= 5.2f -> spring<Float>(dampingRatio = 0.88f, stiffness = 62f)
                            else -> spring<Float>(dampingRatio = 0.90f, stiffness = 46f)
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
                                    animationSpec = settleSpec,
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
                                    controller.setCoverUrls(null, null, null)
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
                    controller.cancelMotionJob()
                    controller.isInteracting = false
                    controller.setCoverUrls(null, null, null)
                    controller.scope.launch {
                        controller.signedProgressAnim.snapTo(0f)
                    }
                }
            }
        }
    }
}

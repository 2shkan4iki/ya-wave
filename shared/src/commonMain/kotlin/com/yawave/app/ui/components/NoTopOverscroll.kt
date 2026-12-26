package com.yawave.app.ui.components

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity
import kotlin.math.min

/**
 * Returns an [OverscrollFactory] that wraps the platform's [LocalOverscrollFactory]
 * while suppressing top overscroll (pulling down past y = 0 or flinging upward into the top edge).
 *
 * Bottom overscroll, horizontal overscroll, and nested-scroll parent gestures (such as
 * pull-to-dismiss) continue to work normally.
 */
@Composable
fun rememberNoTopOverscrollFactory(): OverscrollFactory? {
    val base = LocalOverscrollFactory.current ?: return null
    return remember(base) { NoTopOverscrollFactory(base) }
}

/**
 * Provides a no-top-overscroll [LocalOverscrollFactory] to [content].
 */
@Composable
fun ProvideNoTopOverscroll(
    content: @Composable () -> Unit,
) {
    val factory = rememberNoTopOverscrollFactory()
    CompositionLocalProvider(
        LocalOverscrollFactory provides factory,
        content = content,
    )
}

internal class NoTopOverscrollFactory(
    private val base: OverscrollFactory,
) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect =
        NoTopOverscrollEffect(delegate = base.createOverscrollEffect())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NoTopOverscrollFactory) return false
        return base == other.base
    }

    override fun hashCode(): Int = base.hashCode() * 31 + 17
}

internal class NoTopOverscrollEffect(
    private val delegate: OverscrollEffect,
) : OverscrollEffect {

    override val node: DelegatableNode
        get() = delegate.node

    override val isInProgress: Boolean
        get() = delegate.isInProgress

    /**
     * Accumulated negative-Y pull (<= 0f) currently held by [delegate] for bottom overscroll.
     * Used to bound unwinding positive-Y deltas so a large single-frame upward release can never
     * overshoot from bottom overscroll into top overscroll.
     */
    private var bottomPullPx: Float = 0f

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        if (!delegate.isInProgress) {
            bottomPullPx = 0f
        }

        // Pure horizontal scroll (or zero vertical delta): delegate normally.
        if (delta.y == 0f) {
            return delegate.applyToScroll(delta, source, performScroll)
        }

        // Scrolling toward the bottom (delta.y < 0f): allow bottom overscroll and track its budget.
        if (delta.y < 0f) {
            var scrollConsumedY = 0f
            val totalConsumed = delegate.applyToScroll(delta, source) { remaining ->
                val consumed = performScroll(remaining)
                scrollConsumedY += consumed.y
                consumed
            }
            val overscrollDeltaY = delta.y - scrollConsumedY
            if (overscrollDeltaY < 0f && delegate.isInProgress) {
                bottomPullPx = (bottomPullPx + overscrollDeltaY).coerceAtMost(0f)
            }
            return totalConsumed
        }

        // Pulling downward (delta.y > 0f):
        // If bottom overscroll is actively pulled, only forward enough positive Y to unwind it.
        if (bottomPullPx < 0f && delegate.isInProgress) {
            val unwindY = min(delta.y, -bottomPullPx)
            val remainderY = delta.y - unwindY
            val unwindConsumed = delegate.applyToScroll(
                delta = Offset(delta.x, unwindY),
                source = source,
                performScroll = performScroll,
            )
            bottomPullPx = (bottomPullPx + unwindY).coerceAtMost(0f)
            if (bottomPullPx >= -0.01f || !delegate.isInProgress) {
                bottomPullPx = 0f
            }
            return if (remainderY > 0f) {
                val remainderConsumed = performScroll(Offset(0f, remainderY))
                Offset(
                    x = unwindConsumed.x,
                    y = unwindConsumed.y + remainderConsumed.y,
                )
            } else {
                unwindConsumed
            }
        }

        // At or above top with no bottom overscroll to unwind: bypass delegate completely
        // so content never stretches past y = 0 and leftover delta.y reaches nested scroll parents.
        return performScroll(delta)
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        if (!delegate.isInProgress) {
            bottomPullPx = 0f
        }

        if (velocity.y > 0f && bottomPullPx >= 0f) {
            // Flinging toward top with no bottom overscroll: stop crisply at 0 with zero top bounce.
            performFling(velocity)
            bottomPullPx = 0f
            return
        }

        try {
            delegate.applyToFling(velocity, performFling)
        } finally {
            bottomPullPx = 0f
        }
    }
}

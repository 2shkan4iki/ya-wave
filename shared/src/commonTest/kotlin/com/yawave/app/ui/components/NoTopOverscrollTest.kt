package com.yawave.app.ui.components

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NoTopOverscrollTest {

    private class FakeOverscrollEffect : OverscrollEffect {
        var scrollCalls = 0
        var flingCalls = 0
        val receivedScrollDeltas = mutableListOf<Offset>()
        val receivedFlingVelocities = mutableListOf<Velocity>()
        var overscrollOffsetY = 0f
        var overscrollOffsetX = 0f

        override val isInProgress: Boolean
            get() = overscrollOffsetY != 0f || overscrollOffsetX != 0f

        override val node: DelegatableNode = object : Modifier.Node() {}

        override fun applyToScroll(
            delta: Offset,
            source: NestedScrollSource,
            performScroll: (Offset) -> Offset,
        ): Offset {
            scrollCalls++
            receivedScrollDeltas += delta
            val consumedByScroll = performScroll(delta)
            val leftover = delta - consumedByScroll
            overscrollOffsetY += leftover.y
            overscrollOffsetX += leftover.x
            if (kotlin.math.abs(overscrollOffsetY) < 0.001f) overscrollOffsetY = 0f
            if (kotlin.math.abs(overscrollOffsetX) < 0.001f) overscrollOffsetX = 0f
            return delta
        }

        override suspend fun applyToFling(
            velocity: Velocity,
            performFling: suspend (Velocity) -> Velocity,
        ) {
            flingCalls++
            receivedFlingVelocities += velocity
            performFling(velocity)
            overscrollOffsetY = 0f
            overscrollOffsetX = 0f
        }
    }

    @Test
    fun pullingDownAtTopNeverCallsDelegateAndReturnsZeroConsumed() {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)

        val consumed = effect.applyToScroll(
            delta = Offset(0f, 48f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )

        assertEquals(Offset.Zero, consumed)
        assertEquals(0, delegate.scrollCalls)
        assertFalse(effect.isInProgress)
    }

    @Test
    fun pullingUpAtBottomDelegatesNormally() {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)

        val consumed = effect.applyToScroll(
            delta = Offset(0f, -60f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )

        assertEquals(Offset(0f, -60f), consumed)
        assertEquals(1, delegate.scrollCalls)
        assertEquals(-60f, delegate.overscrollOffsetY)
        assertTrue(effect.isInProgress)
    }

    @Test
    fun unwindingBottomOverscrollWithHugePositiveDeltaNeverOvershootsIntoTopOverscroll() {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)

        // Pull bottom overscroll by -40px
        effect.applyToScroll(
            delta = Offset(0f, -40f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        assertEquals(-40f, delegate.overscrollOffsetY)

        // Single huge +200px drag downward: delegate must only receive +40px to unwind,
        // and the remaining +160px must go to performScroll without touching delegate.
        val performScrollCalls = mutableListOf<Offset>()
        val consumed = effect.applyToScroll(
            delta = Offset(0f, 200f),
            source = NestedScrollSource.UserInput,
            performScroll = { delta ->
                performScrollCalls += delta
                // Simulate content at top unable to scroll further up on remainder
                Offset.Zero
            },
        )

        assertEquals(2, delegate.scrollCalls)
        assertEquals(Offset(0f, 40f), delegate.receivedScrollDeltas.last())
        assertEquals(0f, delegate.overscrollOffsetY, "Delegate must not overshoot into positive top overscroll")
        assertFalse(effect.isInProgress)
        // Consumed should only be the 40px that unwound bottom overscroll; remaining 160px stays unconsumed for parents
        assertEquals(Offset(0f, 40f), consumed)
        assertEquals(Offset(0f, 160f), performScrollCalls.last())
    }

    @Test
    fun flingingTowardTopDoesNotTriggerDelegateTopBounce() = runTest {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)
        var performedVelocity: Velocity? = null

        effect.applyToFling(Velocity(0f, 1200f)) { v ->
            performedVelocity = v
            Velocity.Zero
        }

        assertEquals(Velocity(0f, 1200f), performedVelocity)
        assertEquals(0, delegate.flingCalls)
    }

    @Test
    fun flingingTowardBottomDelegatesNormally() = runTest {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)

        effect.applyToFling(Velocity(0f, -1200f)) { Velocity.Zero }

        assertEquals(1, delegate.flingCalls)
        assertEquals(Velocity(0f, -1200f), delegate.receivedFlingVelocities.single())
    }

    @Test
    fun horizontalScrollAndFlingDelegateNormally() = runTest {
        val delegate = FakeOverscrollEffect()
        val effect = NoTopOverscrollEffect(delegate)

        val consumed = effect.applyToScroll(
            delta = Offset(32f, 0f),
            source = NestedScrollSource.UserInput,
            performScroll = { Offset.Zero },
        )
        assertEquals(Offset(32f, 0f), consumed)
        assertEquals(1, delegate.scrollCalls)

        effect.applyToFling(Velocity(800f, 0f)) { Velocity.Zero }
        assertEquals(1, delegate.flingCalls)
    }

    private data class FakeOverscrollFactory(val id: Int) : OverscrollFactory {
        override fun createOverscrollEffect(): OverscrollEffect = FakeOverscrollEffect()
    }

    @Test
    fun factoryEqualityFollowsBaseFactory() {
        val baseA = FakeOverscrollFactory(1)
        val baseB = FakeOverscrollFactory(2)
        val wrappedA1 = NoTopOverscrollFactory(baseA)
        val wrappedA2 = NoTopOverscrollFactory(baseA)
        val wrappedB = NoTopOverscrollFactory(baseB)

        assertEquals(wrappedA1, wrappedA2)
        assertEquals(wrappedA1.hashCode(), wrappedA2.hashCode())
        assertNotEquals(wrappedA1, wrappedB)
    }
}

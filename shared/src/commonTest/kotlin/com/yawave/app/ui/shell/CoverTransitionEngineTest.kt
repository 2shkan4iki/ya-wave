package com.yawave.app.ui.shell

import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoverTransitionEngineTest {
    @Test
    fun autoAnimationSpecProvidedForAllStyles() {
        for (style in CoverTransitionStyle.entries) {
            assertNotNull(coverTransitionAutoAnimationSpec(style), "Missing spec for $style")
            val textSpec = trackTextAutoAnimationSpec(style)
            assertNotNull(textSpec, "Missing text spec for $style")
            assertTrue(textSpec is TweenSpec<*>, "Expected zero-overshoot TweenSpec for $style text, got $textSpec")
            assertTrue(textSpec.durationMillis <= 220, "Expected fast text swap for $style, got ${textSpec.durationMillis}ms")
        }
        assertNotNull(coverTransitionAutoAnimationSpec(CoverTransitionStyle.DepthDissolve))
    }

    @Test
    fun depthDissolveRestStatesOverlapContoursAndBounds() {
        val start = evaluateDepthDissolveCoverTransition(0f)
        assertEquals(1f, start.outgoingAlpha, 0.0001f)
        assertEquals(1f, start.outgoingScale, 0.0001f)
        assertEquals(0f, start.outgoingBlurDp, 0.0001f)
        assertEquals(0f, start.outgoingDissolve, 0.0001f)
        assertEquals(0f, start.incomingAlpha, 0.0001f)
        assertEquals(1.035f, start.incomingScale, 0.0001f)
        assertEquals(4.0f, start.incomingBlurDp, 0.0001f)

        val mid = evaluateDepthDissolveCoverTransition(0.5f)
        assertTrue(mid.outgoingScale > 1f, "Outgoing cover should expand slightly forward at midpoint")
        assertTrue(mid.outgoingBlurDp > 0f, "Outgoing cover should defocus at midpoint")
        assertTrue(mid.outgoingAlpha in 0.35f..0.70f, "Expected smooth outgoing midpoint fade, got ${mid.outgoingAlpha}")
        assertEquals(1f, mid.incomingAlpha, 0.0001f)
        assertTrue(mid.incomingScale in 1f..1.035f, "Incoming cover must never shrink below 1f, got ${mid.incomingScale}")
        assertTrue(mid.incomingBlurDp > 0f && mid.incomingBlurDp < 4.0f)

        val late = evaluateDepthDissolveCoverTransition(0.75f)
        assertTrue(
            late.outgoingAlpha in 0.05f..0.30f,
            "Outgoing cover should retain faint lingering contours at t=0.75, got ${late.outgoingAlpha}",
        )
        assertEquals(1f, late.incomingAlpha, 0.0001f)
        assertTrue(late.incomingScale >= 1f, "Incoming cover must stay >= 1f at t=0.75")
        assertTrue(late.incomingBlurDp < mid.incomingBlurDp, "Incoming blur should keep decreasing")

        val end = evaluateDepthDissolveCoverTransition(1f)
        assertEquals(0f, end.outgoingAlpha, 0.0001f)
        assertEquals(1f, end.incomingAlpha, 0.0001f)
        assertEquals(1f, end.incomingScale, 0.0001f)
        assertEquals(0f, end.incomingBlurDp, 0.0001f)
        assertEquals(5.0f, end.outgoingBlurDp, 0.0001f)

        for (step in 0..20) {
            val t = step / 20f
            val frame = evaluateDepthDissolveCoverTransition(t)
            assertTrue(frame.incomingScale >= 1f, "incomingScale dipped below 1f at t=$t: ${frame.incomingScale}")
            val compactFrame = evaluateDepthDissolveCoverTransition(t, compact = true)
            assertTrue(compactFrame.incomingScale >= 1f, "compact incomingScale dipped below 1f at t=$t: ${compactFrame.incomingScale}")
        }

        // Clamping beyond [0, 1]
        assertEquals(start, evaluateDepthDissolveCoverTransition(-0.25f))
        assertEquals(end, evaluateDepthDissolveCoverTransition(1.25f))
    }

    @Test
    fun depthDissolveCompactModeReducesDeltas() {
        val fullStart = evaluateDepthDissolveCoverTransition(0f, compact = false)
        val compactStart = evaluateDepthDissolveCoverTransition(0f, compact = true)
        assertEquals(4.0f, fullStart.incomingBlurDp, 0.0001f)
        assertEquals(1.8f, compactStart.incomingBlurDp, 0.0001f)
        assertEquals(1.035f, fullStart.incomingScale, 0.0001f)
        assertEquals(1.02f, compactStart.incomingScale, 0.0001f)
        assertTrue(compactStart.incomingScale < fullStart.incomingScale)

        val fullMid = evaluateDepthDissolveCoverTransition(0.5f, compact = false)
        val compactMid = evaluateDepthDissolveCoverTransition(0.5f, compact = true)
        assertTrue(compactMid.outgoingBlurDp < fullMid.outgoingBlurDp)
        assertTrue(compactMid.outgoingScale < fullMid.outgoingScale)

        val compactEnd = evaluateDepthDissolveCoverTransition(1f, compact = true)
        assertEquals(2.2f, compactEnd.outgoingBlurDp, 0.0001f)
    }

    @Test
    fun depthDissolveBeatScaleDampingSuppressesJitterOnlyDuringDissolve() {
        assertEquals(1f, depthDissolveBeatScaleWeight(0f), 0.0001f)
        assertEquals(1f, depthDissolveBeatScaleWeight(1f), 0.0001f)
        assertEquals(0f, depthDissolveBeatScaleWeight(0.02f), 0.0001f)
        assertEquals(0f, depthDissolveBeatScaleWeight(0.25f), 0.0001f)
        assertEquals(0f, depthDissolveBeatScaleWeight(0.5f), 0.0001f)
        assertEquals(0f, depthDissolveBeatScaleWeight(0.96f), 0.0001f)
        assertEquals(1.03f, dampBeatCoverScale(1.03f, CoverTransitionStyle.DepthDissolve, 0f), 0.0001f)
        assertEquals(1.0f, dampBeatCoverScale(1.03f, CoverTransitionStyle.DepthDissolve, 0.5f), 0.0001f)
        assertEquals(1.03f, dampBeatCoverScale(1.03f, CoverTransitionStyle.DepthDissolve, 1f), 0.0001f)
        assertEquals(1.03f, dampBeatCoverScale(1.03f, CoverTransitionStyle.Spin, 0.5f), 0.0001f)
    }

    @Test
    fun cinemaWipeRestStatesMidpointAndSymmetry() {
        val leftStart = evaluateCinemaWipeCoverTransition(0f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftStart.frameRotationYDeg, 0.0001f)
        assertEquals(1f, leftStart.frameScale, 0.0001f)
        assertEquals(0f, leftStart.wipeFraction, 0.0001f)
        assertEquals(0f, leftStart.edgeGlowAlpha, 0.0001f)
        assertEquals(1.14f, leftStart.incomingScale, 0.0001f)

        val leftMid = evaluateCinemaWipeCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left)
        val rightMid = evaluateCinemaWipeCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(-9f, leftMid.frameRotationYDeg, 0.001f)
        assertEquals(9f, rightMid.frameRotationYDeg, 0.001f)
        assertEquals(leftMid.frameScale, rightMid.frameScale, 0.0001f)
        assertEquals(0.965f, leftMid.frameScale, 0.001f)
        assertEquals(0.45f, leftMid.edgeGlowAlpha, 0.001f)
        assertEquals(-leftMid.outgoingTxFraction, rightMid.outgoingTxFraction, 0.0001f)
        assertEquals(-leftMid.incomingTxFraction, rightMid.incomingTxFraction, 0.0001f)

        val leftEnd = evaluateCinemaWipeCoverTransition(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftEnd.frameRotationYDeg, 0.0001f)
        assertEquals(1f, leftEnd.frameScale, 0.0001f)
        assertEquals(1f, leftEnd.wipeFraction, 0.0001f)
        assertEquals(0f, leftEnd.incomingTxFraction, 0.0001f)
        assertEquals(1f, leftEnd.incomingScale, 0.0001f)
        assertEquals(0f, leftEnd.edgeGlowAlpha, 0.0001f)
    }

    @Test
    fun coverFlowRestStatesZOrderCrossoverCompactAndSymmetry() {
        val leftStart = evaluateCoverFlowCoverTransition(0f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftStart.outgoing.txFraction, 0.0001f)
        assertEquals(1f, leftStart.outgoing.alpha, 0.0001f)
        assertEquals(0f, leftStart.incoming.alpha, 0.0001f)
        assertTrue(leftStart.outgoing.zIndex > leftStart.incoming.zIndex)
        assertTrue(leftStart.wingUsesNextNeighbor)
        assertEquals(0f, leftStart.wing.alpha, 0.0001f)

        val leftBeforeMid = evaluateCoverFlowCoverTransition(0.4f, MiniPlayerCoverSpinDirection.Left)
        val leftAfterMid = evaluateCoverFlowCoverTransition(0.6f, MiniPlayerCoverSpinDirection.Left)
        assertTrue(leftBeforeMid.outgoing.zIndex > leftBeforeMid.incoming.zIndex)
        assertTrue(leftAfterMid.incoming.zIndex > leftAfterMid.outgoing.zIndex)

        val leftMid = evaluateCoverFlowCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left)
        val rightMid = evaluateCoverFlowCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(leftMid.outgoing.zIndex, leftMid.incoming.zIndex, 0.0001f)
        assertEquals(-leftMid.outgoing.txFraction, rightMid.outgoing.txFraction, 0.0001f)
        assertEquals(-leftMid.outgoing.rotationYDeg, rightMid.outgoing.rotationYDeg, 0.0001f)
        assertEquals(-leftMid.incoming.txFraction, rightMid.incoming.txFraction, 0.0001f)
        assertEquals(-leftMid.incoming.rotationYDeg, rightMid.incoming.rotationYDeg, 0.0001f)
        assertEquals(0.32f, leftMid.wing.alpha, 0.001f)
        assertFalse(rightMid.wingUsesNextNeighbor)

        val compactMid = evaluateCoverFlowCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left, compact = true)
        assertEquals(0f, compactMid.wing.alpha, 0.0001f)
        assertTrue(kotlin.math.abs(compactMid.outgoing.txFraction) < kotlin.math.abs(leftMid.outgoing.txFraction))

        val leftEnd = evaluateCoverFlowCoverTransition(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftEnd.outgoing.alpha, 0.0001f)
        assertEquals(1f, leftEnd.incoming.alpha, 0.0001f)
        assertEquals(0f, leftEnd.incoming.txFraction, 0.0001f)
        assertEquals(0f, leftEnd.incoming.rotationYDeg, 0.0001f)
        assertEquals(1f, leftEnd.incoming.scale, 0.0001f)
        assertTrue(leftEnd.incoming.zIndex > leftEnd.outgoing.zIndex)
    }

    @Test
    fun trackTextTransitionIsFastCrispAndStyleIndependentWithCleanRestStates() {
        val referenceStart = evaluateTrackTextTransition(CoverTransitionStyle.DepthDissolve, 0f, MiniPlayerCoverSpinDirection.Left)
        val referenceMid = evaluateTrackTextTransition(CoverTransitionStyle.DepthDissolve, 0.5f, MiniPlayerCoverSpinDirection.Left)
        val referenceEnd = evaluateTrackTextTransition(CoverTransitionStyle.DepthDissolve, 1f, MiniPlayerCoverSpinDirection.Left)

        for (style in CoverTransitionStyle.entries) {
            val start = evaluateTrackTextTransition(style, 0f, MiniPlayerCoverSpinDirection.Left)
            assertEquals(1f, start.outgoingAlpha, 0.0001f, "$style start outgoingAlpha")
            assertEquals(0f, start.incomingAlpha, 0.0001f, "$style start incomingAlpha")
            assertEquals(0f, start.outgoingTxDp, 0.0001f, "$style start outgoingTxDp")
            assertEquals(0f, start.outgoingTyDp, 0.0001f, "$style start outgoingTyDp")
            assertEquals(1f, start.outgoingScale, 0.0001f, "$style start outgoingScale")
            assertEquals(0f, start.outgoingRotationXDeg, 0.0001f, "$style start outgoingRotationXDeg")
            assertEquals(referenceStart, start, "$style start should be style-independent")

            val mid = evaluateTrackTextTransition(style, 0.5f, MiniPlayerCoverSpinDirection.Right)
            assertEquals(0f, mid.outgoingAlpha, 0.0001f, "$style mid outgoingAlpha should already be faded out")
            assertTrue(mid.incomingAlpha in 0.1f..0.9f, "$style mid incomingAlpha expected smooth fade-in, got ${mid.incomingAlpha}")
            assertEquals(0f, mid.outgoingTxDp, 0.0001f, "$style mid outgoingTxDp")
            assertEquals(0f, mid.incomingTxDp, 0.0001f, "$style mid incomingTxDp")
            assertEquals(1f, mid.outgoingScale, 0.0001f, "$style mid outgoingScale")
            assertEquals(1f, mid.incomingScale, 0.0001f, "$style mid incomingScale")
            assertEquals(0f, mid.outgoingRotationXDeg, 0.0001f, "$style mid outgoingRotationXDeg")
            assertEquals(0f, mid.incomingRotationXDeg, 0.0001f, "$style mid incomingRotationXDeg")
            assertTrue(mid.outgoingTyDp < 0f && mid.incomingTyDp > 0f, "$style mid subtle vertical lift")
            assertEquals(referenceMid, mid, "$style mid should be style- and direction-independent")

            val end = evaluateTrackTextTransition(style, 1f, MiniPlayerCoverSpinDirection.Left)
            assertEquals(0f, end.outgoingAlpha, 0.0001f, "$style end outgoingAlpha")
            assertEquals(1f, end.incomingAlpha, 0.0001f, "$style end incomingAlpha")
            assertEquals(0f, end.incomingTxDp, 0.0001f, "$style end incomingTxDp")
            assertEquals(0f, end.incomingTyDp, 0.0001f, "$style end incomingTyDp")
            assertEquals(1f, end.incomingScale, 0.0001f, "$style end incomingScale")
            assertEquals(0f, end.incomingRotationXDeg, 0.0001f, "$style end incomingRotationXDeg")
            assertEquals(referenceEnd, end, "$style end should be style-independent")
        }

        // Compact mode scales down vertical displacement
        val compactMid = evaluateTrackTextTransition(CoverTransitionStyle.Spin, 0.5f, compact = true)
        assertEquals(referenceMid.outgoingTyDp * 0.6f, compactMid.outgoingTyDp, 0.0001f)
        assertEquals(referenceMid.incomingTyDp * 0.6f, compactMid.incomingTyDp, 0.0001f)

        // Clamping beyond [0, 1]
        assertEquals(referenceStart, evaluateTrackTextTransition(CoverTransitionStyle.Spin, -0.5f))
        assertEquals(referenceEnd, evaluateTrackTextTransition(CoverTransitionStyle.Spin, 1.5f))
    }

    @Test
    fun resolveCoverFlowQueueIndexHandlesBoundsWrapWaveAndSingleTrack() {
        // Empty / invalid index
        assertNull(resolveCoverFlowQueueIndex(queueSize = 0, currentIndex = 0, delta = 0, repeatAll = true, isWaveQueue = false))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = -1, delta = 0, repeatAll = false, isWaveQueue = false))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 5, delta = 0, repeatAll = false, isWaveQueue = false))

        // Single-track queue
        assertEquals(0, resolveCoverFlowQueueIndex(queueSize = 1, currentIndex = 0, delta = 0, repeatAll = true, isWaveQueue = false))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 1, currentIndex = 0, delta = 1, repeatAll = true, isWaveQueue = false))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 1, currentIndex = 0, delta = -1, repeatAll = true, isWaveQueue = false))

        // In-bounds navigation
        assertEquals(2, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 2, delta = 0, repeatAll = false, isWaveQueue = false))
        assertEquals(4, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 2, delta = 2, repeatAll = false, isWaveQueue = false))
        assertEquals(0, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 2, delta = -2, repeatAll = false, isWaveQueue = false))

        // Out-of-bounds without repeatAll
        assertNull(resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 4, delta = 1, repeatAll = false, isWaveQueue = false))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 0, delta = -1, repeatAll = false, isWaveQueue = false))

        // Wrap-around with repeatAll (non-wave)
        assertEquals(0, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 4, delta = 1, repeatAll = true, isWaveQueue = false))
        assertEquals(2, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 4, delta = 3, repeatAll = true, isWaveQueue = false))
        assertEquals(4, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 0, delta = -1, repeatAll = true, isWaveQueue = false))
        assertEquals(2, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 0, delta = -3, repeatAll = true, isWaveQueue = false))

        // Wave queue: backward wraps under repeatAll, forward stops at queue end
        assertEquals(4, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 0, delta = -1, repeatAll = true, isWaveQueue = true))
        assertEquals(4, resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 3, delta = 1, repeatAll = true, isWaveQueue = true))
        assertNull(resolveCoverFlowQueueIndex(queueSize = 5, currentIndex = 4, delta = 1, repeatAll = true, isWaveQueue = true))
    }

    @Test
    fun evaluateCoverFlowSlotCenterSymmetryZOrderFalloffAndCompact() {
        val center = evaluateCoverFlowSlot(0f, compact = false)
        assertEquals(0f, center.txFraction, 0.0001f)
        assertEquals(0f, center.rotationYDeg, 0.0001f)
        assertEquals(1f, center.scale, 0.0001f)
        assertEquals(1f, center.alpha, 0.0001f)
        assertEquals(0f, center.scrimAlpha, 0.0001f)
        assertEquals(10f, center.zIndex, 0.0001f)

        val left1 = evaluateCoverFlowSlot(-1f, compact = false)
        val right1 = evaluateCoverFlowSlot(1f, compact = false)
        assertEquals(-left1.txFraction, right1.txFraction, 0.0001f)
        assertEquals(-left1.rotationYDeg, right1.rotationYDeg, 0.0001f)
        assertEquals(left1.scale, right1.scale, 0.0001f)
        assertEquals(left1.alpha, right1.alpha, 0.0001f)
        assertEquals(left1.scrimAlpha, right1.scrimAlpha, 0.0001f)
        assertEquals(left1.zIndex, right1.zIndex, 0.0001f)
        assertEquals(0.68f, right1.txFraction, 0.0001f)
        assertEquals(-52f, right1.rotationYDeg, 0.0001f)
        assertEquals(0.76f, right1.scale, 0.0001f)
        assertEquals(0.90f, right1.alpha, 0.0001f)

        val left2 = evaluateCoverFlowSlot(-2f, compact = false)
        val right2 = evaluateCoverFlowSlot(2f, compact = false)
        assertEquals(-left2.txFraction, right2.txFraction, 0.0001f)
        assertEquals(-left2.rotationYDeg, right2.rotationYDeg, 0.0001f)
        assertEquals(left2.scale, right2.scale, 0.0001f)
        assertEquals(left2.alpha, right2.alpha, 0.0001f)
        assertEquals(0.54f, right2.alpha, 0.0001f)

        // Monotonic zIndex
        val right3 = evaluateCoverFlowSlot(3f, compact = false)
        assertTrue(center.zIndex > right1.zIndex)
        assertTrue(right1.zIndex > right2.zIndex)
        assertTrue(right2.zIndex > right3.zIndex)

        // Smooth alpha falloff past 2.0f
        val right24 = evaluateCoverFlowSlot(2.4f, compact = false)
        assertTrue(right24.alpha in 0.01f..0.53f, "Expected smooth alpha falloff at 2.4f, got ${right24.alpha}")
        assertEquals(0f, evaluateCoverFlowSlot(2.75f, compact = false).alpha, 0.0001f)
        assertEquals(0f, right3.alpha, 0.0001f)

        // Compact mode hides resting wings at ±1f while keeping center visible
        val compactCenter = evaluateCoverFlowSlot(0f, compact = true)
        val compactLeft1 = evaluateCoverFlowSlot(-1f, compact = true)
        val compactRight1 = evaluateCoverFlowSlot(1f, compact = true)
        val compactMid = evaluateCoverFlowSlot(0.5f, compact = true)
        assertEquals(1f, compactCenter.alpha, 0.0001f)
        assertEquals(0f, compactLeft1.alpha, 0.0001f)
        assertEquals(0f, compactRight1.alpha, 0.0001f)
        assertTrue(compactMid.alpha in 0.1f..0.9f, "Expected smooth compact mid-drag alpha, got ${compactMid.alpha}")
    }

    @Test
    fun computeCoverFlowCommitDeltaMultiTrackFlickThresholdsAndBounds() {
        // Multi-track drag without velocity
        assertEquals(2, computeCoverFlowCommitDelta(currentOffset = 2.1f, velocityTracksPerSec = 0f, minDelta = -5, maxDelta = 5))
        assertEquals(-3, computeCoverFlowCommitDelta(currentOffset = -2.8f, velocityTracksPerSec = 0f, minDelta = -5, maxDelta = 5))

        // Velocity flick projection
        assertEquals(2, computeCoverFlowCommitDelta(currentOffset = 0.4f, velocityTracksPerSec = 10f, minDelta = -8, maxDelta = 8))
        assertEquals(-2, computeCoverFlowCommitDelta(currentOffset = -0.4f, velocityTracksPerSec = -10f, minDelta = -8, maxDelta = 8))

        // Light flick and drag threshold when rounded projection is 0
        assertEquals(1, computeCoverFlowCommitDelta(currentOffset = 0.28f, velocityTracksPerSec = 0f, minDelta = -5, maxDelta = 5))
        assertEquals(-1, computeCoverFlowCommitDelta(currentOffset = -0.28f, velocityTracksPerSec = 0f, minDelta = -5, maxDelta = 5))
        assertEquals(1, computeCoverFlowCommitDelta(currentOffset = 0.08f, velocityTracksPerSec = 1.6f, minDelta = -5, maxDelta = 5))
        assertEquals(-1, computeCoverFlowCommitDelta(currentOffset = -0.08f, velocityTracksPerSec = -1.6f, minDelta = -5, maxDelta = 5))
        assertEquals(0, computeCoverFlowCommitDelta(currentOffset = 0.15f, velocityTracksPerSec = 0f, minDelta = -5, maxDelta = 5))
        assertEquals(0, computeCoverFlowCommitDelta(currentOffset = -0.04f, velocityTracksPerSec = -2.0f, minDelta = -5, maxDelta = 5))

        // Queue boundary clamping
        assertEquals(-1, computeCoverFlowCommitDelta(currentOffset = -4.2f, velocityTracksPerSec = -5f, minDelta = -1, maxDelta = 2))
        assertEquals(2, computeCoverFlowCommitDelta(currentOffset = 4.2f, velocityTracksPerSec = 5f, minDelta = -1, maxDelta = 2))

        // maxFlickTracks cap
        assertEquals(4, computeCoverFlowCommitDelta(currentOffset = 1.0f, velocityTracksPerSec = 50f, minDelta = -12, maxDelta = 12, maxFlickTracks = 4))
        assertEquals(-4, computeCoverFlowCommitDelta(currentOffset = -1.0f, velocityTracksPerSec = -50f, minDelta = -12, maxDelta = 12, maxFlickTracks = 4))
    }

    @Test
    fun stageCoverPainterCacheEnforcesLruEvictionAndRetrieval() {
        val cache = StageCoverPainterCache(maxEntries = 6)
        val painters = (1..7).map { DummyPainter() }

        assertNull(cache.get("missing"))
        for (i in 0 until 6) {
            cache.put("cover-${i + 1}", painters[i])
        }
        assertEquals(6, cache.size)
        // Touch cover-1 so cover-2 becomes the least-recently-used entry.
        assertSame(painters[0], cache.get("cover-1"))

        cache.put("cover-7", painters[6])
        assertEquals(6, cache.size)
        assertSame(painters[0], cache.get("cover-1"))
        assertNull(cache.get("cover-2"))
        assertSame(painters[6], cache.get("cover-7"))

        // Updating an existing key keeps size bounded and refreshes recency.
        val replacement = DummyPainter()
        cache.put("cover-3", replacement)
        assertEquals(6, cache.size)
        assertSame(replacement, cache.get("cover-3"))
    }

    private class DummyPainter : Painter() {
        override val intrinsicSize: Size = Size.Unspecified
        override fun DrawScope.onDraw() = Unit
    }
}

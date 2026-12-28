package com.yawave.app.ui.shell

import androidx.compose.animation.core.TweenSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CoverTransitionEngineTest {
    @Test
    fun autoAnimationSpecProvidedForAllStyles() {
        for (style in CoverTransitionStyle.entries) {
            assertNotNull(coverTransitionAutoAnimationSpec(style), "Missing spec for $style")
            val textSpec = trackTextAutoAnimationSpec(style)
            assertNotNull(textSpec, "Missing text spec for $style")
            assertTrue(textSpec is TweenSpec<*>, "Expected zero-overshoot TweenSpec for $style text, got $textSpec")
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
    fun deckPeelRestStatesMidpointAndDirectionStacking() {
        val leftStart = evaluateDeckPeelCoverTransition(0f, MiniPlayerCoverSpinDirection.Left)
        assertFalse(leftStart.incomingOnTop)
        assertEquals(0f, leftStart.outgoingTxFraction, 0.0001f)
        assertEquals(1f, leftStart.outgoingScale, 0.0001f)
        assertEquals(1f, leftStart.outgoingAlpha, 0.0001f)
        assertEquals(0.85f, leftStart.incomingScale, 0.0001f)
        assertEquals(0.35f, leftStart.incomingAlpha, 0.0001f)
        assertEquals(8f, leftStart.incomingBlurDp, 0.0001f)

        val leftMid = evaluateDeckPeelCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(-0.54f, leftMid.outgoingTxFraction, 0.001f)
        assertTrue(leftMid.outgoingTyFraction < 0f, "Outgoing card should lift upward on arc at midpoint")
        assertEquals(-7f, leftMid.outgoingRotationZDeg, 0.001f)
        assertEquals(-11f, leftMid.outgoingRotationYDeg, 0.001f)
        assertTrue(leftMid.outgoingAlpha < 1f && leftMid.outgoingAlpha > 0f)

        val leftEnd = evaluateDeckPeelCoverTransition(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftEnd.outgoingAlpha, 0.0001f)
        assertEquals(1f, leftEnd.incomingScale, 0.0001f)
        assertEquals(1f, leftEnd.incomingAlpha, 0.0001f)
        assertEquals(0f, leftEnd.incomingScrimAlpha, 0.0001f)
        assertEquals(0f, leftEnd.incomingBlurDp, 0.0001f)

        val rightStart = evaluateDeckPeelCoverTransition(0f, MiniPlayerCoverSpinDirection.Right)
        assertTrue(rightStart.incomingOnTop)
        assertEquals(0f, rightStart.incomingAlpha, 0.0001f)
        assertEquals(1f, rightStart.outgoingAlpha, 0.0001f)
        assertEquals(1f, rightStart.outgoingScale, 0.0001f)

        val rightEnd = evaluateDeckPeelCoverTransition(1f, MiniPlayerCoverSpinDirection.Right)
        assertTrue(rightEnd.incomingOnTop)
        assertEquals(0f, rightEnd.incomingTxFraction, 0.0001f)
        assertEquals(0f, rightEnd.incomingTyFraction, 0.0001f)
        assertEquals(0f, rightEnd.incomingRotationZDeg, 0.0001f)
        assertEquals(1f, rightEnd.incomingScale, 0.0001f)
        assertEquals(1f, rightEnd.incomingAlpha, 0.0001f)
        assertEquals(0.85f, rightEnd.outgoingScale, 0.0001f)
        assertEquals(8f, rightEnd.outgoingBlurDp, 0.0001f)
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
    fun trackTextTransitionAdaptsToAllCoverStylesWithCleanRestStatesAndSymmetry() {
        for (style in CoverTransitionStyle.entries) {
            val start = evaluateTrackTextTransition(style, 0f, MiniPlayerCoverSpinDirection.Left)
            assertEquals(1f, start.outgoingAlpha, 0.0001f, "$style start outgoingAlpha")
            assertEquals(0f, start.incomingAlpha, 0.0001f, "$style start incomingAlpha")
            assertEquals(0f, start.outgoingTxDp, 0.0001f, "$style start outgoingTxDp")
            assertEquals(0f, start.outgoingTyDp, 0.0001f, "$style start outgoingTyDp")
            assertEquals(1f, start.outgoingScale, 0.0001f, "$style start outgoingScale")

            val end = evaluateTrackTextTransition(style, 1f, MiniPlayerCoverSpinDirection.Left)
            assertEquals(0f, end.outgoingAlpha, 0.0001f, "$style end outgoingAlpha")
            assertEquals(1f, end.incomingAlpha, 0.0001f, "$style end incomingAlpha")
            assertEquals(0f, end.incomingTxDp, 0.0001f, "$style end incomingTxDp")
            assertEquals(0f, end.incomingTyDp, 0.0001f, "$style end incomingTyDp")
            assertEquals(1f, end.incomingScale, 0.0001f, "$style end incomingScale")
            assertEquals(0f, end.incomingRotationXDeg, 0.0001f, "$style end incomingRotationXDeg")
        }

        // Directional styles mirror horizontally between Left and Right
        for (style in listOf(CoverTransitionStyle.CinemaWipe, CoverTransitionStyle.CoverFlow)) {
            val leftMid = evaluateTrackTextTransition(style, 0.5f, MiniPlayerCoverSpinDirection.Left)
            val rightMid = evaluateTrackTextTransition(style, 0.5f, MiniPlayerCoverSpinDirection.Right)
            assertEquals(-leftMid.outgoingTxDp, rightMid.outgoingTxDp, 0.001f)
            assertEquals(-leftMid.incomingTxDp, rightMid.incomingTxDp, 0.001f)
        }

        // DepthDissolve scales subtly in depth with zero horizontal travel
        val depthMid = evaluateTrackTextTransition(CoverTransitionStyle.DepthDissolve, 0.5f)
        assertEquals(0f, depthMid.outgoingTxDp, 0.0001f)
        assertEquals(0f, depthMid.incomingTxDp, 0.0001f)
        assertTrue(depthMid.outgoingScale > 1f)
        assertTrue(depthMid.incomingScale < 1f)

        // Spin smoothly rolls vertically with overlapping crossover around t=0.38..0.52 (no hard cut)
        val spinBefore = evaluateTrackTextTransition(CoverTransitionStyle.Spin, 0.25f)
        val spinCross = evaluateTrackTextTransition(CoverTransitionStyle.Spin, 0.45f)
        val spinAfter = evaluateTrackTextTransition(CoverTransitionStyle.Spin, 0.75f)
        assertTrue(spinBefore.outgoingAlpha > 0f && spinBefore.incomingAlpha == 0f)
        assertTrue(spinCross.outgoingAlpha > 0f && spinCross.incomingAlpha > 0f, "Expected smooth Spin alpha crossover at t=0.45")
        assertTrue(spinAfter.outgoingAlpha == 0f && spinAfter.incomingAlpha > 0f)
        assertTrue(spinBefore.outgoingRotationXDeg < 0f && spinAfter.incomingRotationXDeg > 0f)
    }
}

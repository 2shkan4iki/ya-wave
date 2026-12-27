package com.yawave.app.ui.shell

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
        assertEquals(0.94f, start.incomingScale, 0.0001f)
        assertEquals(12f, start.incomingBlurDp, 0.0001f)
        assertEquals(0f, start.highlightBloomIntensity, 0.0001f)
        assertEquals(0f, start.highlightBloomProgress, 0.0001f)

        val mid = evaluateDepthDissolveCoverTransition(0.5f)
        assertTrue(mid.outgoingScale > 1f, "Outgoing cover should expand slightly forward at midpoint")
        assertTrue(mid.outgoingBlurDp > 0f, "Outgoing cover should defocus at midpoint")
        assertTrue(mid.outgoingAlpha in 0.35f..0.70f, "Expected smooth outgoing midpoint fade, got ${mid.outgoingAlpha}")
        assertTrue(mid.incomingAlpha >= 0.7f, "Incoming cover should rise near full opacity by midpoint, got ${mid.incomingAlpha}")
        assertTrue(mid.incomingScale in 0.94f..1f)
        assertTrue(mid.incomingBlurDp > 0f && mid.incomingBlurDp < 12f)
        assertTrue(mid.highlightBloomIntensity > 0.3f, "Highlight bloom should be active at midpoint")
        assertEquals(0.5f, mid.highlightBloomProgress, 0.0001f)

        val late = evaluateDepthDissolveCoverTransition(0.75f)
        assertTrue(
            late.outgoingAlpha in 0.05f..0.30f,
            "Outgoing cover should retain faint lingering contours at t=0.75, got ${late.outgoingAlpha}",
        )
        assertEquals(1f, late.incomingAlpha, 0.0001f)
        assertTrue(late.incomingBlurDp < mid.incomingBlurDp, "Incoming blur should keep decreasing")

        val end = evaluateDepthDissolveCoverTransition(1f)
        assertEquals(0f, end.outgoingAlpha, 0.0001f)
        assertEquals(1f, end.incomingAlpha, 0.0001f)
        assertEquals(1f, end.incomingScale, 0.0001f)
        assertEquals(0f, end.incomingBlurDp, 0.0001f)
        assertEquals(0f, end.highlightBloomIntensity, 0.0001f)
        assertEquals(1f, end.highlightBloomProgress, 0.0001f)

        // Clamping beyond [0, 1]
        assertEquals(start, evaluateDepthDissolveCoverTransition(-0.25f))
        assertEquals(end, evaluateDepthDissolveCoverTransition(1.25f))
    }

    @Test
    fun depthDissolveCompactModeReducesDeltasAndDisablesBloom() {
        val fullStart = evaluateDepthDissolveCoverTransition(0f, compact = false)
        val compactStart = evaluateDepthDissolveCoverTransition(0f, compact = true)
        assertTrue(compactStart.incomingBlurDp < fullStart.incomingBlurDp)
        assertTrue(compactStart.incomingScale > fullStart.incomingScale)

        val fullMid = evaluateDepthDissolveCoverTransition(0.5f, compact = false)
        val compactMid = evaluateDepthDissolveCoverTransition(0.5f, compact = true)
        assertTrue(compactMid.outgoingBlurDp < fullMid.outgoingBlurDp)
        assertTrue(compactMid.outgoingScale < fullMid.outgoingScale)
        assertEquals(0f, compactMid.highlightBloomIntensity, 0.0001f)
        assertEquals(0f, compactMid.highlightBloomBlurDp, 0.0001f)
    }

    @Test
    fun depthDissolveBeatReactivityOnlyAffectsMidTransition() {
        val startCalm = evaluateDepthDissolveCoverTransition(0f, beatLevel = 0f)
        val startBeat = evaluateDepthDissolveCoverTransition(0f, beatLevel = 1f)
        assertEquals(startCalm, startBeat)

        val endCalm = evaluateDepthDissolveCoverTransition(1f, beatLevel = 0f)
        val endBeat = evaluateDepthDissolveCoverTransition(1f, beatLevel = 1f)
        assertEquals(endCalm.incomingScale, endBeat.incomingScale, 0.0001f)
        assertEquals(endCalm.outgoingScale, endBeat.outgoingScale, 0.0001f)
        assertEquals(endCalm.highlightBloomIntensity, endBeat.highlightBloomIntensity, 0.0001f)

        val midCalm = evaluateDepthDissolveCoverTransition(0.5f, beatLevel = 0f)
        val midBeat = evaluateDepthDissolveCoverTransition(0.5f, beatLevel = 1f)
        assertTrue(midBeat.incomingScale > midCalm.incomingScale, "Beat should boost incoming scale at midpoint")
        assertTrue(midBeat.outgoingScale < midCalm.outgoingScale, "Beat should subtly contract outgoing cover at midpoint")
        assertTrue(
            midBeat.highlightBloomIntensity > midCalm.highlightBloomIntensity,
            "Beat should boost highlight bloom intensity at midpoint",
        )
    }

    @Test
    fun prismRestStatesMidpointAndSeamContinuity() {
        val leftStart = evaluatePrismCoverTransition(0f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(1f, leftStart.outgoingAlpha, 0.0001f)
        assertEquals(0f, leftStart.incomingAlpha, 0.0001f)
        assertEquals(0f, leftStart.outgoingTxFraction, 0.0001f)
        assertEquals(0f, leftStart.outgoingRotationYDeg, 0.0001f)
        assertEquals(1f, leftStart.depthScale, 0.0001f)
        assertEquals(0f, leftStart.incomingSheenAlpha, 0.0001f)

        val leftEnd = evaluatePrismCoverTransition(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0f, leftEnd.outgoingAlpha, 0.0001f)
        assertEquals(1f, leftEnd.incomingAlpha, 0.0001f)
        assertEquals(0f, leftEnd.incomingTxFraction, 0.0001f)
        assertEquals(0f, leftEnd.incomingRotationYDeg, 0.0001f)
        assertEquals(0f, leftEnd.incomingScrimAlpha, 0.0001f)
        assertEquals(1f, leftEnd.depthScale, 0.0001f)

        // Seam continuity across the entire transition for both directions:
        // Left: outgoing right edge (1 + tx) == incoming left edge (0 + tx)
        // Right: outgoing left edge (0 + tx) == incoming right edge (1 + tx)
        for (step in 0..10) {
            val t = step / 10f
            val l = evaluatePrismCoverTransition(t, MiniPlayerCoverSpinDirection.Left)
            assertEquals(1f, l.outgoingPivotX, 0.0001f)
            assertEquals(0f, l.incomingPivotX, 0.0001f)
            assertEquals(
                1f + l.outgoingTxFraction,
                l.incomingTxFraction,
                0.0001f,
                "Left seam broke at t=$t",
            )
            assertEquals(-90f * t, l.outgoingRotationYDeg, 0.001f)
            assertEquals(90f * (1f - t), l.incomingRotationYDeg, 0.001f)

            val r = evaluatePrismCoverTransition(t, MiniPlayerCoverSpinDirection.Right)
            assertEquals(0f, r.outgoingPivotX, 0.0001f)
            assertEquals(1f, r.incomingPivotX, 0.0001f)
            assertEquals(
                r.outgoingTxFraction,
                1f + r.incomingTxFraction,
                0.0001f,
                "Right seam broke at t=$t",
            )
            assertEquals(-l.outgoingRotationYDeg, r.outgoingRotationYDeg, 0.001f)
            assertEquals(-l.incomingRotationYDeg, r.incomingRotationYDeg, 0.001f)
            assertEquals(l.depthScale, r.depthScale, 0.0001f)
            assertEquals(l.incomingSheenAlpha, r.incomingSheenAlpha, 0.0001f)
        }

        val leftMid = evaluatePrismCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0.92f, leftMid.depthScale, 0.001f)
        assertEquals(0.22f, leftMid.incomingSheenAlpha, 0.001f)

        // Clamping beyond [0, 1]
        assertEquals(leftStart, evaluatePrismCoverTransition(-0.5f, MiniPlayerCoverSpinDirection.Left))
        assertEquals(leftEnd, evaluatePrismCoverTransition(1.5f, MiniPlayerCoverSpinDirection.Left))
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
    fun apertureRestStatesSmoothRadiusAndSymmetry() {
        val leftStart = evaluateApertureCoverTransition(0f, MiniPlayerCoverSpinDirection.Left)
        val rightStart = evaluateApertureCoverTransition(0f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(0.88f, leftStart.centerXFraction, 0.0001f)
        assertEquals(0.12f, rightStart.centerXFraction, 0.0001f)
        assertEquals(0.5f, leftStart.centerYFraction, 0.0001f)
        assertEquals(0f, leftStart.radiusFraction, 0.0001f)
        assertEquals(0f, leftStart.rimGlowAlpha, 0.0001f)
        assertEquals(1.12f, leftStart.incomingScale, 0.0001f)

        val leftMid = evaluateApertureCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Left)
        val rightMid = evaluateApertureCoverTransition(0.5f, MiniPlayerCoverSpinDirection.Right)
        assertEquals(0.5f, leftMid.radiusFraction, 0.0001f)
        assertEquals(0.78f, leftMid.rimGlowAlpha, 0.001f)
        assertEquals(leftMid.centerXFraction, 1f - rightMid.centerXFraction, 0.0001f)
        assertEquals(-leftMid.outgoingTxFraction, rightMid.outgoingTxFraction, 0.0001f)

        val leftEnd = evaluateApertureCoverTransition(1f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(0.5f, leftEnd.centerXFraction, 0.0001f)
        assertEquals(1f, leftEnd.radiusFraction, 0.0001f)
        assertEquals(1f, leftEnd.incomingScale, 0.0001f)
        assertEquals(0f, leftEnd.rimGlowAlpha, 0.0001f)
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
}

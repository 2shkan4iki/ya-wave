package com.yawave.app.sync

import com.yawave.app.audio.DjDeckFilterMode
import com.yawave.app.sync.engine.SyncTransitionEvaluator
import com.yawave.app.sync.engine.SyncTransitionParams
import com.yawave.app.sync.protocol.SyncEqPresetType
import com.yawave.app.sync.protocol.SyncTransitionCurve
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncTransitionEvaluatorTest {

    private fun assertApprox(expected: Float, actual: Float, eps: Float = 1e-3f) {
        assertTrue(
            abs(expected - actual) <= eps,
            "Expected ~$expected (±$eps), got $actual",
        )
    }

    @Test
    fun volumeCurvesEvaluateCorrectly() {
        val base = SyncTransitionParams(
            fromTrackId = "a",
            toTrackId = "b",
            transitionStartHostMonoMs = 1_000L,
            durationMs = 8_000L,
        )

        // LINEAR
        val linParams = base.copy(curveType = SyncTransitionCurve.LINEAR, eqPresetType = SyncEqPresetType.NONE)
        val linMid = SyncTransitionEvaluator.evaluate(0.5f, linParams)
        assertApprox(0.5f, linMid.outgoing.lowGain)
        assertApprox(0.5f, linMid.incoming.lowGain)
        assertEquals(DjDeckFilterMode.Bypass, linMid.outgoing.filterMode)

        // EQUAL_POWER
        val eqParams = base.copy(curveType = SyncTransitionCurve.EQUAL_POWER, eqPresetType = SyncEqPresetType.NONE)
        val eqStart = SyncTransitionEvaluator.evaluate(0f, eqParams)
        assertApprox(1f, eqStart.outgoing.midGain)
        assertApprox(0f, eqStart.incoming.midGain)
        val eqMid = SyncTransitionEvaluator.evaluate(0.5f, eqParams)
        val expectedHalf = (sqrt(2.0) * 0.5).toFloat()
        assertApprox(expectedHalf, eqMid.outgoing.midGain)
        assertApprox(expectedHalf, eqMid.incoming.midGain)
        val eqEnd = SyncTransitionEvaluator.evaluate(1f, eqParams)
        assertApprox(0f, eqEnd.outgoing.midGain)
        assertApprox(1f, eqEnd.incoming.midGain)

        // S_CURVE (smoothstep)
        val sParams = base.copy(curveType = SyncTransitionCurve.S_CURVE, eqPresetType = SyncEqPresetType.NONE)
        val sQuarter = SyncTransitionEvaluator.evaluate(0.25f, sParams)
        val expectedSmoothQuarter = 3f * 0.25f * 0.25f - 2f * 0.25f * 0.25f * 0.25f
        assertApprox(1f - expectedSmoothQuarter, sQuarter.outgoing.highGain)
        assertApprox(expectedSmoothQuarter, sQuarter.incoming.highGain)
        val sMid = SyncTransitionEvaluator.evaluate(0.5f, sParams)
        assertApprox(0.5f, sMid.outgoing.highGain)
        assertApprox(0.5f, sMid.incoming.highGain)
    }

    @Test
    fun bassSwapAndFilterSweepAndHybridClubBehaveDeterministically() {
        val bassSwapParams = SyncTransitionParams(
            fromTrackId = "a",
            toTrackId = "b",
            transitionStartHostMonoMs = 1_000L,
            durationMs = 8_000L,
            curveType = SyncTransitionCurve.LINEAR,
            eqPresetType = SyncEqPresetType.BASS_SWAP,
        )

        val beforeCut = SyncTransitionEvaluator.evaluate(0.20f, bassSwapParams)
        assertApprox(0.80f, beforeCut.outgoing.lowGain)
        assertApprox(0.80f, beforeCut.outgoing.midGain)
        assertApprox(0f, beforeCut.incoming.lowGain)
        assertApprox(0.20f, beforeCut.incoming.midGain)

        val midSwap = SyncTransitionEvaluator.evaluate(0.50f, bassSwapParams)
        assertTrue(midSwap.outgoing.lowGain < midSwap.outgoing.midGain)
        assertTrue(midSwap.incoming.lowGain > 0f && midSwap.incoming.lowGain < midSwap.incoming.midGain)

        val afterSwap = SyncTransitionEvaluator.evaluate(0.70f, bassSwapParams)
        assertApprox(0f, afterSwap.outgoing.lowGain)
        assertApprox(0.30f, afterSwap.outgoing.midGain)
        assertApprox(0.70f, afterSwap.incoming.lowGain)
        assertApprox(0.70f, afterSwap.incoming.midGain)

        // FILTER_SWEEP
        val sweepParams = bassSwapParams.copy(eqPresetType = SyncEqPresetType.FILTER_SWEEP)
        val sweepStart = SyncTransitionEvaluator.evaluate(0f, sweepParams)
        assertEquals(DjDeckFilterMode.HighPass, sweepStart.outgoing.filterMode)
        assertApprox(40f, sweepStart.outgoing.filterCutoffHz, eps = 0.5f)
        assertEquals(DjDeckFilterMode.LowPass, sweepStart.incoming.filterMode)
        assertApprox(500f, sweepStart.incoming.filterCutoffHz, eps = 1f)

        val sweepMid = SyncTransitionEvaluator.evaluate(0.5f, sweepParams)
        assertApprox(sqrt(40f * 3500f), sweepMid.outgoing.filterCutoffHz, eps = 2f)
        assertApprox(sqrt(500f * 18_000f), sweepMid.incoming.filterCutoffHz, eps = 5f)

        val sweepEnd = SyncTransitionEvaluator.evaluate(1f, sweepParams)
        assertApprox(3500f, sweepEnd.outgoing.filterCutoffHz, eps = 2f)
        assertApprox(18_000f, sweepEnd.incoming.filterCutoffHz, eps = 5f)

        // HYBRID_CLUB
        val hybridParams = bassSwapParams.copy(eqPresetType = SyncEqPresetType.HYBRID_CLUB)
        val hybridPreTail = SyncTransitionEvaluator.evaluate(0.50f, hybridParams)
        assertEquals(DjDeckFilterMode.Bypass, hybridPreTail.outgoing.filterMode)
        val hybridTail = SyncTransitionEvaluator.evaluate(0.80f, hybridParams)
        assertEquals(DjDeckFilterMode.HighPass, hybridTail.outgoing.filterMode)
        assertTrue(hybridTail.outgoing.filterCutoffHz > 40f)
        assertApprox(0f, hybridTail.outgoing.lowGain)
    }

    @Test
    fun bpmRateRampsAndTrapezoidalPositionIntegralAreExact() {
        val params = SyncTransitionParams(
            fromTrackId = "a",
            toTrackId = "b",
            transitionStartHostMonoMs = 1_000L,
            durationMs = 10_000L,
            deckAStartRate = 1.0f,
            deckAEndRate = 1.50f, // clamped to 1.35f
            deckBStartRate = 0.70f, // clamped to 0.75f
            deckBEndRate = 1.0f,
        )

        val start = SyncTransitionEvaluator.evaluate(0f, params)
        assertApprox(1.0f, start.outgoing.playbackRate)
        assertApprox(0.75f, start.incoming.playbackRate)

        val mid = SyncTransitionEvaluator.evaluate(0.5f, params)
        assertApprox(1.25f, mid.outgoing.playbackRate)
        assertApprox(0.85f, mid.incoming.playbackRate)

        val end = SyncTransitionEvaluator.evaluate(1f, params)
        assertApprox(1.35f, end.outgoing.playbackRate)
        assertApprox(1.0f, end.incoming.playbackRate)

        // Trapezoidal integral verification:
        // startPos=1000, rate 0.9 -> 1.1 over 10_000 ms
        assertEquals(
            1_000L,
            SyncTransitionEvaluator.expectedPositionMsWithRateRamp(1_000L, 0L, 10_000L, 0.9f, 1.1f),
        )
        // Halfway (5000ms): rate goes 0.9 -> 1.0, average 0.95 * 5000 = 4750 -> 5750
        assertEquals(
            5_750L,
            SyncTransitionEvaluator.expectedPositionMsWithRateRamp(1_000L, 5_000L, 10_000L, 0.9f, 1.1f),
        )
        // At durationMs (10000ms): average 1.0 * 10000 = 10000 -> 11000
        assertEquals(
            11_000L,
            SyncTransitionEvaluator.expectedPositionMsWithRateRamp(1_000L, 10_000L, 10_000L, 0.9f, 1.1f),
        )
        // Beyond durationMs (15000ms): 10000 + 1.1 * 5000 = 15500 -> 16500
        assertEquals(
            16_500L,
            SyncTransitionEvaluator.expectedPositionMsWithRateRamp(1_000L, 15_000L, 10_000L, 0.9f, 1.1f),
        )
    }
}

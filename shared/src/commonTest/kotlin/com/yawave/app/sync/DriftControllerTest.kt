package com.yawave.app.sync

import com.yawave.app.sync.engine.DriftController
import com.yawave.app.sync.engine.DriftCorrectionAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DriftControllerTest {

    @Test
    fun smallDriftWithinDeadbandIsIgnored() {
        val controller = DriftController()

        val wifiAction = controller.evaluate(
            expectedPositionMs = 10_024L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            isBleTransport = false,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, wifiAction)
        assertEquals(1.0f, controller.activeRate)

        val bleAction = controller.evaluate(
            expectedPositionMs = 10_034L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            isBleTransport = true,
            nowMonoMs = 2_000L,
        )
        assertEquals(DriftCorrectionAction.None, bleAction)
    }

    @Test
    fun mediumDriftAppliesSmoothProportionalRateWithCooldownAndHysteresis() {
        val controller = DriftController()

        // First sample of 75 ms lag requires confirmation -> None
        val initial = controller.evaluate(
            expectedPositionMs = 10_075L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, initial)

        // Second consecutive sample of 75 ms lag -> should speed up within 1.00..1.02f
        val first = controller.evaluate(
            expectedPositionMs = 11_075L,
            actualPositionMs = 11_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_000L,
        )
        val adjustFirst = assertIs<DriftCorrectionAction.AdjustRate>(first)
        assertTrue(adjustFirst.rate in 1.001f..1.02f)

        // Within 800 ms cooldown -> must not emit another rate update
        val duringCooldown = controller.evaluate(
            expectedPositionMs = 11_590L,
            actualPositionMs = 11_500L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_500L,
        )
        assertEquals(DriftCorrectionAction.None, duringCooldown)

        // After cooldown, inside hysteresis band (9..25 ms) -> keep adjusted rate without resetting to 1.0f
        val inHysteresisBand = controller.evaluate(
            expectedPositionMs = 12_012L,
            actualPositionMs = 12_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 3_000L,
        )
        assertEquals(DriftCorrectionAction.None, inHysteresisBand)
        assertEquals(adjustFirst.rate, controller.activeRate)

        // Once |drift| <= 8 ms -> return playback rate to 1.0f
        val settled = controller.evaluate(
            expectedPositionMs = 12_106L,
            actualPositionMs = 12_100L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 3_100L,
        )
        assertEquals(DriftCorrectionAction.AdjustRate(1.0f), settled)
        assertEquals(1.0f, controller.activeRate)

        // Subsequent small drift stays None
        val steady = controller.evaluate(
            expectedPositionMs = 13_004L,
            actualPositionMs = 13_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 4_000L,
        )
        assertEquals(DriftCorrectionAction.None, steady)
    }

    @Test
    fun aheadDriftSlowsPlaybackWithinLowerBound() {
        val controller = DriftController()

        // Guest is 240 ms ahead (< 250ms hard seek threshold) -> 1st sample waits for confirmation
        val first = controller.evaluate(
            expectedPositionMs = 10_000L,
            actualPositionMs = 10_240L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, first)

        // 2nd consecutive sample -> slows down near 0.98f
        val action = controller.evaluate(
            expectedPositionMs = 11_000L,
            actualPositionMs = 11_240L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_000L,
        )
        val adjust = assertIs<DriftCorrectionAction.AdjustRate>(action)
        assertEquals(0.9808f, adjust.rate, 0.001f)
    }

    @Test
    fun largeDriftTriggersHardSeekAfterConfirmationWithSeekLead() {
        val controller = DriftController()

        // 1st sample of 300 ms drift (>= 250 ms, < 1200 ms) must NOT hard-seek immediately
        val first = controller.evaluate(
            expectedPositionMs = 20_000L,
            actualPositionMs = 19_700L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, first)

        // 2nd consecutive sample confirms HardSeek
        val second = controller.evaluate(
            expectedPositionMs = 21_000L,
            actualPositionMs = 20_700L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 21_035L), second)
        assertEquals(1.0f, controller.activeRate)
    }

    @Test
    fun fallbackWithoutRateControlHardSeeksAbove80MsAfterConfirmation() {
        val controller = DriftController()

        val withinThreshold = controller.evaluate(
            expectedPositionMs = 15_080L,
            actualPositionMs = 15_000L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, withinThreshold)

        val firstAbove = controller.evaluate(
            expectedPositionMs = 16_081L,
            actualPositionMs = 16_000L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 2_000L,
        )
        assertEquals(DriftCorrectionAction.None, firstAbove)

        val secondAbove = controller.evaluate(
            expectedPositionMs = 17_081L,
            actualPositionMs = 17_000L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 3_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 17_116L), secondAbove)
    }

    @Test
    fun hardSeekRespectsCooldownToPreventThrashing() {
        val controller = DriftController()

        // Confirm HardSeek with 2 consecutive >= 250ms samples
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 19_000L,
                actualPositionMs = 18_700L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 500L,
            ),
        )
        val firstSeek = controller.evaluate(
            expectedPositionMs = 20_000L,
            actualPositionMs = 19_700L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 20_035L), firstSeek)

        // Second large drift within 3s cooldown must be ignored so the previous seek settles
        val duringCooldown = controller.evaluate(
            expectedPositionMs = 20_500L,
            actualPositionMs = 20_200L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_500L,
        )
        assertEquals(DriftCorrectionAction.None, duringCooldown)

        val stillInCooldown = controller.evaluate(
            expectedPositionMs = 22_000L,
            actualPositionMs = 21_700L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 3_999L,
        )
        assertEquals(DriftCorrectionAction.None, stillInCooldown)

        // Once 3s cooldown has elapsed, HardSeek is allowed again
        val afterCooldown = controller.evaluate(
            expectedPositionMs = 23_000L,
            actualPositionMs = 22_700L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 4_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 23_035L), afterCooldown)
    }

    @Test
    fun singleNoisySpikeDoesNotTriggerRateAdjustmentOrModerateHardSeek() {
        val controller = DriftController()

        // Single rate-band spike (+90ms) followed by normal (+5ms) -> no rate change
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 10_090L,
                actualPositionMs = 10_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 1_000L,
            ),
        )
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 11_005L,
                actualPositionMs = 11_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 2_000L,
            ),
        )
        assertEquals(1.0f, controller.activeRate)

        // Single moderate hard-seek spike (+350ms, < 1200ms) followed by normal (+5ms) -> no HardSeek
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 12_350L,
                actualPositionMs = 12_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 3_000L,
            ),
        )
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 13_005L,
                actualPositionMs = 13_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 4_000L,
            ),
        )

        // Opposite-sign spikes (+90ms then -90ms) reset confirmation and do not trigger
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 14_090L,
                actualPositionMs = 14_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 5_000L,
            ),
        )
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 15_000L,
                actualPositionMs = 15_090L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 6_000L,
            ),
        )
        assertEquals(1.0f, controller.activeRate)
    }

    @Test
    fun grossDesyncTriggersImmediateHardSeekWithoutConfirmation() {
        val controller = DriftController()

        val action = controller.evaluate(
            expectedPositionMs = 20_000L,
            actualPositionMs = 18_800L, // 1200 ms >= immediateHardSeekThresholdMs
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 20_035L), action)
        assertEquals(1.0f, controller.activeRate)

        val fallbackController = DriftController()
        val fallbackAction = fallbackController.evaluate(
            expectedPositionMs = 20_000L,
            actualPositionMs = 18_800L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 20_035L), fallbackAction)
    }

    @Test
    fun zeroCrossingOvershootResetsRateImmediatelyWithoutWaitingForSmallAbsDrift() {
        val controller = DriftController()

        // Drive activeRate to ~1.015f (two consecutive 188ms lag samples)
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 10_188L,
                actualPositionMs = 10_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 1_000L,
            ),
        )
        val spedUp = assertIs<DriftCorrectionAction.AdjustRate>(
            controller.evaluate(
                expectedPositionMs = 11_188L,
                actualPositionMs = 11_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 2_000L,
            ),
        )
        assertEquals(1.015f, spedUp.rate, 0.001f)

        // Guest slightly overshoots past 0 into -10ms (|drift| = 10 > hysteresisReturnMs = 8)
        // Because currentRate > 1.0f and driftMs <= 8, rate must reset to 1.0f immediately.
        val resetFromPositive = controller.evaluate(
            expectedPositionMs = 13_000L,
            actualPositionMs = 13_010L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 3_000L,
        )
        assertEquals(DriftCorrectionAction.AdjustRate(1.0f), resetFromPositive)
        assertEquals(1.0f, controller.activeRate)

        // Same check in reverse: slow down to ~0.985f, then overshoot to +10ms -> resets to 1.0f
        controller.reset()
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 14_000L,
                actualPositionMs = 14_188L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 4_000L,
            ),
        )
        val slowed = assertIs<DriftCorrectionAction.AdjustRate>(
            controller.evaluate(
                expectedPositionMs = 15_000L,
                actualPositionMs = 15_188L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 5_000L,
            ),
        )
        assertEquals(0.985f, slowed.rate, 0.001f)

        val resetFromNegative = controller.evaluate(
            expectedPositionMs = 17_010L,
            actualPositionMs = 17_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 6_000L,
        )
        assertEquals(DriftCorrectionAction.AdjustRate(1.0f), resetFromNegative)
        assertEquals(1.0f, controller.activeRate)
    }

    @Test
    fun modestDriftAboveDeadbandPassesLoweredRateDeltaGate() {
        val controller = DriftController()

        // 35ms drift -> rate delta = (35/250) * 0.02 = 0.0028f (>= 0.0025f gate)
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 10_035L,
                actualPositionMs = 10_000L,
                supportsPlaybackRateControl = true,
                nowMonoMs = 1_000L,
            ),
        )
        val action = controller.evaluate(
            expectedPositionMs = 11_035L,
            actualPositionMs = 11_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_000L,
        )
        val adjust = assertIs<DriftCorrectionAction.AdjustRate>(action)
        assertEquals(1.0028f, adjust.rate, 0.0005f)
    }

    @Test
    fun fallbackHardSeekThresholdOverridePreventsMicroSeekLoops() {
        val controller = DriftController()

        // 200ms drift exceeds default 80ms fallback threshold, but stays below 350ms override.
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 10_200L,
                actualPositionMs = 10_000L,
                supportsPlaybackRateControl = false,
                nowMonoMs = 1_000L,
                fallbackHardSeekThresholdMs = 350L,
            ),
        )
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 11_200L,
                actualPositionMs = 11_000L,
                supportsPlaybackRateControl = false,
                nowMonoMs = 2_000L,
                fallbackHardSeekThresholdMs = 350L,
            ),
        )

        // Two consecutive 400ms samples exceed the 350ms override and trigger HardSeek.
        assertEquals(
            DriftCorrectionAction.None,
            controller.evaluate(
                expectedPositionMs = 12_400L,
                actualPositionMs = 12_000L,
                supportsPlaybackRateControl = false,
                nowMonoMs = 3_000L,
                fallbackHardSeekThresholdMs = 350L,
            ),
        )
        assertEquals(
            DriftCorrectionAction.HardSeek(targetPositionMs = 13_435L),
            controller.evaluate(
                expectedPositionMs = 13_400L,
                actualPositionMs = 13_000L,
                supportsPlaybackRateControl = false,
                nowMonoMs = 4_000L,
                fallbackHardSeekThresholdMs = 350L,
            ),
        )
    }
}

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
            expectedPositionMs = 10_014L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            isBleTransport = false,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, wifiAction)
        assertEquals(1.0f, controller.activeRate)

        val bleAction = controller.evaluate(
            expectedPositionMs = 10_019L,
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

        // Guest is 75 ms behind -> should speed up within 1.00..1.02f
        val first = controller.evaluate(
            expectedPositionMs = 10_075L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        val adjustFirst = assertIs<DriftCorrectionAction.AdjustRate>(first)
        assertTrue(adjustFirst.rate in 1.001f..1.02f)

        // Within 800 ms cooldown -> must not emit another rate update
        val duringCooldown = controller.evaluate(
            expectedPositionMs = 10_090L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_500L,
        )
        assertEquals(DriftCorrectionAction.None, duringCooldown)

        // After cooldown, inside hysteresis band (9..14 ms) -> keep adjusted rate without resetting to 1.0f
        val inHysteresisBand = controller.evaluate(
            expectedPositionMs = 10_012L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_000L,
        )
        assertEquals(DriftCorrectionAction.None, inHysteresisBand)
        assertEquals(adjustFirst.rate, controller.activeRate)

        // Once |drift| <= 8 ms -> return playback rate to 1.0f
        val settled = controller.evaluate(
            expectedPositionMs = 10_006L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 2_100L,
        )
        assertEquals(DriftCorrectionAction.AdjustRate(1.0f), settled)
        assertEquals(1.0f, controller.activeRate)

        // Subsequent small drift stays None
        val steady = controller.evaluate(
            expectedPositionMs = 10_004L,
            actualPositionMs = 10_000L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 3_000L,
        )
        assertEquals(DriftCorrectionAction.None, steady)
    }

    @Test
    fun aheadDriftSlowsPlaybackWithinLowerBound() {
        val controller = DriftController()

        // Guest is 150 ms ahead -> should slow down to 0.98f
        val action = controller.evaluate(
            expectedPositionMs = 10_000L,
            actualPositionMs = 10_150L,
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        val adjust = assertIs<DriftCorrectionAction.AdjustRate>(action)
        assertEquals(0.98f, adjust.rate, 0.0001f)
    }

    @Test
    fun largeDriftTriggersHardSeekWithSeekLead() {
        val controller = DriftController()

        val action = controller.evaluate(
            expectedPositionMs = 20_000L,
            actualPositionMs = 19_800L, // 200 ms drift > 150 ms
            supportsPlaybackRateControl = true,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 20_035L), action)
        assertEquals(1.0f, controller.activeRate)
    }

    @Test
    fun fallbackWithoutRateControlHardSeeksAbove80Ms() {
        val controller = DriftController()

        val withinThreshold = controller.evaluate(
            expectedPositionMs = 15_080L,
            actualPositionMs = 15_000L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 1_000L,
        )
        assertEquals(DriftCorrectionAction.None, withinThreshold)

        val aboveThreshold = controller.evaluate(
            expectedPositionMs = 15_081L,
            actualPositionMs = 15_000L,
            supportsPlaybackRateControl = false,
            nowMonoMs = 2_000L,
        )
        assertEquals(DriftCorrectionAction.HardSeek(targetPositionMs = 15_116L), aboveThreshold)
    }
}
